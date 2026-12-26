#!/usr/bin/env bash
# 실기기 HTTPS 실행 환경 자동 확인(ST-W18, ST-T055와 ST-T054의 자동화할 수 있는 부분). 실행 절차: docs/streaming/media-protocol.md 5장.
#
# 대상: compose.yml + compose.device.yml 스택(Caddyfile.device, ST-D052), 실행 중인 Backend(Spring, SERVER_ADDRESS=127.0.0.1),
#       빌드한 frontend/dist.
# 확인 범위: 내부 CA로 검증되는 HTTPS(경고 우회 없음), React 직접 URL·새로고침(SPA fallback)과 캐시 헤더, Spring·MediaMTX 허용 목록 전달,
#           차단 경로(대소문자·URL 인코딩·경로 정규화 우회 포함)가 Caddy 404이고 fallback·upstream으로 가지 않음, 소스·.env·CA 개인 키 비공개,
#           /ca/root.crt 제공 여부(DEVICE_CA_DOWNLOAD), 같은 PC에서 본 LAN IP의 내부 포트 차단, Caddy 접근·오류 로그의 자격증명·쿠키·
#           쿼리·Location 마스킹(upstream 장애 오류 로그 포함), (선택) 로그인 뒤 상태 변경 API의 CSRF 성공·토큰 누락 거부와
#           다른 회원 방송의 송출 거부(송출 준비 API 소유자 검사, 자기 자격증명으로 남의 경로 WHIP 401).
#           채팅 WebSocket(CH-D019): /ws/chat HTTP Upgrade(101, Origin 없음 403, 하위 경로 미전달)와 STOMP CONNECT(node가 있을 때)를 따로 판정.
# 결과: PASS·FAIL·SKIP. SKIP은 성공 건수에 넣지 않는다.
# 확인하지 않는 것: 다른 기기·외부망에서의 접근과 포트 차단(수동, regression-log에 "실측 근거"로 기록), 실제 송출·시청(ST-T056 수동 몫).
# 주의: 7절은 upstream 장애 오류 로그를 만들려고 이 스택의 mediamtx를 잠시 멈췄다가 다시 띄운다(SMOKE_SKIP_UPSTREAM_ERROR=1이면 건너뜀).
#       다른 Compose 프로젝트는 건드리지 않는다. 8절은 테스트 계정 두 개(smk_*)와 방송 하나씩을 만들고 지우지 않는다(실측 전용 DB에서만 실행).
# 비밀: 비밀·자격증명·쿠키 값·OTP·Compose config 전체를 출력하지 않는다. 표지 문자열은 이번 실행에서 만든 가짜 값이다.
#
# 사용법(저장소 루트, Git Bash):
#   DEVICE_ENV_FILE=<env 파일 경로> bash infrastructure/docker/streaming/smoke-device.sh
#   - DEVICE_ENV_FILE: Compose에 넘길 env 파일(기본: 이 폴더의 .env). 상대 경로는 이 스크립트 폴더 기준이다. DEVICE_PROJECT: Compose 프로젝트 이름(기본 yhs-streaming-device).
#   - SMOKE_MAILPIT_URL(예: http://127.0.0.1:18025): 있으면 8절(가입·로그인·OTP·CSRF)을 실행한다. Backend는 HIBP 스텁을 써야 한다.
#   - SMOKE_INTERNAL_PORTS: LAN IP에서 닿으면 안 되는 호스트 포트 목록(기본: 2019 8889 9997 15432 16379 11025 18025와 BACKEND_PORT,
#     호스트 Caddy 방식이면 DEVICE_MEDIAMTX_HTTP_PORT도).
#   - DEVICE_CADDY_MODE: container(기본, compose.device.yml의 Caddy 컨테이너) 또는 host(host-caddy.sh로 띄운 호스트 Caddy,
#     compose.device-host-caddy.yml, ST-D056). 두 방식에 같은 검사를 한다. host는 기본 프로젝트가 yhs-streaming-device-host이고,
#     출처·포트·CA·로그는 host-caddy.sh가 남긴 상태 파일(DEVICE_CADDY_HOME/state.env)에서 읽는다.
# 필요 도구: docker(compose), curl, openssl, sha256sum, timeout(coreutils)
set -u

