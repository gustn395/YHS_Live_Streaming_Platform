# streaming — media-protocol

WHIP/WHEP 미디어 프로토콜과 MediaMTX 인프라 실행에 관한 기술 문서다([ST-D010](decisions.md#1-확정-결정)). REST API 계약은 Spec([module.md](module.md) 1.5)이
원본이고 여기서 반복하지 않는다. 결정은 [decisions.md](decisions.md), 실행 결과는 [regression-log.md](regression-log.md)가 원본이다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 구성

같은 LAN 개발·검증 전용 구성이다. 인터넷에 공개하지 않고 공유기 포트 포워딩을 하지 않는다([ST-D005](decisions.md#1-확정-결정)). 실기기 HTTPS 실행 환경(ST-W18)의 외부망 실측만 예외이고, 공개 범위·기간·원복은 [ST-D053](decisions.md#1-확정-결정)을 따른다.

```
 PC/모바일 브라우저 (같은 LAN)
   │ ① HTTPS 페이지 + WHIP/WHEP 시그널링            https://<STREAMING_LAN_IP>:8443
   ▼
 Caddy (tls internal) ── /live/<hex32>/(whip|whep)[/<세션>] ──▶ MediaMTX :8889 (Docker 네트워크 안)
   │                     /internal/**, 그 밖의 /live/* → 404 (전달 안 함)

 PC/모바일 브라우저
   │ ② WebRTC 미디어 (ICE/UDP) ─ Caddy를 거치지 않음 ─▶ <STREAMING_LAN_IP>:8189/udp ▶ MediaMTX

 호스트 localhost ── 127.0.0.1:9997 ──▶ MediaMTX Control API (LAN에서 접근 불가, Basic 비밀 필요)
 MediaMTX ── 요청마다 POST http://host.docker.internal:<BACKEND_PORT>/internal/streaming/mediamtx/auth ──▶ Spring Boot(호스트 실행)
           (publish·read·api 판정, ST-D019~D021. Spring이 없으면 거부)
 MediaMTX Hook ── 송출 시작·끊김마다 publish-signal.sh ── POST …/internal/streaming/mediamtx/signals ──▶ Spring Boot(ST-D025~D028)
 녹화 Hook ── 구간 생성·완료마다 record-signal.sh ── POST …/internal/recording/mediamtx/segments ──▶ Spring Boot(녹화 전용 비밀, RC-D028)
```

| 파일 | 내용 |
| --- | --- |
| [compose.yml](../../infrastructure/docker/streaming/compose.yml) | 프로젝트 `yhs-streaming`. MediaMTX `bluenviron/mediamtx:1.21.4-ffmpeg`([ST-D006](decisions.md#1-확정-결정)), Caddy `caddy:2.11.9-alpine`, Bridge 서브넷 `10.251.0.0/24`([ST-D009](decisions.md#1-확정-결정)) |
| [mediamtx.yml](../../infrastructure/mediamtx/mediamtx.yml) | WebRTC만 켬, ICE(`webrtcIPsFromInterfaces: false`, ICE 서버 없음), 경로 `~^live/[a-f0-9]{32}$`([ST-D007](decisions.md#1-확정-결정)), `overridePublisher: false`([ST-D008](decisions.md#1-확정-결정)), `authMethod: http`·`authHTTPExclude: []`(인증 주소는 Compose 환경변수, [ST-D019](decisions.md#1-확정-결정)) |
| [Caddyfile](../../infrastructure/caddy/Caddyfile) | `tls internal` HTTPS 8443, 공개 경로 제한, `/ca/root.crt`, 테스트 페이지 |
| [.env.example](../../infrastructure/docker/streaming/.env.example) | `STREAMING_LAN_IP`, `STREAMING_MEDIAMTX_AUTH_SECRET`(MediaMTX가 인증 요청에 씀)·`STREAMING_MEDIAMTX_API_SECRET`(smoke·수동 curl만 씀), 값 없음, 둘 다 Backend와 같은 값, 녹화의 `RECORDING_MEDIAMTX_HOOK_SECRET`·`RECORDING_ROOT`(Backend와 같은 값), `BACKEND_PORT`. 복사한 `.env`는 커밋하지 않는다 |
| [smoke.sh](../../infrastructure/docker/streaming/smoke.sh) | 자동 확인(2.2) |

| 호스트 포트 | 바인딩 | 용도 |
| --- | --- | --- |
| 8443/tcp | 모든 인터페이스 | Caddy HTTPS(테스트 페이지, WHIP/WHEP) |
| 8189/udp | 모든 인터페이스 | WebRTC 미디어(ICE) |
| 9997/tcp | `127.0.0.1` | MediaMTX Control API |

- WHIP/WHEP HTTP(8889)는 호스트에 열지 않는다. Caddy로만 접근한다.
- Control API(`action=api`)는 Spring이 Basic 비밀(`yhs-backend` + `STREAMING_MEDIAMTX_API_SECRET`)과 요청 IP(허용 대역 `127.0.0.1/32`·`::1/128`·
  `10.251.0.0/24`)를 함께 확인한다([ST-D019](decisions.md#1-확정-결정) (4)). 호스트 요청도 Docker 게이트웨이 주소(`10.251.0.1`, 2026-12-10 실측)로 들어오므로
  IP 조건만으로는 서브넷 전체(Caddy 포함)가 통과한다. 공개 주소로 API가 새지 않는 근거는 비밀, 호스트 포트를 `127.0.0.1`에만 여는 것, Caddy가 `/v3`를 전달하지
  않는 것(smoke 3절)이다. Caddy에 전달 경로를 더할 때 이 전제를 다시 확인한다.
- 인증 요청 주소(`MTX_AUTHHTTPADDRESS`)에는 비밀이 들어 있다. MediaMTX는 Control API 설정 응답에서 user·pass를 `<redacted>`로, 인증 요청 실패 로그에서 pass를
  `***`로 가린다(2026-12-10 실측). `docker compose config` 출력에는 그대로 나오므로 화면·로그에 남기지 않는다.
- `/ca/root.crt`(루트 인증서 내려받기)와 POC 테스트 페이지(`poc/mediamtx-webrtc/web`)는 실기기 검증용으로만 Caddy가 직접 제공한다. MediaMTX로는 전달하지 않는다.
- Caddy의 Location 경로 정규식은 MediaMTX 1.21.4가 주는 세션 secret이 UUID(36자)라는 점에 기댄다. MediaMTX 버전을 올리면 smoke 7절로 다시 확인한다.
- Location의 마지막 값(세션 secret)은 그 세션을 끝낼 수 있는 자격증명이다. Caddy 접근 로그·오류 로그는 요청 URI의 이 값을 `<redacted>`로 가리고
  접근 로그의 응답 `Location` 헤더는 지운다(실제 요청·응답은 바꾸지 않는다). smoke 출력도 가린다. MediaMTX 로그에는 이 값이 남지 않는다(2026-12-07 확인).
- 송출은 송출 준비(`POST /api/v1/broadcasts/{id}/start`)나 재연결(`/reconnect`)이 준 1회용 자격증명을 WHIP `Authorization: Bearer`로 보내야 한다. MediaMTX는 Bearer 값을
  인증 요청 `token`으로 넘긴다(ffmpeg `-authorization`으로 2026-12-10 실측). 시청은 LIVE·INTERRUPTED 방송 경로만 허용한다([ST-D020](decisions.md#1-확정-결정)·[ST-D021](decisions.md#1-확정-결정)).
  POC 테스트 페이지(`poc/mediamtx-webrtc/web`)는 `Authorization`을 보내지 않으므로 인증 전환 뒤에는 송출에 쓸 수 없다. 실기기 송출은 ST-FE-07 화면 또는
  자격증명을 넣을 수 있는 클라이언트로 한다.
- 송출 시작·끊김은 Hook(`runOnAvailable`·`runOnUnavailable`)이 [publish-signal.sh](../../infrastructure/mediamtx/publish-signal.sh)로 Spring에 알린다
  ([ST-D026](decisions.md#1-확정-결정)). 주소와 비밀은 컨테이너 환경변수 `STREAMING_SIGNAL_URL`이다(`MTX_AUTHHTTPADDRESS`와 같은 비밀, 화면·로그에 남기지 않음).
  시도마다 시간 제한을 두고(값은 스크립트) 횟수를 다 쓰면 포기한다. Backend가 그보다 늦게 돌아오면 신호를 잃고 세션이 유효한 상태로 남는다(보완 [ST-D040](decisions.md#1-확정-결정), ST-W14). BusyBox wget은 HTTP 오류도 종료 코드 1이라 오류 메시지의 상태 코드로 4xx를 가린다.
  포기까지 걸리는 시간과 끊김을 감지하는 데 걸리는 시간의 실측값은 [regression-log.md](regression-log.md) 2026-12-11이다.
- 녹화: 모든 방송을 `RECORDING_ROOT`(컨테이너 `/recordings`)에 자동 녹화한다. 폴더가 없으면 컨테이너가 뜨지 않는다. 녹화를 멈출 때 Backend가 `live/<hex32>`와 이름이 같은 경로 설정을
  Control API로 더하고, 그 설정은 나머지 값을 `pathDefaults`에서 물려받는다. 그래서 공통 값은 `pathDefaults`에만 두고 정규식 경로에는 `source`만 둔다. 동작은 [recording module.md 2장](../recording/module.md#2-as-is)이다.
- Docker Desktop 4.34 이상은 Host Networking을 지원하지만 쓰지 않고 Bridge를 유지한다([ST-D009](decisions.md#1-확정-결정)).
- POC Compose(`poc/mediamtx-webrtc`)와 같은 호스트 포트를 쓰므로 동시에 띄우지 않는다.

## 2. 실행 방법

### 2.1 시작·종료

Git Bash, 저장소 루트 기준.

```bash
cp infrastructure/docker/streaming/.env.example infrastructure/docker/streaming/.env   # STREAMING_LAN_IP·비밀 세 개(openssl rand -hex 32)·RECORDING_ROOT를 채운다
docker compose -p yhs-streaming -f infrastructure/docker/streaming/compose.yml up -d
# Backend를 같은 비밀·BACKEND_PORT로 시작한다(backend/README.md 4장). 그다음:
bash infrastructure/docker/streaming/smoke.sh                                       # 자동 확인(2.2)
# 녹화가 없던 버전에서 올리거나 그 버전으로 되돌릴 때는 이 순서 대신 docs/recording/PROGRESS.md 3장을 따른다(RC-D039).
docker compose -p yhs-streaming -f infrastructure/docker/streaming/compose.yml logs -f mediamtx
curl -s -u "yhs-backend:$STREAMING_MEDIAMTX_API_SECRET" http://127.0.0.1:9997/v3/paths/list   # 송출 중인 경로(비밀은 셸 변수로, 기록에 남기지 않음)
docker compose -p yhs-streaming -f infrastructure/docker/streaming/compose.yml down  # 종료(Caddy 볼륨은 남아 루트 인증서 유지)
```

- 접속 주소: `https://<STREAMING_LAN_IP>:8443/`. 기기의 루트 인증서 설치·신뢰 확인은 [POC 문서](../testing/poc-mediamtx-webrtc.md) 5장과 같고 다운로드 파일 이름만
  `yhs-streaming-caddy-root.crt`다. 이 Compose의 Caddy 볼륨은 POC와 다르므로 루트 인증서도 POC와 다르다. 지문은 smoke 출력의 SHA-256으로 비교한다.
- 테스트 페이지는 POC 페이지(`poc/mediamtx-webrtc/web`)를 읽기 전용으로 쓴다. 기본 스트림 이름(`pc`·`mobile`)은 허용 경로가 아니므로 소문자 hex 32자 이름을
  넣는다(예: `0123456789abcdef0123456789abcdef`). 페이지의 이름 검사(`^[A-Za-z0-9_-]+$`)는 hex 32자를 받으므로 페이지는 고치지 않았다.
  시청 페이지는 `play.html?stream=<hex32>`로 이름을 넘길 수 있다.
- 다른 기기 접속 조건: PC Wi-Fi 프로필이 Public이면 방화벽이 LAN 수신을 막는다(POC 10장 문제 7의 원인). Private 프로필에 TCP 8443·UDP 8189만
  RemoteAddress LocalSubnet으로 허용한다. Android Chrome이 처음 열 때 `ERR_LOCAL_NETWORK_PERMISSION_MISSING`을 보이면 다시 연다(로컬 네트워크 접근 권한).
- Backend 시작 전 Control API 대상 확인([ST-D015](decisions.md#1-확정-결정)): 기동 LIVE 대사는 `streaming.mediamtx.api-base-url`(기본 `http://127.0.0.1:9997`)의
  "session not found" 404를 송출 종료로 보고 방송을 INTERRUPTED로 바꾼다. 이 URL이 실제 송출을 받는 MediaMTX가 아닌 다른 인스턴스(POC Compose, 다른 호스트 등)를
  가리키면 송출 중인 방송도 중단된다. Backend를 시작하기 전에 테스트 송출을 하나 띄우고, Backend에 설정한 URL로 그 경로가 송출 중인지 확인한다:
  `curl -s <api-base-url>/v3/paths/get/live/<hex32>`의 `"ready":true`와 `/v3/webrtc/sessions/list`에 `"state":"publish"` 세션이 있어야 한다. Control API가
  200으로 응답한다는 것만으로는 같은 인스턴스라고 판단하지 않는다. 확인 뒤 테스트 송출을 끝낸다. 앱은 기동 때 이 검사를 하지 않는다([ST-D017](decisions.md#1-확정-결정)).
  인증 전환 뒤에는 Control API 요청에 Basic 비밀이 필요하고, MediaMTX가 그 요청을 Spring에 물으므로 Backend가 없으면 위 확인은 401이 된다. 그래서
  Backend 시작 **전**에는 Compose 설정만 확인하고(비밀 세 개가 Backend와 같은 값: 녹화 Hook 비밀이 다르면 녹화가 완료 Hook 없이 주기 검사로만 등록되고, 인증 요청 비밀이 다르면 모든 요청 거부이고 기동 LIVE 대사도 UNKNOWN으로 재시도만 반복, Control API 비밀이 다르면 smoke 확인만 실패(대사는 Backend 값끼리 비교해 영향 없음), `BACKEND_PORT` 일치, `api-base-url`이 이 Compose의 `127.0.0.1:9997`),
  시작 **뒤**에 smoke로 인증 왕복(Control API 비밀 200)과 실제 송출 경로를 확인한다([ST-D024](decisions.md#1-확정-결정) (2)). 기동 대사가 시작 직후 대상을 조회하므로
  같은 포트에 다른 MediaMTX(POC Compose 등)가 떠 있지 않은지 시작 전에 `docker ps`로 확인한다.
  Streaming 대사([ST-D041](decisions.md#1-확정-결정))는 이전 주기가 끝나고 10초 뒤마다 같은 URL의 MediaMTX를 보고 DB에 없는 송출을 끊는다. 다른 Backend·DB가 쓰는 MediaMTX를 가리키면 그쪽의 정상 송출이 끊긴다.
- 화면 공유 선택창은 사용자 동작으로만 뜬다. 자동화 플래그(`--auto-select-desktop-capture-source`)로 고른 화면은 프레임이 오지 않고 화면 오디오가
  가짜 오디오로 바뀌었으므로 실제 검증에 쓰지 않는다([regression-log.md](regression-log.md) 2026-12-07).

### 2.2 자동 확인 범위 (`smoke.sh`)

실제 인증 설정과 실행 중인 Backend를 전제로 서버 구성·인증·공개 범위를 확인한다([ST-D024](decisions.md#1-확정-결정)). 브라우저·모바일 실기기 송출·시청은
확인하지 않는다(2.3). 결과는 PASS·FAIL·SKIP이고 FAIL이 없으면 종료 코드 0이다. SKIP은 성공에 넣지 않고 그 항목은 미검증으로 기록한다.
인증 요청 비밀은 Compose가 해석한 `MTX_AUTHHTTPADDRESS`에서, Control API 비밀은 셸 환경변수 또는 `.env`(Compose와 같은 따옴표·인라인 주석 규칙, 실행 없이 텍스트로만 해석)에서 읽고, Backend 포트는 `BACKEND_PORT`(기본 8080)다. 정상 송출 확인은 1회용 자격증명이 필요해
`SMOKE_PUBLISH_CREDENTIAL`(송출 준비 응답의 `publishCredential`)·`SMOKE_PUBLISH_PATH_ID`(그 방송의 경로 hex32)를 환경변수로 넘긴다. 없으면 7절 송출·종료가 SKIP이다. 실행마다 녹화가 없는 새 방송의 값을 쓴다.
호스트 HTTPS 포트를 바꿔 띄웠으면 `SMOKE_HTTPS_PORT`로 맞춘다. 비밀·자격증명·`Authorization`·인증 주소·Compose config 전체·ffmpeg 원본 로그는 출력하지 않는다. 송출 컨테이너의 ffmpeg 출력은 컨테이너 안에서 자격증명·Bearer 값을 가린 뒤 docker logs로 나간다(Location은 종료 확인에 쓰므로 남긴다).

모드는 셋이다. 인자가 없으면 아래 전체를 본다. `--preflight`는 MediaMTX를 바꾸기 전에 Backend만(3b~3d) 본다. `--closed`는 Caddy를 멈춘 채 1~4절(Caddy가 필요한 항목 제외)과 Compose 네트워크 안의 테스트 송출을 보고,
Caddy가 켜져 있거나 송출 자격증명이 없으면 실패한다. 각 모드가 보장하는 범위와 쓰는 순서는 [recording PROGRESS 3장](../recording/PROGRESS.md#3-배포-전-확인)이 원본이다.

1. 컨테이너·이미지 태그·로그 버전, MediaMTX 컨테이너의 `sh`·`wget`
2. MediaMTX 설정(Control API 비밀로 조회): `authMethod=http`, `authHTTPExclude` 없음, 인증 주소 형식과 비밀 가림, WebRTC만 켬, ICE, 허용 경로,
   `overridePublisher=false`, Hook 두 개 설정, 컨테이너의 `publish-signal.sh` 문법, 녹화 설정·녹화 Hook 두 개·`record-signal.sh` 문법·녹화 폴더 쓰기·UTC
3. Control API: 호스트 `127.0.0.1:9997` 비밀 있음 200(MediaMTX → Spring 인증 왕복 허용, 인증 요청 비밀 일치의 증거)·없음 401·틀림 401, 컨테이너 서브넷
   (caddy → mediamtx) 비밀 있음 허용, `<LAN IP>:9997` 연결 불가, Caddy 공개 주소로 `/v3/*` 미전달
   3b. Spring 인증 엔드포인트 직접: 인증 요청 비밀 없음·틀림·Control API 비밀 사용 401, 올바른 비밀 + 지원하지 않는 action 403, 방송이 아닌 경로 read 403,
   같은 경로 GET 401(전용 체인은 POST만)
   3c. Spring 송출 신호 엔드포인트 직접: 비밀 없음·틀림 401, 올바른 비밀 + 잘못된 연결 식별자 400, 모르는 연결 식별자 204
   3d. Spring 녹화 Hook 엔드포인트 직접: 비밀 없음·틀림 401, Streaming과 녹화 비밀을 서로 바꿔 쓰면 양쪽 모두 401, 모르는 이벤트 400, 방송이 아닌 경로 404
4. 포트: 8189/udp, 9997은 127.0.0.1, 8889 미공개
5. HTTPS: 내부 CA 체인 검증(IP SAN), 테스트 페이지, `/ca/root.crt`, `/ca/root.key` 404
6. Caddy 경로: 응답의 `Server: mediamtx` 헤더로 MediaMTX까지 갔는지 구분한다. WHIP/WHEP OPTIONS·POST, Location 세션 PATCH·DELETE는 전달(자격증명 없는
   OPTIONS·방송이 아닌 경로 WHEP는 MediaMTX가 401), 형식이 다른 이름·대문자·하위 경로·`/internal/**`(인증 엔드포인트, 대소문자 변형 포함)은 Caddy 404
7. WHIP 송출 인증: 자격증명 없는·틀린 WHIP 401 → (자격증명을 넘겼을 때) MediaMTX 이미지의 ffmpeg(8.1.3, WHIP muxer `-authorization`)로 테스트 영상·음성을
   Caddy 경유로 송출해 경로 ready 확인 → Control API 세션 id로 DELETE하면 404, WHIP 응답 Location으로 DELETE하면 200이고 경로가 내려가는지 확인 → 그 경로의 녹화 완료 Hook을 Backend가 받았는지 확인(두 녹화 폴더 일치). 다른 방송의 완료와 섞이지 않게 `record-signal.sh` 로그의 송출 경로 식별자로 가리고, 이미 녹화나 Hook 기록이 있는 경로면 송출하지 않고 FAIL이다.
   두 번째 송출 거부(ST-D008)는 같은 경로에 유효 자격증명을 둘 만들 수 없어 2절의 `overridePublisher=false`로만 확인한다

ffmpeg 테스트 송출은 같은 PC의 컨테이너에서 하므로 ICE 후보가 `127.0.0.1`·`prflx`로 잡힌다. LAN의 다른 기기 경로를 대신하지 않는다.

- 1절(대상 Compose `yhs-streaming` 확인)이 하나라도 실패하면 송출 테스트를 만들기 전에 멈춘다(같은 포트의 다른 구성에 송출하지 않음).
- 송출 경로·컨테이너는 실행마다 다르고, 컨테이너에는 실행 라벨 `yhs-streaming-smoke-run=<경로 hex>`를 붙인다. 종료·Ctrl+C·TERM 때 이 라벨로 정리하고,
  남은 컨테이너가 있으면 FAIL로 알린다. 한계: SIGKILL 등으로 정리가 실행되지 않으면 컨테이너는 120초 뒤 스스로 끝나고 지워진다. 그 전에는
  `docker ps -a --filter label=yhs-streaming-smoke-run`으로 찾아 지운다. 실행 잠금이나 별도 복구 장치는 두지 않는다.

### 2.3 수동 확인 (실기기)

결과는 [regression-log.md](regression-log.md)에 적는다. 2026-12-07 ST-W06 실측(Android 1대) 결과도 그곳에 있다. iOS Safari는 미검증이다.

- 모바일 카메라·마이크 송출, PC→모바일·모바일→PC 시청(ST-T033·T034, POC-05~08)
- 다른 기기에서 `http://<LAN IP>:9997` 접근 차단
- 옛 송출 세션의 경로 점유 시간([ST-D008](decisions.md#1-확정-결정)): 정상 종료(페이지의 송출 종료), 브라우저 강제 종료, 네트워크 단절(송출 기기 비행기 모드)마다
  송출을 끊은 시각부터 Control API의 경로가 `ready:false`가 되고 같은 경로의 새 송출이 성공할 때까지의 시간
- 방화벽 조건은 2.1 "다른 기기 접속 조건"을 따른다. 방화벽 전체를 끄지 않고 포트 포워딩을 하지 않는다

## 3. WHIP/WHEP 요청

같은 origin(`https://<LAN IP>:8443`)이라 CORS가 필요 없다. MediaMTX v1.21.4 기준이다.

| 단계 | 요청 | 응답 |
| --- | --- | --- |
| 송출 시작(WHIP) | `POST /live/<hex32>/whip`, `Content-Type: application/sdp`, `Authorization: Bearer <송출 자격증명>`, 본문 SDP offer | `201`, `Location: /live/<hex32>/whip/<세션 secret>`, 본문 SDP answer |
| 시청 시작(WHEP) | `POST /live/<hex32>/whep`(recvonly offer) | `201`, `Location: /live/<hex32>/whep/<세션 secret>` |
| 후보 추가(trickle ICE) | `PATCH <Location>`, `Content-Type: application/trickle-ice-sdpfrag` | 테스트 페이지는 쓰지 않음. Caddy는 전달한다 |
| 종료 | `DELETE <Location>` | `200` |
| 엔드포인트 확인 | `OPTIONS /live/<hex32>/whip` | 자격증명이 없으면 `401`(인증 전환 뒤, 2026-12-10 실측). 전환 전에는 `204` |
| 자격증명 없음·틀림·만료·재사용 송출 | `POST /live/<hex32>/whip` | `401`(MediaMTX, Spring 판정 거부. 거부 이유는 응답에 넣지 않음) |
| 방송이 아닌·LIVE·INTERRUPTED가 아닌 경로 시청 | `POST /live/<hex32>/whep` | `401`(MediaMTX, read 거부, [ST-D021](decisions.md#1-확정-결정)) |
| 송출 중인 경로에 새 송출 | `POST /live/<hex32>/whip` | 거부, MediaMTX 로그 `someone is already publishing`([ST-D008](decisions.md#1-확정-결정)). 인증 전환 뒤에는 같은 경로에 유효 자격증명이 하나뿐이라 먼저 인증에서 거부된다 |
| 허용하지 않은 경로 | `/live/smoke/whip`, 대문자 hex, 하위 경로 | `404`(Caddy, MediaMTX로 전달 안 함). MediaMTX 직접 호출이면 `400` |

- Location의 마지막 값은 Control API의 WebRTC 세션 `id`(인증 요청 `id`, paths `source.id`와 같은 값)와 다른 값이다. `id`만으로는 세션을 종료할 수 없다.
  서버 쪽에서 세션을 끊는 방법은 Control API `kick`이다(정식 경로는 [module.md](module.md) 1.4, 구현은 ST-W13).
- MediaMTX가 돌려주는 Location은 절대 경로라서 Caddy는 경로를 바꾸지 않고 그대로 전달한다.

## 4. 네트워크·TURN 판단 기준

TURN은 도입하지 않는다([ST-D005](decisions.md#1-확정-결정)). 외부망 실측(ST-FE-07) 결과로 다시 검토할 때 아래 기준을 쓴다.

- 서버에 공인 IP(또는 공인 IP로 가는 고정 포워딩)가 있고 8189/udp가 열려 있으면, 대부분의 클라이언트는 서버 host 후보로 직접 연결된다. 이때 TURN은 필요 없다.
- TURN이 필요한 경우: 클라이언트 망이 UDP를 막거나(일부 회사·학교망), 아웃바운드가 TCP 443만 허용될 때. MediaMTX `webrtcLocalTCPAddress`(TCP ICE)는 TURN 전에 검토할 대안이다.
- 판정 방법: 실측 기기에서 `chrome://webrtc-internals`의 선택된 후보 쌍(host·srflx·prflx·relay)과 ICE 실패 여부를 기록한다. 실패한 망 유형이 있을 때만 TURN을 다시 검토한다.
- 실패 원인은 시그널링(WHIP/WHEP HTTP)·ICE 후보(공인 주소 광고)·NAT·포트 포워딩·방화벽·실제 미디어 수신으로 나눠 확인하고, 연결 실패만으로 TURN 도입을 정하지 않는다([ST-D057](decisions.md#1-확정-결정) (5)).
- 실측 결과(2026-12-14, ST-FE-07): 가정용 공유기 포워딩(TCP 8443·UDP 8189)과 공인 IP 후보로 PC↔Android(LTE/5G) 양방향 송출·시청이 TURN 서버 없이 연결됐고 RTP 손실 0이었다. 지금 구성에서는 TURN을 도입하지 않는다. 판정은 위 판정 방법의 기기 쪽 선택 후보 쌍 대신 서버 쪽 지표(WHIP/WHEP 201, RTP 수신·손실, RTCP 수신)로 했다. 기기 쪽 후보 쌍은 기록하지 않았고(서버에는 Docker Desktop UDP 전달로 게이트웨이 주소만 보인다), UDP 차단 망은 시험하지 않았다. 근거는 [FE regression-log](../frontend/streaming/regression-log.md)·[regression-log](regression-log.md).
- LAN 실측 결과(같은 LAN의 다른 기기 ICE 연결)는 [regression-log.md](regression-log.md)에 적는다. 외부망 결과를 LAN 결과로 추정하지 않는다.

## 5. 실기기 HTTPS 실행 환경 (ST-W18)

실기기(Windows Chrome·Android Chrome)가 앱 전체(React 화면·Spring API·WHIP/WHEP)를 **하나의 HTTPS 출처**로 여는 실행 환경이다. 결정은
[ST-D052](decisions.md#1-확정-결정)(구성·허용 목록·차단·로그), [ST-D053](decisions.md#1-확정-결정)(외부망 공개 절차), [ST-D054](decisions.md#1-확정-결정)(검증 분담·iOS), [ST-D055](decisions.md#1-확정-결정)(외부망 실측 선결 조건 MB-U06), [ST-D056](decisions.md#1-확정-결정)(호스트 Caddy 방식·실제 클라이언트 IP 보존)이고
기대 결과는 [test-spec.md](test-spec.md) ST-T054~ST-T060이다. 1~4장의 구성(`compose.yml`·`Caddyfile`·`smoke.sh`)은 그대로 두고 그 위에 겹쳐 쓴다.

| 파일 | 역할 |
| --- | --- |
| `infrastructure/docker/streaming/compose.device.yml` | `compose.yml` override. Caddy 설정·`/srv`(=`frontend/dist`, 읽기 전용)·포트·서브넷, MediaMTX ICE 후보·UDP 포트·신뢰 프록시를 환경변수로 바꾼다 |
| `infrastructure/caddy/Caddyfile.device` | 허용 목록 라우팅(아래 순서)과 로그 가림. Admin API 꺼짐. 컨테이너·호스트 두 방식이 함께 쓰고 듣는 포트·업스트림·정적 파일·CA 경로만 `DEVICE_*` 환경변수로 바뀐다([ST-D056](decisions.md#1-확정-결정) (2)) |
| `infrastructure/docker/streaming/compose.device-host-caddy.yml` | 호스트 Caddy 방식 override(5.1.1): Caddy 컨테이너 제외, MediaMTX WHIP/WHEP를 `127.0.0.1`에만 공개, MediaMTX 신뢰 프록시는 이 네트워크 게이트웨이 /32 |
| `infrastructure/docker/streaming/host-caddy.sh` | 호스트 Caddy `start`·`stop`·`status`(버전 고정 확인, 포트 충돌 시 중단, 직접 실행한 프로세스만 종료) |
| `infrastructure/docker/streaming/smoke-device.sh` | 자동 확인(5.2). `DEVICE_CADDY_MODE=host`면 호스트 방식을 같은 검사로 본다 |
| `.env.example` 실기기 절 | `DEVICE_*` 변수 설명. 실제 값은 Git이 무시하는 별도 env 파일(예: `.env.device`)에 둔다 |

Caddy 판정 순서(이 설명이 원본이다. 앞에서 끝난 요청은 뒤로 가지 않는다): ① 경로 우회 표지(인코딩된 `.`·`/`·`\`·`%`, `;`, `//`, `.`·`..` 세그먼트) 404 →
② `/internal`·`/v3`·`/actuator`(대소문자 무관)와 `.`으로 시작하는 세그먼트 404 → ③ WHIP/WHEP와 Location 세션(3장 표) MediaMTX, 그 밖의 `/live/*` 404 →
④ `/api/*`·`/manage` 계열 Spring(OAuth 시작·콜백 포함)과 채팅 WebSocket `/ws/chat` 하나(정확히 일치, Upgrade 전달, [CH-D019](../chat/decisions.md#1-확정-결정)) → ⑤ `/ca/root.crt`는 `DEVICE_CA_DOWNLOAD=on`일 때만, 그 밖의 `/ca/*` 404 → ⑥ 나머지는 React dist,
없는 경로는 `index.html`(SPA fallback, `/assets/*` 밖은 `Cache-Control: no-store`). Caddy 데이터 디렉터리(CA 개인 키)는 `/srv` 밖 볼륨에만 있다.
Caddy 로그 수준은 기본(INFO)으로 둔다. reverse_proxy 핸들러 로그는 INFO에서도 응답을 전달하다 연결이 끊기면 요청 URI와 `Referer`를 남기므로 접근·오류 로그와 같은 필터로 가린다(smoke는 이 경우를 만들지 않는다). DEBUG는 다른 필드까지 남길 수 있어 쓰지 않는다.

### 5.1 시작·종료

Git Bash, 저장소 루트 기준. 기존 구성(`yhs-streaming`)이나 다른 작업의 Compose와 포트·서브넷이 겹치면 env 파일의 `DEVICE_*` 포트·`DEVICE_SUBNET`을 바꾼다.

```bash
(cd frontend && npm ci && npm run build)                       # dist를 만든다(Caddy를 띄우기 전). 실패하면 아래로 가지 않는다. 화면을 고쳐 다시 빌드할 때는 5.1.2를 따른다
cp infrastructure/docker/streaming/.env.example infrastructure/docker/streaming/.env.device   # 1~2절 값과 실기기 절 DEVICE_* 값을 채운다
docker compose -p yhs-streaming-device --env-file infrastructure/docker/streaming/.env.device \
  -f infrastructure/docker/streaming/compose.yml -f infrastructure/docker/streaming/compose.device.yml up -d
# Backend를 SERVER_ADDRESS=127.0.0.1과 아래 값으로 시작한다(backend/README.md 4장의 나머지 필수 값은 그대로):
#   BACKEND_PORT=<env 파일의 BACKEND_PORT>, 출처 값 네 개(STREAMING_MEDIA_PUBLIC_BASE_URL·MEMBER_OAUTH_PUBLIC_BASE_URL·
#   MEMBER_PASSWORD_RESET_LINK_BASE_URL·CHAT_WEBSOCKET_ALLOWED_ORIGINS)=https://<DEVICE_ORIGIN_HOST>:<DEVICE_HTTPS_PORT>,
#   STREAMING_MEDIAMTX_APIBASEURL=http://127.0.0.1:<DEVICE_API_PORT>, STREAMING_PUBLISH_APIALLOWEDNETWORKS=127.0.0.1/32,::1/128,<DEVICE_SUBNET>
DEVICE_ENV_FILE=.env.device bash infrastructure/docker/streaming/smoke-device.sh   # 자동 확인(5.2)
docker compose -p yhs-streaming-device --env-file infrastructure/docker/streaming/.env.device \
  -f infrastructure/docker/streaming/compose.yml -f infrastructure/docker/streaming/compose.device.yml down   # 종료(볼륨 유지 = 루트 CA 유지)
```

- 루트 CA 설치: env 파일에서 `DEVICE_CA_DOWNLOAD=on`으로 바꿔 `up -d`(Caddy 재생성) → 기기에서 `https://<출처>/ca/root.crt`를 받아 설치(경고 화면은
  이때 한 번만 넘기고 앱 검증에서는 넘기지 않는다, ST-D053 (5)) → 다시 `off`로 `up -d` → smoke로 404를 확인한다. 설치 절차는 [POC 문서](../testing/poc-mediamtx-webrtc.md) 5장과
  같고 파일 이름은 `yhs-streaming-device-caddy-root.crt`다. 이 프로젝트의 Caddy 볼륨은 기존 구성·POC와 달라 루트 CA도 다르다.
- 출처를 바꾸면(LAN IP 변경, 외부망 실측) env 파일과 Backend 출처 값 네 개를 함께 바꾸고 둘 다 다시 시작한다(ST-D052 (6), 채팅 허용 출처 CH-D015).
- 다른 기기 접속 조건은 2.1과 같다(Private 프로필, TCP `DEVICE_HTTPS_PORT`·UDP `DEVICE_WEBRTC_UDP_PORT`만 LocalSubnet 허용, 방화벽 전체를 끄지 않음).

#### 5.1.1 호스트 Caddy 방식 (Windows, 실제 클라이언트 IP 보존)

위 컨테이너 방식에서는 Docker Desktop 포트 공개가 출발지를 게이트웨이 주소로 바꿔 Spring 요청 제한이 모든 기기를 한 키로 센다([ST-D055](decisions.md#1-확정-결정)).
기기별 제한이 필요한 실측(ST-T059, 외부망 ST-T057, ST-FE-07)은 Caddy를 호스트 프로세스로 띄우는 이 방식으로 한다([ST-D056](decisions.md#1-확정-결정)).
컨테이너 방식과 같은 호스트 포트를 쓰므로 둘을 동시에 띄우지 않는다.

```bash
# 0) Caddy v2.11.9 Windows 실행 파일: 공식 릴리스 zip을 받아 같은 릴리스의 checksums.txt(SHA-512)로 확인한다. PATH에 넣지 않고 CADDY_BIN으로 지정한다
export CADDY_BIN=<caddy.exe 경로>
docker compose -p yhs-streaming-device-host --env-file infrastructure/docker/streaming/.env.device \
  -f infrastructure/docker/streaming/compose.yml -f infrastructure/docker/streaming/compose.device.yml \
  -f infrastructure/docker/streaming/compose.device-host-caddy.yml up -d     # mediamtx만 뜬다(8889는 127.0.0.1:<DEVICE_MEDIAMTX_HTTP_PORT>)
# Backend는 5.1과 같고 다음만 더한다: MEMBER_CLIENTIP_TRUSTEDPROXIES=127.0.0.1/32,::1/128,
#   STREAMING_PUBLISH_APIALLOWEDNETWORKS에 <DEVICE_HOST_SUBNET>(기본 10.246.0.0/24)
DEVICE_ENV_FILE=.env.device bash infrastructure/docker/streaming/host-caddy.sh start
DEVICE_CADDY_MODE=host DEVICE_ENV_FILE=.env.device bash infrastructure/docker/streaming/smoke-device.sh
DEVICE_ENV_FILE=.env.device bash infrastructure/docker/streaming/host-caddy.sh stop   # Caddy 종료(CA 데이터는 남는다)
docker compose -p yhs-streaming-device-host --env-file infrastructure/docker/streaming/.env.device \
  -f infrastructure/docker/streaming/compose.yml -f infrastructure/docker/streaming/compose.device.yml \
  -f infrastructure/docker/streaming/compose.device-host-caddy.yml stop      # MediaMTX 종료(컨테이너·볼륨 유지, 지울 때만 down)
```

- `host-caddy.sh`는 env 파일을 Compose가 해석한 값(`config --environment`, 인라인 주석·따옴표·`${…}` 보간이 `up`과 같음)에서 `DEVICE_ORIGIN_HOST`·`DEVICE_HTTPS_PORT`·`DEVICE_CA_DOWNLOAD`·`BACKEND_PORT`·`DEVICE_MEDIAMTX_HTTP_PORT`만 쓴다(`config --environment`가 필요하다. Docker Compose v5.5.1에서 확인). env 파일을 source하지 않고, 비밀은 Caddy에 넘기거나 출력하지 않는다.
  포트를 이미 쓰고 있으면 기존 프로세스를 끄지 않고 멈추고, `stop`은 PID 파일의 프로세스가 직접 실행한 caddy(실행 파일 경로·시작 시각 일치)일 때만 끝낸다.
- 루트 CA 설치: `start`는 이미 실행 중이면 거부하고 설정은 시작할 때만 읽으므로 값을 바꿀 때마다 먼저 `stop`한다. `stop` → env 파일 `DEVICE_CA_DOWNLOAD=on` →
  `start` → 기기에서 `https://<출처>/ca/root.crt`를 받아 설치(경고는 이때 한 번만 넘김) → `stop` → `off` → `start` → `/ca/root.crt`가 404인지 확인(smoke 5절).
  PC에서 `root.crt`를 직접 옮겨도 된다(같은 폴더의 `*.key`는 옮기지 않는다). CA 데이터는 그대로 남아 이미 설치한 기기에는 다시 설치하지 않는다.
- Windows가 `caddy.exe`의 방화벽 허용을 물으면 취소한다. 접근은 위 포트 규칙으로만 연다.
- Spring의 신뢰 대역은 루프백만이고 forward-headers는 쓰지 않는다. 신뢰 경계와 그 한계는 5.4다.

#### 5.1.2 화면 다시 빌드

`npm run build`는 Caddy가 제공하는 `frontend/dist`에 먼저 쓰고 마지막에 `checkDist`로 검사한다. Caddy를 켠 채 빌드하면 검사에 걸릴 파일(가안 표지, 시크릿 키 형식의 값)도
이미 요청할 수 있고, 검사가 실패해도 파일은 남는다. 그래서 두 방식 모두 Caddy를 멈추고 빌드하고, 종료 코드가 0일 때만 다시 켠다.

앞 단계가 실패하면 다음 단계로 가지 않게 `&&`로 잇는다. 나눠서 실행하지 않는다.

컨테이너 방식:

```bash
docker compose -p yhs-streaming-device --env-file infrastructure/docker/streaming/.env.device \
  -f infrastructure/docker/streaming/compose.yml -f infrastructure/docker/streaming/compose.device.yml stop caddy \
  && (cd frontend && npm run build) \
  && docker compose -p yhs-streaming-device --env-file infrastructure/docker/streaming/.env.device \
  -f infrastructure/docker/streaming/compose.yml -f infrastructure/docker/streaming/compose.device.yml start caddy
```

호스트 방식(`CADDY_BIN`은 5.1.1의 0)과 같다. 새 셸이면 다시 지정한다):

```bash
export CADDY_BIN=<caddy.exe 경로>
DEVICE_ENV_FILE=.env.device bash infrastructure/docker/streaming/host-caddy.sh stop \
  && (cd frontend && npm run build) \
  && DEVICE_ENV_FILE=.env.device bash infrastructure/docker/streaming/host-caddy.sh start
```

- 빌드가 실패하면 Caddy를 켜지 않는다. 원인을 고쳐 다시 빌드해 통과한 뒤에 켠다. 시크릿 키가 나왔으면 그 키를 폐기하고 새로 발급한다.
- 멈춘 동안에는 이 출처의 API·WHIP/WHEP도 끊긴다. 다시 켠 뒤 화면은 새로고침으로 반영된다(`no-store`).
- 이 절차는 실기기 확인용이다. 멈추지 않고 바꾸는 방식(별도 디렉터리 빌드·검사 뒤 교체)은 배포 단계에서 정한다([FE-U01](../frontend/decisions.md#2-미결)).

### 5.2 자동 확인 범위 (`smoke-device.sh`)

실행 중인 이 스택·Backend·빌드한 dist를 전제로 한다. 결과는 PASS·FAIL·SKIP이고 SKIP은 성공에 넣지 않는다. 비밀·쿠키·OTP·Compose config 전체를 출력하지 않는다.

1. 내부 CA로 인증서 체인·출처 주소 검증(`-k` 없음. Windows curl은 내부 CA에 폐기 목록이 없어 `--ssl-no-revoke`만 쓴다)
2. React 직접 URL·새로고침(여러 화면 경로와 없는 경로가 `index.html`·`no-store`), 해시 자원은 파일 본문
3. Spring 전달: CSRF 204와 `XSRF-TOKEN`, `/manage` 계열 302 `/login`(같은 출처, `http://` 절대 URL이면 FAIL → ST-D052 (6) 재논의), OAuth 시작·콜백
4. MediaMTX 전달: WHIP OPTIONS, 자격증명 없음·틀림 401, Location PATCH·DELETE, 허용하지 않은 `/live/*` 404
5. 차단: 위 ②의 경로를 대소문자·URL 인코딩(`%2e`·`%2f`·`%5c`·이중 인코딩)·정규화(`..`·`//`·`./`·`;`) 변형으로 보내 Caddy 404이고 `index.html`·Spring·MediaMTX
   응답이 아닌지, 데이터 디렉터리·소스 이름 경로에 원본 내용이 없는지, `/ca/root.crt`가 `DEVICE_CA_DOWNLOAD`대로인지(기본 404)
6. 같은 PC에서 LAN IP의 내부 포트(2019·8889·Control API·DB·Redis·Mailpit·Spring, `SMOKE_INTERNAL_PORTS`)에 연결되지 않음. 대조군은 HTTPS 포트.
   **설정 근거**이며 다른 기기·외부망에서 본 **실측 근거**가 아니다(5.3)
7. Caddy 로그: 가짜 Bearer·쿠키·요청 주소와 `Referer`의 쿼리 값(결제 성공 Redirect의 `paymentKey`, [FE-D241](../frontend/donation/decisions.md#1-확정-결정))·Location 세션 값이 접근 로그와 upstream 장애 오류 로그(이 스택의 mediamtx를 잠시 멈춰 502를 만든다)에 없고
   응답 Location 헤더가 없음
8. (`SMOKE_MAILPIT_URL`이 있을 때) 테스트 계정 두 개(A·B) 가입(Backend는 HIBP 스텁 필요)·로그인·OTP → A의 `PATCH /api/v1/members/me`가 `X-XSRF-TOKEN` 없이 403,
   있으면 200 → A 방송의 송출 준비 `publishUrl`이 같은 출처인지, B가 A 방송 송출 준비를 하면 4xx(자격증명 없음), B 자기 방송의 자격증명으로 A 경로에
   WHIP를 보내면 401(다른 회원 방송 송출 거부, ST-T056). 계정·방송은 지우지 않으므로 실측 전용 DB에서만 실행한다

### 5.3 수동 확인 (실기기)

결과는 [regression-log.md](regression-log.md)에 적고, 같은 PC의 자동 확인(설정 근거)과 다른 기기에서 본 결과(실측 근거)를 나눠 적는다.

- LAN(ST-T054·ST-T056): Windows Chrome과 Android Chrome에서 경고 없는 HTTPS·`window.isSecureContext`, 로그인·OTP, `/manage` 리다이렉트, 직접 URL·새로고침,
  PC 송출 → Android 시청 1회, 비인가 송출 거부. 다른 기기에서 내부 포트 직접 접근 차단
- 외부망(ST-T057): **사용자의 별도 승인 뒤에만** 한다. 사전 확인(CGNAT·이중 NAT·공유기 관리 권한·포트 충돌)부터 원복까지 순서와 조건은 [ST-D053](decisions.md#1-확정-결정)이다. 포트를 열기 전에 확인할 선결 조건(MB-U06 결정([MB-D050~MB-D052](../member/decisions.md#1-확정-결정))과 #140 완료 조건)은 [ST-D055](decisions.md#1-확정-결정)다.
  공인 IP는 env 파일(`DEVICE_ORIGIN_HOST`·`DEVICE_ICE_HOSTS`)과 Backend 출처 URL에만 넣고 저장소·Issue·regression-log에는 적지 않는다.
  선결 조건을 충족한 뒤에는 호스트 Caddy 방식(5.1.1)으로 한다([ST-D056](decisions.md#1-확정-결정) (7)).
- 실제 클라이언트 IP(ST-T059): 호스트 Caddy 방식에서 PC·Android가 틀린 로그인을 한 번씩 보내고 Caddy 접근 로그 `remote_ip`와 Redis `ratelimit:login:*` 키가
  기기마다 다른지, 위조 `X-Forwarded-For`를 넣은 요청이 다른 키를 만들거나 다른 기기 키를 올리지 않는지 본다. 주소 원문은 기록하지 않는다.
- iOS Safari는 필수에서 제외하고 미검증으로 적는다([ST-D054](decisions.md#1-확정-결정)).

### 5.4 실측 환경 신뢰 경계·CA 수명주기

- Spring은 `SERVER_ADDRESS=127.0.0.1`로 듣고 member 신뢰 대역은 `127.0.0.1/32`·`::1/128`만이다([ST-D056](decisions.md#1-확정-결정) (5)). 호스트 Caddy는 받은
  `X-Forwarded-For`를 믿지 않고(trusted_proxies 없음) 직접 연결한 주소로 바꿔 보낸다.
- 루프백 신뢰는 Caddy 프로세스를 인증하지 않는다. 이 PC의 다른 프로세스와 Docker Desktop이 루프백으로 넘기는 컨테이너 연결도 신뢰된다. 실측 환경에서만
  받아들이고 운영에는 그대로 쓰지 않는다(ST-D056 (6), 운영은 [MB-U12](../member/decisions.md#2-미결)).
- 환경 분리(ST-T060): 호스트 방식은 프로젝트 이름 `yhs-streaming-device-host`, 네트워크 `DEVICE_HOST_SUBNET`(기본 10.246.0.0/24)을 쓰고, 실행·종료는 이 프로젝트와
  `host-caddy.sh`가 띄운 프로세스만 다룬다. 다른 작업과 병렬로 띄울 때는 env 파일의 포트·대역을 바꾸고 `-p`·`DEVICE_PROJECT`를 맞춘다.
- 실행 파일과 CA 데이터는 수명이 다르다. `caddy.exe`는 다시 받아 체크섬으로 확인할 수 있는 일회용이다. CA 데이터(루트·중간 인증서와 **개인 키**)는
  `DEVICE_CADDY_HOME`(기본 `~/.yhs-streaming-device-caddy`, 상대 경로는 호출한 폴더 기준. 저장소 안이거나 경로에 공백이 있으면 `host-caddy.sh`가 거부한다. 이 경로는 `Caddyfile.device`의 `{$…}` 환경변수 치환으로 `root`·CA 경로에 들어가는데, 치환된 값이 공백에서 지시어 인자로 나뉘기 때문이다)에 남고 기기에 설치한 루트 CA와 짝이므로 지우지 않는다. 외부망 실측(ST-T057)·
  ST-FE-07은 이 CA를 다시 쓴다. 지우거나 옮기면 기기에 새 루트 CA를 다시 설치해야 한다. 컨테이너 방식 CA(Compose 볼륨)는 이와 다른 CA다.
