#!/usr/bin/env bash
# Streaming MediaMTX 인프라 자동 확인(ST-W06). 실행 절차와 판정 기준은 docs/streaming/media-protocol.md 2장.
#
# 확인 범위: 컨테이너·이미지, MediaMTX 설정(ST-D006~D009), Control API 허용·차단(ST-T012), 포트 바인딩, Caddy HTTPS,
#           Caddy 경로 공개 범위(WHIP/WHEP·Location 세션만 전달, /internal/** 차단),
#           실제 WHIP 세션(ffmpeg 테스트 송출)으로 Location 기반 세션 종료와 중복 송출 거부(ST-T005 인프라 몫).
# 확인하지 않는 것: 브라우저·모바일 실기기 송출·시청, 경로 점유 시간(수동, regression-log에 기록).
# 정리: 종료·Ctrl+C·TERM 때 이번 실행 라벨의 송출 컨테이너를 지우고, 남으면 FAIL로 알린다. SIGKILL 등으로 정리가 돌지
#       못하면 송출 컨테이너는 120초(-t 120) 뒤 스스로 끝나고 --rm으로 지워진다. 그 전에는 라벨로 찾아 지운다.
#
# 사용법(저장소 루트, Git Bash):  bash infrastructure/docker/streaming/smoke.sh
# 필요 도구: docker(compose), curl, openssl
set -u

cd "$(dirname "$0")"

COMPOSE="docker compose -p yhs-streaming -f compose.yml"
EXPECTED_MEDIAMTX_VERSION="1.21.4"
EXPECTED_MEDIAMTX_IMAGE="bluenviron/mediamtx:${EXPECTED_MEDIAMTX_VERSION}-ffmpeg"
EXPECTED_CADDY_IMAGE="caddy:2.11.9-alpine"
HTTPS_PORT=8443
API="http://127.0.0.1:9997"
# 테스트용 경로 이름(송출 경로 식별자 형식: 소문자 hex 32자, ST-D007). 실제 방송 값이 아니다.
# HEX_A는 송출하지 않는 경로(공개 범위 확인용), HEX_B는 이번 실행만 쓰는 송출 경로다(동시에 실행된 다른 smoke와 겹치지 않게).
HEX_A="0123456789abcdef0123456789abcdef"
HEX_B=$(od -An -N16 -tx1 /dev/urandom | tr -d ' \n')
RUN_ID=${HEX_B:0:8}

pass=0
fail=0
ok()   { echo "  [PASS] $*"; pass=$((pass + 1)); }
ng()   { echo "  [FAIL] $*"; fail=$((fail + 1)); }
info() { echo "         $*"; }

if [ ! -f .env ]; then
  echo "[FAIL] infrastructure/docker/streaming/.env가 없습니다. .env.example을 복사해 STREAMING_LAN_IP를 설정하세요."
  exit 1
fi
# Compose가 해석한 값(따옴표 제거·변수 치환 뒤)을 쓴다. MediaMTX에 실제로 들어가는 값과 같다.
LAN_IP=$($COMPOSE config 2>/dev/null | grep -E '^ +MTX_WEBRTCADDITIONALHOSTS:' | head -1 | cut -d: -f2- | tr -d "[:space:]\"'")
if [ -z "$LAN_IP" ]; then
  echo "[FAIL] Compose 설정에서 STREAMING_LAN_IP를 읽지 못했습니다($COMPOSE config)."
  exit 1
fi
BASE="https://${LAN_IP}:${HTTPS_PORT}"
TMP=$(mktemp -d)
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

echo "== Streaming MediaMTX smoke ($(date '+%Y-%m-%d %H:%M:%S'))"
echo "   STREAMING_LAN_IP=${LAN_IP}"

echo "-- 1. 컨테이너"
for svc in mediamtx caddy; do
  st=$($COMPOSE ps --format '{{.State}}' "$svc" 2>/dev/null)
  [ "$st" = "running" ] && ok "$svc 실행 중" || ng "$svc 상태: ${st:-없음}"
