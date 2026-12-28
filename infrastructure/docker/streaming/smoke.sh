#!/usr/bin/env bash
# Streaming MediaMTX 인프라 자동 확인(ST-W06, 인증 전환 ST-W09). 실행 절차와 판정 기준은 docs/streaming/media-protocol.md 2장.
#
# 전제(ST-D024 (1)): 실제 인증 설정(authMethod: http)과 실행 중인 Backend(Spring). Backend가 없으면 인증 왕복 항목이 FAIL이다.
# 확인 범위: 컨테이너·이미지, MediaMTX 설정(ST-D006~D009, 인증 ST-D019), Control API 비밀·허용 IP(ST-T012), Spring 인증 엔드포인트의
#           비밀 오류 거부, 포트 바인딩, Caddy HTTPS, Caddy 경로 공개 범위(WHIP/WHEP·Location 세션만 전달, /internal/** 차단),
#           자격증명 없는·틀린 WHIP 거부, 정상 자격증명의 실제 WHIP 송출과 Location 기반 종료(ST-T040).
# 결과: PASS·FAIL·SKIP. SKIP은 성공 건수에 넣지 않는다. 정상 송출은 1회용 자격증명이 필요해 환경변수로 받는다(없으면 SKIP).
# 중복 송출 거부(ST-D008)는 같은 경로에 유효 자격증명을 둘 만들 수 없어 overridePublisher=false 설정 값으로 확인한다.
# 확인하지 않는 것: 브라우저·모바일 실기기 송출·시청, 경로 점유 시간(수동, regression-log에 기록).
# 비밀: 인증 비밀·자격증명·Authorization·authHTTPAddress·Compose config 전체·ffmpeg 원본 로그를 출력하지 않는다.
# 정리: 종료·Ctrl+C·TERM 때 이번 실행 라벨의 송출 컨테이너를 지우고, 남으면 FAIL로 알린다. SIGKILL 등으로 정리가 돌지
#       못하면 송출 컨테이너는 120초(-t 120) 뒤 스스로 끝나고 --rm으로 지워진다. 그 전에는 라벨로 찾아 지운다.
#
# 사용법(저장소 루트, Git Bash):  bash infrastructure/docker/streaming/smoke.sh [--preflight | --closed]
#   (없음)       전체 확인(1~7절).
#   --preflight  MediaMTX를 적용하기 전에 Backend만 확인한다(3b~3d절). 녹화 Hook이 없는 이전 Backend면 실패한다(RC-D039).
#   --closed     Caddy를 멈춰 새 송출을 막은 채 MediaMTX와 녹화 연결을 확인한다(1~4절에서 Caddy가 필요한 항목은 빼고, 테스트 송출을 더한다).
#                테스트 송출의 자격증명이 없으면 실패한다(RC-D039).
#   배포·롤백 순서와 각 모드가 보장하는 범위는 docs/recording/PROGRESS.md 3장.
#   비밀(STREAMING_MEDIAMTX_AUTH_SECRET·STREAMING_MEDIAMTX_API_SECRET·RECORDING_MEDIAMTX_HOOK_SECRET)과 RECORDING_ROOT는 셸 환경변수, 없으면 이 폴더 .env에서 읽는다.
#   정상 송출 확인(선택): SMOKE_PUBLISH_CREDENTIAL(송출 준비 응답의 publishCredential)·SMOKE_PUBLISH_PATH_ID(그 방송의 송출 경로
#   식별자 hex32)를 환경변수로 넘긴다. 자격증명은 1회용이고, 이미 녹화가 있는 방송은 쓰지 않으므로 실행마다 새 방송에서 받는다.
# 필요 도구: docker(compose), curl, openssl, base64
# bash -x로 실행해도 비밀이 추적 출력에 남지 않게 한다.
{ set +x; } 2>/dev/null
set -u

MODE=full
case "${1:-}" in
  "") ;;
  --preflight) MODE=preflight ;;
  --closed) MODE=closed ;;
  *) MODE= ;;
