#!/usr/bin/env bash
# 실기기 HTTPS 실행 환경의 호스트 Caddy 실행·종료(ST-D056). 결정: docs/streaming/decisions.md ST-D056, 절차: media-protocol.md 5장.
#
# Caddy를 이 PC의 프로세스로 실행해 기기 연결을 직접 받는다(Docker Desktop 포트 공개의 출발지 주소 변환을 피함). 설정 파일은
# 컨테이너 방식과 같은 infrastructure/caddy/Caddyfile.device이고, 수신 포트·업스트림·정적 파일·CA 경로만 환경변수로 넘긴다(ST-D056 (2)).
#
# 사용법(저장소 루트, Git Bash):
#   DEVICE_ENV_FILE=<env 파일> bash infrastructure/docker/streaming/host-caddy.sh start|stop|status
#   - DEVICE_ENV_FILE: compose와 같은 env 파일(기본: 이 폴더의 .env, 상대 경로는 이 폴더 기준). Compose가 해석한 값(docker compose config
#     --environment) 중 아래 load_env의 키만 쓰고, 비밀은 쓰거나 출력하지 않는다.
#   - DEVICE_CADDY_HOME: Caddy 데이터(내부 CA 개인 키 포함)·로그·PID 폴더. 저장소 밖이어야 한다(기본: $HOME/.yhs-streaming-device-caddy,
#     상대 경로는 호출한 폴더 기준).
#   - CADDY_BIN: caddy 실행 파일(기본: PATH의 caddy). 버전은 컨테이너 이미지와 같은 v2.11.9여야 한다. 자동으로 내려받지 않는다.
# 안전 장치:
#   - 듣는 포트(DEVICE_HTTPS_PORT)를 이미 무언가 쓰고 있으면 아무 프로세스도 끄지 않고 멈춘다.
#   - stop은 PID 파일의 프로세스가 이 스크립트가 실행한 caddy인지(실행 파일 경로·시작 시각) 확인한 뒤에만 끝낸다(PID 재사용 대비).
#     다르면 끄지 않고 PID 파일만 남겨 보고한다.
# 출력: 비밀·자격증명을 출력하지 않는다. Caddy에는 MediaMTX·Spring 비밀을 넘기지 않는다.
set -euo pipefail

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
REPO_ROOT=$(cd "$SCRIPT_DIR/../../.." && pwd)
CADDY_VERSION="v2.11.9"
CADDYFILE="$REPO_ROOT/infrastructure/caddy/Caddyfile.device"
SITE_ROOT="$REPO_ROOT/frontend/dist"