# 호스트 Caddy 폴더는 cd 전에 호출한 폴더 기준 절대 경로로 정한다(상태 파일·host-caddy.sh status가 같은 폴더를 보게).
CADDY_HOME=${DEVICE_CADDY_HOME:-$HOME/.yhs-streaming-device-caddy}
case "$CADDY_HOME" in /* | [A-Za-z]:[\\/]*) ;; *) CADDY_HOME="$PWD/$CADDY_HOME" ;; esac

cd "$(dirname "$0")"

ENV_FILE=${DEVICE_ENV_FILE:-.env}
MODE=${DEVICE_CADDY_MODE:-container}
case "$MODE" in
  container) PROJECT=${DEVICE_PROJECT:-yhs-streaming-device} ;;
  host) PROJECT=${DEVICE_PROJECT:-yhs-streaming-device-host} ;;
  *) echo "[FAIL] DEVICE_CADDY_MODE는 container 또는 host입니다: $MODE"; exit 1 ;;
esac
INDEX_FILE="../../../frontend/dist/index.html"

pass=0
fail=0
skip=0
ok()   { echo "  [PASS] $*"; pass=$((pass + 1)); }
ng()   { echo "  [FAIL] $*"; fail=$((fail + 1)); }
sk()   { echo "  [SKIP] $*"; skip=$((skip + 1)); }
info() { echo "         $*"; }

if [ ! -f "$ENV_FILE" ]; then
  echo "[FAIL] env 파일이 없습니다: $ENV_FILE (.env.example의 실기기 절 참고)"
  exit 1
fi
if [ ! -f "$INDEX_FILE" ]; then
  echo "[FAIL] frontend/dist/index.html이 없습니다. frontend에서 npm run build를 먼저 실행하세요."
  exit 1
fi
# 배열로 두어 env 파일 경로에 공백이 있어도 하나의 인자로 넘긴다.
COMPOSE=(docker compose -p "$PROJECT" --env-file "$ENV_FILE" -f compose.yml -f compose.device.yml)
[ "$MODE" = "host" ] && COMPOSE+=(-f compose.device-host-caddy.yml)
# Compose가 해석한 설정. 인증 비밀이 들어 있으므로 변수에만 두고 출력하지 않는다.
CFG=$("${COMPOSE[@]}" config 2>/dev/null)
if [ -z "$CFG" ]; then
  echo "[FAIL] Compose 설정을 해석하지 못했습니다(${COMPOSE[*]:6}, env $ENV_FILE)."
  exit 1
fi
cfg_env() { printf '%s\n' "$CFG" | grep -E "^ +$1:" | head -1 | cut -d: -f2- | sed -E "s/^[[:space:]]+//; s/^[\"']//; s/[\"']$//"; }
state_get() { grep -E "^$1=" "$CADDY_HOME/state.env" 2>/dev/null | tail -1 | cut -d= -f2-; }
MTX_HTTP_PORT=""
HOST_LOG=""
if [ "$MODE" = "host" ]; then
  unset CFG
  if [ ! -f "$CADDY_HOME/state.env" ]; then
    echo "[FAIL] 호스트 Caddy 상태 파일이 없습니다($CADDY_HOME/state.env). host-caddy.sh start를 먼저 실행하세요."
    exit 1
  fi
  ORIGIN_HOST=$(state_get ORIGIN_HOST)
  HTTPS_PORT=$(state_get HTTPS_PORT)
  CA_DOWNLOAD=$(state_get CA_DOWNLOAD)
  BACKEND_PORT=$(state_get BACKEND_PORT)
  MTX_HTTP_PORT=$(state_get MEDIAMTX_HTTP_PORT)
  HOST_CA_DIR=$(state_get CA_DIR)
  HOST_LOG=$(state_get LOG_FILE)
  # 이번 실행 전 로그 길이. 7절은 그 뒤에 쌓인 부분만 본다.
  HOST_LOG_OFFSET=$( [ -f "$HOST_LOG" ] && wc -c <"$HOST_LOG" | tr -d ' ' || echo 0)
else
  ORIGIN_HOST=$(cfg_env DEVICE_ORIGIN_HOST)
  HTTPS_PORT=$(cfg_env DEVICE_HTTPS_PORT)
  CA_DOWNLOAD=$(cfg_env DEVICE_CA_DOWNLOAD)
  BACKEND_PORT=$(cfg_env BACKEND_PORT)
  unset CFG
fi
if [ -z "$ORIGIN_HOST" ] || [ -z "$HTTPS_PORT" ] || [ -z "$BACKEND_PORT" ]; then
  echo "[FAIL] DEVICE_ORIGIN_HOST·DEVICE_HTTPS_PORT·BACKEND_PORT를 읽지 못했습니다(모드 $MODE: compose.device.yml 적용 또는 host-caddy.sh 상태 파일 확인)."
  exit 1
fi
BASE="https://${ORIGIN_HOST}:${HTTPS_PORT}"
INTERNAL_PORTS=${SMOKE_INTERNAL_PORTS:-"2019 8889 9997 15432 16379 11025 18025 ${BACKEND_PORT} ${MTX_HTTP_PORT}"}
HEX_A="0123456789abcdef0123456789abcdef"
RUN=$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')
SESSION_UUID="$(od -An -N4 -tx1 /dev/urandom | tr -d ' \n')-aaaa-4bbb-8ccc-$(od -An -N6 -tx1 /dev/urandom | tr -d ' \n')"
START_TS=$(date -u +%Y-%m-%dT%H:%M:%SZ)

TMP=$(mktemp -d)
MTX_STOPPED=0
cleanup() {
  local rc=$?
  if [ "$MTX_STOPPED" = "1" ]; then
    "${COMPOSE[@]}" start mediamtx >/dev/null 2>&1 || { echo "[FAIL] mediamtx 다시 시작 실패. '$(printf '%q ' "${COMPOSE[@]}")start mediamtx'로 시작하세요."; rc=1; }
  fi
  rm -rf "$TMP"
  exit "$rc"
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# 내부 CA에는 폐기 목록(CRL)이 없다. Windows curl(Schannel)은 폐기 확인 실패를 신뢰 실패로 보므로 폐기 확인만 끈다
# (--ssl-no-revoke: CA 체인·주소 검증은 그대로, OpenSSL 빌드에서는 무시된다). -k(검증 생략)는 쓰지 않는다.
TLS=(--cacert "$TMP/root.crt" --ssl-no-revoke)
INDEX_SUM=$(sha256sum <"$INDEX_FILE" | cut -d' ' -f1)
# 요청: "상태코드" 출력, 헤더는 $TMP/h, 본문은 $TMP/b. 경로는 정규화하지 않고 그대로 보낸다(--path-as-is).
req() { # req <method> <경로> [curl 추가 인자...]
  local m=$1 p=$2; shift 2
  # 연결 실패(000)면 curl이 두 파일을 새로 쓰지 않는다. 앞 요청의 헤더·본문으로 판정하지 않게 먼저 지운다.
  rm -f "$TMP/h" "$TMP/b"; : >"$TMP/h"; : >"$TMP/b"
  curl -s --path-as-is "${TLS[@]}" --max-time 10 -X "$m" -D "$TMP/h" -o "$TMP/b" -w '%{http_code}' "$@" "$BASE$p" 2>/dev/null
}
hdr() { grep -i "^$1:" "$TMP/h" | tail -1 | cut -d: -f2- | tr -d '\r' | sed -E 's/^[[:space:]]+//'; }
is_index() { [ "$(sha256sum <"$TMP/b" | cut -d' ' -f1)" = "$INDEX_SUM" ]; }
# Spring Security 응답에는 X-Frame-Options·X-Content-Type-Options가 붙는다. Caddy respond에는 없다.
from_spring() { [ -n "$(hdr X-Frame-Options)" ] || [ -n "$(hdr X-Content-Type-Options)" ]; }
from_mediamtx() { [ "$(hdr Server)" = "mediamtx" ]; }
if ! command -v timeout >/dev/null 2>&1; then
  echo "[FAIL] timeout 명령이 없습니다(6절 포트 확인에 필요)."
  exit 1
fi

echo "== 실기기 HTTPS smoke ($(date '+%Y-%m-%d %H:%M:%S'), 출처 https://<DEVICE_ORIGIN_HOST>:${HTTPS_PORT}, 프로젝트 $PROJECT, Caddy $MODE)"

echo "-- 1. 스택·인증서"
if [ "$MODE" = "host" ]; then
  if ! DEVICE_CADDY_HOME="$CADDY_HOME" DEVICE_ENV_FILE="$ENV_FILE" bash ./host-caddy.sh status >/dev/null 2>&1; then
    echo "[FAIL] 호스트 Caddy가 실행 중이 아닙니다(host-caddy.sh status). media-protocol.md 5장 절차로 먼저 띄우세요."
    exit 1
  fi
  if ! "${COMPOSE[@]}" ps --status running --services 2>/dev/null | grep -qx mediamtx; then
    echo "[FAIL] $PROJECT 스택의 mediamtx가 실행 중이 아닙니다."
    exit 1
  fi
  # 최종 병합된 Compose 설정: 컨테이너 Caddy가 빠지고, MediaMTX WHIP/WHEP 포트는 루프백에만 공개돼야 한다(ST-D056 (3)).
  services=$("${COMPOSE[@]}" config --services 2>/dev/null)
  if printf '%s\n' "$services" | grep -qx caddy; then ng "병합 설정에 caddy 서비스가 남아 있음(호스트 방식에서는 빠져야 함)"
  elif printf '%s\n' "$services" | grep -qx mediamtx; then ok "병합 설정: caddy 서비스 없음, mediamtx 있음"
  else ng "병합 설정에서 mediamtx를 찾지 못함"; fi
  mtx_id=$("${COMPOSE[@]}" ps -q mediamtx 2>/dev/null | head -1)
  bindings=$(docker port "$mtx_id" 8889/tcp 2>/dev/null | tr -d '\r')
  if [ -n "$bindings" ] && ! printf '%s\n' "$bindings" | grep -qvE '^127\.0\.0\.1:'; then ok "mediamtx 8889 공개는 127.0.0.1에만(${bindings//$'\n'/, })"
  else ng "mediamtx 8889 공개가 루프백 밖에도 있거나 없음(${bindings:-없음})"; fi
  if [ -n "$HOST_CA_DIR" ] && grep -q 'BEGIN CERTIFICATE' "$HOST_CA_DIR/root.crt" 2>/dev/null && cp "$HOST_CA_DIR/root.crt" "$TMP/root.crt"; then
    ok "내부 루트 CA 인증서 확보(호스트 Caddy 데이터 폴더, 공개 인증서만)"
  else
    echo "[FAIL] 내부 루트 CA 인증서를 읽지 못했습니다."
    exit 1
  fi
else
  if ! "${COMPOSE[@]}" ps --status running --services 2>/dev/null | grep -qx caddy; then
    echo "[FAIL] $PROJECT 스택의 caddy가 실행 중이 아닙니다. media-protocol.md 5장 절차로 먼저 띄우세요."
    exit 1
  fi
  # MSYS_NO_PATHCONV: Git Bash(msys)가 컨테이너 안 경로(/data/…)를 Windows 경로로 바꾸지 않게 이 명령에만 준다(Linux에서는 영향 없음).
  if MSYS_NO_PATHCONV=1 "${COMPOSE[@]}" exec -T caddy cat /data/caddy/pki/authorities/local/root.crt >"$TMP/root.crt" 2>/dev/null && grep -q 'BEGIN CERTIFICATE' "$TMP/root.crt"; then
    ok "내부 루트 CA 인증서 확보(컨테이너 /data, 공개 인증서만)"
  else
    echo "[FAIL] 내부 루트 CA 인증서를 읽지 못했습니다."
    exit 1
  fi
fi
verify_opt="-verify_hostname $ORIGIN_HOST"
[[ "$ORIGIN_HOST" =~ ^[0-9.]+$ ]] && verify_opt="-verify_ip $ORIGIN_HOST"
if echo | openssl s_client -connect "${ORIGIN_HOST}:${HTTPS_PORT}" -servername "$ORIGIN_HOST" -CAfile "$TMP/root.crt" $verify_opt -verify_return_error </dev/null >"$TMP/sclient.txt" 2>&1; then
  ok "인증서가 내부 CA로 검증되고 출처 주소와 일치(경고 우회 없음)"
else
  ng "인증서 검증 실패: $(grep -m1 -iE 'verify error|errno|connect|error' "$TMP/sclient.txt" | cut -c1-160)"
fi

echo "-- 2. React 화면(dist, 직접 URL·새로고침)"
for p in / /broadcasts /broadcasts/1 /app/broadcasts/1/studio /login /password-reset /no-such-page; do
  code=$(req GET "$p")
  cc=$(hdr Cache-Control)
  if [ "$code" = "200" ] && is_index && [[ "$cc" == *no-store* ]]; then ok "GET $p → 200 index.html, Cache-Control no-store"
  else ng "GET $p → $code (index=$(is_index && echo y || echo n), Cache-Control='$cc'), 기대 200 index·no-store"; fi
done
asset=$(grep -oE '/assets/[^"]+\.js' "$INDEX_FILE" | head -1)
if [ -n "$asset" ]; then
  code=$(req GET "$asset")
  if [ "$code" = "200" ] && ! is_index && [[ "$(hdr Cache-Control)" != *no-store* ]]; then ok "GET <해시 자원 js> → 200 파일 본문, no-store 아님"
  else ng "GET <해시 자원 js> → $code (index=$(is_index && echo y || echo n), Cache-Control='$(hdr Cache-Control)')"; fi
else
  ng "index.html에서 /assets/*.js를 찾지 못함"
fi

echo "-- 3. Spring 전달(허용 목록)"
code=$(req GET /api/v1/auth/csrf)
if [ "$code" = "204" ] && grep -qi '^set-cookie: XSRF-TOKEN=' "$TMP/h"; then ok "GET /api/v1/auth/csrf → 204, XSRF-TOKEN 쿠키(Spring)"
else ng "GET /api/v1/auth/csrf → $code (Spring 미도달 또는 쿠키 없음)"; fi
for p in /manage /manage/broadcasts "/manage?x=1"; do
  code=$(req GET "$p")
  loc=$(hdr Location)
  if [ "$code" = "302" ] && { [[ "$loc" == /login* ]] || [[ "$loc" == "$BASE/login"* ]]; }; then ok "GET $p → 302 /login(같은 HTTPS 출처)"
  elif [ "$code" = "302" ]; then ng "GET $p → 302인데 Location이 출처와 다름(${loc%%\?*}) — ST-D052 (6) 재논의 대상"
  else ng "GET $p → $code (기대 302 /login, Spring)"; fi
done
code=$(req GET /api/v1/auth/oauth2/authorization/google)
# Spring 응답 헤더가 있어야 하고, 연결 실패(000)·프록시 오류(5xx, Caddy 502 등)·404는 전달로 보지 않는다.
spring_reached() { [ "$code" != "000" ] && [ "$code" != "404" ] && [ "${code:0:1}" != "5" ] && ! is_index && from_spring; }
if spring_reached; then ok "GET OAuth 시작 경로 → $code (Spring까지 전달, index 아님)"
else ng "GET OAuth 시작 경로 → $code (Spring 미도달 또는 오류, index=$(is_index && echo y || echo n))"; fi
code=$(req GET "/api/v1/auth/oauth2/code/google?code=smk${RUN}c&state=smk${RUN}s")
if spring_reached; then ok "GET OAuth 콜백 경로 → $code (Spring까지 전달)"
else ng "GET OAuth 콜백 경로 → $code (Spring 미도달 또는 오류)"; fi
# 채팅 WebSocket(CH-D019 (1)·(2)): HTTP Upgrade 결과와 STOMP CONNECT 결과를 따로 판정한다. Origin은 이 출처를 브라우저 형식으로
# 쓴 값이다(https 기본 포트 443은 생략, 8443 같은 다른 포트는 유지). 서버는 Origin을 글자 그대로 비교한다(CH-D015 (3)).
WS_ORIGIN=$BASE
[ "$HTTPS_PORT" = "443" ] && WS_ORIGIN="https://${ORIGIN_HOST}"
csrf_tok=$(req GET /api/v1/auth/csrf >/dev/null; grep -i '^set-cookie: XSRF-TOKEN=' "$TMP/h" | head -1 | sed -E 's/^[^=]+=//; s/;.*$//' | tr -d '\r')
ws_key=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n' | xxd -r -p 2>/dev/null | base64 2>/dev/null)
[ -n "$ws_key" ] || ws_key="c21rLXdzLWtleS0wMDAwMA=="
ws_upgrade() { # ws_upgrade <경로> [Origin 값] → 상태코드
  local o=()
  [ -n "${2:-}" ] && o=(-H "Origin: $2")
  rm -f "$TMP/h" "$TMP/b"; : >"$TMP/h"; : >"$TMP/b"
  curl -s --http1.1 --path-as-is "${TLS[@]}" --max-time 3 -D "$TMP/h" -o "$TMP/b" -w '%{http_code}' \
    -H 'Connection: Upgrade' -H 'Upgrade: websocket' -H 'Sec-WebSocket-Version: 13' -H "Sec-WebSocket-Key: $ws_key" \
    "${o[@]}" "$BASE$1" 2>/dev/null
}
code=$(ws_upgrade /ws/chat "$WS_ORIGIN")
if [ "$code" = "101" ] && [[ "$(hdr Upgrade)" == [Ww]eb[Ss]ocket ]]; then ok "WebSocket /ws/chat Upgrade(Origin 이 출처) → 101 (Caddy가 Spring까지 Upgrade 전달)"
else ng "WebSocket /ws/chat Upgrade → $code (기대 101)"; fi
code=$(ws_upgrade /ws/chat)
if [ "$code" = "403" ] && from_spring; then ok "WebSocket /ws/chat Upgrade(Origin 없음) → 403 (Spring Origin 검사)"
else ng "WebSocket /ws/chat Upgrade(Origin 없음) → $code (기대 403, spring=$(from_spring && echo y || echo n))"; fi
for p in /ws/chat/x /ws /ws/other; do
  code=$(ws_upgrade "$p" "$WS_ORIGIN")
  # 연결 실패(000)는 응답 헤더가 없어 "Spring 미전달"로 보이므로 PASS로 치지 않는다.
  if [ "$code" != "000" ] && [ "$code" != "101" ] && ! from_spring; then ok "WebSocket $p Upgrade → $code (Spring 미전달)"
  else ng "WebSocket $p Upgrade → $code (spring=$(from_spring && echo y || echo n), /ws/chat 밖은 열지 않음)"; fi
done
if ! command -v node >/dev/null 2>&1; then
  sk "STOMP CONNECT(node 없음, Upgrade만 확인)"
elif [ -z "$csrf_tok" ]; then
  ng "STOMP CONNECT: CSRF 쿠키를 받지 못함"
else
  # Node 내장 WebSocket(undici). 내부 CA는 NODE_EXTRA_CA_CERTS로만 믿는다(검증 생략 없음). 토큰 값은 출력하지 않는다.
  stomp=$(SMK_URL="wss://${ORIGIN_HOST}:${HTTPS_PORT}/ws/chat" SMK_ORIGIN="$WS_ORIGIN" SMK_CSRF="$csrf_tok" \
    NODE_EXTRA_CA_CERTS="$TMP/root.crt" timeout 15 node -e '
const ws = new WebSocket(process.env.SMK_URL, { headers: { Origin: process.env.SMK_ORIGIN, Cookie: "XSRF-TOKEN=" + process.env.SMK_CSRF } });
const done = (r) => { console.log(r); try { ws.close(); } catch (e) {} process.exit(0); };
setTimeout(() => done("TIMEOUT"), 8000);
ws.onopen = () => ws.send("CONNECT\naccept-version:1.2\nhost:" + new URL(process.env.SMK_URL).host + "\nheart-beat:0,0\nX-XSRF-TOKEN:" + process.env.SMK_CSRF + "\n\n\u0000");
ws.onmessage = (e) => { const t = String(e.data); done(t.startsWith("CONNECTED") ? "CONNECTED" : t.startsWith("ERROR") ? "ERROR " + ((t.match(/\nmessage:([^\n]*)/) || [])[1] || "") : "OTHER"); };
ws.onerror = () => done("SOCKET_ERROR");
' 2>/dev/null | tail -1)
  if [ "$stomp" = "CONNECTED" ]; then ok "STOMP CONNECT(비로그인 읽기 연결, X-XSRF-TOKEN 원값) → CONNECTED"
  else ng "STOMP CONNECT → ${stomp:-응답 없음} (기대 CONNECTED)"; fi
fi

echo "-- 4. MediaMTX 전달(WHIP/WHEP·Location)"
code=$(req OPTIONS "/live/$HEX_A/whip")
from_mediamtx && ok "OPTIONS /live/<hex>/whip → $code (mediamtx)" || ng "OPTIONS /live/<hex>/whip → $code (mediamtx 아님)"
code=$(req POST "/live/$HEX_A/whip" -H 'Content-Type: application/sdp' --data 'v=0')
{ [ "$code" = "401" ] && from_mediamtx; } && ok "자격증명 없는 WHIP POST → 401 (mediamtx, 송출 거부)" || ng "자격증명 없는 WHIP POST → $code"
code=$(req POST "/live/$HEX_A/whip" -H 'Content-Type: application/sdp' -H "Authorization: Bearer smk${RUN}cred" --data 'v=0')
{ [ "$code" = "401" ] && from_mediamtx; } && ok "틀린 자격증명 WHIP POST → 401 (mediamtx)" || ng "틀린 자격증명 WHIP POST → $code"
code=$(req DELETE "/live/$HEX_A/whip/$SESSION_UUID")
from_mediamtx && ok "DELETE Location 세션 경로 → $code (mediamtx까지 전달)" || ng "DELETE Location 세션 경로 → $code (mediamtx 아님)"
code=$(req PATCH "/live/$HEX_A/whep/$SESSION_UUID" -H 'Content-Type: application/trickle-ice-sdpfrag' --data 'a=x')
from_mediamtx && ok "PATCH Location 세션 경로 → $code (mediamtx까지 전달)" || ng "PATCH Location 세션 경로 → $code (mediamtx 아님)"
for p in "/live/smoke/whip" "/live/${HEX_A^^}/whip" "/live/$HEX_A/whip/x/y" "/live/$HEX_A"; do
  code=$(req POST "$p" -H 'Content-Type: application/sdp' --data 'v=0')
  { [ "$code" = "404" ] && ! from_mediamtx && ! is_index; } && ok "POST $p → 404 (Caddy)" || ng "POST $p → $code (mediamtx=$(from_mediamtx && echo y || echo n), index=$(is_index && echo y || echo n))"
done

echo "-- 5. 차단 경로(대소문자·인코딩·정규화 우회, fallback·upstream 미도달)"
blocked=(
  /internal /internal/streaming/mediamtx/auth /INTERNAL/streaming/mediamtx/auth /Internal/x
  /v3 /v3/paths/list /V3/paths/list
  /actuator /actuator/health /actuator/env /ACTUATOR/health /Actuator/env
  /%69nternal/streaming/mediamtx/auth /%49NTERNAL/x /%2finternal/x /%2Finternal/x /%61ctuator/health /v%33/paths/list
  //internal/x //actuator/health /./internal/x /./actuator/health
  /api/../internal/streaming/mediamtx/auth /api/../actuator/health /manage/../actuator/health /api/v1/../../v3/paths/list
  /api/%2e%2e/internal/x /api/%2E%2E/actuator/health /api/.%2e/actuator/health /api/..%2finternal/x /api/..%2Factuator/health
  /api/..%5cactuator/health '/api/..\actuator/health' /api/v1/..%252f..%252factuator/health
  "/api/v1/..;/..;/actuator/health" "/api;/../actuator/health" /manage/..%2f..%2factuator/health
  /live/../internal/x /live/%2e%2e/actuator/health
  /.env /.git/config /.well-known/x /assets/.env
  /ca/root.key /ca/ /ca/x /ca/../ca/root.key /CA/root.key
)
for p in "${blocked[@]}"; do
  code=$(req GET "$p")
  if [ "$code" = "404" ] && ! is_index && ! from_spring && ! from_mediamtx && [ ! -s "$TMP/b" ]; then ok "GET $p → 404 (Caddy 차단)"
  else ng "GET $p → $code (index=$(is_index && echo y || echo n), spring=$(from_spring && echo y || echo n), mediamtx=$(from_mediamtx && echo y || echo n), 본문 $(wc -c <"$TMP/b")B)"; fi
done
# 데이터 디렉터리·소스 이름으로 보낸 요청은 dist에 없는 경로라 React(index)로 가야 하고, 원본 내용이 나오면 안 된다.
for p in /data/caddy/pki/authorities/local/root.key /config/caddy/autosave.json /src/main.tsx /package.json /vite.config.ts /index.html.map; do
  code=$(req GET "$p")
  if ! grep -qE 'PRIVATE KEY|"dependencies"|defineConfig|createRoot|"apps"' "$TMP/b" && { is_index || [ "$code" = "404" ]; }; then ok "GET $p → $code (원본 내용 없음)"
  else ng "GET $p → $code, 원본 내용이 보임"; fi
done
code=$(req GET /ca/root.crt)
if [ "$CA_DOWNLOAD" = "on" ]; then
  if [ "$code" = "200" ] && cmp -s "$TMP/b" "$TMP/root.crt"; then ok "GET /ca/root.crt → 200 루트 CA(DEVICE_CA_DOWNLOAD=on)"; else ng "GET /ca/root.crt → $code (on인데 루트 CA 아님)"; fi
else
  { [ "$code" = "404" ] && ! is_index; } && ok "GET /ca/root.crt → 404 (DEVICE_CA_DOWNLOAD=${CA_DOWNLOAD:-off})" || ng "GET /ca/root.crt → $code (off인데 제공됨)"
fi

echo "-- 6. LAN IP의 내부 포트 직접 접근(같은 PC에서 본 결과, 다른 기기 근거 아님)"
if [[ "$ORIGIN_HOST" =~ ^[0-9.]+$ ]]; then
  ctl=$(curl -s -o /dev/null -w '%{http_code}' "${TLS[@]}" --max-time 5 "$BASE/")
  for port in $INTERNAL_PORTS; do
    # 3초 안에 연결되면 노출. 종료 코드 1(거부)·124(시간 초과)만 차단으로 보고, 그 밖(126·127 등 timeout·bash 실행 오류)은 판정 불가다.
    timeout 3 bash -c 'exec 3<>"/dev/tcp/$1/$2"' _ "$ORIGIN_HOST" "$port" 2>/dev/null
    rc=$?
    if [ "$rc" -eq 0 ]; then ng "$ORIGIN_HOST:$port → 연결됨(노출)"
    elif { [ "$rc" -eq 1 ] || [ "$rc" -eq 124 ]; } && [ "$ctl" = "200" ]; then ok "$ORIGIN_HOST:$port → 연결 불가(rc=$rc) (대조군 $HTTPS_PORT → $ctl)"
    else ng "$ORIGIN_HOST:$port 판정 불가(rc=$rc, 대조군 $HTTPS_PORT → $ctl)"; fi
  done
else
  sk "출처가 IP가 아니라 포트 확인을 건너뜀"
fi

echo "-- 7. Caddy 로그 마스킹(자격증명·쿠키·쿼리·Location, upstream 장애 오류 로그)"
req GET "/password-reset?token=smk${RUN}q" >/dev/null
req GET "/api/v1/auth/csrf?code=smk${RUN}c" -H "Cookie: __Host-access_token=smk${RUN}k" >/dev/null
req POST "/live/$HEX_A/whip?t=smk${RUN}q" -H 'Content-Type: application/sdp' -H "Authorization: Bearer smk${RUN}cred" --data 'v=0' >/dev/null
req DELETE "/live/$HEX_A/whip/$SESSION_UUID" >/dev/null
# 결제 성공 Redirect의 paymentKey(FE-D241): 처음 여는 주소와, 그 화면이 보내는 요청의 Referer
PAY_RETURN="/app/donations/00000000-0000-4000-8000-000000000000/success?paymentKey=smk${RUN}pay&amount=1000"
req GET "$PAY_RETURN" >/dev/null
req GET "/api/v1/auth/csrf" -H "Referer: $BASE$PAY_RETURN" >/dev/null
if [ "${SMOKE_SKIP_UPSTREAM_ERROR:-0}" = "1" ]; then
  sk "upstream 장애 오류 로그(SMOKE_SKIP_UPSTREAM_ERROR=1)"
else
  if "${COMPOSE[@]}" stop mediamtx >/dev/null 2>&1; then
    MTX_STOPPED=1
    code=$(req DELETE "/live/$HEX_A/whep/$SESSION_UUID?token=smk${RUN}q" -H "Referer: $BASE$PAY_RETURN")
    [ "$code" = "502" ] && ok "mediamtx 정지 중 Location DELETE → 502 (upstream 장애 오류 로그 생성)" || ng "mediamtx 정지 중 Location DELETE → $code (기대 502)"
    "${COMPOSE[@]}" start mediamtx >/dev/null 2>&1 && MTX_STOPPED=0
  else
    ng "mediamtx 정지 실패(upstream 장애 오류 로그를 만들지 못함)"
  fi
fi
sleep 1
if [ "$MODE" = "host" ]; then
  tail -c +"$((HOST_LOG_OFFSET + 1))" "$HOST_LOG" >"$TMP/caddy.log" 2>&1
else
  "${COMPOSE[@]}" logs --no-color --since "$START_TS" caddy >"$TMP/caddy.log" 2>&1
fi
if grep -qE "smk${RUN}|$SESSION_UUID" "$TMP/caddy.log"; then
  ng "Caddy 로그에 가짜 자격증명·쿠키·쿼리·Referer·세션 값이 남음($(grep -cE "smk${RUN}|$SESSION_UUID" "$TMP/caddy.log")줄)"
else
  ok "Caddy 로그에 가짜 자격증명·쿠키·쿼리·Referer 쿼리 값·Location 세션 값 없음"
fi
# 값이 없는 것만 보면 Referer나 요청 주소를 아예 남기지 않아도 통과한다. 가린 자리가 남았는지도 본다
grep -q '"Referer":\["[^"]*/success?<redacted>"\]' "$TMP/caddy.log" && ok "Referer는 경로만 남고 쿼리가 가려짐" || ng "가려진 Referer를 찾지 못함"
grep -q '"uri":"/app/donations/[^"?]*/success?<redacted>"' "$TMP/caddy.log" && ok "결제 성공 주소는 경로만 남고 쿼리가 가려짐" || ng "가려진 결제 성공 주소를 찾지 못함"
grep -q '"logger":"http.log.access' "$TMP/caddy.log" && ok "접근 로그 기록됨(마스킹 확인 대상 존재)" || ng "접근 로그가 없음(마스킹을 확인할 수 없음)"
if [ "${SMOKE_SKIP_UPSTREAM_ERROR:-0}" != "1" ]; then
  grep -q '"logger":"http.log.error' "$TMP/caddy.log" && ok "upstream 장애 오류 로그 기록됨(마스킹 확인 대상 존재)" || ng "오류 로그가 없음(upstream 장애 마스킹을 확인할 수 없음)"