done
img=$($COMPOSE ps --format '{{.Image}}' mediamtx 2>/dev/null)
[ "$img" = "$EXPECTED_MEDIAMTX_IMAGE" ] && ok "MediaMTX 이미지 $img" || ng "MediaMTX 이미지 '${img}' (기대값 $EXPECTED_MEDIAMTX_IMAGE)"
img=$($COMPOSE ps --format '{{.Image}}' caddy 2>/dev/null)
[ "$img" = "$EXPECTED_CADDY_IMAGE" ] && ok "Caddy 이미지 $img" || ng "Caddy 이미지 '${img}' (기대값 $EXPECTED_CADDY_IMAGE)"
ver=$($COMPOSE logs mediamtx 2>/dev/null | grep -oE 'MediaMTX v[0-9.]+' | tail -1)
[ "$ver" = "MediaMTX v${EXPECTED_MEDIAMTX_VERSION}" ] && ok "로그의 버전: $ver" || ng "로그의 버전: '${ver}' (기대값 MediaMTX v${EXPECTED_MEDIAMTX_VERSION})"
$COMPOSE exec -T mediamtx sh -c 'command -v wget' >/dev/null 2>&1 \
  && ok "MediaMTX 컨테이너에 sh·wget 있음 (Hook HTTP 호출용, ST-D006)" || ng "MediaMTX 컨테이너에 sh·wget 없음"
# 대상 스택(yhs-streaming) 확인이 실패하면 여기서 멈춘다. 같은 포트를 쓰는 다른 구성(POC 등)에 테스트 송출을 만들지 않기 위해서다.
if [ "$fail" -gt 0 ]; then
  echo "[FAIL] 대상 Compose(yhs-streaming) 확인 실패 ${fail}건. 송출 테스트 전에 중단한다."
  exit 1
fi

echo "-- 2. MediaMTX 설정"
cfg=$(curl -s --max-time 5 "$API/v3/config/global/get")
if [ -z "$cfg" ]; then
  ng "Control API 응답 없음 ($API)"
else
  for kv in '"webrtc":true' '"rtsp":false' '"rtmp":false' '"hls":false' '"srt":false' '"moq":false' \
            '"webrtcIPsFromInterfaces":false' '"webrtcLocalUDPAddress":":8189"' '"webrtcLocalTCPAddress":""'; do
    echo "$cfg" | grep -q "$kv" && ok "설정 $kv" || ng "설정 $kv 아님"
  done
  echo "$cfg" | grep -qE "\"webrtcAdditionalHosts\":\[\"${LAN_IP//./\\.}\"\]" \
    && ok "webrtcAdditionalHosts = [\"$LAN_IP\"]" \
    || ng "webrtcAdditionalHosts: $(echo "$cfg" | grep -oE '"webrtcAdditionalHosts":\[[^]]*\]')"
  echo "$cfg" | grep -qE '"webrtcICEServers2":\[\]' && ok "ICE 서버(STUN/TURN) 없음 (ST-D005)" || ng "ICE 서버가 설정되어 있음"
fi
pcfg=$(curl -s --max-time 5 "$API/v3/config/paths/list")
names=$(echo "$pcfg" | grep -oE '"name":"[^"]*"' | sort -u | tr '\n' ' ')
[ "$names" = '"name":"~^live/[a-f0-9]{32}$" ' ] && ok "허용 경로는 live/<hex32>만: $names" || ng "경로 설정: ${names:-없음}"
echo "$pcfg" | grep -q '"overridePublisher":false' && ok "overridePublisher=false (ST-D008)" || ng "overridePublisher가 false가 아님"
echo "$pcfg" | grep -qE '"runOn(Available|Unavailable)":"[^"]' && ng "Hook 명령이 설정됨 (ST-W10 범위)" || ok "Hook 명령 미설정 (ST-W10에서 설정)"