ENV_FILE=${DEVICE_ENV_FILE:-.env}
[[ "$ENV_FILE" = /* || "$ENV_FILE" =~ ^[A-Za-z]: ]] || ENV_FILE="$SCRIPT_DIR/$ENV_FILE"
HOME_DIR=${DEVICE_CADDY_HOME:-$HOME/.yhs-streaming-device-caddy}
CADDY=${CADDY_BIN:-caddy}
PID_FILE="$HOME_DIR/caddy.pid"
STATE_FILE="$HOME_DIR/state.env"
LOG_FILE="$HOME_DIR/caddy.log"

die() { echo "[FAIL] $*" >&2; exit 1; }

# env 파일 값은 Compose가 해석한 결과를 쓴다(인라인 주석·따옴표·${…} 보간이 compose up과 같다). source·eval은 쓰지 않고, Compose도
# 값 안의 $(…)·백틱을 실행하지 않는다. 출력에는 비밀과 셸 환경변수가 섞이므로 변수에만 두고 아래 키만 남기며 화면에 내지 않는다.
ENV_KEYS='DEVICE_ORIGIN_HOST|DEVICE_HTTPS_PORT|DEVICE_CA_DOWNLOAD|BACKEND_PORT|DEVICE_MEDIAMTX_HTTP_PORT'
ENV_RESOLVED=""
load_env() {
  local out
  if ! out=$(cd "$SCRIPT_DIR" && docker compose --env-file "$ENV_FILE" -f compose.yml -f compose.device.yml \
    -f compose.device-host-caddy.yml config --environment 2>/dev/null); then
    die "Compose가 env 파일을 해석하지 못했습니다(값 형식 확인: docker compose … config). 비밀이 섞일 수 있어 오류 원문은 표시하지 않습니다: $ENV_FILE"
  fi
  ENV_RESOLVED=$(printf '%s\n' "$out" | tr -d '\r' | grep -E "^(${ENV_KEYS})=" || true)
}
env_get() { # 없으면 기본값
  local key=$1 default=${2:-} value
  value=$(printf '%s\n' "$ENV_RESOLVED" | grep -E "^${key}=" | tail -1 | cut -d= -f2- || true)
  printf '%s' "${value:-$default}"
}

case "$(uname -s)" in MINGW* | MSYS* | CYGWIN*) IS_WINDOWS=1 ;; *) IS_WINDOWS=0 ;; esac

# 프로세스 식별 값 "실행 파일 경로|시작 시각". PID는 caddy가 --pidfile로 쓴 OS PID(Windows PID 또는 Linux PID)다. 없으면 빈 값.
identity_of() {
  local pid=$1
  [[ "$pid" =~ ^[0-9]+$ ]] || return 0
  if [ "$IS_WINDOWS" = "1" ]; then
    powershell.exe -NoProfile -NonInteractive -Command \
      "\$p = Get-Process -Id $pid -ErrorAction SilentlyContinue; if (\$p) { \$p.Path + '|' + \$p.StartTime.ToUniversalTime().Ticks }" \
      2>/dev/null | tr -d '\r'
  elif [ -r "/proc/$pid/stat" ] && [ -e "/proc/$pid/exe" ]; then
    printf '%s|%s' "$(readlink -f "/proc/$pid/exe")" "$(cut -d' ' -f22 "/proc/$pid/stat")"
  fi
}

port_in_use() {
  timeout 2 bash -c 'exec 3<>"/dev/tcp/127.0.0.1/$1"' _ "$1" 2>/dev/null
}

check_home_dir() {
  case "$HOME_DIR" in *[[:space:]]*) die "DEVICE_CADDY_HOME에 공백이 있으면 안 됩니다(Caddyfile 환경변수 치환)." ;; esac
  local abs repo
  # 만들기 전에 판정한다(저장소 안에 빈 폴더도 만들지 않음). Windows는 D:/…·D:\… 표기를 /d/…로 맞추고 대소문자를 무시한다.
  if [ "$IS_WINDOWS" = "1" ]; then
    abs=$(realpath -m "$(cygpath -u "$HOME_DIR")")
    repo=$(realpath -m "$(cygpath -u "$REPO_ROOT")")
    case "$(printf '%s/' "$abs" | tr 'A-Z' 'a-z')" in "$(printf '%s/' "$repo" | tr 'A-Z' 'a-z')"*)
      die "DEVICE_CADDY_HOME은 저장소 밖이어야 합니다(내부 CA 개인 키가 저장된다): $abs" ;; esac
  else
    abs=$(realpath -m "$HOME_DIR")
    case "$abs/" in "$(realpath -m "$REPO_ROOT")/"*) die "DEVICE_CADDY_HOME은 저장소 밖이어야 합니다(내부 CA 개인 키가 저장된다): $abs" ;; esac
  fi
  mkdir -p "$abs"
  HOME_DIR=$abs
  PID_FILE="$HOME_DIR/caddy.pid"; STATE_FILE="$HOME_DIR/state.env"; LOG_FILE="$HOME_DIR/caddy.log"
}

running_pid() { # PID 파일의 프로세스가 기록한 그 caddy면 PID 출력
  [ -f "$PID_FILE" ] || return 1
  local pid recorded current
  pid=$(cut -d' ' -f1 "$PID_FILE")
  recorded=$(cut -d' ' -f2- "$PID_FILE")
  [ -n "$pid" ] && [ -n "$recorded" ] || return 1
  current=$(identity_of "$pid")
  [ -n "$current" ] && [ "$current" = "$recorded" ] && printf '%s' "$pid"
}

cmd_start() {
  [ -f "$ENV_FILE" ] || die "env 파일이 없습니다: $ENV_FILE (.env.example의 실기기 절 참고)"
  [ -f "$SITE_ROOT/index.html" ] || die "frontend/dist/index.html이 없습니다. frontend에서 npm run build를 먼저 실행하세요."
  case "$REPO_ROOT" in *[[:space:]]*) die "저장소 경로에 공백이 있으면 안 됩니다(Caddyfile 환경변수 치환)." ;; esac
  command -v "$CADDY" >/dev/null 2>&1 || die "caddy 실행 파일이 없습니다. Caddy $CADDY_VERSION을 설치하고 PATH 또는 CADDY_BIN으로 지정하세요(자동 내려받기 없음)."
  local version
  version=$("$CADDY" version 2>/dev/null | tr -d '\r' | cut -d' ' -f1)
  [ "$version" = "$CADDY_VERSION" ] || die "caddy 버전이 ${version:-알 수 없음}입니다. 컨테이너 이미지와 같은 $CADDY_VERSION이어야 합니다(ST-D056 (3))."
  check_home_dir
  if pid=$(running_pid); then die "이미 실행 중입니다(PID 파일 $PID_FILE). 먼저 stop 하세요."; fi

  local origin https_port ca_download backend_port mtx_port
  load_env
  origin=$(env_get DEVICE_ORIGIN_HOST)
  https_port=$(env_get DEVICE_HTTPS_PORT 8443)
  ca_download=$(env_get DEVICE_CA_DOWNLOAD off)
  backend_port=$(env_get BACKEND_PORT 8080)
  mtx_port=$(env_get DEVICE_MEDIAMTX_HTTP_PORT 18889)
  [ -n "$origin" ] || die "DEVICE_ORIGIN_HOST가 env 파일에 없습니다."
  for v in "$https_port" "$backend_port" "$mtx_port"; do [[ "$v" =~ ^[0-9]{1,5}$ ]] || die "포트 값이 숫자가 아닙니다: $v"; done
  [[ "$origin" =~ ^[A-Za-z0-9.-]+$ ]] || die "DEVICE_ORIGIN_HOST는 IP 또는 호스트 이름이어야 합니다."
  [[ "$ca_download" =~ ^(on|off)$ ]] || die "DEVICE_CA_DOWNLOAD는 on 또는 off입니다."

  if port_in_use "$https_port"; then
    die "포트 $https_port를 이미 쓰고 있습니다. 기존 프로세스(컨테이너 방식 Caddy 등)를 이 스크립트가 끄지 않습니다. 직접 확인한 뒤 다시 실행하세요."
  fi

  mkdir -p "$HOME_DIR/data" "$HOME_DIR/config"
  local log_offset=0 native_pid_file="$HOME_DIR/caddy.os.pid"
  [ -f "$LOG_FILE" ] && log_offset=$(wc -c <"$LOG_FILE" | tr -d ' ')
  rm -f "$native_pid_file"
  # Caddy에는 아래 값만 넘긴다(비밀 없음). 데이터·설정 폴더는 XDG로 저장소 밖 전용 폴더에 둔다.
  # Windows의 caddy.exe에는 경로를 Windows 형식(D:/…)으로 넘긴다.
  local p_site="$SITE_ROOT" p_home="$HOME_DIR" p_caddyfile="$CADDYFILE"
  if [ "$IS_WINDOWS" = "1" ]; then
    p_site=$(cygpath -m "$SITE_ROOT"); p_home=$(cygpath -m "$HOME_DIR"); p_caddyfile=$(cygpath -m "$CADDYFILE")
  fi
  (
    export DEVICE_ORIGIN_HOST="$origin" DEVICE_LISTEN_PORT="$https_port" DEVICE_CA_DOWNLOAD="$ca_download" \
      BACKEND_PORT="$backend_port" DEVICE_SPRING_HOST=127.0.0.1 DEVICE_MEDIAMTX_HOST=127.0.0.1 DEVICE_MEDIAMTX_PORT="$mtx_port" \
      DEVICE_SITE_ROOT="$p_site" DEVICE_CA_DIR="$p_home/data/caddy/pki/authorities/local" \
      XDG_DATA_HOME="$p_home/data" XDG_CONFIG_HOME="$p_home/config"
    exec "$CADDY" run --config "$p_caddyfile" --adapter caddyfile --pidfile "$p_home/caddy.os.pid" >>"$LOG_FILE" 2>&1
  ) &
  local tag="" identity=""
  for _ in 1 2 3 4 5 6 7 8 9 10; do
    sleep 1
    [ -s "$native_pid_file" ] && tag=$(tr -dc '0-9' <"$native_pid_file")
    [ -n "$tag" ] && identity=$(identity_of "$tag")
    [ -n "$identity" ] && break
  done
  sleep 1
  [ -n "$tag" ] && identity=$(identity_of "$tag") # 시작 직후 설정 오류로 끝났는지 한 번 더 본다
  if [ -z "$identity" ]; then
    echo "[FAIL] caddy가 시작하지 못했거나 시작 직후 끝났습니다. 로그 마지막 부분:" >&2
    tail -c +"$((log_offset + 1))" "$LOG_FILE" | tail -20 >&2
    exit 1
  fi
  printf '%s %s\n' "$tag" "$identity" >"$PID_FILE"
  cat >"$STATE_FILE" <<EOF
ORIGIN_HOST=$origin
HTTPS_PORT=$https_port
CA_DOWNLOAD=$ca_download
BACKEND_PORT=$backend_port
MEDIAMTX_HTTP_PORT=$mtx_port
CA_DIR=$HOME_DIR/data/caddy/pki/authorities/local
LOG_FILE=$LOG_FILE
EOF
  echo "[OK] 호스트 Caddy $CADDY_VERSION 실행(PID $tag, https://<DEVICE_ORIGIN_HOST>:$https_port, 로그 $LOG_FILE)"
}

cmd_stop() {
  check_home_dir
  [ -f "$PID_FILE" ] || { echo "[OK] 실행 기록 없음(PID 파일 없음)"; return 0; }
  local pid
  if ! pid=$(running_pid); then
    echo "[WARN] PID 파일의 프로세스가 없거나 이 스크립트가 실행한 caddy가 아닙니다(PID 재사용 가능). 아무것도 끄지 않았습니다." >&2
    echo "       PID 파일을 확인한 뒤 직접 지우세요: $PID_FILE" >&2
    return 1
  fi
  if [ "$IS_WINDOWS" = "1" ]; then
    taskkill.exe //PID "$pid" //F >/dev/null
  else
    kill "$pid"
  fi
  for _ in 1 2 3 4 5; do
    [ -z "$(identity_of "$pid")" ] && break
    sleep 1
  done
  [ -z "$(identity_of "$pid")" ] || die "caddy(PID $pid)가 끝나지 않았습니다."
  rm -f "$PID_FILE" "$STATE_FILE" "$HOME_DIR/caddy.os.pid"
  echo "[OK] 호스트 Caddy 종료(PID $pid)"
}

cmd_status() {
  check_home_dir
  local pid
  if pid=$(running_pid); then echo "[OK] 실행 중(PID $pid, 상태 $STATE_FILE)"; return 0; fi
  echo "[INFO] 실행 중이 아님"
  return 1
}

case "${1:-}" in
  start) cmd_start ;;
  stop) cmd_stop ;;
  status) cmd_status ;;
  *) echo "사용법: DEVICE_ENV_FILE=<env 파일> bash $0 start|stop|status" >&2; exit 2 ;;
esac