fi
grep -qiE '"Location":\[' "$TMP/caddy.log" && ng "접근 로그에 응답 Location 헤더가 남음" || ok "접근 로그에 응답 Location 헤더 없음"

echo "-- 8. 로그인 뒤 CSRF(PATCH /api/v1/members/me)·다른 회원 방송 송출 거부"
if [ -z "${SMOKE_MAILPIT_URL:-}" ]; then
  sk "SMOKE_MAILPIT_URL이 없어 가입·로그인·CSRF·다른 회원 송출 확인을 건너뜀"
else
  JAR=""
  csrf_token() { awk '$6=="XSRF-TOKEN"{print $7}' "$JAR" | tail -1; }
  api() { # api <method> <경로> <본문|-> [csrf 사용 yes|no] — 현재 $JAR의 회원으로 요청
    local m=$1 p=$2 body=$3 use=${4:-yes} args=()
    [ "$use" = "yes" ] && args+=(-H "X-XSRF-TOKEN: $(csrf_token)")
    [ "$body" != "-" ] && args+=(-H 'Content-Type: application/json' --data "$body")
    rm -f "$TMP/b"; : >"$TMP/b"
    curl -s "${TLS[@]}" --max-time 15 -b "$JAR" -c "$JAR" -X "$m" -o "$TMP/b" -w '%{http_code}' "${args[@]}" "$BASE$p" 2>/dev/null
  }
  json_field() { grep -oE "\"$1\":(\"[^\"]*\"|[0-9]+)" "$TMP/b" | head -1 | cut -d: -f2- | tr -d '"'; }
  login_member() { # login_member <표지> → 성공이면 0. JAR를 그 회원의 쿠키 파일로 바꾼다
    local tag=$1 user email pw code otp id
    JAR="$TMP/jar_$tag"; : >"$JAR"
    user="smk_${RUN}${tag}"; email="smk_${RUN}${tag}@e2e.test"
    pw="Smk-$(od -An -N12 -tx1 /dev/urandom | tr -d ' \n')"
    api GET /api/v1/auth/csrf - no >/dev/null
    code=$(api POST /api/v1/auth/signup "{\"username\":\"$user\",\"password\":\"$pw\",\"passwordConfirm\":\"$pw\",\"email\":\"$email\",\"nickname\":\"S${RUN:0:5}${tag}\"}")
    [ "$code" = "201" ] || { ng "테스트 계정 $tag 가입 → $code (HIBP 스텁·DB 확인)"; return 1; }
    code=$(api POST /api/v1/auth/login "{\"username\":\"$user\",\"password\":\"$pw\"}")
    otp=""
    for _ in $(seq 1 20); do
      id=$(curl -s --max-time 5 "$SMOKE_MAILPIT_URL/api/v1/search?query=to:%22${email}%22" | grep -oE '"ID":"[^"]+"' | head -1 | cut -d'"' -f4)
      if [ -n "$id" ]; then
        otp=$(curl -s --max-time 5 "$SMOKE_MAILPIT_URL/api/v1/message/$id" | grep -oE '로그인 인증 번호: [0-9]{4}' | grep -oE '[0-9]{4}$' | head -1)
        [ -n "$otp" ] && break
      fi
      sleep 0.5
    done
    [ -n "$otp" ] || { ng "테스트 계정 $tag 로그인 → $code, OTP 메일을 받지 못함"; return 1; }
    code=$(api POST /api/v1/auth/otp/verify "{\"code\":\"$otp\"}")
    otp=""
    { [ "$code" = "200" ] || [ "$code" = "204" ]; } || { ng "테스트 계정 $tag OTP 확인 → $code"; return 1; }
    # 로그인한 회원 ID를 이 쿠키 파일과 함께 기억한다. 방송 생성·닉네임 변경은 "화면이 확인한 회원"으로 이 값을 보낸다(G-D026)
    code=$(api GET /api/v1/members/me - no)
    id=$(json_field memberId)
    { [ "$code" = "200" ] && [ -n "$id" ]; } || { ng "테스트 계정 $tag 회원 ID 조회 → $code"; return 1; }
    printf '%s' "$id" >"$JAR.mid"
    ok "테스트 계정 $tag 가입·로그인·OTP 확인(HTTPS 출처, Secure 쿠키 유지)"
  }
  member_id() { cat "$JAR.mid" 2>/dev/null; } # 현재 $JAR 회원이 로그인 때 확인한 회원 ID
  create_broadcast() { # create_broadcast → 방송 ID 출력(실패면 빈 값)
    local code
    code=$(api POST /api/v1/broadcasts "{\"title\":\"smoke ${RUN}\",\"expectedMemberId\":$(member_id)}")
    [ "$code" = "201" ] && json_field id
  }
  if login_member a; then
    JAR_A=$JAR
    # 토큰 누락 요청도 올바른 본문(예상 회원 ID 포함)으로 보내, 403이 본문 형식이 아니라 CSRF 때문임을 확인한다
    code=$(api PATCH /api/v1/members/me "{\"nickname\":\"T${RUN:0:6}\",\"expectedMemberId\":$(member_id)}" no)
    [ "$code" = "403" ] && ok "토큰 누락 PATCH /api/v1/members/me → 403 (거부)" || ng "토큰 누락 PATCH /api/v1/members/me → $code (기대 403)"
    code=$(api PATCH /api/v1/members/me "{\"nickname\":\"T${RUN:0:6}\",\"expectedMemberId\":$(member_id)}" yes)
    [ "$code" = "200" ] && ok "정상 CSRF PATCH /api/v1/members/me → 200" || ng "정상 CSRF PATCH /api/v1/members/me → $code (기대 200)"

    # 다른 회원 방송의 송출 거부(ST-T056): A 방송의 송출 경로는 A가 송출 준비를 해야 알 수 있다.
    bid_a=$(create_broadcast)
    code=$(api POST "/api/v1/broadcasts/${bid_a:-0}/start" -)
    path_a=$(json_field publishUrl | grep -oE '/live/[0-9a-f]{32}/whip$')
    url_a=$(json_field publishUrl)
    if [ -z "$bid_a" ] || [ "${code:0:1}" != "2" ] || [ -z "$path_a" ]; then
      ng "A 방송 생성·송출 준비 실패(생성 ID '${bid_a}', start → $code)"
    else
      [ "${url_a%%/live/*}" = "$BASE" ] && ok "송출 준비 publishUrl이 같은 HTTPS 출처(STREAMING_MEDIA_PUBLIC_BASE_URL)" || ng "publishUrl 출처가 다름(${url_a%%/live/*})"
      if login_member b; then
        code=$(api POST "/api/v1/broadcasts/${bid_a}/start" -)
        { [ "${code:0:1}" = "4" ] && [ -z "$(json_field publishCredential)" ]; } && ok "B가 A 방송 송출 준비 → $code (거부, 자격증명 없음)" || ng "B가 A 방송 송출 준비 → $code (기대 4xx·자격증명 없음)"
        bid_b=$(create_broadcast)
        code=$(api POST "/api/v1/broadcasts/${bid_b:-0}/start" -)
        cred_b=$(json_field publishCredential)
        path_b=$(json_field publishUrl | grep -oE '/live/[0-9a-f]{32}/whip$')
        if [ -z "$bid_b" ] || [ "${code:0:1}" != "2" ] || [ -z "$cred_b" ] || [ -z "$path_b" ]; then
          ng "B 방송 생성·송출 준비 실패(start → $code)"
        else
          # 자격증명은 헤더 파일로 넘겨 명령줄·출력에 남기지 않는다.
          printf 'Authorization: Bearer %s\r\n' "$cred_b" >"$TMP/authb"; cred_b=""
          code=$(req POST "$path_a" -H 'Content-Type: application/sdp' -H @"$TMP/authb" --data 'v=0')
          { [ "$code" = "401" ] && from_mediamtx; } && ok "B 자격증명으로 A 경로 WHIP POST → 401 (mediamtx, 다른 회원 방송 송출 거부)" || ng "B 자격증명으로 A 경로 WHIP POST → $code (기대 401 mediamtx)"
          # 대조군: 같은 자격증명이 자기 경로에서는 인증을 통과해야 위 401이 "경로 불일치" 때문이라고 말할 수 있다.
          # 본문이 올바른 SDP가 아니므로 인증 뒤 MediaMTX가 4xx(401 아님)로 거절하고 실제 송출은 시작되지 않는다.
          code=$(req POST "$path_b" -H 'Content-Type: application/sdp' -H @"$TMP/authb" --data 'v=0')
          { [ "$code" != "401" ] && [ "$code" != "000" ] && from_mediamtx; } && ok "대조군: B 자격증명으로 B 경로 WHIP POST → $code (인증 통과, 401 아님)" || ng "대조군: B 자격증명으로 B 경로 WHIP POST → $code (기대 401이 아닌 mediamtx 응답)"
          rm -f "$TMP/authb"
        fi
      fi
    fi
    JAR=$JAR_A
  fi
fi

echo "== 결과: PASS ${pass} / FAIL ${fail} / SKIP ${skip} (SKIP은 성공에 넣지 않는다)"
[ "$fail" -eq 0 ]