echo "-- 3. Control API 허용·차단 (ST-T012, ST-D009)"
code=$(curl -s -o /dev/null -w '%{http_code}' --max-time 5 "$API/v3/paths/list")
[ "$code" = "200" ] && ok "호스트 127.0.0.1:9997 → 200 (허용)" || ng "호스트 127.0.0.1:9997 → $code"
out=$($COMPOSE exec -T caddy wget -qO- -T 5 http://mediamtx:9997/v3/paths/list 2>&1)
echo "$out" | grep -q '"itemCount"' && ok "컨테이너 서브넷(caddy → mediamtx:9997) → 허용" || ng "컨테이너 서브넷 접근 실패: $out"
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

echo "-- 4. 포트 바인딩"
p=$($COMPOSE port --protocol udp mediamtx 8189 2>/dev/null)
[ -n "$p" ] && ok "8189/udp → $p" || ng "8189/udp 매핑 없음"
p=$($COMPOSE port mediamtx 9997 2>/dev/null)
[[ "$p" == 127.0.0.1:* ]] && ok "9997/tcp → $p (localhost 전용)" || ng "9997/tcp 매핑: ${p:-없음}"
p=$($COMPOSE port mediamtx 8889 2>/dev/null)
[ -z "$p" ] && ok "8889/tcp 호스트 미공개 (WHIP/WHEP는 Caddy 경유만)" || ng "8889/tcp가 호스트에 열림: $p"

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
expect "OPTIONS /live/<hex32>/whip" 204 mediamtx OPTIONS "$BASE/live/$HEX_A/whip"
expect "OPTIONS /live/<hex32>/whep" 204 mediamtx OPTIONS "$BASE/live/$HEX_A/whep"
expect "송출 없는 경로 WHEP POST" 404 mediamtx POST "$BASE/live/$HEX_A/whep"
# PATCH 본문이 올바른 ICE 조각이 아니므로 MediaMTX가 400으로 거부한다. 여기서는 Caddy가 Location 경로를 넘기는지만 본다.
expect "Location 세션 PATCH (Caddy 전달)" 400 mediamtx PATCH "$BASE/live/$HEX_A/whip/00000000-0000-4000-8000-000000000000"
expect "Location 세션 DELETE (없는 세션)" 404 mediamtx DELETE "$BASE/live/$HEX_A/whep/00000000-0000-4000-8000-000000000000"
expect "형식이 다른 이름 /live/smoke/whip" 404 caddy POST "$BASE/live/smoke/whip"
expect "대문자 hex 이름" 404 caddy POST "$BASE/live/0123456789ABCDEF0123456789ABCDEF/whip"
expect "하위 경로 /live/<hex32>/x/whip" 404 caddy POST "$BASE/live/$HEX_A/x/whip"
expect "/live/<hex32>/whip/<세션>/x" 404 caddy DELETE "$BASE/live/$HEX_A/whip/00000000-0000-4000-8000-000000000000/x"
expect "/internal/streaming/auth" 404 caddy POST "$BASE/internal/streaming/auth"
expect "/internal/streaming/hooks/ready" 404 caddy POST "$BASE/internal/streaming/hooks/ready"
expect "/INTERNAL/x (대소문자 변형)" 404 caddy POST "$BASE/INTERNAL/x"
out=$($COMPOSE exec -T mediamtx wget -qO- -T 5 --post-data 'v=0' --header 'Content-Type: application/sdp' http://127.0.0.1:8889/live/smoke/whip 2>&1)
echo "$out" | grep -q '400' && ok "MediaMTX 직접: 허용하지 않은 경로 live/smoke 송출 → 400" || ng "MediaMTX 직접 live/smoke 응답: $out"

echo "-- 7. 실제 WHIP 세션 (ffmpeg 테스트 송출, Caddy 경유)"
PUB_ID=""
publish() { # publish <컨테이너 이름> <경로 이름> → 성공하면 PUB_ID에 컨테이너 ID, 이번 실행이 만든 것만 정리 대상
  PUB_ID=$(docker run -d --rm --name "$1-$RUN_ID" --label "$RUN_LABEL" --entrypoint ffmpeg "$EXPECTED_MEDIAMTX_IMAGE" \
    -hide_banner -loglevel debug -re \
    -f lavfi -i "testsrc=size=320x240:rate=15" -f lavfi -i "sine=frequency=440:sample_rate=48000" \
    -c:v libx264 -profile:v baseline -preset ultrafast -tune zerolatency -g 30 -pix_fmt yuv420p \
    -c:a libopus -ac 2 -t 120 -f whip "$BASE/live/$2/whip" 2>/dev/null) || PUB_ID=""
  [ -n "$PUB_ID" ] && PUBS+=("$PUB_ID")
}
# 경로 상태: ready / gone(정상 응답으로 송출 없음 확인) / error(요청 실패·Timeout·예상하지 않은 응답)
path_state() {
  local body code
  body=$(curl -s --max-time 3 -w '\n%{http_code}' "$API/v3/paths/get/live/$1") || { echo error; return; }
  code=${body##*$'\n'}; body=${body%$'\n'*}
  if [ "$code" = "200" ] && echo "$body" | grep -q '"ready":true'; then echo ready
  elif [ "$code" = "200" ] && echo "$body" | grep -q '"ready":false'; then echo gone
  elif [ "$code" = "404" ] && echo "$body" | grep -q '"path not found"'; then echo gone
  else echo error; fi
}
path_ready() { [ "$(path_state "$1")" = "ready" ]; }
source_id() { # 경로의 현재 송출 세션 id
  curl -s --max-time 3 "$API/v3/paths/get/live/$1" | grep -oE '"source":\{[^}]*\}' | grep -oE '"id":"[0-9a-f-]{36}"' | grep -oE '[0-9a-f-]{36}'
}
wait_until() { # wait_until <초> <명령...>
  local n=$1; shift
  for _ in $(seq 1 "$n"); do "$@" && return 0; sleep 1; done
  return 1
}
not_ready() { [ "$(path_state "$1")" = "gone" ]; }

T0=$(date -u +%Y-%m-%dT%H:%M:%SZ)
publish yhs-streaming-smoke-pub1 "$HEX_B"
PUB1_ID=$PUB_ID
info "이번 실행 경로: live/$HEX_B, 송출 컨테이너: ${PUB1_ID:0:12}"
if [ -n "$PUB1_ID" ] && wait_until 20 path_ready "$HEX_B"; then
  ok "ffmpeg WHIP 송출 → live/<hex32> ready (Caddy 경유 POST·ICE UDP 성공)"
  sid=$(source_id "$HEX_B")
  info "송출 세션 id: ${sid:-없음}"

  # 중복 송출: 송출 중인 경로에 두 번째 WHIP → 거부되고 기존 송출 유지 (ST-D008)
  publish yhs-streaming-smoke-pub2 "$HEX_B"
  sleep 6
  sid2=$(source_id "$HEX_B")
  if [ -n "$sid" ] && [ "$sid" = "$sid2" ] && path_ready "$HEX_B"; then
    ok "두 번째 ffmpeg 송출 뒤에도 기존 송출 세션 유지 (교체 안 됨)"
  else
    ng "기존 송출 세션이 바뀜: 전 ${sid:-없음} → 후 ${sid2:-없음}"
  fi
  if $COMPOSE logs --since "$T0" mediamtx 2>/dev/null | grep -q "someone is already publishing to path 'live/$HEX_B'"; then
    ok "MediaMTX가 두 번째 송출을 거부함 (someone is already publishing)"
  else
    ng "MediaMTX 로그에 두 번째 송출 거부 기록 없음"
  fi

  # Location 기반 세션 종료: WHIP 응답의 Location(/live/<hex32>/whip/<세션 secret>)에 Caddy 경유 DELETE.
  # Location의 마지막 값은 Control API의 세션 id와 다른 값이다(id만으로는 종료할 수 없음).
  loc=$(docker logs "$PUB1_ID" 2>&1 | grep -oE "location=https://[^,]+" | head -1 | cut -d= -f2-)
  if [ -n "$loc" ]; then
    lpath="/${loc#https://*/}"
    # Location의 마지막 값은 세션 종료 자격증명이므로 출력에서 가린다(요청에는 원본을 쓴다).
    info "Location: ${lpath%/*}/<redacted>"
    r=$(probe DELETE "$BASE/live/$HEX_B/whip/$sid")
    [ "${r% *}" = "404" ] && ok "세션 id로 DELETE → 404 (Location secret 없이 종료 불가)" || ng "세션 id로 DELETE → $r"
    r=$(probe DELETE "${BASE}${lpath}")
    [ "${r% *}" = "200" ] && [ "${r#* }" = "mediamtx" ] && ok "Location DELETE → 200 (mediamtx)" || ng "Location DELETE → $r"
    wait_until 10 not_ready "$HEX_B" && ok "Location DELETE 뒤 경로 not ready (송출 종료)" || ng "Location DELETE 뒤에도 경로 ready"
  else
    ng "ffmpeg 로그에서 Location을 찾지 못함"
  fi
else
  ng "ffmpeg WHIP 송출 실패 (컨테이너 생성 실패 또는 20초 안에 ready 아님, 경로 상태 $(path_state "$HEX_B"))"
  [ -n "$PUB1_ID" ] && info "$(docker logs "$PUB1_ID" 2>&1 | tail -5 | sed -E 's#(/(whip|whep)/)[0-9a-f-]{36}#\1<redacted>#g')"
fi

echo
echo "== 결과: PASS ${pass} / FAIL ${fail}"
[ "$fail" -eq 0 ]