esac
[ -n "$MODE" ] && [ $# -le 1 ] || { echo "사용법: smoke.sh [--preflight | --closed]"; exit 2; }

cd "$(dirname "$0")"

COMPOSE="docker compose -p yhs-streaming -f compose.yml"
EXPECTED_MEDIAMTX_VERSION="1.21.4"
EXPECTED_MEDIAMTX_IMAGE="bluenviron/mediamtx:${EXPECTED_MEDIAMTX_VERSION}-ffmpeg"
EXPECTED_CADDY_IMAGE="caddy:2.11.9-alpine"
# 호스트 HTTPS 포트. 기본 8443(compose.yml). 호스트 포트를 바꿔 띄운 경우(예: Windows 예약 포트)에만 SMOKE_HTTPS_PORT로 맞춘다.
HTTPS_PORT=${SMOKE_HTTPS_PORT:-8443}
API="http://127.0.0.1:9997"
# 테스트용 경로 이름(송출 경로 식별자 형식: 소문자 hex 32자, ST-D007). 실제 방송 값이 아니다.
# HEX_A는 송출하지 않는 경로(공개 범위 확인용), HEX_B는 이번 실행만 쓰는 송출 경로다(동시에 실행된 다른 smoke와 겹치지 않게).
HEX_A="0123456789abcdef0123456789abcdef"
HEX_B=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
RUN_ID=${HEX_B:0:8}

pass=0
fail=0
skip=0
ok()   { echo "  [PASS] $*"; pass=$((pass + 1)); }
ng()   { echo "  [FAIL] $*"; fail=$((fail + 1)); }
sk()   { echo "  [SKIP] $*"; skip=$((skip + 1)); }
info() { echo "         $*"; }

if [ ! -f .env ]; then
  echo "[FAIL] infrastructure/docker/streaming/.env가 없습니다. .env.example을 복사해 STREAMING_LAN_IP를 설정하세요."
  exit 1
fi
# .env 값 읽기: Compose와 같은 규칙으로 텍스트만 해석한다(source·eval로 실행하지 않음). 셸 환경변수가 있으면 그 값이 우선이다(Compose와 같다).
# 따옴표('…'·"…") 값은 안쪽만, 따옴표 없는 값은 공백 뒤 # 주석을 떼고 앞뒤 공백을 지운다. 값은 출력하지 않는다.
read_env() { # read_env <이름>
  local v="${!1:-}" line
  if [ -z "$v" ]; then
    line=$(grep -E "^[[:space:]]*(export[[:space:]]+)?$1[[:space:]]*=" .env 2>/dev/null | tail -1)
    v=${line#*=}
    v="${v#"${v%%[![:space:]]*}"}"
    case "$v" in
      \'*) v=${v#\'}; v=${v%%\'*} ;;
      \"*) v=${v#\"}; v=${v%%\"*} ;;
      *)   v=$(printf '%s' "$v" | sed -E 's/[[:space:]]+#.*$//; s/[[:space:]]+$//') ;;
    esac
  fi
  printf '%s' "$v"
}
# 32~256자. Git Bash(msys) 정규식은 반복 상한이 255라 {32,256}을 쓰지 못하므로 상한은 길이로 따로 본다.
SECRET_RE='^[A-Za-z0-9_-]{32,}$'
valid_secret() { [[ "$1" =~ $SECRET_RE ]] && [ "${#1}" -le 256 ]; }
# Compose가 해석한 설정(따옴표·주석·변수 치환 뒤). 인증 비밀이 들어 있으므로 변수에만 두고 출력하지 않는다.
CFG=$($COMPOSE config 2>/dev/null)
if [ -z "$CFG" ]; then
  echo "[FAIL] Compose 설정을 해석하지 못했습니다($COMPOSE config). .env의 STREAMING_LAN_IP·STREAMING_MEDIAMTX_AUTH_SECRET을 확인하세요."
  exit 1
fi
# 인증 요청 비밀: MediaMTX에 실제로 들어가는 MTX_AUTHHTTPADDRESS(http://mediamtx:<비밀>@…)에서 꺼낸다.
AUTH_SECRET=$(printf '%s\n' "$CFG" | grep -E '^ +MTX_AUTHHTTPADDRESS:' | head -1 | sed -nE 's#.*://mediamtx:([^@]*)@.*#\1#p')
# Control API 비밀: 컨테이너 설정에 들어가지 않고(MediaMTX는 Spring에 되묻는다) smoke만 쓰므로 .env를 Compose 규칙으로 읽는다.
API_SECRET=$(read_env STREAMING_MEDIAMTX_API_SECRET)
if ! valid_secret "$AUTH_SECRET" || ! valid_secret "$API_SECRET"; then
  echo "[FAIL] STREAMING_MEDIAMTX_AUTH_SECRET·STREAMING_MEDIAMTX_API_SECRET이 없거나 형식(32~256자 영숫자·-·_)이 다릅니다(값은 출력하지 않음)."
  exit 1
fi
# 녹화 Hook 비밀: MediaMTX에 실제로 들어가는 RECORDING_SIGNAL_URL에서 꺼낸다(RC-D028).
RECORD_SECRET=$(printf '%s\n' "$CFG" | grep -E '^ +RECORDING_SIGNAL_URL:' | head -1 | sed -nE 's#.*://mediamtx-recording:([^@]*)@.*#\1#p')
if ! valid_secret "$RECORD_SECRET"; then
  echo "[FAIL] RECORDING_MEDIAMTX_HOOK_SECRET이 없거나 형식(32~256자 영숫자·-·_)이 다릅니다(값은 출력하지 않음)."
  exit 1
fi
LAN_IP=$(printf '%s\n' "$CFG" | grep -E '^ +MTX_WEBRTCADDITIONALHOSTS:' | head -1 | cut -d: -f2- | tr -d "[:space:]\"'")
unset CFG
if [ -z "$LAN_IP" ]; then
  echo "[FAIL] Compose 설정에서 STREAMING_LAN_IP를 읽지 못했습니다($COMPOSE config)."
  exit 1
fi
BASE="https://${LAN_IP}:${HTTPS_PORT}"

BACKEND_PORT_VALUE=$(read_env BACKEND_PORT)
BACKEND="http://127.0.0.1:${BACKEND_PORT_VALUE:-8080}"
AUTH_PATH="/internal/streaming/mediamtx/auth"
SIGNAL_PATH="/internal/streaming/mediamtx/signals"
RECORD_PATH="/internal/recording/mediamtx/segments"
API_USER="yhs-backend"
basic() { printf 'Basic %s' "$(printf '%s:%s' "$1" "$2" | base64 | tr -d '\n')"; }
# curl 인자에 비밀을 넣지 않도록 헤더는 파일로 넘긴다(-H @file).
TMP=$(mktemp -d)
printf 'Authorization: %s\n' "$(basic "$API_USER" "$API_SECRET")" >"$TMP/api.hdr"
printf 'Authorization: %s\n' "$(basic "$API_USER" "wrong-$RUN_ID")" >"$TMP/api-wrong.hdr"
printf 'Authorization: %s\n' "$(basic mediamtx "$AUTH_SECRET")" >"$TMP/auth.hdr"
printf 'Authorization: %s\n' "$(basic mediamtx "wrong-$RUN_ID")" >"$TMP/auth-wrong.hdr"
printf 'Authorization: %s\n' "$(basic mediamtx-recording "$RECORD_SECRET")" >"$TMP/record.hdr"
printf 'Authorization: %s\n' "$(basic mediamtx-recording "wrong-$RUN_ID")" >"$TMP/record-wrong.hdr"
printf 'Authorization: %s\n' "$(basic mediamtx "$RECORD_SECRET")" >"$TMP/record-as-auth.hdr"
printf 'Authorization: %s\n' "$(basic mediamtx-recording "$AUTH_SECRET")" >"$TMP/auth-as-record.hdr"
api_get() { curl -s --max-time 5 -H @"$TMP/api.hdr" "$API$1"; }
PUBS=()
# 이번 실행이 만든 송출 컨테이너에 붙이는 라벨. ID를 기록하기 전에 중단돼도 이 라벨로 찾아 정리한다(다른 실행 것은 건드리지 않음).
RUN_LABEL="yhs-streaming-smoke-run=$HEX_B"
cleanup() {
  local rc=$? found left
  local ids=("${PUBS[@]}")
  # docker ps 실패(데몬 응답 없음 등)는 "남은 컨테이너 없음"과 다르다. 실패하면 정리를 확인하지 못한 것으로 보고 FAIL로 알린다.
  if found=$(docker ps -aq --filter "label=$RUN_LABEL" 2>/dev/null); then
    for id in $found; do ids+=("$id"); done
  else
    echo "[FAIL] 정리 대상 조회 실패(docker ps). 라벨 $RUN_LABEL 컨테이너가 남았을 수 있다."
    rc=1
  fi
  for c in "${ids[@]}"; do docker rm -f "$c" >/dev/null 2>&1; done
  if ! left=$(docker ps -aq --filter "label=$RUN_LABEL" 2>/dev/null); then
    echo "[FAIL] 정리 확인 실패(docker ps). 'docker ps -a --filter label=$RUN_LABEL'로 확인한다."
    rc=1
  elif [ -n "$left" ]; then
    echo "[FAIL] 정리 실패: 이번 실행의 송출 컨테이너가 남아 있음($(echo $left)). 'docker ps -a --filter label=$RUN_LABEL'로 확인한다."
    rc=1
  fi
  rm -rf "$TMP"
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# curl로 요청을 보내고 "상태코드 Server헤더"를 돌려준다. Server: mediamtx면 MediaMTX가 응답한 것이다.
probe() {
  local method=$1 url=$2
  local out
  local ctype='application/sdp'
  [ "$method" = "PATCH" ] && ctype='application/trickle-ice-sdpfrag'
  out=$(curl -sk -o /dev/null -D - -X "$method" -H "Content-Type: $ctype" --data 'v=0' --max-time 5 "$url" 2>/dev/null)
  local code server
  code=$(echo "$out" | head -1 | awk '{print $2}')
  server=$(echo "$out" | grep -i '^server:' | tail -1 | cut -d: -f2- | tr -d '[:space:]\r')
  echo "${code:-000} ${server:--}"
}

# Backend에만 묻는 확인. 전체 확인과 --preflight가 함께 쓴다. 응답이 없거나(000) 시간을 넘기거나 기대와 다르면 모두 FAIL이다.
backend_checks() {
  echo "-- 3b. Spring 인증 엔드포인트 비밀 검사 (ST-T011, ST-D019 (1)·(3), $BACKEND$AUTH_PATH)"
  auth_post() { # auth_post <헤더 파일 또는 -> <본문>
    local hdr=()
    [ "$1" != "-" ] && hdr=(-H @"$1")
    curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST "${hdr[@]}" -H 'Content-Type: application/json' \
      --data "$2" "$BACKEND$AUTH_PATH"
  }
  api_body='{"ip":"127.0.0.1","user":"","password":"","token":"","action":"playback","path":"","protocol":"","id":"","query":""}'
  code=$(auth_post - "$api_body")
  [ "$code" = "401" ] && ok "인증 요청 비밀 없음 → 401" || ng "인증 요청 비밀 없음 → $code (기대 401, 000이면 Backend 미실행)"
  code=$(auth_post "$TMP/auth-wrong.hdr" "$api_body")
  [ "$code" = "401" ] && ok "틀린 인증 요청 비밀 → 401" || ng "틀린 인증 요청 비밀 → $code (기대 401)"
  code=$(auth_post "$TMP/api.hdr" "$api_body")
  [ "$code" = "401" ] && ok "Control API 비밀을 인증 요청 비밀로 사용 → 401 (방향별 비밀 분리)" || ng "Control API 비밀로 인증 요청 → $code (기대 401)"
  code=$(auth_post "$TMP/auth.hdr" "$api_body")
  [ "$code" = "403" ] && ok "올바른 비밀 + 지원하지 않는 action → 403" || ng "올바른 비밀 + 지원하지 않는 action → $code (기대 403)"
  code=$(auth_post "$TMP/auth.hdr" "{\"ip\":\"192.168.0.2\",\"action\":\"read\",\"path\":\"live/$HEX_A\"}")
  [ "$code" = "403" ] && ok "올바른 비밀 + 방송이 아닌 경로 read → 403" || ng "올바른 비밀 + 방송이 아닌 경로 read → $code (기대 403)"
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -H @"$TMP/auth.hdr" "$BACKEND$AUTH_PATH")
  [ "$code" = "401" ] && ok "같은 경로 GET → 401 (전용 체인은 POST만, global 체인)" || ng "같은 경로 GET → $code (기대 401)"

  echo "-- 3c. Spring 송출 신호 엔드포인트 비밀 검사 (ST-T011, ST-D028, $BACKEND$SIGNAL_PATH)"
  signal_post() { # signal_post <헤더 파일 또는 -> <연결 식별자>
    local hdr=()
    [ "$1" != "-" ] && hdr=(-H @"$1")
    curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST "${hdr[@]}" \
      --data "event=unavailable&sourceType=webRTCSession&sourceId=$2&path=live/$HEX_A" "$BACKEND$SIGNAL_PATH"
  }
  unknown_id="00000000-0000-4000-8000-000000000000"
  code=$(signal_post - "$unknown_id")
  [ "$code" = "401" ] && ok "송출 신호 비밀 없음 → 401" || ng "송출 신호 비밀 없음 → $code (기대 401)"
  code=$(signal_post "$TMP/auth-wrong.hdr" "$unknown_id")
  [ "$code" = "401" ] && ok "송출 신호 틀린 비밀 → 401" || ng "송출 신호 틀린 비밀 → $code (기대 401)"
  code=$(signal_post "$TMP/auth.hdr" "not-a-uuid")
  [ "$code" = "400" ] && ok "올바른 비밀 + 잘못된 연결 식별자 → 400" || ng "올바른 비밀 + 잘못된 연결 식별자 → $code (기대 400)"
  code=$(signal_post "$TMP/auth.hdr" "$unknown_id")
  [ "$code" = "204" ] && ok "올바른 비밀 + 모르는 연결 식별자 → 204 (변화 없음)" || ng "올바른 비밀 + 모르는 연결 식별자 → $code (기대 204)"

  echo "-- 3d. Spring 녹화 Hook 엔드포인트 비밀 검사 (RC-T008, RC-D028, $BACKEND$RECORD_PATH)"
  record_post() { # record_post <헤더 파일 또는 -> <이벤트>
    local hdr=()
    [ "$1" != "-" ] && hdr=(-H @"$1")
    # 본문은 표준 입력으로 넘긴다. Git Bash가 인자 안의 /recordings/…를 Windows 경로로 바꾸기 때문이다.
    printf '%s' "event=$2&path=live/$HEX_A&segmentPath=/recordings/live/$HEX_A/2026-01-01_00-00-00-000000_Z.mp4" \
      | curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST "${hdr[@]}" --data @- "$BACKEND$RECORD_PATH"
  }
  code=$(record_post - create)
  [ "$code" = "401" ] && ok "녹화 Hook 비밀 없음 → 401" || ng "녹화 Hook 비밀 없음 → $code (기대 401)"
  code=$(record_post "$TMP/record-wrong.hdr" create)
  [ "$code" = "401" ] && ok "틀린 녹화 Hook 비밀 → 401" || ng "틀린 녹화 Hook 비밀 → $code (기대 401)"
  code=$(record_post "$TMP/auth.hdr" create)
  [ "$code" = "401" ] && ok "Streaming Hook 자격증명으로 녹화 Hook → 401" || ng "Streaming Hook 자격증명으로 녹화 Hook → $code (기대 401)"
  code=$(record_post "$TMP/auth-as-record.hdr" create)
  [ "$code" = "401" ] && ok "Streaming 비밀로 녹화 Hook → 401" || ng "Streaming 비밀로 녹화 Hook → $code (기대 401)"
  code=$(signal_post "$TMP/record-as-auth.hdr" "$unknown_id")
  [ "$code" = "401" ] && ok "녹화 비밀로 송출 신호 → 401" || ng "녹화 비밀로 송출 신호 → $code (기대 401)"
  code=$(auth_post "$TMP/record-as-auth.hdr" "$api_body")
  [ "$code" = "401" ] && ok "녹화 비밀로 인증 요청 → 401" || ng "녹화 비밀로 인증 요청 → $code (기대 401)"
  code=$(record_post "$TMP/record.hdr" unknown)
  [ "$code" = "400" ] && ok "올바른 비밀 + 모르는 이벤트 → 400" || ng "올바른 비밀 + 모르는 이벤트 → $code (기대 400)"
  code=$(record_post "$TMP/record.hdr" create)
  [ "$code" = "404" ] && ok "올바른 비밀 + 방송이 아닌 경로 → 404 (방송 조회까지 함, 기록 없음)" || ng "올바른 비밀 + 방송이 아닌 경로 → $code (기대 404)"
}

echo "== Streaming MediaMTX smoke ($(date '+%Y-%m-%d %H:%M:%S'))"
echo "   STREAMING_LAN_IP=${LAN_IP}, 모드=${MODE}"

finish() {
  echo
  echo "== 결과: PASS ${pass} / FAIL ${fail} / SKIP ${skip} (SKIP은 성공에 넣지 않는다)"
  [ "$fail" -eq 0 ]
  exit
}

if [ "$MODE" = "preflight" ]; then
  backend_checks
  [ "$fail" -eq 0 ] || echo "[FAIL] MediaMTX를 적용하지 않는다. Backend 버전·비밀·BACKEND_PORT를 확인한다(docs/recording/PROGRESS.md 3장)."
  info "확인하지 않은 것: 디스크 검사기 실행, Backend와 MediaMTX의 녹화 폴더 일치"
  finish
fi

echo "-- 1. 컨테이너"
services="mediamtx caddy"
if [ "$MODE" = "closed" ]; then
  services="mediamtx"
  # docker 조회 실패를 "멈춰 있음"으로 읽지 않는다
  if ! st=$($COMPOSE ps -a --format '{{.State}}' caddy 2>/dev/null); then ng "caddy 상태를 조회하지 못함"
  elif [ -z "$st" ] || [ "$st" = "exited" ] || [ "$st" = "created" ]; then ok "caddy 중지됨 (새 송출의 입구 닫힘)"
  else ng "caddy 상태: $st (--closed는 Caddy를 멈춘 상태에서만 쓴다)"; fi
fi
for svc in $services; do
  st=$($COMPOSE ps --format '{{.State}}' "$svc" 2>/dev/null)
  [ "$st" = "running" ] && ok "$svc 실행 중" || ng "$svc 상태: ${st:-없음}"
done
img=$($COMPOSE ps --format '{{.Image}}' mediamtx 2>/dev/null)
[ "$img" = "$EXPECTED_MEDIAMTX_IMAGE" ] && ok "MediaMTX 이미지 $img" || ng "MediaMTX 이미지 '${img}' (기대값 $EXPECTED_MEDIAMTX_IMAGE)"
if [ "$MODE" != "closed" ]; then
  img=$($COMPOSE ps --format '{{.Image}}' caddy 2>/dev/null)
  [ "$img" = "$EXPECTED_CADDY_IMAGE" ] && ok "Caddy 이미지 $img" || ng "Caddy 이미지 '${img}' (기대값 $EXPECTED_CADDY_IMAGE)"
fi
ver=$($COMPOSE logs mediamtx 2>/dev/null | grep -oE 'MediaMTX v[0-9.]+' | tail -1)
[ "$ver" = "MediaMTX v${EXPECTED_MEDIAMTX_VERSION}" ] && ok "로그의 버전: $ver" || ng "로그의 버전: '${ver}' (기대값 MediaMTX v${EXPECTED_MEDIAMTX_VERSION})"
$COMPOSE exec -T mediamtx sh -c 'command -v wget' >/dev/null 2>&1 \
  && ok "MediaMTX 컨테이너에 sh·wget 있음 (Hook HTTP 호출용, ST-D006)" || ng "MediaMTX 컨테이너에 sh·wget 없음"
# 대상 스택(yhs-streaming) 확인이 실패하면 여기서 멈춘다. 같은 포트를 쓰는 다른 구성(POC 등)에 테스트 송출을 만들지 않기 위해서다.
if [ "$fail" -gt 0 ]; then
  echo "[FAIL] 대상 Compose(yhs-streaming) 확인 실패 ${fail}건. 송출 테스트 전에 중단한다."
  exit 1
fi

echo "-- 2. MediaMTX 설정 (Control API 비밀로 조회. 응답에 인증 주소가 들어 있어 출력하지 않는다)"
cfg=$(api_get /v3/config/global/get)
if ! echo "$cfg" | grep -q '"authMethod"'; then
  ng "Control API 설정 조회 실패 ($API). Backend 실행 여부·비밀 일치(MediaMTX·Spring)를 확인한다"
else
  echo "$cfg" | grep -q '"authMethod":"http"' && ok "authMethod=http (ST-D019)" || ng "authMethod가 http가 아님"
  echo "$cfg" | grep -q '"authHTTPExclude":\[\]' && ok "authHTTPExclude 없음 (api·metrics·pprof도 인증)" || ng "authHTTPExclude가 비어 있지 않음"
  # MediaMTX는 응답에서 authHTTPAddress의 user:pass를 <redacted>로 가린다. 비밀 일치는 3절의 Control API 왕복(200)이 증명한다.
  addr=$(echo "$cfg" | grep -oE '"authHTTPAddress":"[^"]*"' | cut -d'"' -f4 | sed 's/\\u003c/</g; s/\\u003e/>/g')
  if [[ "$addr" =~ ^http://\<redacted\>:\<redacted\>@host\.docker\.internal:[0-9]+${AUTH_PATH}$ ]]; then
    ok "authHTTPAddress = http://<가림>:<가림>@host.docker.internal:<포트>${AUTH_PATH} (응답에서 비밀이 가려짐)"
  else
    ng "authHTTPAddress 형식이 다르거나 비밀이 가려지지 않음 (값은 출력하지 않음)"
  fi
  unset addr
  for kv in '"webrtc":true' '"rtsp":false' '"rtmp":false' '"hls":false' '"srt":false' '"moq":false' \
            '"webrtcIPsFromInterfaces":false' '"webrtcLocalUDPAddress":":8189"' '"webrtcLocalTCPAddress":""'; do
    echo "$cfg" | grep -q "$kv" && ok "설정 $kv" || ng "설정 $kv 아님"
  done
  echo "$cfg" | grep -qE "\"webrtcAdditionalHosts\":\[\"${LAN_IP//./\\.}\"\]" \
    && ok "webrtcAdditionalHosts = [\"$LAN_IP\"]" \
    || ng "webrtcAdditionalHosts: $(echo "$cfg" | grep -oE '"webrtcAdditionalHosts":\[[^]]*\]')"
  echo "$cfg" | grep -qE '"webrtcICEServers2":\[\]' && ok "ICE 서버(STUN/TURN) 없음 (ST-D005)" || ng "ICE 서버가 설정되어 있음"
fi
pcfg=$(api_get /v3/config/paths/list)
# live/<hex32>와 이름이 같은 설정은 Recording이 그 방송의 녹화를 멈춘 것이다(RC-D025). 허용 경로를 넓히지 않으므로 뺀다.
names=$(echo "$pcfg" | grep -oE '"name":"[^"]*"' | grep -vE '^"name":"live/[a-f0-9]{32}"$' | sort -u | tr '\n' ' ')
[ "$names" = '"name":"~^live/[a-f0-9]{32}$" ' ] && ok "허용 경로는 live/<hex32>만: $names" || ng "경로 설정: ${names:-없음}"
echo "$pcfg" | grep -q '"overridePublisher":false' && ok "overridePublisher=false (ST-D008)" || ng "overridePublisher가 false가 아님"
for hook in Available Unavailable; do
  echo "$pcfg" | grep -qF "\"runOn$hook\":\"sh /publish-signal.sh ${hook,}\"" && ok "Hook runOn$hook 설정 (ST-D026)" || ng "Hook runOn$hook 설정 아님"
done
$COMPOSE exec -T mediamtx sh -c 'sh -n /publish-signal.sh' >/dev/null 2>&1 && ok "컨테이너의 publish-signal.sh 문법 정상" || ng "컨테이너의 publish-signal.sh 없음·문법 오류"
# recordDeleteAfter 0s(자동 삭제 끔)는 응답에 빈 문자열로 나온다. 기본값이면 "1d"다.
for kv in '"record":true' '"recordPath":"/recordings/%path/%Y-%m-%d_%H-%M-%S-%f_%z"' '"recordFormat":"fmp4"' \
          '"recordPartDuration":"1s"' '"recordSegmentDuration":"1h0m0s"' '"recordDeleteAfter":""' \
          '"runOnRecordSegmentCreate":"sh /record-signal.sh create"' \
          '"runOnRecordSegmentComplete":"sh /record-signal.sh complete"'; do
  echo "$pcfg" | grep -qF "$kv" && ok "녹화 설정 $kv" || ng "녹화 설정 $kv 아님"
done
$COMPOSE exec -T mediamtx sh -c 'sh -n /record-signal.sh' >/dev/null 2>&1 && ok "컨테이너의 record-signal.sh 문법 정상" || ng "컨테이너의 record-signal.sh 없음·문법 오류"
$COMPOSE exec -T mediamtx sh -c 'f=/recordings/.smoke-$$; : >"$f" && rm "$f"' >/dev/null 2>&1 && ok "녹화 폴더에 쓸 수 있음" || ng "녹화 폴더(/recordings)에 쓸 수 없음"
[ "$($COMPOSE exec -T mediamtx date +%z 2>/dev/null | tr -d '[:space:]')" = "+0000" ] && ok "MediaMTX 시간대 UTC (녹화 파일 이름)" || ng "MediaMTX 시간대가 UTC가 아님"

echo "-- 3. Control API 비밀·허용 IP (ST-T012, ST-D009·ST-D019 (4))"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -H @"$TMP/api.hdr" "$API/v3/paths/list")
[ "$code" = "200" ] && ok "호스트 127.0.0.1:9997 + Control API 비밀 → 200 (MediaMTX → Spring 인증 왕복 허용)" \
  || ng "호스트 127.0.0.1:9997 + Control API 비밀 → $code (Backend 실행·비밀 일치 확인)"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$API/v3/paths/list")
[ "$code" = "401" ] && ok "호스트 127.0.0.1:9997 비밀 없음 → 401" || ng "호스트 127.0.0.1:9997 비밀 없음 → $code (기대 401)"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -H @"$TMP/api-wrong.hdr" "$API/v3/paths/list")
[ "$code" = "401" ] && ok "호스트 127.0.0.1:9997 틀린 비밀 → 401" || ng "호스트 127.0.0.1:9997 틀린 비밀 → $code (기대 401)"
if [ "$MODE" != "closed" ]; then
  # 헤더 값은 컨테이너 환경변수로 넘긴다(명령 인자에 비밀을 넣지 않는다)
  out=$(SMOKE_AUTHZ="$(basic "$API_USER" "$API_SECRET")" $COMPOSE exec -T -e SMOKE_AUTHZ caddy \
    sh -c 'wget -qO- -T 5 --header "Authorization: $SMOKE_AUTHZ" http://mediamtx:9997/v3/paths/list' 2>&1)
  echo "$out" | grep -q '"itemCount"' && ok "컨테이너 서브넷(caddy → mediamtx:9997) + 비밀 → 허용" \
    || ng "컨테이너 서브넷 접근 실패: $(echo "$out" | head -1 | cut -c1-120)"
  # 대조군: 같은 LAN IP의 8443이 응답해야 9997의 연결 불가를 차단으로 읽을 수 있다(잘못된 IP·타임아웃과 구분).
  # 같은 PC에서 보내는 요청이므로 다른 기기의 차단 근거는 아니다(수동 확인, media-protocol.md 2.3).
  lan_https=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 5 "https://${LAN_IP}:${HTTPS_PORT}/")
  code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 3 "http://${LAN_IP}:9997/v3/paths/list")
  if [ "$lan_https" != "000" ] && [ "$code" = "000" ]; then
    ok "LAN IP:9997 → 연결 불가 (차단, 대조군 LAN IP:${HTTPS_PORT} → $lan_https)"
  else
    ng "LAN IP:9997 → $code (대조군 LAN IP:${HTTPS_PORT} → $lan_https)"
  fi
  hdr=$(curl -sk -D - -o /dev/null --max-time 5 "$BASE/v3/paths/list")
  code=$(echo "$hdr" | head -1 | awk '{print $2}')
  if [ "$code" = "404" ] && ! echo "$hdr" | grep -qi '^server: mediamtx'; then
    ok "Caddy 공개 주소 /v3/paths/list → 404 (Caddy 응답, MediaMTX에 미전달)"
  else
    ng "Caddy 공개 주소 /v3/paths/list → $code ($(echo "$hdr" | grep -i "^server:" | tr -d "[:cntrl:]"))"
  fi
