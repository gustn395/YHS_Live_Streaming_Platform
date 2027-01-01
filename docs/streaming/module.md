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
| 새 Publish마다 권한 확인(5.1) | 새 Publish 시도마다 송출 허용 조회·상태 조회(READY 또는 INTERRUPTED)를 MediaMTX 외부 HTTP 인증 경로에서 다시 한다([ST-D020](decisions.md#1-확정-결정)·[ST-D034](decisions.md#1-확정-결정)) | BC-D011, ST-D020, ST-D034 |
| LIVE 확정(S-05)·재연결 복구(S-08) | 실제 송출 확인 뒤 송출 확인 명령 `confirmPublish`. INTERRUPTED면 재연결로 판정되고 이전에 쓴 세션은 거부된다 | BC-D054, BC-D059 |
| 비정상 중단(S-07) | 비정상 중단 명령 `interrupt`. 현재 세션의 LIVE만 바뀌고 오래된 신호는 무시된다 | BC-D054 |
| 명시적 종료(S-09) | 종료 명령 `end`로 ENDED를 **먼저 커밋**하고, 그 뒤 streaming이 자격증명 폐기·실제 송출 종료를 한다. 원문 S-09의 순서(차단 먼저)는 따르지 않는다 | BC-D008, BC-D060 |
| 마감 경과 자동 종료·기동 LIVE 대사(S-11·4.6) | broadcast가 한다. streaming은 대사 포트 `ActiveStreamLookup`을 구현하고, ENDED가 된 방송의 남은 송출 차단을 맡는다 | BC-D062~BC-D067, ST-D041 |
| 전이 명령 호출 조건 | 호출자 트랜잭션 밖에서만 부른다(streaming의 세션 쓰기와 broadcast 전이는 서로 다른 트랜잭션). 결과 enum으로 업무 결과를, 시스템 예외는 예외로 받는다 | BC-D050, BC-D052, BC-D053 |
| 상태 이벤트(7장) | broadcast가 전이 커밋 뒤 발행한다. 실제 미디어 차단을 이벤트 전달에만 의존하지 않는다 | G-D019, BC-D058, BC-D061 |

### 1.3 흐름

확정 순서만 적는다.

- 송출 준비(ST-W09): 인증 → 송출 허용 조회·READY 확인 → (기존 유효 세션 처리: PREPARING 대체, 만료·실제 연결 없는 CONNECTING 대체, [ST-D012](decisions.md#1-확정-결정)·[ST-D023](decisions.md#1-확정-결정)) → 송출 세션 생성 → 단기 자격증명 발급([ST-D020](decisions.md#1-확정-결정)) → 응답. 이 단계에서 방송 상태는 바뀌지 않는다(원문 S-05).
- 최초 시작(ST-W09·ST-W10): 브라우저 WHIP → Publish 인증(MediaMTX 외부 HTTP 인증, 1회 사용·송출 허용 재확인, [ST-D020](decisions.md#1-확정-결정)) → 실제 송출 시작 감지(Hook 내부 HTTP, [ST-D006](decisions.md#1-확정-결정)) → 연결 식별자로 세션 식별 → 송출 확인 명령 → LIVE → 세션 재확인([ST-D025](decisions.md#1-확정-결정)). 거부되면 세션을 FAILED로 닫고 같은 세션의 비정상 중단 명령([ST-D027](decisions.md#1-확정-결정)) 뒤 그 연결을 한 번 끊는다([ST-D042](decisions.md#1-확정-결정)).
- 비정상 중단(ST-W10): 실제 송출 끊김 감지 → 세션 종료 커밋 → 같은 세션의 비정상 중단 명령 → INTERRUPTED(현재 세션 판정과 마감 저장은 broadcast, [ST-D025](decisions.md#1-확정-결정)).
- 재연결(ST-W12): 재연결 요청 → 송출 허용 조회(INTERRUPTED·마감 전) → (기존 유효 세션이 CONNECTING·ACTIVE면 트랜잭션 밖에서 MediaMTX 조회, 정상 404만 대체 대상 → 송출 허용·마감 재확인, [ST-D033](decisions.md#1-확정-결정)) → 새 송출 세션·새 자격증명 → Publish 인증([ST-D034](decisions.md#1-확정-결정)) → 새 WHIP → 실제 송출 확인 → 송출 확인 명령(재연결 판정) → LIVE.
- 명시적 종료(ST-W13): 종료 요청 → 종료 명령(ENDED 커밋) → 세션 정리(PREPARING 폐기, ACTIVE→STOPPING) → 트랜잭션 밖에서 MediaMTX 연결 종료 → 확인된 세션 CLOSED([ST-D037](decisions.md#1-확정-결정)·[ST-D038](decisions.md#1-확정-결정)). 확인하지 못하면 세션 상태를 유지하고 `mediaStopped: false`로 응답한다([ST-D036](decisions.md#1-확정-결정)). 남은 것은 대사가 정리한다.
- 대사(ST-W14): 기동 뒤 주기 실행([ST-D039](decisions.md#1-확정-결정)) → 만료 PREPARING 정리 → 유효 세션과 MediaMTX를 비교해 놓친 신호 보정, broadcast LIVE 목록과 세션 비교([ST-D040](decisions.md#1-확정-결정)) → MediaMTX 목록에서 남은 송출 차단([ST-D041](decisions.md#1-확정-결정)). 차단은 연결이 남은 정지·탈퇴 회원의 송출도 끊는다(ST-W17, [ST-D050](decisions.md#1-확정-결정)).
- 순서 역전은 [ST-D025](decisions.md#1-확정-결정), 재시도는 [ST-D026](decisions.md#1-확정-결정)이다. 유실 보완은 [ST-D040](decisions.md#1-확정-결정).

### 1.4 MediaMTX 연동 전제 (v1.21.4 기술 사실)

POC 기준 버전 `bluenviron/mediamtx:1.21.4`의 원본 소스·공식 문서에서 확인한 사실이다. 사용 방식의 채택은 괄호 안 미결에서 정한다.

- 외부 HTTP 인증은 publish·read 시도마다 호출되고, 본문은 `ip, user, password, token, action, path, protocol, id, query, userAgent`, 2xx면 허용이다.
  WHIP·WHEP에서 세션 `id`를 담아 인증하는 요청은 offer POST뿐이고, 페이지 GET·일반 OPTIONS는 `id` 없이 호출되며 PATCH(trickle ICE)·DELETE는 인증하지 않는다. MediaMTX는 인증 요청에 임의 헤더를 붙이지 않는다. Control API 요청도 `action=api`로 같은 인증을 거친다. `authMethod: http`에서는 `authInternalUsers`가 쓰이지 않고, `authHTTPExclude`에 넣은 action은 인증 없이 허용된다(채택: [ST-D019](decisions.md#1-확정-결정)~[ST-D021](decisions.md#1-확정-결정)).
- WHIP `Authorization: Bearer` 값에 콜론이 하나 있으면 user·pass로 나뉜다. WebRTC에서 쿼리의 `token`은 토큰으로 뽑히지 않고 `query`로 그대로 전달된다(자격증명은 콜론 없는 base64url, [ST-D014](decisions.md#1-확정-결정)).
- 인증 요청의 `id`, Control API WebRTC 세션 `id`, paths의 `source.id`, Hook 환경변수 `MTX_SOURCE_ID`는 같은 값이다.
- Hook(`runOnAvailable`·`runOnUnavailable`)은 셸 없이 실행되는 외부 명령이고 기본 이미지에는 셸·HTTP 도구가 없다. crash·강제 종료 때는 실행되지 않는다(수신 방식 [ST-D006](decisions.md#1-확정-결정), 유실 보완 [ST-D040](decisions.md#1-확정-결정)).
- Control API 정식 경로는 `/v3/paths/{list,get}`, `/v3/webrtc/sessions/{list,get,kick}`이다. 경로 단위 강제 종료는 없고 송출 세션 `id`로 끊는다(연결 종료 Client는 ST-W13, [ST-D018](decisions.md#1-확정-결정)). kick은 세션을 목록에서 지우고 종료를 지시한 뒤 200, 없는 세션은 404다(결과 해석 [ST-D038](decisions.md#1-확정-결정)).
  WebRTC 세션 조회 응답의 `peerConnectionEstablished`는 ICE·DTLS 연결 성립 뒤에만 true이고(실패하면 세션 삭제, 핸드셰이크 기본 10초), 송출 세션은 성립 뒤 경로 송출자로
  등록되며 송출자에서 빠지면 끝난다. 없는 세션은 404, UUID가 아닌 `id`는 400이다. 대사 포트는 이 세션 조회로 판정한다([ST-D015](decisions.md#1-확정-결정)).
- `overridePublisher` 기본값은 true(새 송출이 기존 송출을 교체)다. 이 프로젝트는 false로 둔다([ST-D008](decisions.md#1-확정-결정)).
- paths의 `readers`는 핸드셰이크 중인 연결과 다른 프로토콜 리더를 포함하고 수 필드가 없다. 시청자 수는 WebRTC 세션 목록으로 센다([ST-D045](decisions.md#1-확정-결정)).

### 1.5 REST API (원문 4.1, 경로는 정정표 1 기준)

| Method | 경로 | 권한 | 담당 | 비고 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/broadcasts/{id}/start` | 소유자 | ST-W09 | 송출 준비. 응답은 송출 주소(경로 `live/<streamPathId>`, [ST-D007](decisions.md#1-확정-결정)·[ST-D022](decisions.md#1-확정-결정))·세션 ID·자격증명·만료([ST-D020](decisions.md#1-확정-결정)), 오류는 [ST-D023](decisions.md#1-확정-결정). 필드 이름은 Spec |
| POST | `/api/v1/broadcasts/{id}/reconnect` | 소유자 | ST-W12 | 재연결. 응답은 `/start`와 같고 거부는 [ST-D035](decisions.md#1-확정-결정) |
| POST | `/api/v1/broadcasts/{id}/stop` | 소유자 | ST-W13 | 명시적 종료. 응답·거부는 [ST-D036](decisions.md#1-확정-결정) |
| GET | `/api/v1/broadcasts/{id}/stream` | 공개 | ST-W11 | 재생 정보. 응답 필드·상태별 응답은 [ST-D031](decisions.md#1-확정-결정) |
| GET | `/api/v1/broadcasts/{id}/stream/status` | 공개 | ST-W11 | 방송 상태와 송출 확인 여부. 응답 필드와 의미는 [ST-D032](decisions.md#1-확정-결정) |
| GET | `/api/v1/broadcasts/{id}/viewers` | 공개 | ST-W15 | 시청자 수. 집계 단위 [ST-D045](decisions.md#1-확정-결정), 캐시 [ST-D046](decisions.md#1-확정-결정), 응답 [ST-D047](decisions.md#1-확정-결정) |

- Controller·Spec·Tag 이름은 원문 4.5(`ApiV1StreamingController`·`ApiV1StreamingSpec`·`Streaming`). Spec 방식은 [G-D008](../policy.md#3-공통-결정-이력)·[G-D012](../policy.md#3-공통-결정-이력), 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력).
- 쿠키 인증 POST는 CSRF 대상이다([G-D014](../policy.md#3-공통-결정-이력)). 공개 GET은 모듈이 공개 경로로 등록한다([G-D004](../policy.md#3-공통-결정-이력)).
- 내부 API(원문 4.2): MediaMTX 인증 경로는 streaming 전용 보안 체인과 방향별 비밀로 검증한다([ST-D019](decisions.md#1-확정-결정), ST-W09). Hook은 내부 HTTP 요청으로 받고([ST-D006](decisions.md#1-확정-결정)) 같은 비밀과 정확한 POST 경로로 보호한다([ST-D028](decisions.md#1-확정-결정), 구현 ST-W10).
  외부 차단은 1.7이다. 공개 Swagger에서 제외(원문 4.2).
- WHIP/WHEP 프로토콜 기술 문서는 REST 문서와 분리해 [media-protocol.md](media-protocol.md)에 둔다([ST-D010](decisions.md#1-확정-결정)).

### 1.6 송출 세션 상태 (확정, ST-W07)

- 상태·전이: 원문 6상태를 유지하고 전이표는 [ST-D011](decisions.md#1-확정-결정)이다. 끝난 상태는 CLOSED·FAILED다. 실제 전이를 일으키는 호출은 담당 작업이
  연결한다(Publish 인증 ST-W09, 송출 신호 ST-W10, 종료 ST-W13).

```mermaid
stateDiagram-v2
    [*] --> PREPARING
    PREPARING --> CONNECTING: Publish 인증 통과
    CONNECTING --> ACTIVE: 실제 송출 시작
    PREPARING --> FAILED: 만료 정리
    CONNECTING --> FAILED: 만료 정리·연결 실패·송출 확인 거부
    PREPARING --> CLOSED: 종료 요청·만료 전 대체
    CONNECTING --> CLOSED: 종료 요청
    ACTIVE --> CLOSED: 송출 끊김
    ACTIVE --> STOPPING: 명시적 종료(ENDED 커밋 뒤)
    STOPPING --> CLOSED: 종료 확인
    CLOSED --> [*]
    FAILED --> [*]
```

- 유효 세션(끝나지 않은 4상태)은 방송당 하나이고, 같은 방송의 새 세션 요청은 PREPARING을 대체한다([ST-D012](decisions.md#1-확정-결정)). 실제 연결이 없는 세션의 대체는 송출 준비 [ST-D023](decisions.md#1-확정-결정), 재연결 [ST-D033](decisions.md#1-확정-결정)이다. 만료는
  사용 시점에 `now >= credential_expires_at`으로 판정한다([ST-D013](decisions.md#1-확정-결정)).
- 확정: 송출 세션 상태는 broadcast 방송 상태와 따로 관리한다(원문 3장, [GLOSSARY](../GLOSSARY.md) "방송 상태"). 방송당 동시에 유효한 송출 세션은 하나이고
  DB 제약과 동시성 제어로 지킨다(원문 3장·11.2). 재연결은 같은 방송 ID에 새 세션을 만든다(원문 S-08, GLOSSARY "송출 세션").

### 1.7 MediaMTX 인프라 (확정)

- 구성: `infrastructure/` Compose에 MediaMTX(`bluenviron/mediamtx:1.21.4-ffmpeg`)와 Caddy만 두고 Spring Boot는 호스트에서 실행한다. Bridge 네트워크
  ([ST-D006](decisions.md#1-확정-결정)·[ST-D009](decisions.md#1-확정-결정)).
- 경로: `live/<streamPathId>`만 허용하고 송출 중인 경로의 새 송출은 거부한다([ST-D007](decisions.md#1-확정-결정)·[ST-D008](decisions.md#1-확정-결정)).
- 노출: Caddy는 WHIP·WHEP만 공개하고 `/internal/**`를 차단, Control API는 호스트 localhost·컨테이너 서브넷만 허용한다([ST-D009](decisions.md#1-확정-결정)).
  인터넷에 공개하지 않고 TURN은 두지 않는다([ST-D005](decisions.md#1-확정-결정)).
- 인증: `authMethod: http`로 publish·read·api를 Spring 인증 경로가 판정한다([ST-D019](decisions.md#1-확정-결정)~[ST-D021](decisions.md#1-확정-결정)). 인증 전환 뒤 smoke·기동·배포 전 확인은 [ST-D024](decisions.md#1-확정-결정).
- 실행 방법·설정 값·프로토콜 세부는 [media-protocol.md](media-protocol.md).
- 실기기 HTTPS 실행 환경(ST-W18): 위 구성 위에 override(`compose.device.yml`·`Caddyfile.device`)를 겹쳐 React dist·Spring(`/api/*`·`/manage`)·WHIP/WHEP를
  한 HTTPS 출처로 제공하고 나머지 경로는 허용 목록으로 막는다. Spring 설정은 바꾸지 않는다([ST-D052](decisions.md#1-확정-결정)~[ST-D054](decisions.md#1-확정-결정),
  절차는 [media-protocol.md](media-protocol.md) 5장).

## 2. As-Is

2026-12-13 저장소 기준(ST-W10~ST-W15, ST-W17 반영, ST-W16 통합 검증 반영, ST-W18 실기기 HTTPS 실행 환경은 1.7과 테스트 항목).
2027-01-01 ST-W20(Issue #305)에서 송출 세션 조회의 트랜잭션을 반영했다.

- 빌드: [modules/streaming/build.gradle.kts](../../backend/modules/streaming/build.gradle.kts) — `:modules:global`(JPA·BaseTimeEntity·Clock·인증 주체·오류·OpenAPI), `:modules:broadcast`(공개 계약 `broadcast.app.api`만), springdoc(API 문서 주석, ST-W09), 테스트용
  Testcontainers PostgreSQL·Flyway(broadcast와 같은 묶음).
- 송출 세션(ST-W07, [ST-D011](decisions.md#1-확정-결정)~[ST-D014](decisions.md#1-확정-결정)):
  - `domain/StreamSession`(Entity, `@Version Long`이 null이면 새 엔티티로 INSERT): 생성 `prepare(id, broadcastId, publisherId, credentialHash, credentialExpiresAt)`,
    전이 `markConnecting(connectionId)`·`markActive(now)`·`requestStop()`·`close(now)`(유효 4상태 → CLOSED)·`fail(now)`(PREPARING·CONNECTING → FAILED).
    허용되지 않은 전이는 `SessionTransitionOutcome.REJECTED`로 아무것도 바꾸지 않는다. `isCredentialExpired(now)`는 `now >= credentialExpiresAt`이고
    상태를 바꾸지 않는다(자격증명 만료와 세션 종료를 구분). 해시는 소문자 hex 64자만 받는다. 시각은 마이크로초로 자른다.
  - `domain/StreamSessionStatus`: 6상태, `VALID`(유효 4상태).
  - `app/StreamSessionRepository`(포트: `save`·`saveAndFlush`·`findById`·`findValidByBroadcastId`·`findByBroadcastId`(끝난 세션 포함 목록, 최근 순, 인덱스 없음)·`findByCredentialHash`·`findByConnectionId`(목록, 유일 제약·인덱스 없음)·`findConnectedAfter`·`findExpiredPreparingAfter`(대사용, ID 순서로 시작 위치 다음부터 준 개수까지)) ← `out/StreamSessionRepositoryAdapter`·`StreamSessionJpaRepository`.
    Adapter의 `saveAndFlush`가 예상된 경쟁(낙관적 잠금 실패, `ux_stream_sessions_valid_broadcast` 위반)을 판정해 포트 예외 `app/StreamSessionConflictException`으로
    던지고, 그 밖의 제약 위반(자격증명 해시 중복 등)은 Spring `DataIntegrityViolationException` 그대로 올린다. Hibernate 예외·제약 이름은 out 계층에만 있다.
    `StreamSessionJpaRepository`에 직접 선언한 조회 6개는 읽기 전용 트랜잭션이라, 서비스의 `NEVER` 범위에서 불러도 조회가 끝나면 DB 연결을 반환한다. 이미 열린 트랜잭션에는 참여한다([ST-D059](decisions.md#1-확정-결정)).
  - `app/StreamSessionService.open(sessionId, broadcastId, publisherId, credentialHash, credentialExpiresAt[, SessionReplacement])` → `StreamSessionOpenResult`
    (CREATED·IN_USE·CONFLICT). 호출자 트랜잭션 밖에서만(`NEVER`), `TransactionOperations`로 자기 트랜잭션. 기존 유효 세션이 PREPARING이면 만료 여부에 따라
    FAILED·CLOSED로 닫고, 대체 대상(`SessionReplacement(sessionId, status, connectionId, reconnect)`, CONNECTING·ACTIVE만)이 주어지고 트랜잭션 안에서 다시 읽은 세션이 같은
    ID·상태·연결 식별자이면 CONNECTING은 FAILED, ACTIVE는 CLOSED로 닫는다. 송출 준비(`reconnect=false`)는 자격증명 만료도 확인하고
    ([ST-D023](decisions.md#1-확정-결정) (2)·(3)), 재연결(`true`)은 그사이 다른 요청이 만든 PREPARING을 대체하지 않고 CONFLICT로 끝낸다([ST-D033](decisions.md#1-확정-결정)). 그 밖은 IN_USE. 닫기를 `saveAndFlush`로 먼저 UPDATE한 뒤 새 세션을
    `saveAndFlush`로 INSERT하고, INSERT가 실패하면 닫기도 함께 롤백된다. 롤백까지 끝난 바깥에서 `StreamSessionConflictException`만 CONFLICT로 바꾸고 나머지 예외는 전파한다.
- 송출 준비(ST-W09, [ST-D020](decisions.md#1-확정-결정)·[ST-D022](decisions.md#1-확정-결정)·[ST-D023](decisions.md#1-확정-결정)):
  - `in/ApiV1StreamingController`(`@RequestMapping("/api/v1/broadcasts")`, `POST /{id}/start`, 계약은 `ApiV1StreamingSpec`, `@CurrentMember`) → 201,
    `Cache-Control: no-store`, `in/dto/StreamStartResponse`(broadcastId·streamSessionId·publishUrl·publishCredential·credentialExpiresAt, `toString`은 자격증명을 가림).
    `in/StreamingOpenApiConfig`는 이 operation에 global 보안 요구를 붙인다.
    송출 제어 POST 3종(`/start`·`/reconnect`·`/stop`)의 경로 변수는 `{id:\d+}`라 long 범위를 넘는 숫자도 매칭되고, 인증·CSRF 뒤 변환 실패는 global 처리기의
    400 `COMMON_BAD_REQUEST`다. 공개 조회 3종과 같이 Spec에 400을 적는다(ST-W16에서 누락을 찾아 추가, 동작 변경 없음).
  - `app/StreamStartService.start(broadcastId, memberId)`(`NEVER`): `checkPublishAllowance` → `findStatus`가 READY인지 → 기존 유효 세션이 자격증명 만료 CONNECTING이고
    연결 식별자가 정규 UUID이면 트랜잭션 밖에서 `MediaSessionReader`로 조회해 정상 404(ABSENT)일 때만 대체 대상으로 넘긴다 → `PublishCredentials.issue()` →
    `StreamSessionService.open`. 오류는 `app/StreamingErrorCode`(404 `BROADCAST_NOT_FOUND`, 409 `STREAM_NOT_STARTABLE`·`STREAM_SESSION_IN_USE`·`STREAM_SESSION_CONFLICT`, 503 `MEDIA_SERVER_UNAVAILABLE`(조회 장애, [ST-D043](decisions.md#1-확정-결정)))와
    global 403. 결과 `app/StartedStream`(`toString`은 자격증명을 가림).
  - `app/PublishCredentials`(package-private): SecureRandom 256비트 base64url(패딩 없음, 43자) 원문과 SHA-256 소문자 hex 해시. `hashOf`는 길이·문자 집합(`[A-Za-z0-9_-]{43}`)이
    맞을 때만 해시한다.
  - `app/PublishProperties`(`streaming.publish.*`, 이 서비스가 `@EnableConfigurationProperties`): `auth-secret`·`api-secret`(기본값 없음, 영숫자·`-`·`_` 32~256자, 서로 다름,
    오류 메시지에 값 없음), `api-allowed-networks`(기본 `127.0.0.1/32`·`::1/128`·`10.251.0.0/24`, IP 리터럴·접두사만, 접두사 상한은 변환된 주소 길이(`::ffff:a.b.c.d`는 IPv4라 32)), `credential-ttl`(기본 300초, 양수),
    `media-public-base-url`(기본 `https://localhost:8443`, https 또는 loopback http, 경로·사용자 정보·쿼리·조각 없음). `publishUrl(streamPathId)`는
    `{base}/live/{streamPathId}/whip`. 고정 사용자 이름 `mediamtx`(인증 요청)·`yhs-backend`(Control API). 비밀은 in·out 계층이 이 app 클래스로 읽는다(app → out 의존 없음).
- 재연결(ST-W12, [ST-D033](decisions.md#1-확정-결정)~[ST-D035](decisions.md#1-확정-결정)): `POST /{id}/reconnect` → 송출 준비와 같은 201 응답.
  `app/StreamStartService.reconnect(broadcastId, memberId)`(`NEVER`): `checkPublishAllowance` ALLOWED·`findStatus` INTERRUPTED 확인 → 기존 유효 세션이
  CONNECTING·ACTIVE이면 트랜잭션 밖에서 `MediaSessionReader`로 조회하고 허용·상태를 다시 확인한 뒤, 정상 404(ABSENT)일 때만 대체 대상으로 넘긴다 →
  송출 준비와 같은 발급(자격증명 발급·`StreamSessionService.open`). 조회 장애는 방송 상태를 다시 확인한 뒤 503이다. 허용 확인과 대체 대상 선정은 송출 준비와 공유하지 않는다. 거부 코드는 409
  `STREAM_NOT_RECONNECTABLE`·`STREAM_RECONNECT_EXPIRED`를 더한다.
- 명시적 종료(ST-W13, [ST-D036](decisions.md#1-확정-결정)~[ST-D038](decisions.md#1-확정-결정)): `POST /{id}/stop` → 200 `in/dto/StreamStopResponse`(broadcastId·status·mediaStopped).
  - `app/StreamStopService.stop(broadcastId, memberId)`(`NEVER`): broadcast 종료 명령 `end`(CONFLICT면 1번 더) → 한 트랜잭션에서 방송의 모든 세션을 읽어 PREPARING은
    CLOSED, ACTIVE는 STOPPING으로 바꾸고 연결 식별자가 있는 세션을 대상으로 모음(유효 세션 먼저, 그다음 최근 순) → 트랜잭션 밖에서 대상마다 `MediaSessionKicker.kick` →
    유효했던 세션은 새 트랜잭션에서 다시 읽어 아직 유효할 때만 CLOSED. 결과 `app/StoppedStream`.
  - 종료 확인을 못 한 대상에서 멈추고 `mediaStopped=false`다. 종료 명령 뒤의 예외는 올리지 않고 예외 클래스 이름만 로그에 남긴다. 세션 경쟁(`StreamSessionConflictException`·
    `OptimisticLockingFailureException`)은 flush·commit 어느 쪽에서 나도 트랜잭션 밖에서 잡아 최대 3번(최초 1번 + 재시도 2번) 시도하고, 그 밖의 DB 오류는 다시 하지 않는다.
  - 포트 `app/MediaSessionKicker`(결과 `MediaKickResult`: STOPPED·RETRYABLE·FAILED) ← `out/MediaMtxSessionClient`(`POST /v3/webrtc/sessions/kick/{id}`). RETRYABLE의 1번 재시도는
    서비스가 한다. 오류 코드 409 `STREAM_NOT_STOPPABLE`을 더한다.
  - `stopOnce(sessionId, connectionId)`(대사 전용): 재시도 없이 ACTIVE면 STOPPING으로 바꾸고 kick 1번, STOPPED면 유효했던 세션만 CLOSED로 닫는다.
- 대사(ST-W14·ST-W17, [ST-D039](decisions.md#1-확정-결정)~[ST-D042](decisions.md#1-확정-결정), [ST-D050](decisions.md#1-확정-결정)):
  - `in/StreamReconciliationRunner`: 기동 완료(`ApplicationReadyEvent`) 뒤 전용 단일 스레드(`stream-reconcile-`)에서 10초 fixed delay로 `reconcile()`을 부른다.
    `streaming.reconciliation.enabled=false`면 만들지 않는다(기본 true, 자동 테스트 프로필은 false). 앱 종료 때 도는 주기를 중단하고 그 주기가 끝나기를 최대 5초 기다린다(실행기 종료까지, 스레드 객체 소멸 시점은 보장하지 않음).
  - `app/StreamReconciliationService.reconcile()`(한 스레드에서만 부름): ① 만료 PREPARING → FAILED ② 연결 식별자가 있는 유효 세션을 MediaMTX 단건 조회와 비교해 `PublishSignalService`의
    시작·끊김 처리를 그대로 부름(시작은 `findPathPublisher`로 경로의 현재 송출자가 그 연결일 때만, [ST-D044](decisions.md#1-확정-결정). 부르기 직전에 연결 식별자로 세션을 다시 읽고, 둘 이상이면 바꾸지 않음) ③ `BroadcastQueryApi.findLiveBroadcasts`의 방송에서 현재 세션이 없거나 끝났으면 `interrupt`(세션 조회가 예외면 건드리지 않음) ④ MediaMTX 송출 목록을 먼저,
    DB 세션·방송 상태를 나중에 읽어 남은 송출을 `stopOnce` 또는 `kick`으로 끊음. ①~③은 대상 100건, ④는 종료 시도 100건이 상한이고 단계·대상마다 예외를 격리한다.
    처리 위치는 필드에만 두고 끝에 닿으면 처음부터다. 연속 장애 3번이면 그 단계만 멈추고 다음 주기에 이어 간다.
    ④에서 유효 세션(STOPPING 아님)이고 방송이 열려 있으면 `checkPublishAllowance(방송, 송출자)`를 조회해 `MEMBER_INACTIVE`일 때만 `kick`하고(종료 시도 상한에 포함),
    `STOPPED`일 때만 `PublishSignalService.onUnavailable`(세션을 다시 읽어 CONNECTING은 FAILED, 그 밖은 CLOSED, 그 뒤 `interrupt`)을 부르고 INFO 로그 `회원 비활성 송출 차단`(식별자 없음)을 남긴다.
    조회 예외는 장애로 세고(기존 세션 조회 장애처럼 연속 3번이면 그 주기의 ④ 전체가 멈추고 다음 주기에 그다음 연결부터 이어 간다), `RETRYABLE`은 장애, `FAILED`는 상태를 바꾸지 않고 둘 다 다음 주기에 다시 한다. 끊김 처리의 `interrupt`가 경쟁으로 실패하면 ③이 다음 주기에 다시 중단한다. 조회와 kick은 트랜잭션 밖이다.
    연결 식별자로 다시 읽을 때는 새 트랜잭션(새 영속성 컨텍스트)에서 지금 DB 값을 읽는다. MediaMTX 응답을 기다리는 동안 DB 연결을 쥐지 않는다([ST-D059](decisions.md#1-확정-결정)).
    중복 연결은 필드에 기억했다가, 송출 목록을 읽은 주기마다(④가 상한·장애로 멈춰도) 다른 단계처럼 100건·이어 가기·연속 장애 3번으로 다시 조회하고,
    풀린 것을 확인한 연결만 지운다(조회 실패한 연결은 남김). 모두 풀리면 복구를 기록한다.
  - 거부된 송출: `PublishSignalService`가 세션 FAILED 커밋과 `interrupt`(HANDLED) 뒤 kick을 한 번 부른다. 결과·예외는 Hook 응답을 바꾸지 않고, 대사가 부른 경우에만 장애(RETRYABLE·예외)를 ②의 연속 장애로 센다.
  - `app/RepeatedFailureLog`: 작업·원인별로 처음 한 번, 그 뒤 1분에 한 번, 복구 한 번만 기록한다(`MediaMtxSessionClient`·대사가 사용).
- MediaMTX 외부 HTTP 인증(ST-W09, [ST-D019](decisions.md#1-확정-결정)~[ST-D021](decisions.md#1-확정-결정)):
  - `in/MediaMtxAuthSecurityConfig`: 전용 `SecurityFilterChain`(`@Order(HIGHEST_PRECEDENCE + 110)`, `POST /internal/streaming/mediamtx/auth`와 송출 신호 `POST /internal/streaming/mediamtx/signals` 두 경로만, permitAll, CSRF·세션·
    요청 캐시·httpBasic·formLogin·logout 끔). `in/MediaMtxAuthSecretFilter`는 Bean이 아니라 이 체인에만 `AuthorizationFilter` 앞에 넣는다(전역 Servlet 필터 등록 없음).
    Basic 사용자 이름·비밀을 둘 다 상수 시간 비교하고 실패하면 본문 없는 401(`Cache-Control: no-store`). global 체인은 바꾸지 않았다.
  - `in/MediaMtxAuthController`(`@Hidden`): JSON 본문을 `in/dto/MediaMtxAuthBody`로 받아 app 입력 `app/MediaMtxAuthRequest`로 넘기고(둘 다 `toString`은 password·token을
    가림) 허용 204, 거부 403(본문 없음). 깨진 JSON은 global 처리기가 400으로 끝내고 본문을 로그에 남기지 않는다.
  - `app/PublishAuthorizationService.authorize`(`NEVER`) → `app/MediaMtxAuthResult`:
    publish는 `token` 해시 → `findByCredentialHash`(PREPARING) → 만료 → `findStatus` → 경로 `live/<streamPathId>` 일치 → `checkPublishAllowance` ALLOWED이고 상태가 READY·INTERRUPTED →
    `id`가 있으면 정규 UUID 확인 뒤 자기 트랜잭션에서 세션을 다시 읽어 해시·PREPARING·미만료를 재확인하고 `markConnecting`(소문자 정규 표기)·`saveAndFlush`,
    커밋한 뒤에만 허용한다(낙관적 잠금 경쟁은 DENIED_CONFLICT). `id`가 없는 요청(MediaMTX의 사전 확인)은 상태를 바꾸지 않고 판정만 한다.
    read는 `live/([0-9a-f]{32})` → `findStatusByStreamPathId`가 LIVE·INTERRUPTED일 때만, api는 사용자 이름·`api-secret` 상수 시간 비교와 허용 대역 확인.
    거부 로그는 action과 결과만 남긴다(자격증명·비밀·경로·IP 없음). 방송 상태 확인 뒤의 경쟁은 송출 확인(ST-W10)이 다시 확인한다.
  - `out/MediaMtxSessionClient`는 모든 Control API 요청에 Basic(`yhs-backend` + `api-secret`)을 붙인다. 401도 UNKNOWN이다.
- 송출 신호(ST-W10, [ST-D025](decisions.md#1-확정-결정)~[ST-D028](decisions.md#1-확정-결정)):
  - `in/MediaMtxSignalController`(`@Hidden`): 폼 파라미터 `event`·`sourceType`·`sourceId`·`path`를 받아 본문 없이 상태 코드로만 답한다. 처리했거나 거부가
    확정되면 204, 형식 오류 400, 같은 연결 식별자의 세션이 둘 이상이면 409, 다시 보내야 하면 503. 비밀 오류 401은 전용 체인의 필터가 답한다.
  - `app/PublishSignalService.handle(PublishSignal)`(`NEVER`) → `PublishSignalResult`(HANDLED·INVALID·AMBIGUOUS·RETRY). event(`available`·`unavailable`),
    source type(`webRTCSession`), 정규 UUID, 경로(`live/[0-9a-f]{32}`)를 확인하고 연결 식별자로 세션을 찾는다. 세션이 없으면 아무것도 바꾸지 않고 HANDLED,
    둘 이상이면 바꾸지 않고 AMBIGUOUS, 방송이 있는데 경로가 다르면 INVALID다.
    시작: CONNECTING이면 `confirmPublish` → 커밋 뒤 다시 읽어 CONNECTING이면 ACTIVE(거부면 FAILED). 세션이 끝난 상태면(거부 포함) 같은 세션의 `interrupt`를 부른다.
    끊김: 세션을 닫는 커밋 뒤 항상 같은 세션의 `interrupt`를 부른다. `CONFLICT`·세션 저장 경쟁·시스템 예외는 RETRY이고 예외 클래스 이름만 로그에 남긴다.
  - Hook: `mediamtx.yml`의 `runOnAvailable`·`runOnUnavailable`이 `infrastructure/mediamtx/publish-signal.sh`를 실행한다([media-protocol.md](media-protocol.md) 1장).
- 공개 시청 정보(ST-W11, [ST-D031](decisions.md#1-확정-결정)·[ST-D032](decisions.md#1-확정-결정)):
  - `in/ApiV1StreamingController`의 `GET /{id}/stream` → `in/dto/StreamPlaybackResponse`(broadcastId·status·playbackUrl), `GET /{id}/stream/status` →
    `in/dto/StreamStatusResponse`(broadcastId·status·publishConfirmed). `in/StreamingPublicEndpoints`가 두 경로를 GET·숫자 ID로만 공개한다([G-D004](../policy.md#3-공통-결정-이력)).
  - `app/StreamPlaybackService`: `playback`은 `findStatus`만, `status`는 `findStatus`와 `findValidByBroadcastId`를 읽는다(락·바깥 트랜잭션·MediaMTX 조회 없음,
    조회 예외는 그대로 전파). 없거나 삭제된 방송은 404 `BROADCAST_NOT_FOUND`.
  - `app/PlaybackPolicy`(package-private): 시청 가능 상태 판정. 재생 주소 제공과 MediaMTX read 허용이 함께 쓴다. 주소는 `PublishProperties.playbackUrl`(`{base}/live/{streamPathId}/whep`).
- 시청자 수(ST-W15, [ST-D045](decisions.md#1-확정-결정)~[ST-D047](decisions.md#1-확정-결정)):
  - `in/ApiV1StreamingController`의 `GET /{id}/viewers` → `in/dto/ViewerCountResponse`(broadcastId·viewerCount, null 허용). `in/StreamingPublicEndpoints`가 GET·숫자 ID로만 공개한다.
  - `app/ViewerCountService.count`(트랜잭션 없음): `findStatus`를 요청마다 한 번 읽어(다시 읽거나 잠그지 않음) 없으면 404 `BROADCAST_NOT_FOUND`, `PlaybackPolicy`로
    LIVE·INTERRUPTED가 아니면 캐시·MediaMTX 없이 0, 맞으면 캐시를 거쳐 포트 `app/MediaViewerCounter.countViewers(streamPathId)`(`OptionalInt`, 비면 null)로 센다.
    집계와 대기는 DB 트랜잭션 밖이다.
  - `app/ViewerCountCache`(package-private `@Component`): 방송 ID별 `ConcurrentHashMap` 항목(`CompletableFuture`와 완료 뒤 정해지는 만료 시각). Miss면 등록 잠금 안에서 항목 등록·
    자리 확보만 하고, 등록한 요청 하나가 잠금 밖에서 집계해 성공 `cache-ttl`·집계 불가 `failure-ttl`로 완료한다(예외도 집계 불가로 완료). 같은 방송의 다른 요청은 그 future를
    기다린다. 만료 시각을 정하지 못하면(시각 범위를 넘는 TTL 등) 그 결과는 이번 요청들에만 주고 항목을 지워 다음 요청이 다시 집계한다. 상한에서는 만료
    항목 → 집계가 끝난 항목 하나 순으로 지우고, 집계 중 항목만 남으면 집계 없이 비어 있는 결과다.
  - `app/ViewerCountProperties`(`streaming.viewers.cache-ttl`·`failure-ttl`·`max-entries`, 기본 5초·1초·1024, 0 이하면 기동 실패).
  - `out/MediaMtxSessionClient.countViewers`: 세션 목록 모든 페이지에서 `state=read`·연결 성립·`path=live/<streamPathId>` 항목의 서로 다른 ID 수. 시청 세션에 `path`가 없거나
    한 페이지라도 읽지 못하면 비어 있다(로그 작업 이름 `MediaMTX 시청 세션 집계`).
- 스키마: `V20261207_1__streaming_create_stream_sessions.sql` — `stream_sessions`(id UUID PK, broadcast_id·publisher_id BIGINT(FK 없음), status VARCHAR(20),
  connection_id VARCHAR(150), credential_hash VARCHAR(64), credential_expires_at·started_at·ended_at·created_at·updated_at TIMESTAMPTZ, version BIGINT).
  제약: `uk_stream_sessions_credential_hash`, 해시 형식 CHECK(`^[0-9a-f]{64}$`), 상태 CHECK, 상태별 불변식 CHECK(PREPARING: 연결·시작·종료 없음 / CONNECTING: 연결만 /
  ACTIVE·STOPPING: 연결·시작, 종료 없음 / CLOSED: 종료, 시작했으면 연결 있음 / FAILED: 종료, 시작 없음), 시각 순서 CHECK, 부분 UNIQUE
  `ux_stream_sessions_valid_broadcast`(broadcast_id, 유효 4상태).
  `V20261222_1__streaming_stream_sessions_connection_id_index.sql`(RF-07, Issue #229) — 연결 식별자 조회 인덱스 `ix_stream_sessions_connection_id`
  (`connection_id`, 일반 B-tree, [ST-D058](decisions.md#1-확정-결정)). Hook과 대사가 쓰는 `StreamSessionJpaRepository.findByConnectionId`용이다. 실제로 선택되는 계획이
  이 인덱스를 쓰는지는 `StreamSessionConnectionIdIndexTest`(ST-T062)가 확인한다(근거 수치·배포 전제 [RF-D028](../refactoring/decisions.md#1-확정-결정) (2)).
- 대사 포트 구현(ST-W08). 판정 규칙은 [ST-D015](decisions.md#1-확정-결정), Timeout은 [ST-D016](decisions.md#1-확정-결정), 등록 방식은 [ST-D017](decisions.md#1-확정-결정)이다:
  - `app/StreamActivityLookup`(`ActiveStreamLookup` 구현, 조건 없이 `@Component`): `findById`로 세션을 먼저 읽고(Repository 호출의 조회 트랜잭션만, 바깥 트랜잭션 없음)
    상태별로 판정한다. 연결 식별자는 정규 UUID 표기인지 검사하고, MediaMTX 조회는 포트 `app/MediaSessionReader`(결과 `PublishSessionState`)로 한다.
    `DataAccessException`과 MediaMTX 조회의 `UNKNOWN`(판정 불가)·`UNAVAILABLE`(장애)을 UNAVAILABLE로 바꾼다. 세션을 바꾸지 않는다.
  - `out/MediaMtxSessionClient`(조회 포트 구현, 종료 포트는 위 명시적 종료): `RestClient` + `JdkClientHttpRequestFactory`로 `GET /v3/webrtc/sessions/get/{id}`를 부르고 응답 필드(`id`·`state`·
    `peerConnectionEstablished`, 404의 `error`)만 record로 읽는다(전역 Jackson 설정 변경 없음). `RestClientException`(통신 실패·Timeout·역직렬화 실패)만 잡고 재시도하지 않는다. 연결 실패·Timeout·5xx는 UNAVAILABLE, 그 밖은 UNKNOWN이다.
    `findPathPublisher(streamPathId, connectionId)`는 `GET /v3/paths/get/live/{streamPathId}`의 `ready=true`·송출자(`source`)가 그 `webRTCSession`일 때만 PUBLISHING이고, 장애는 UNAVAILABLE, 그 밖은 UNKNOWN이다.
    `findPublishingConnections()`는 `GET /v3/webrtc/sessions/list`의 모든 페이지(100건씩)를 읽어 `state=publish`·연결 성립 항목의 ID만 돌려주고, 한 페이지라도 읽지 못하면 비어 있는 `Optional`이다. 목록 순회는 시청자 수 집계와 공유하며 `pageCount`가 없거나 음수면 응답 이상이고, 1,000페이지(`MAX_PAGES`, [ST-D048](decisions.md#1-확정-결정))를 넘으면 더 읽지 않고 비어 있다(ST-W15). 형식이 잘못된 Content-Type(`InvalidMediaTypeException`)은 JSON이 아닌 응답으로 보고, 단건 조회에서는 5xx가 아니면 UNKNOWN이다. 로그에는 가장 구체적인 원인 클래스 이름과 HTTP 상태 코드만 남긴다(예외 메시지·응답 본문·식별자 없음).
  - `out/MediaMtxProperties`(`streaming.mediamtx.api-base-url`·`connect-timeout`·`read-timeout`, 기본값과 기동 실패 조건은 ST-D016). 기동 중 MediaMTX를 부르지 않는다.
  - broadcast의 `ObjectProvider` 조회·구현체 누락 WARN은 그대로이고, 이제 운영 앱에서는 구현체가 있어 기동 LIVE 대사가 실행된다([broadcast module.md 2장](../broadcast/module.md#2-as-is)).
- 테스트: 모듈 `StreamSessionTest`·`StreamSessionSchemaConstraintTest`·`StreamSessionRepositoryAdapterTest`·`StreamSessionConnectionReleaseTest`(조회 뒤 연결 반환, ST-T063·ST-T065·ST-T066)·`StreamSessionServiceIntegrationTest`·
  `StreamActivityLookupTest`·`MediaMtxSessionClientTest`(JDK HttpServer 스텁)·`MediaMtxPropertiesTest`·`PublishCredentialsTest`·`PublishPropertiesTest`·
  `PublishAuthorizationServiceTest`·`PublishAuthorizationIntegrationTest`·`StreamStartServiceTest`·`StreamPlaybackServiceTest`·`PublishSignalServiceTest`·`StreamStopServiceTest`·`StreamStopConcurrencyIntegrationTest`·`MediaMtxAuthBodyTest`·`ViewerCountCacheTest`·`ViewerCountServiceTest`·`ViewerCountPropertiesTest`·`StreamReconciliationServiceTest`·`StreamReconciliationRunnerTest`·`RepeatedFailureLogTest`, app `PublishSignalPoolIntegrationTest`(동시 신호와 연결 풀, ST-T064)·`StreamReconciliationCycleIntegrationTest`(주기 대사, 실제 PostgreSQL + MediaMTX 스텁)·`StreamingReconciliationIntegrationTest`(실제 구현체로 기동 LIVE 대사, 스텁은 Control API Basic 비밀이 없으면 401)·
  `StreamingStartApiIntegrationTest`·`StreamingPlaybackApiIntegrationTest`·`StreamingStopApiIntegrationTest`·`MediaMtxAuthEndpointIntegrationTest`·`MediaMtxSignalEndpointIntegrationTest`·`StreamingViewerCountApiIntegrationTest`(MediaMTX 스텁)·`StreamingOpenApiIntegrationTest`·`StreamingApiContractIntegrationTest`(공개 API 6개 응답 계약과 OpenAPI 문서 양방향 대조, ST-W16)·`StreamingCompositeRaceIntegrationTest`(진입점 사이 복합 경쟁, MediaMTX 스텁, ST-W16)(영속성·통합 클래스는 실제 PostgreSQL). 모듈 경계·순환 의존은 app `ModuleBoundaryTest`(G-D015). 인프라 자동 확인은 [smoke.sh](../../infrastructure/docker/streaming/smoke.sh), 실기기 HTTPS 실행 환경(ST-W18)은 [smoke-device.sh](../../infrastructure/docker/streaming/smoke-device.sh). 실행 결과는 [regression-log.md](regression-log.md).

## 3. 공개 API

- REST API: `POST /api/v1/broadcasts/{id}/start`(송출 준비, 1.5·[ST-D023](decisions.md#1-확정-결정)), `/reconnect`(재연결, [ST-D035](decisions.md#1-확정-결정)), `/stop`(명시적 종료, [ST-D036](decisions.md#1-확정-결정)), 공개 조회 `GET /api/v1/broadcasts/{id}/stream`·`/stream/status`([ST-D031](decisions.md#1-확정-결정)·[ST-D032](decisions.md#1-확정-결정))·`/viewers`([ST-D047](decisions.md#1-확정-결정)). 내부 엔드포인트 `POST /internal/streaming/mediamtx/auth`·`/internal/streaming/mediamtx/signals`는 MediaMTX 전용이고
  API 문서에 싣지 않는다(Caddy가 외부 전달을 막는다).
- 다른 모듈에 내보내는 것은 broadcast 대사 포트 `ActiveStreamLookup`의 구현체 `StreamActivityLookup` Bean뿐이다(계약은 broadcast 소유).

## 4. 다른 모듈 의존

- To-Be 의존 방향은 1.1과 [BC-D007](../broadcast/decisions.md#1-확정-결정)이다. 현재 코드 의존은 global(JPA 공통 설정·BaseTimeEntity·Clock, 인증 주체 `AuthenticatedMember`·`@CurrentMember`, `BusinessException`·`ErrorCode`·`CommonErrorCode`, `OpenApiConfig`)과
broadcast 공개 계약(`broadcast.app.api`의 `ActiveStreamLookup`·`ActiveStreamStatus`, `BroadcastQueryApi`의 `checkPublishAllowance`·`findStatus`·`findStatusByStreamPathId`·`findLiveBroadcasts`(`LiveBroadcast`),
`BroadcastTransitionApi`의 `confirmPublish`·`interrupt`, `BroadcastTransitionResult`, `BroadcastStatusView`·`BroadcastState`·`PublishAllowance`)이고 member 의존은 없다(회원 상태는 broadcast 송출 허용이 확인한다).

## 5. 데이터 모델

- 테이블 `stream_sessions`(ST-W07): 원문 3장 10열에 자격증명 해시 열과 낙관적 잠금 version 열을 더한다. 자격증명은 SHA-256 해시만 UNIQUE로 저장하고 원문은 저장하지 않는다
  ([ST-D014](decisions.md#1-확정-결정)). 상태 값은 6상태이고, `broadcast_id` 부분 UNIQUE 인덱스(유효 세션 4상태)로 방송당 유효 세션 하나를 지킨다
  ([ST-D012](decisions.md#1-확정-결정)). 연결 식별자 조회용 일반 인덱스를 둔다([ST-D058](decisions.md#1-확정-결정)). 열·제약의 실제 정의는 2장 As-Is와 마이그레이션 파일이다.
- 확정: 세션 ID는 UUID(broadcast 계약의 `streamSessionId`와 같은 값), `broadcast_id`·`publisher_id`는 다른 모듈 데이터를 가리키는 논리 참조이며 FK·JPA 연관을 두지
  않는다(원문 3장, [BC-D007](../broadcast/decisions.md#1-확정-결정)). 시간은 TIMESTAMPTZ·`Instant`(원문 11.2). 사용한 세션 기록은 broadcast의 `broadcast_stream_sessions`가
  따로 가지며([BC-D059](../broadcast/decisions.md#1-확정-결정)) streaming 테이블이 대신하지 않는다.
