# streaming — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

설계 원문은 [source-plan.md](source-plan.md) 1~7장이고, 아래는 확정 결정으로 바뀌거나 보완된 요지다. 미결([decisions.md](decisions.md) 2장)에 달린 부분은
"후보(원문)"로 표시하며 확정 설계가 아니다([ST-D002](decisions.md#1-확정-결정)). 그 부분은 결정 시점의 Issue에서 확정한다.

### 1.1 책임과 경계

- 책임: 송출 세션, Publish 자격증명, MediaMTX 연결 제어, 실제 송출 상태 감지(원문 6장). 방송 메타데이터와 방송 비즈니스 상태의 최종 결정은
  broadcast 소유다. 녹화 메타데이터는 recording, 채팅 접속자 수는 chat 소유다.
- 경로: 제어는 브라우저 → Spring Boot(streaming) → broadcast 공개 계약, 미디어는 방송자 브라우저 → MediaMTX → 시청자 브라우저다. 영상·음성은
  Spring Boot를 거치지 않는다(원문 4.6).
- 계층: `in`(REST Controller·Spec, MediaMTX 요청 진입점) → `app`(UseCase·조회, broadcast 대사 포트 구현) → `domain`(송출 세션) ← `out`(JPA Repository,
  MediaMTX Client). 모듈 경계·패키지 규칙은 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙). 원문 6장의 클래스 목록은 후보(원문)다.
- 의존: streaming → broadcast(`broadcast.app.api`)·global. member는 인증 주체(global `@CurrentMember`)로만 쓰고, 회원 상태 판정은 broadcast 계약이 한다
  ([BC-D007](../broadcast/decisions.md#1-확정-결정)·[BC-D011](../broadcast/decisions.md#1-확정-결정)). 단일 인스턴스 배포를 전제한다([G-D016](../policy.md#3-공통-결정-이력)).
- 데이터 접근은 JPA이고 MyBatis는 필요가 측정될 때만 들인다(원문 11.2, [README 6장](../../backend/README.md#6-의존성-도입-계획-q3)).

### 1.2 broadcast 계약 재사용 (확정)

broadcast가 구현한 판정을 streaming에서 다시 만들지 않는다([ST-D004](decisions.md#1-확정-결정)). 계약 표는 [broadcast module.md 3장](../broadcast/module.md#3-공개-api).

| 원문 요구 | 확정 처리 | 근거 |
| --- | --- | --- |
| 송출 준비·재연결의 소유권·READY·마감 검증(S-05·S-08) | 송출 허용 조회 `checkPublishAllowance`가 ALLOWED여도 READY와 마감 전 INTERRUPTED를 구분하지 않으므로, 상태·소유 조회 `findStatus`의 `status`로 경로별 상태를 함께 확인한다: 송출 준비(`/start`)는 READY만, 재연결(`/reconnect`)은 마감 전 INTERRUPTED만 진행하고, 그 밖의 상태(예: READY 방송의 재연결)는 세션·자격증명을 만들지 않고 거부한다. 180초를 streaming에서 정의하지 않고 받은 `reconnectDeadlineAt`만 쓴다. 조회 결과는 전이를 보장하지 않으며 송출 확인 명령이 다시 판정한다 | BC-D010, BC-D011, BC-D054, BC-D055, BC-D056 |
| 새 Publish마다 권한 확인(5.1) | 새 Publish 시도마다 송출 허용 조회를 다시 한다. 확인 방식은 [ST-U01](decisions.md#2-미결)(원문 5.1은 MediaMTX 외부 HTTP 인증) | BC-D011 |
| LIVE 확정(S-05)·재연결 복구(S-08) | 실제 송출 확인 뒤 송출 확인 명령 `confirmPublish`. INTERRUPTED면 재연결로 판정되고 이전에 쓴 세션은 거부된다 | BC-D054, BC-D059 |
| 비정상 중단(S-07) | 비정상 중단 명령 `interrupt`. 현재 세션의 LIVE만 바뀌고 오래된 신호는 무시된다 | BC-D054 |
| 명시적 종료(S-09) | 종료 명령 `end`로 ENDED를 **먼저 커밋**하고, 그 뒤 streaming이 자격증명 폐기·실제 송출 종료를 한다. 원문 S-09의 순서(차단 먼저)는 따르지 않는다 | BC-D008, BC-D060 |
| 마감 경과 자동 종료·기동 LIVE 대사(S-11·4.6) | broadcast가 한다. streaming은 대사 포트 `ActiveStreamLookup`을 구현하고, ENDED가 된 방송의 남은 송출 차단을 맡는다 | BC-D062~BC-D067, ST-U04 |
| 전이 명령 호출 조건 | 호출자 트랜잭션 밖에서만 부른다(streaming의 세션 쓰기와 broadcast 전이는 서로 다른 트랜잭션). 결과 enum으로 업무 결과를, 시스템 예외는 예외로 받는다 | BC-D050, BC-D052, BC-D053 |
| 상태 이벤트(7장) | broadcast가 전이 커밋 뒤 발행한다. 실제 미디어 차단을 이벤트 전달에만 의존하지 않는다 | G-D019, BC-D058, BC-D061 |

### 1.3 흐름

확정 순서만 적는다. 신호를 받는 수단·재시도·대사 세부는 미결이다.

- 송출 준비(ST-W09): 인증 → 송출 허용 조회·READY 확인 → 송출 세션 생성 → 단기 자격증명 발급 → 응답. 이 단계에서 방송 상태는 바뀌지 않는다(원문 S-05).
- 최초 시작(ST-W09·ST-W10): 브라우저 WHIP → Publish 인증(송출 허용 재확인, 방식은 [ST-U01](decisions.md#2-미결)) → 실제 송출 시작 감지(Hook 내부 HTTP, [ST-D006](decisions.md#1-확정-결정)) → 세션 식별 → 송출 확인 명령 → LIVE.
- 비정상 중단(ST-W10): 실제 송출 끊김 감지 → 현재 세션 확인 → 비정상 중단 명령 → INTERRUPTED(마감은 broadcast가 저장).
- 재연결(ST-W12): 재연결 요청 → 송출 허용 조회(INTERRUPTED·마감 전) → 새 송출 세션·새 자격증명 → 새 WHIP → 실제 송출 확인 → 송출 확인 명령(재연결 판정) → LIVE.
- 명시적 종료(ST-W13): 종료 요청 → 종료 명령(ENDED 커밋) → 자격증명 폐기 → MediaMTX 연결 종료 → 종료 확인. 실패는 재시도·대사([ST-U04](decisions.md#2-미결)).
- 대사(ST-W14): 세션 DB와 MediaMTX 실제 상태를 비교해 보정한다. 실행 시점·주기는 [ST-U11](decisions.md#2-미결).
- 순서 역전·유실·재시도는 [ST-U02](decisions.md#2-미결)에서 정한다.

### 1.4 MediaMTX 연동 전제 (v1.21.4 기술 사실)

POC 기준 버전 `bluenviron/mediamtx:1.21.4`의 원본 소스·공식 문서에서 확인한 사실이다. 사용 방식의 채택은 괄호 안 미결에서 정한다.

- 외부 HTTP 인증은 publish·read 시도마다 호출되고, 본문은 `ip, user, password, token, action, path, protocol, id, query, userAgent`, 2xx면 허용이다.
  WHIP·WHEP 페이지 요청에서는 `id` 없이도 호출된다([ST-U01](decisions.md#2-미결)·[ST-U07](decisions.md#2-미결)·[ST-U10](decisions.md#2-미결)).
- WHIP `Authorization: Bearer` 값에 콜론이 하나 있으면 user·pass로 나뉜다. WebRTC에서 쿼리의 `token`은 토큰으로 뽑히지 않고 `query`로 그대로 전달된다([ST-U09](decisions.md#2-미결)).
- 인증 요청의 `id`, Control API WebRTC 세션 `id`, paths의 `source.id`, Hook 환경변수 `MTX_SOURCE_ID`는 같은 값이다.
- Hook(`runOnAvailable`·`runOnUnavailable`)은 셸 없이 실행되는 외부 명령이고 기본 이미지에는 셸·HTTP 도구가 없다. crash·강제 종료 때는 실행되지 않는다(수신 방식 [ST-D006](decisions.md#1-확정-결정), 유실 보완 [ST-U11](decisions.md#2-미결)).
- Control API 정식 경로는 `/v3/paths/{list,get}`, `/v3/webrtc/sessions/{list,get,kick}`이다. 경로 단위 강제 종료는 없고 송출 세션 `id`로 끊는다([ST-U03](decisions.md#2-미결)).
- `overridePublisher` 기본값은 true(새 송출이 기존 송출을 교체)다. 이 프로젝트는 false로 둔다([ST-D008](decisions.md#1-확정-결정)).
- 시청자 수 후보 자료: paths의 `readers` 배열(WHEP 세션 포함)([ST-U12](decisions.md#2-미결)).

### 1.5 REST API (원문 4.1, 경로는 정정표 1 기준)

| Method | 경로 | 권한 | 담당 | 비고 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/broadcasts/{id}/start` | 소유자 | ST-W09 | 송출 준비. 응답 필드는 후보(원문 4.3), 송출 주소 경로는 `live/<streamPathId>`([ST-D007](decisions.md#1-확정-결정)) |
| POST | `/api/v1/broadcasts/{id}/reconnect` | 소유자 | ST-W12 | |
| POST | `/api/v1/broadcasts/{id}/stop` | 소유자 | ST-W13 | |
| GET | `/api/v1/broadcasts/{id}/stream` | 공개 | ST-W11 | 재생 정보. 응답 필드는 후보(원문 4.4), 상태별 응답은 [ST-U10](decisions.md#2-미결) |
| GET | `/api/v1/broadcasts/{id}/stream/status` | 공개 | ST-W11 | |

- Controller·Spec·Tag 이름은 원문 4.5(`ApiV1StreamingController`·`ApiV1StreamingSpec`·`Streaming`). Spec 방식은 [G-D008](../policy.md#3-공통-결정-이력)·[G-D012](../policy.md#3-공통-결정-이력), 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력).
- 쿠키 인증 POST는 CSRF 대상이다([G-D014](../policy.md#3-공통-결정-이력)). 공개 GET은 모듈이 공개 경로로 등록한다([G-D004](../policy.md#3-공통-결정-이력)).
- 내부 API(원문 4.2: 인증·Hook 경로)의 경로·형태는 후보(원문)다. Hook은 내부 HTTP 요청으로 받고([ST-D006](decisions.md#1-확정-결정), 구현 ST-W10),
  외부 차단은 1.7, 요청 검증은 [ST-U07](decisions.md#2-미결)(ST-W09)이다. 공개 Swagger에서 제외(원문 4.2).
- WHIP/WHEP 프로토콜 기술 문서는 REST 문서와 분리해 [media-protocol.md](media-protocol.md)에 둔다([ST-D010](decisions.md#1-확정-결정)).

### 1.6 송출 세션 상태 (후보)

- 원문 3장의 6상태(PREPARING·CONNECTING·ACTIVE·STOPPING·CLOSED·FAILED)와 상태도는 후보(원문)다. 누락 전이(정정표 9)·만료 기준·활성 세션 제약에 넣을
  상태·중복 송출 준비 처리는 [ST-U08](decisions.md#2-미결)(ST-W07)에서 정한다.
- 확정: 송출 세션 상태는 broadcast 방송 상태와 따로 관리한다(원문 3장, [GLOSSARY](../GLOSSARY.md) "방송 상태"). 방송당 동시에 유효한 송출 세션은 하나이고
  DB 제약과 동시성 제어로 지킨다(원문 3장·11.2). 재연결은 같은 방송 ID에 새 세션을 만든다(원문 S-08, GLOSSARY "송출 세션").

### 1.7 MediaMTX 인프라 (확정)

- 구성: `infrastructure/` Compose에 MediaMTX(`bluenviron/mediamtx:1.21.4-ffmpeg`)와 Caddy만 두고 Spring Boot는 호스트에서 실행한다. Bridge 네트워크
  ([ST-D006](decisions.md#1-확정-결정)·[ST-D009](decisions.md#1-확정-결정)).
- 경로: `live/<streamPathId>`만 허용하고 송출 중인 경로의 새 송출은 거부한다([ST-D007](decisions.md#1-확정-결정)·[ST-D008](decisions.md#1-확정-결정)).
- 노출: Caddy는 WHIP·WHEP만 공개하고 `/internal/**`를 차단, Control API는 호스트 localhost·컨테이너 서브넷만 허용한다([ST-D009](decisions.md#1-확정-결정)).
  송출 인증 구현 전에는 인터넷에 공개하지 않고 TURN은 두지 않는다([ST-D005](decisions.md#1-확정-결정)).
- 실행 방법·설정 값·프로토콜 세부는 [media-protocol.md](media-protocol.md).

## 2. As-Is

2026-12-07 저장소 기준.

- 빌드: [modules/streaming/build.gradle.kts](../../backend/modules/streaming/build.gradle.kts) — `yhs.domain-module-conventions`만 적용, 추가 의존성 없음.
- 코드: `com.yhs.livestreaming.streaming` 기본 패키지의 `package-info.java`만 있다. 계층 패키지(`in`·`app`·`domain`·`out`)는 아직 없다.
- broadcast 쪽 계약(BC-W08~W10)은 main에 있고 대사 포트 구현체는 없다(broadcast는 WARN 뒤 LIVE 대사를 건너뜀, [broadcast module.md 2장](../broadcast/module.md#2-as-is)).
- 인프라(ST-W06, #99): [compose.yml](../../infrastructure/docker/streaming/compose.yml)(MediaMTX `1.21.4-ffmpeg`·Caddy `2.11.9-alpine`, Bridge `10.251.0.0/24`),
  [mediamtx.yml](../../infrastructure/mediamtx/mediamtx.yml), [Caddyfile](../../infrastructure/caddy/Caddyfile), 자동 확인 [smoke.sh](../../infrastructure/docker/streaming/smoke.sh).
  권한·Hook·테스트 페이지 등 현재 구성 상태와 실행·설정은 [media-protocol.md](media-protocol.md) 1장.
- 테스트: Java 테스트 없음. 인프라 자동 확인은 smoke.sh([regression-log.md](regression-log.md)).

## 3. 공개 API

- 해당 없음 (구현 전)

## 4. 다른 모듈 의존

- To-Be 의존 방향은 1.1과 [BC-D007](../broadcast/decisions.md#1-확정-결정)이다. 구현 전이라 코드 의존은 아직 없다.

## 5. 데이터 모델

- 테이블 `stream_sessions`(원문 3장 10열)는 후보(원문)다. 자격증명 저장 열은 [ST-U09](decisions.md#2-미결), 상태 값·제약은 [ST-U08](decisions.md#2-미결)에서 ST-W07이 확정한다.
- 확정: 세션 ID는 UUID(broadcast 계약의 `streamSessionId`와 같은 값), `broadcast_id`·`publisher_id`는 다른 모듈 데이터를 가리키는 논리 참조이며 FK·JPA 연관을 두지
  않는다(원문 3장, [BC-D007](../broadcast/decisions.md#1-확정-결정)). 시간은 TIMESTAMPTZ·`Instant`(원문 11.2). 사용한 세션 기록은 broadcast의 `broadcast_stream_sessions`가
  따로 가지며([BC-D059](../broadcast/decisions.md#1-확정-결정)) streaming 테이블이 대신하지 않는다.