fi

backend_checks

echo "-- 4. 포트 바인딩"
p=$($COMPOSE port --protocol udp mediamtx 8189 2>/dev/null)
[ -n "$p" ] && ok "8189/udp → $p" || ng "8189/udp 매핑 없음"
p=$($COMPOSE port mediamtx 9997 2>/dev/null)
[[ "$p" == 127.0.0.1:* ]] && ok "9997/tcp → $p (localhost 전용)" || ng "9997/tcp 매핑: ${p:-없음}"
p=$($COMPOSE port mediamtx 8889 2>/dev/null)
[ -z "$p" ] && ok "8889/tcp 호스트 미공개 (WHIP/WHEP는 Caddy 경유만)" || ng "8889/tcp가 호스트에 열림: $p"

if [ "$MODE" != "closed" ]; then
  echo "-- 5. Caddy HTTPS (tls internal)"
  if $COMPOSE cp caddy:/data/caddy/pki/authorities/local/root.crt "$TMP/root.crt" >/dev/null 2>&1; then
    ok "내부 루트 CA 추출: $(openssl x509 -in "$TMP/root.crt" -noout -subject 2>/dev/null)"
    info "SHA-256: $(openssl x509 -in "$TMP/root.crt" -noout -fingerprint -sha256 2>/dev/null | cut -d= -f2)"
  else
    ng "내부 루트 CA를 찾지 못함"
  fi
  if echo | openssl s_client -connect "${LAN_IP}:${HTTPS_PORT}" -CAfile "$TMP/root.crt" -verify_ip "$LAN_IP" -verify_return_error </dev/null >"$TMP/sclient.txt" 2>&1; then
    ok "https://${LAN_IP}:${HTTPS_PORT} 인증서가 내부 CA로 검증됨 (IP SAN 일치)"
  else
    ng "HTTPS 인증서 검증 실패: $(grep -m1 -iE 'verify error|errno|connect' "$TMP/sclient.txt")"
  fi
  for page in "" publish-pc.html publish-mobile.html play.html js/common.js; do
    code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 5 "$BASE/$page")
    [ "$code" = "200" ] && ok "GET /$page → 200 (테스트 페이지)" || ng "GET /$page → $code"
  done
  curl -sk --max-time 5 "$BASE/ca/root.crt" -o "$TMP/dl.crt"
  cmp -s "$TMP/dl.crt" "$TMP/root.crt" && ok "GET /ca/root.crt → 루트 CA와 같음" || ng "GET /ca/root.crt 내용이 루트 CA와 다름"
  code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 5 "$BASE/ca/root.key")
  [ "$code" = "404" ] && ok "GET /ca/root.key → 404 (개인 키 미노출)" || ng "GET /ca/root.key → $code (기대 404)"

  echo "-- 6. Caddy 경로 공개 범위 (Server: mediamtx = MediaMTX까지 전달됨)"
  expect() { # expect <설명> <기대 코드> <mediamtx|caddy> <method> <url>
    local desc=$1 want=$2 who=$3 r code server
    r=$(probe "$4" "$5"); code=${r% *}; server=${r#* }
    local reached=caddy; [ "$server" = "mediamtx" ] && reached=mediamtx
    if [ "$code" = "$want" ] && [ "$reached" = "$who" ]; then ok "$desc → $code ($reached)"; else ng "$desc → $code ($reached), 기대 $want ($who)"; fi
  }
  # 인증 전환 뒤(ST-D019~D021): 자격증명 없는 OPTIONS·방송이 아닌 경로의 WHEP는 MediaMTX가 Spring에 묻고 거부한다.
  expect "OPTIONS /live/<hex32>/whip (자격증명 없음)" 401 mediamtx OPTIONS "$BASE/live/$HEX_A/whip"
  expect "OPTIONS /live/<hex32>/whep (방송 아님)" 401 mediamtx OPTIONS "$BASE/live/$HEX_A/whep"
  expect "방송이 아닌 경로 WHEP POST" 401 mediamtx POST "$BASE/live/$HEX_A/whep"
  # PATCH 본문이 올바른 ICE 조각이 아니므로 MediaMTX가 400으로 거부한다. 여기서는 Caddy가 Location 경로를 넘기는지만 본다.
  expect "Location 세션 PATCH (Caddy 전달)" 400 mediamtx PATCH "$BASE/live/$HEX_A/whip/00000000-0000-4000-8000-000000000000"
  expect "Location 세션 DELETE (없는 세션)" 404 mediamtx DELETE "$BASE/live/$HEX_A/whep/00000000-0000-4000-8000-000000000000"
  expect "형식이 다른 이름 /live/smoke/whip" 404 caddy POST "$BASE/live/smoke/whip"
  expect "대문자 hex 이름" 404 caddy POST "$BASE/live/0123456789ABCDEF0123456789ABCDEF/whip"
  expect "하위 경로 /live/<hex32>/x/whip" 404 caddy POST "$BASE/live/$HEX_A/x/whip"
  expect "/live/<hex32>/whip/<세션>/x" 404 caddy DELETE "$BASE/live/$HEX_A/whip/00000000-0000-4000-8000-000000000000/x"
  expect "/internal/streaming/auth" 404 caddy POST "$BASE/internal/streaming/auth"
  expect "$AUTH_PATH" 404 caddy POST "$BASE$AUTH_PATH"
  expect "$SIGNAL_PATH" 404 caddy POST "$BASE$SIGNAL_PATH"
  expect "$RECORD_PATH" 404 caddy POST "$BASE$RECORD_PATH"
  expect "/INTERNAL/x (대소문자 변형)" 404 caddy POST "$BASE/INTERNAL/x"
  out=$($COMPOSE exec -T mediamtx wget -qO- -T 5 --post-data 'v=0' --header 'Content-Type: application/sdp' http://127.0.0.1:8889/live/smoke/whip 2>&1)
  echo "$out" | grep -q '400' && ok "MediaMTX 직접: 허용하지 않은 경로 live/smoke 송출 → 400" || ng "MediaMTX 직접 live/smoke 응답: $out"
fi

# --closed는 Caddy 대신 Compose 네트워크 안에서 MediaMTX로 바로 송출한다(8889는 호스트에 열려 있지 않다).
PUB_BASE=$BASE
PUB_NET=()
PUB_VIA="Caddy 경유"
if [ "$MODE" = "closed" ]; then
  PUB_BASE="http://mediamtx:8889"
  PUB_NET=(--network yhs-streaming_streaming)
  PUB_VIA="Compose 네트워크 안"
fi
echo "-- 7. WHIP 송출 인증과 녹화 연결 (ffmpeg 테스트 송출, $PUB_VIA, ST-T040, RC-T055)"
if [ "$MODE" != "closed" ]; then
  # 자격증명 없는·틀린 송출은 MediaMTX가 Spring에 묻고 401로 거부한다. 틀린 값은 형식만 맞춘 난수다(실제 자격증명 아님).
  r=$(probe POST "$BASE/live/$HEX_B/whip")
  [ "$r" = "401 mediamtx" ] && ok "자격증명 없는 WHIP POST → 401 (mediamtx)" || ng "자격증명 없는 WHIP POST → $r (기대 401 mediamtx)"
  fake=$(openssl rand -base64 32 | tr '+/' '-_' | tr -d '=\r\n')
  printf 'Authorization: Bearer %s\n' "$fake" >"$TMP/fake.hdr"
  unset fake
  code=$(curl -sk -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H 'Content-Type: application/sdp' \
    -H @"$TMP/fake.hdr" --data 'v=0' "$BASE/live/$HEX_B/whip")
  [ "$code" = "401" ] && ok "틀린 자격증명 WHIP POST → 401" || ng "틀린 자격증명 WHIP POST → $code (기대 401)"
fi

PUB_ID=""
publish() { # publish <컨테이너 이름> <경로 이름> → 성공하면 PUB_ID. 자격증명은 환경변수로만 넘긴다(명령 인자에 넣지 않음)
  # ffmpeg stdout·stderr는 컨테이너 안에서 자격증명 원문과 Bearer 값을 가린 뒤 docker logs로 나간다(awk는 줄마다 fflush).
  # Location(세션 종료 주소)은 아래 종료 확인에 쓰므로 가리지 않는다. 화면에 보일 때는 redact가 가린다.
  PUB_ID=$(WHIP_TOKEN="$SMOKE_PUBLISH_CREDENTIAL" docker run -d --rm --name "$1-$RUN_ID" --label "$RUN_LABEL" \
    "${PUB_NET[@]}" -e WHIP_TOKEN -e WHIP_URL="$PUB_BASE/live/$2/whip" --entrypoint sh "$EXPECTED_MEDIAMTX_IMAGE" -c \
    'set -o pipefail; ffmpeg -hide_banner -loglevel debug -re \
      -f lavfi -i "testsrc=size=320x240:rate=15" -f lavfi -i "sine=frequency=440:sample_rate=48000" \
      -c:v libx264 -profile:v baseline -preset ultrafast -tune zerolatency -g 30 -pix_fmt yuv420p \
      -c:a libopus -ac 2 -t 120 -f whip -authorization "$WHIP_TOKEN" "$WHIP_URL" 2>&1 \
      | awk '"'"'BEGIN { t = ENVIRON["WHIP_TOKEN"] }
        { if (t != "") while ((i = index($0, t)) > 0) $0 = substr($0, 1, i - 1) "<redacted>" substr($0, i + length(t))
          gsub(/Bearer [^ "]+/, "Bearer <redacted>"); print; fflush() }'"'"'' 2>/dev/null) || PUB_ID=""
  [ -n "$PUB_ID" ] && PUBS+=("$PUB_ID")
}
# ffmpeg 로그를 보일 때 자격증명·Bearer 헤더·Location 세션 값을 가린다
redact() {
  sed -E -e "s#${SMOKE_PUBLISH_CREDENTIAL:-__none__}#<redacted>#g" -e 's#(Bearer )[^ "]+#\1<redacted>#g' \
    -e 's#(/(whip|whep)/)[0-9a-f-]{36}#\1<redacted>#g'
}
# 경로 상태: ready / gone(정상 응답으로 송출 없음 확인) / error(요청 실패·Timeout·예상하지 않은 응답)
path_state() {
  local body code
  body=$(curl -s --max-time 3 -H @"$TMP/api.hdr" -w '\n%{http_code}' "$API/v3/paths/get/live/$1") || { echo error; return; }
  code=${body##*$'\n'}; body=${body%$'\n'*}
  if [ "$code" = "200" ] && echo "$body" | grep -q '"ready":true'; then echo ready
  elif [ "$code" = "200" ] && echo "$body" | grep -q '"ready":false'; then echo gone
  elif [ "$code" = "404" ] && echo "$body" | grep -q '"path not found"'; then echo gone
  else echo error; fi
}
path_ready() { [ "$(path_state "$1")" = "ready" ]; }
source_id() { # 경로의 현재 송출 세션 id
  api_get "/v3/paths/get/live/$1" | grep -oE '"source":\{[^}]*\}' | grep -oE '"id":"[0-9a-f-]{36}"' | grep -oE '[0-9a-f-]{36}'
}
wait_until() { # wait_until <초> <명령...>
  local n=$1; shift
  for _ in $(seq 1 "$n"); do "$@" && return 0; sleep 1; done
  return 1
}
not_ready() { [ "$(path_state "$1")" = "gone" ]; }
# 이 경로에 녹화 파일도 Hook 기록도 없는지. 전에 송출한 경로면 그때의 기록이나 늦게 도착한 Hook을 이번 결과로 읽을 수 있다.
# 조회하지 못하면 "없음"으로 보지 않는다.
never_recorded() { # never_recorded <경로 이름>
  local logs
  $COMPOSE exec -T mediamtx sh -c "[ ! -e /recordings/live/$1 ]" >/dev/null 2>&1 || return 1
  logs=$($COMPOSE logs --no-color mediamtx 2>/dev/null) || return 1
  [[ "$logs" != *"record-signal: "*" path=live/$1 "* ]]
}
# 이 경로의 녹화 완료 Hook이 받아들여졌는지. Backend는 자기 RECORDING_ROOT에서 그 파일을 찾아야 완료 Hook을 받으므로 두 폴더가 같다.
# 생성 Hook은 폴더를 읽지 못해도 받을 때가 있어 증거로 쓰지 않는다.
hook_completed() { # hook_completed <경로 이름>
  $COMPOSE logs --no-color mediamtx 2>/dev/null | grep -qE "record-signal: event=complete path=live/$1 attempt=[0-9]+ result=ok"
}
check_recorded() { # check_recorded <경로 이름>
  wait_until 30 hook_completed "$1" && ok "녹화 완료 Hook 수신 → Backend가 같은 녹화 폴더에서 파일을 찾음 (RC-D039)" \
    || ng "녹화 완료 Hook이 30초 안에 받아들여지지 않음 (Backend와 Compose의 RECORDING_ROOT가 같은지 확인)"
}

SMOKE_PUBLISH_CREDENTIAL=${SMOKE_PUBLISH_CREDENTIAL:-}
SMOKE_PUBLISH_PATH_ID=${SMOKE_PUBLISH_PATH_ID:-}
if [ -z "$SMOKE_PUBLISH_CREDENTIAL" ] || ! [[ "$SMOKE_PUBLISH_PATH_ID" =~ ^[0-9a-f]{32}$ ]]; then
  if [ "$MODE" = "closed" ]; then
    # 이 모드가 성공하면 입구를 연다. 확인하지 못한 채 성공으로 끝내지 않는다
    ng "녹화 폴더 일치를 확인하지 못함 (SMOKE_PUBLISH_CREDENTIAL·SMOKE_PUBLISH_PATH_ID 없음)"
  else
    sk "정상 자격증명 WHIP 송출 (SMOKE_PUBLISH_CREDENTIAL·SMOKE_PUBLISH_PATH_ID 없음)"
    sk "Location DELETE 송출 종료 (정상 송출 없음)"
    sk "녹화 폴더 일치 (정상 송출 없음)"
  fi
elif ! never_recorded "$SMOKE_PUBLISH_PATH_ID"; then
  ng "이미 녹화가 있는 방송이거나 녹화 여부를 조회하지 못함 (송출하지 않음. 새 방송의 자격증명으로 다시 실행)"
else
  publish yhs-streaming-smoke-pub1 "$SMOKE_PUBLISH_PATH_ID"
  PUB1_ID=$PUB_ID
  info "송출 경로: live/$SMOKE_PUBLISH_PATH_ID, 송출 컨테이너: ${PUB1_ID:0:12}"
  if [ -n "$PUB1_ID" ] && wait_until 20 path_ready "$SMOKE_PUBLISH_PATH_ID"; then
    ok "정상 자격증명 ffmpeg WHIP 송출 → live/<hex32> ready (Spring 인증 허용·$PUB_VIA POST·ICE UDP 성공)"
    sid=$(source_id "$SMOKE_PUBLISH_PATH_ID")
    info "송출 세션 id: ${sid:-없음}"
    sleep 3 # 녹화 파일에 조각이 써질 시간. 바로 끊으면 완료 Hook이 없어 아래 녹화 확인이 잘못 실패할 수 있다
    if [ "$MODE" = "closed" ]; then
      code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 -X POST -H @"$TMP/api.hdr" "$API/v3/webrtc/sessions/kick/$sid")
      [ "$code" = "200" ] && wait_until 10 not_ready "$SMOKE_PUBLISH_PATH_ID" && ok "테스트 송출 종료 (Control API)" || ng "테스트 송출 종료 실패 (kick 응답 $code, 10초 뒤 경로 상태 $(path_state "$SMOKE_PUBLISH_PATH_ID"))"
    else
      # Location 기반 세션 종료: WHIP 응답의 Location(/live/<hex32>/whip/<세션 secret>)에 Caddy 경유 DELETE.
      loc=$(docker logs "$PUB1_ID" 2>&1 | grep -oE "location=https://[^,]+" | head -1 | cut -d= -f2-)
      if [ -n "$loc" ]; then
        lpath="/${loc#https://*/}"
        info "Location: ${lpath%/*}/<redacted>"
        r=$(probe DELETE "$BASE/live/$SMOKE_PUBLISH_PATH_ID/whip/$sid")
        [ "${r% *}" = "404" ] && ok "세션 id로 DELETE → 404 (Location secret 없이 종료 불가)" || ng "세션 id로 DELETE → $r"
        r=$(probe DELETE "${BASE}${lpath}")
        [ "${r% *}" = "200" ] && [ "${r#* }" = "mediamtx" ] && ok "Location DELETE → 200 (mediamtx)" || ng "Location DELETE → $r"
        wait_until 10 not_ready "$SMOKE_PUBLISH_PATH_ID" && ok "Location DELETE 뒤 경로 not ready (송출 종료)" \
          || ng "Location DELETE 뒤에도 경로 ready"
      else
        ng "ffmpeg 로그에서 Location을 찾지 못함"
      fi
    fi
    check_recorded "$SMOKE_PUBLISH_PATH_ID"
  else
    ng "정상 자격증명 WHIP 송출 실패 (20초 안에 ready 아님, 경로 상태 $(path_state "$SMOKE_PUBLISH_PATH_ID"))"
    [ -n "$PUB1_ID" ] && info "$(docker logs "$PUB1_ID" 2>&1 | tail -5 | redact)"
  fi
fi

finish
