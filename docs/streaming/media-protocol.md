# streaming — media-protocol

WHIP/WHEP 미디어 프로토콜과 MediaMTX 인프라 실행에 관한 기술 문서다([ST-D010](decisions.md#1-확정-결정)). REST API 계약은 Spec([module.md](module.md) 1.5)이
원본이고 여기서 반복하지 않는다. 결정은 [decisions.md](decisions.md), 실행 결과는 [regression-log.md](regression-log.md)가 원본이다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 구성

같은 LAN 개발·검증 전용 구성이다. 송출 인증(ST-W09) 전에는 인터넷에 공개하지 않고 공유기 포트 포워딩을 하지 않는다([ST-D005](decisions.md#1-확정-결정)).

```
 PC/모바일 브라우저 (같은 LAN)
   │ ① HTTPS 페이지 + WHIP/WHEP 시그널링            https://<STREAMING_LAN_IP>:8443
   ▼
 Caddy (tls internal) ── /live/<hex32>/(whip|whep)[/<세션>] ──▶ MediaMTX :8889 (Docker 네트워크 안)
   │                     /internal/**, 그 밖의 /live/* → 404 (전달 안 함)

 PC/모바일 브라우저
   │ ② WebRTC 미디어 (ICE/UDP) ─ Caddy를 거치지 않음 ─▶ <STREAMING_LAN_IP>:8189/udp ▶ MediaMTX

 호스트 localhost ── 127.0.0.1:9997 ──▶ MediaMTX Control API (LAN에서 접근 불가)
 Spring Boot(호스트 실행) ── Control API·Hook 연동은 ST-W08·ST-W10
```

| 파일 | 내용 |
| --- | --- |
| [compose.yml](../../infrastructure/docker/streaming/compose.yml) | 프로젝트 `yhs-streaming`. MediaMTX `bluenviron/mediamtx:1.21.4-ffmpeg`([ST-D006](decisions.md#1-확정-결정)), Caddy `caddy:2.11.9-alpine`, Bridge 서브넷 `10.251.0.0/24`([ST-D009](decisions.md#1-확정-결정)) |
| [mediamtx.yml](../../infrastructure/mediamtx/mediamtx.yml) | WebRTC만 켬, ICE(`webrtcIPsFromInterfaces: false`, ICE 서버 없음), 경로 `~^live/[a-f0-9]{32}$`([ST-D007](decisions.md#1-확정-결정)), `overridePublisher: false`([ST-D008](decisions.md#1-확정-결정)), Control API 권한은 localhost·서브넷 |
| [Caddyfile](../../infrastructure/caddy/Caddyfile) | `tls internal` HTTPS 8443, 공개 경로 제한, `/ca/root.crt`, 테스트 페이지 |
| [.env.example](../../infrastructure/docker/streaming/.env.example) | `STREAMING_LAN_IP`. 복사한 `.env`는 커밋하지 않는다 |
| [smoke.sh](../../infrastructure/docker/streaming/smoke.sh) | 자동 확인(2.2) |

| 호스트 포트 | 바인딩 | 용도 |
| --- | --- | --- |
| 8443/tcp | 모든 인터페이스 | Caddy HTTPS(테스트 페이지, WHIP/WHEP) |
| 8189/udp | 모든 인터페이스 | WebRTC 미디어(ICE) |
| 9997/tcp | `127.0.0.1` | MediaMTX Control API |

- WHIP/WHEP HTTP(8889)는 호스트에 열지 않는다. Caddy로만 접근한다.
- Control API 권한(`authInternalUsers`의 `api`)은 실제로 컨테이너 서브넷 전체(Caddy 포함)에 열린다. 호스트 요청도 Docker 게이트웨이 주소로
  들어오기 때문이다. 공개 주소로 API가 새지 않는 근거는 호스트 포트를 `127.0.0.1`에만 여는 것과 Caddy가 `/v3`를 전달하지 않는 것(smoke 3절)이다.
  Caddy에 전달 경로를 더할 때 이 전제를 다시 확인한다.
- `/ca/root.crt`(루트 인증서 내려받기)와 POC 테스트 페이지(`poc/mediamtx-webrtc/web`)는 실기기 검증용으로만 Caddy가 직접 제공한다. MediaMTX로는 전달하지 않는다.
- Caddy의 Location 경로 정규식은 MediaMTX 1.21.4가 주는 세션 secret이 UUID(36자)라는 점에 기댄다. MediaMTX 버전을 올리면 smoke 7절로 다시 확인한다.
- Location의 마지막 값(세션 secret)은 그 세션을 끝낼 수 있는 자격증명이다. Caddy 접근 로그·오류 로그는 요청 URI의 이 값을 `<redacted>`로 가리고
  접근 로그의 응답 `Location` 헤더는 지운다(실제 요청·응답은 바꾸지 않는다). smoke 출력도 가린다. MediaMTX 로그에는 이 값이 남지 않는다(2026-12-07 확인).
- 송출·시청 권한은 아직 누구에게나 열려 있다(internal `any`). 외부 HTTP 인증으로의 교체는 [ST-U01](decisions.md#2-미결)(ST-W09)이다.
- Hook(`runOnAvailable`·`runOnUnavailable`)은 설정하지 않았다. 설정과 수신 API는 ST-W10이다([ST-D006](decisions.md#1-확정-결정)).
- Docker Desktop 4.34 이상은 Host Networking을 지원하지만 쓰지 않고 Bridge를 유지한다([ST-D009](decisions.md#1-확정-결정)).
- POC Compose(`poc/mediamtx-webrtc`)와 같은 호스트 포트를 쓰므로 동시에 띄우지 않는다.

## 2. 실행 방법

### 2.1 시작·종료

Git Bash, 저장소 루트 기준.

```bash
cp infrastructure/docker/streaming/.env.example infrastructure/docker/streaming/.env   # STREAMING_LAN_IP를 이 PC의 LAN IP로 바꾼다
docker compose -p yhs-streaming -f infrastructure/docker/streaming/compose.yml up -d
bash infrastructure/docker/streaming/smoke.sh                                       # 자동 확인
docker compose -p yhs-streaming -f infrastructure/docker/streaming/compose.yml logs -f mediamtx
curl -s http://127.0.0.1:9997/v3/paths/list                                          # 송출 중인 경로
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
- 화면 공유 선택창은 사용자 동작으로만 뜬다. 자동화 플래그(`--auto-select-desktop-capture-source`)로 고른 화면은 프레임이 오지 않고 화면 오디오가
  가짜 오디오로 바뀌었으므로 실제 검증에 쓰지 않는다([regression-log.md](regression-log.md) 2026-12-07).

### 2.2 자동 확인 범위 (`smoke.sh`)

서버 구성과 공개 범위만 확인한다. 브라우저·모바일 실기기 송출·시청은 확인하지 않는다(2.3).

1. 컨테이너·이미지 태그·로그 버전, MediaMTX 컨테이너의 `sh`·`wget`
2. MediaMTX 설정: WebRTC만 켬, ICE, 허용 경로, `overridePublisher=false`, Hook 미설정
3. Control API: 호스트 `127.0.0.1:9997` 허용, 컨테이너 서브넷(caddy → mediamtx) 허용, `<LAN IP>:9997` 연결 불가, Caddy 공개 주소로 `/v3/*` 미전달
4. 포트: 8189/udp, 9997은 127.0.0.1, 8889 미공개
5. HTTPS: 내부 CA 체인 검증(IP SAN), 테스트 페이지, `/ca/root.crt`, `/ca/root.key` 404
6. Caddy 경로: 응답의 `Server: mediamtx` 헤더로 MediaMTX까지 갔는지 구분한다. WHIP/WHEP OPTIONS·POST, Location 세션 PATCH·DELETE는 전달,
   형식이 다른 이름·대문자·하위 경로·`/internal/**`(대소문자 변형 포함)은 Caddy 404
7. 실제 WHIP 세션: MediaMTX 이미지의 ffmpeg(8.1.3, WHIP muxer)로 테스트 영상·음성을 Caddy 경유로 송출해 경로 ready 확인 → 두 번째 송출이 거부되고 기존 세션이
   유지되는지 → Control API 세션 id로 DELETE하면 404, WHIP 응답 Location으로 DELETE하면 200이고 경로가 내려가는지 확인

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
| 송출 시작(WHIP) | `POST /live/<hex32>/whip`, `Content-Type: application/sdp`, 본문 SDP offer | `201`, `Location: /live/<hex32>/whip/<세션 secret>`, 본문 SDP answer |
| 시청 시작(WHEP) | `POST /live/<hex32>/whep`(recvonly offer) | `201`, `Location: /live/<hex32>/whep/<세션 secret>` |
| 후보 추가(trickle ICE) | `PATCH <Location>`, `Content-Type: application/trickle-ice-sdpfrag` | 테스트 페이지는 쓰지 않음. Caddy는 전달한다 |
| 종료 | `DELETE <Location>` | `200` |
| 엔드포인트 확인 | `OPTIONS /live/<hex32>/whip` | `204` |
| 송출 없는 경로 시청 | `POST /live/<hex32>/whep` | `404`(MediaMTX) |
| 송출 중인 경로에 새 송출 | `POST /live/<hex32>/whip` | 거부, MediaMTX 로그 `someone is already publishing`([ST-D008](decisions.md#1-확정-결정)) |
| 허용하지 않은 경로 | `/live/smoke/whip`, 대문자 hex, 하위 경로 | `404`(Caddy, MediaMTX로 전달 안 함). MediaMTX 직접 호출이면 `400` |

- Location의 마지막 값은 Control API의 WebRTC 세션 `id`(인증 요청 `id`, paths `source.id`와 같은 값)와 다른 값이다. `id`만으로는 세션을 종료할 수 없다.
  서버 쪽에서 세션을 끊는 방법은 Control API `kick`이다(정식 경로는 [module.md](module.md) 1.4, 구현은 ST-W08).
- MediaMTX가 돌려주는 Location은 절대 경로라서 Caddy는 경로를 바꾸지 않고 그대로 전달한다.

## 4. 네트워크·TURN 판단 기준

TURN은 도입하지 않는다([ST-D005](decisions.md#1-확정-결정)). 외부망 실측(ST-FE-07) 결과로 다시 검토할 때 아래 기준을 쓴다.

- 서버에 공인 IP(또는 공인 IP로 가는 고정 포워딩)가 있고 8189/udp가 열려 있으면, 대부분의 클라이언트는 서버 host 후보로 직접 연결된다. 이때 TURN은 필요 없다.
- TURN이 필요한 경우: 클라이언트 망이 UDP를 막거나(일부 회사·학교망), 아웃바운드가 TCP 443만 허용될 때. MediaMTX `webrtcLocalTCPAddress`(TCP ICE)는 TURN 전에 검토할 대안이다.
- 판정 방법: 실측 기기에서 `chrome://webrtc-internals`의 선택된 후보 쌍(host·srflx·prflx·relay)과 ICE 실패 여부를 기록한다. 실패한 망 유형이 있을 때만 TURN을 다시 검토한다.
- LAN 실측 결과(같은 LAN의 다른 기기 ICE 연결)는 [regression-log.md](regression-log.md)에 적는다. 외부망 결과를 LAN 결과로 추정하지 않는다.
