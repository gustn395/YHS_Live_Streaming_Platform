# chat — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

기획안 원문은 [source-plan.md](source-plan.md)이고, 원문과 다른 확정 정책은 그 머리말 대조표에 있다. 미결의 후보안은 여기에 적지 않고
결정한 Issue가 이 절을 고친다([CH-D002](decisions.md#1-확정-결정)).

### 1.1 책임과 경계

- 소유: 채팅 메시지(저장·조회·논리 삭제·만료 삭제), WebSocket/STOMP 처리, 전송 제한, 채팅 접속 상태(원문 6장).
- 소유하지 않음: 방송 상태의 판정·전이(broadcast), 회원 인증·토큰 발급과 로그인 세션 폐기(member·global), 결제·후원 거래(donation),
  영상 송출과 시청자 수(streaming). Chat은 Streaming·MediaMTX에 의존하지 않고 방송 상태를 기준으로 동작한다(원문 11장).
- 다른 모듈의 Entity·Repository를 쓰지 않고 공개 계약과 ID만 쓴다([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙), [G-D015](../policy.md#3-공통-결정-이력)).

### 1.2 기존 계약 재사용 (확정, 코드 기준 2026-12-13)

| 필요 | 쓰는 계약 | 원본 | 비고 |
| --- | --- | --- | --- |
| 현재 회원 | `@CurrentMember`(`AuthenticatedMember`: memberId·role·sessionId) | [G-D006](../policy.md#3-공통-결정-이력) | REST에 쓴다. WebSocket은 핸드셰이크 인증 결과를 연결 Principal로 이어받는다([CH-D015](decisions.md#1-확정-결정)) |
| 로그인 세션 유효성 | global `LoginSessionVerifier.verify(sessionId, memberId)` | [G-D007](../policy.md#3-공통-결정-이력) | 세션 폐기 반영. Access Token 유효기간과 별개([CH-D002](decisions.md#1-확정-결정) (1)). WebSocket SEND마다 재검증([CH-D016](decisions.md#1-확정-결정)) |
| 토큰 만료 시각 | global 인증 결과 details(만료 시각만 담는 record) | [G-D023](../policy.md#3-공통-결정-이력) | WebSocket SEND마다 만료 확인, 없거나 타입이 다르면 실패([CH-D016](decisions.md#1-확정-결정)). record는 global `AccessTokenExpiry(expiresAt)` |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 기록 조회·WebSocket 연결 경로 등록 |
| 회원 닉네임 | `member.app.api.MemberQueryApi`(`findById`, `findAllByIds` 최대 100개) | [member module.md](../member/module.md) 3장, [MB-D029](../member/decisions.md#1-확정-결정) | 탈퇴 회원은 고정 닉네임. 닉네임은 저장하지 않고 표시할 때 조회([CH-D009](decisions.md#1-확정-결정)) |
| 클라이언트 IP 제한 단위 | `member.app.api.ClientIpApi` | [MB-D053](../member/decisions.md#1-확정-결정) | 핸드셰이크의 IP별 연결 제한([CH-D055](decisions.md#1-확정-결정)). 판정 규칙과 신뢰 프록시 설정은 member 소유 |
| 방송 상태·소유자 | `broadcast.app.api.BroadcastQueryApi.findStatus` | [broadcast module.md](../broadcast/module.md) 3장, [BC-D015](../broadcast/decisions.md#1-확정-결정)·[BC-D056](../broadcast/decisions.md#1-확정-결정) | 삭제된 방송은 빈 결과. 현재 코드는 잠금 없이 읽는다 |
| 방송 상태 변화 | `BroadcastStarted`·`Interrupted`·`Resumed`·`Ended`·`DeletedEvent` | [BC-D058](../broadcast/decisions.md#1-확정-결정)·[BC-D061](../broadcast/decisions.md#1-확정-결정), Deleted는 [broadcast module.md](../broadcast/module.md) 2장, [G-D019](../policy.md#3-공통-결정-이력) | AFTER_COMMIT 소비, 유실 허용([CH-D032](decisions.md#1-확정-결정)) |
| 오류 응답 | global ProblemDetail 형식 | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | REST 삭제. STOMP는 CONNECT 프레임 `X-XSRF-TOKEN`([CH-D015](decisions.md#1-확정-결정) (4)) |
| 정기 작업 | global 스케줄링, 모듈 설정값으로 자동 실행 끔 | [G-D016](../policy.md#3-공통-결정-이력) | 만료 삭제 |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다. 필요한 변경과 담당만 적는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| `DonationCompletedEvent` 공개 계약 | Donation | CH-BE-12 착수 전 | 반영(donation DN-W06 #253, PR #255). Donation이 `donation.app.api`에 정의하고 Chat이 구현하는 소비 포트다([DN-D013](../donation/decisions.md#1-확정-결정), 호출 계약 [DN-D043](../donation/decisions.md#1-확정-결정)) |
| 실기기 Caddy 허용 목록에 WebSocket 경로 라우팅 추가(기존 접속 경로, Chat 전용 인프라 없음) | 변경은 Chat(CH-BE-03), 설정 파일은 Streaming 인프라(`infrastructure/caddy/Caddyfile.device`, streaming Issue #134 작업이 PR #137로 main 병합) | CH-BE-03 | 반영(#149, PR #152): `/ws/chat` 하나만 Spring으로, smoke에 Upgrade·CONNECT 검사([CH-D019](decisions.md#1-확정-결정)) |
| global 인증 결과 details에 검증된 토큰 만료 시각 추가(`AuthenticatedMember` 불변) | 결정은 공통([G-D023](../policy.md#3-공통-결정-이력)), 변경은 Chat(CH-BE-03), 파일은 global 인증 필터 | CH-BE-03 | 반영(#149, PR #152): `AccessTokenExpiry` |
| 클라이언트 IP 판정 공개 계약 | 결정·변경은 Chat(CH-BE-13), 파일은 `member.app.api`([MB-D053](../member/decisions.md#1-확정-결정)) | CH-BE-13 | 반영(#180): `ClientIpApi` |
| Vite 개발 프록시 WebSocket 연결 | Chat(CH-FE-01), 파일은 frontend | CH-FE-01 | 구현(#154, 커밋 전): `frontend/vite.config.ts` 정규식 키 `'^/ws/chat$'`, `/ws/chat` 정확한 경로만, 확인은 frontend chat E2E-20([FE-D145](../frontend/chat/decisions.md#1-확정-결정), CH-U17 확정) |
| Broadcast 이벤트 유실 허용 범위 표시([BC-U06](../broadcast/decisions.md#2-미결) Chat 몫) | Chat(결정), broadcast decisions 행 갱신 | CH-BE-06 | 반영(#161): Chat 몫 [CH-D032](decisions.md#1-확정-결정), 다른 소비자 몫은 미결 유지 |
| Member 탈퇴·닉네임 변경 알림 | — | — | 불필요(닉네임을 저장하지 않음, [CH-D009](decisions.md#1-확정-결정)) |

### 1.4 REST API (원안, 원문 4.1)

확정 계약은 구현 때 Swagger Spec(`ApiV1ChatSpec`, Tag Chat)과 이 표에 적는다. 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력)이다.

| Method | 경로 | 원안 권한 | 계약·결정 시점 |
| --- | --- | --- | --- |
| GET | `/api/v1/broadcasts/{id}/chats` | 공개 | 확정(CH-BE-02): 상태별 응답 [CH-D011](decisions.md#1-확정-결정), `before`·`size` 커서와 응답 형식 [CH-D012](decisions.md#1-확정-결정), 만료 제외 [CH-D013](decisions.md#1-확정-결정), 닉네임 [CH-D014](decisions.md#1-확정-결정). 이후 방향 조회 `after`는 [CH-D040](decisions.md#1-확정-결정)(CH-BE-08). 시각 기준 조회 `from`은 [CH-D080](decisions.md#1-확정-결정)·입력 규칙 [CH-D081](decisions.md#1-확정-결정)·SQL과 인덱스 [CH-D082](decisions.md#1-확정-결정)·동시 실행 제한 503 `CHAT_HISTORY_BUSY` [CH-D083](decisions.md#1-확정-결정)(RC-BE-09) |
| DELETE | `/api/v1/broadcasts/{id}/chats/{messageId}` | 작성자·방송 소유자, Access 쿠키 + CSRF | 확정(CH-BE-07): 성공 204(본문 없음). 반복·동시 삭제 [CH-D034](decisions.md#1-확정-결정), 판정 순서·404·403 [CH-D035](decisions.md#1-확정-결정), 유형 범위 [CH-D036](decisions.md#1-확정-결정), 삭제 알림 [CH-D037](decisions.md#1-확정-결정)·[CH-D038](decisions.md#1-확정-결정), 삭제자 미기록 [CH-D039](decisions.md#1-확정-결정) |
| GET | `/api/v1/broadcasts/{id}/chats/connections` | 공개 | 확정(CH-BE-09, 원안에 없는 추가 경로): 집계 단위 [CH-D044](decisions.md#1-확정-결정), 응답·상태별 값·방송 삭제 [CH-D047](decisions.md#1-확정-결정), 집계 불가 [CH-D048](decisions.md#1-확정-결정) |

기록 조회 항목의 후원 필드는 [CH-D072](decisions.md#1-확정-결정), 후원자 회원 ID 비공개는 [CH-D077](decisions.md#1-확정-결정), 후원 메시지의 삭제 권한은 [CH-D076](decisions.md#1-확정-결정)(CH-BE-12)이다.

### 1.5 WebSocket/STOMP

계약 원본은 [stomp-protocol.md](stomp-protocol.md)다. 연결 인증·출처 검증은 [CH-D015](decisions.md#1-확정-결정), 연결 중 재검증·오류 구분은 [CH-D016](decisions.md#1-확정-결정), Destination 인가는 [CH-D017](decisions.md#1-확정-결정), Topic 형식은 [CH-D018](decisions.md#1-확정-결정), 경로·검증은 [CH-D019](decisions.md#1-확정-결정)다. CH-BE-03은 인가 계층까지이고 SEND 처리기·저장·전파는 CH-BE-04다. CH-BE-04의 상태 판정은 [CH-D020](decisions.md#1-확정-결정), 저장 잠금 대기 한도는 [CH-D021](decisions.md#1-확정-결정), 개인 오류는 [CH-D022](decisions.md#1-확정-결정), 전송 요청 처리는 [CH-D023](decisions.md#1-확정-결정), 커밋 뒤 전파 실패는 [CH-D024](decisions.md#1-확정-결정)이고 처리 순서는 [stomp-protocol.md](stomp-protocol.md) 3.2절이다. CH-BE-05의 전송 제한 방식·설정은 [CH-D025](decisions.md#1-확정-결정), 검사 위치·차감은 [CH-D026](decisions.md#1-확정-결정), 초과·확인 불가 응답은 [CH-D027](decisions.md#1-확정-결정)이다. CH-BE-06의 방송 상태 알림 형식은 [CH-D028](decisions.md#1-확정-결정), 값과 순서는 [CH-D029](decisions.md#1-확정-결정), 삭제 알림은 [CH-D030](decisions.md#1-확정-결정), 삭제된 방송의 메시지는 [CH-D031](decisions.md#1-확정-결정), 유실과 실패 격리는 [CH-D032](decisions.md#1-확정-결정)다. CH-BE-08의 구독 등록 확인(RECEIPT)은 [CH-D041](decisions.md#1-확정-결정), 클라이언트의 복구·삭제 보정 계약은 [CH-D042](decisions.md#1-확정-결정), 복구 범위와 한계는 [CH-D043](decisions.md#1-확정-결정)이다. CH-BE-09의 접속 기록과 만료는 [CH-D045](decisions.md#1-확정-결정), 갱신 실행과 서버 heartbeat는 [CH-D046](decisions.md#1-확정-결정), 장애 격리는 [CH-D048](decisions.md#1-확정-결정)이다. 구성 요소 배치는 2장 As-Is "WebSocket 연결·인증·인가"·"방송 상태 알림"에 있다.

설계 세부(CH-BE-03 ④, 2026-12-14):

- 허용 출처 설정은 기본값 없는 필수 환경변수 `CHAT_WEBSOCKET_ALLOWED_ORIGINS`(쉼표 구분)이고 test 프로필만 설정 파일에 둔다([CH-D015](decisions.md#1-확정-결정) (3)). 예시 파일뿐 아니라 실제 전달 경로(CI workflow, 실행 스크립트·Compose, 실행 문서)에 모두 넣는다.
- CONNECT CSRF는 Spring Security 메시징 기본 XOR 인터셉터 대신 원값 비교 인터셉터로 검증한다. 바꿀 때 SecurityContext 전달·인가 인터셉터의 등록과 실행 순서를 유지하고, 정상 CONNECT와 CSRF 검증을 거치지 않은 SEND·SUBSCRIBE가 통과하지 않음을 검증한다. 기존 HTTP CSRF 구성([G-D014](../policy.md#3-공통-결정-이력))은 바꾸지 않는다.
- ERROR 프레임 code는 global 오류 코드를 같은 의미로 재사용하고, 예상하지 못한 내부 예외는 `COMMON_INTERNAL_ERROR`로 처리한다. 예외 메시지·Stack Trace·인증 정보는 프레임에 넣지 않는다([stomp-protocol.md](stomp-protocol.md) 4장).

### 1.6 후원 알림 (CH-BE-12)

Chat이 Donation의 소비 포트 `DonationCompletedConsumer`를 구현한다. 호출·재시도·기한은 Donation이 맡는다([DN-D043](../donation/decisions.md#1-확정-결정)~[DN-D045](../donation/decisions.md#1-확정-결정)).

| 항목 | 설계 | 근거 |
| --- | --- | --- |
| 데이터 | `chat_messages`에 후원 ID·금액 컬럼, 유형별 CHECK | [CH-D071](decisions.md#1-확정-결정) |
| 응답·전파 | 기록 조회와 `CHAT_MESSAGE`가 같은 필드를 쓴다. 후원자의 회원 ID는 null로 보낸다 | [CH-D072](decisions.md#1-확정-결정), [CH-D077](decisions.md#1-확정-결정) |
| 방송 상태 | 삭제되지 않은 방송이면 저장 | [CH-D073](decisions.md#1-확정-결정) |
| 처리 순서·멱등·만료 | 잠금 → 후원 ID 조회 → 시각 읽기 → 만료 판정 → 방송 확인 → 저장 → 커밋 뒤 전파 | [CH-D074](decisions.md#1-확정-결정) |
| 실패 | 예외로 알리고 재시도는 Outbox에 맡긴다 | [CH-D075](decisions.md#1-확정-결정) |

**배포 순서와 롤백 제약(④ 승인 조건)**

- 순서: **새 Frontend를 먼저(또는 함께) 배포하고 그다음 Backend를 배포한다.** 새 Frontend는 `donationAmount`가 없는 이전 Backend의 TEXT 응답도 null로 읽는다.
  이전 Frontend는 DONATION을 형식 오류로 보므로, Backend를 먼저 배포하면 후원 메시지가 섞인 기록 페이지 전체가 조회 실패로 보인다(실시간 메시지는 그 한 건만 버린다). 배포 전에 열어 둔 화면도 새로고침할 때까지 같다.
- 마이그레이션 적용 순서: 번호가 낮은 파일이 나중에 들어오면 이미 높은 번호를 적용한 DB에서 Flyway 검증이 실패해 기동하지 못한다(`out-of-order`를 켜지 않음). 먼저 병합된 #256이 `V20261227_1`이므로
  이 작업은 `V20261227_2`다. 병합 전에 main에 더 큰 번호가 들어오면 이 파일의 번호를 그보다 크게 바꾼다. 이미 병합된 파일은 바꾸지 않는다.
- 마이그레이션은 컬럼 추가와 제약 교체라서 이전 Backend의 TEXT 저장과 충돌하지 않는다.
- 롤백: DONATION 행이 하나라도 저장된 뒤에 이전 Backend로 돌아가면, 이전 코드가 이 유형을 읽지 못해 그 행이 든 기록 조회와 그 메시지의 삭제가 서버 오류가 된다. 되돌리기보다 고친 버전을 다시 배포한다.
  꼭 되돌려야 하면 DONATION 행의 처리를 먼저 정해야 한다. 자동 롤백 기능과 되돌리는 마이그레이션은 만들지 않았다.
- 이전 Backend에는 소비자가 없어 그동안의 후원 이벤트는 보류된다([DN-D042](../donation/decisions.md#1-확정-결정)). 24시간 기한이 지난 이벤트는 다시 배포해도 전달되지 않는다([DN-D044](../donation/decisions.md#1-확정-결정)).
- 이전 버전을 실제로 띄워 확인한 것은 아니다(코드로 판단). 화면이 이전 응답을 읽는 것은 FE-T127 테스트로 확인했다.

## 2. As-Is

2026-12-27 RC-W10(RC-BE-09, Issue #279) 코드 기준. 후원 확정 이벤트 소비(DONATION 메시지), 기록 조회 REST(이전·이후 방향, 시각 기준), 채팅 Topic 구독 등록 확인, WebSocket/STOMP 연결·인증·인가, 메시지 전송(저장·Topic 전파·개인
오류), 회원 단위 전송 제한(Redis), 방송 이벤트 소비와 상태·삭제 알림, 메시지 논리 삭제와 삭제 알림, 채팅 접속자 수 집계·조회(Redis), 만료 메시지 물리 삭제, 연결당 구독·IP별 연결 제한, outbound 과부하 보호가 있다.

- 빌드: [modules/chat/build.gradle.kts](../../backend/modules/chat/build.gradle.kts) — `:modules:global`(JPA 공통 설정), `:modules:broadcast`·`:modules:member`·`:modules:donation`(공개 계약만), springdoc,
  `spring-boot-starter-websocket`·`spring-security-messaging`(CH-BE-03), `spring-boot-starter-data-redis`(전송 제한 CH-BE-05, member와 같은 Redis 연결), 테스트용 data-jpa-test·Testcontainers PostgreSQL·Flyway(streaming과 같은 묶음).
- domain: `MessageContent`(본문 입력 규칙의 유일한 구현, [CH-D006](decisions.md#1-확정-결정). 생성자 직접 호출도 같은 검사),
  `InvalidMessageContentException`(사유 CONTROL_CHARACTER·MALFORMED_SURROGATE·BLANK·TOO_LONG·NOT_NORMALIZED, 오류 코드 연결은
  CH-BE-04), `MessageType`(TEXT·DONATION), `RetryMatch`(SAME·CONFLICT), `ChatMessage` Entity(`text(...)`·`donation(...)` 생성, `matchRetry`([CH-D007](decisions.md#1-확정-결정)),
  `visibleContent()`는 논리 삭제이거나 본문 없는 후원이면 빈 값, `canBeDeletedBy`는 유형별 삭제 권한 판정). 생성 시각은 호출자가 `Instant`로 넘기고 마이크로초로 자른다(Entity는
  Clock에 의존하지 않는다). `BaseTimeEntity`를 쓰지 않아 `updated_at`이 없다.
- app: `ChatMessageRepository` 포트(`lockBroadcast`·`append`·`findBySenderAndClientMessageId`·`findByDonationId`·`findById`·`markDeleted`·`findHistory`·`findHistoryAfter`·`findFirstVisibleIdFrom`·`deleteExpired`). 모듈 안에서만 쓰며 공개 API가 아니다.
  `ChatHistoryService`(기록 조회, 아래 "기록 조회"), `ChatHistoryPage`·`ChatHistoryItem`(생성은 `ChatHistoryItem.of(메시지, 닉네임)` 하나로 기록 조회·전파가 같은 필드를 쓴다), `ChatErrorCode`(BROADCAST_NOT_FOUND·MESSAGE_NOT_FOUND·HISTORY_BUSY·
  BROADCAST_NOT_LIVE·MESSAGE_ID_CONFLICT·SEND_BUSY, 뒤의 셋은 STOMP 개인 오류 code로만 쓴다),
  후원 메시지(아래 "후원 메시지": `ChatDonationService`·`InvalidDonationEventException`), 커밋 뒤 전파 `ChatMessagePropagator`(전송과 후원이 함께 쓴다),
  메시지 전송(아래 "메시지 전송": `ChatSendService`·`ChatSendCommand`·`ChatSendResult`·`ChatSendRejectedException`, 발행 포트
  `ChatMessagePublisher`, 저장소 포트 예외 `ChatMessageLockTimeoutException`·`ChatMessageIdConflictException`, `ChatMessageProperties`),
  전송 제한(아래 "전송 제한": 포트 `ChatSendRateLimiter`·`ChatSendRateLimitUnavailableException`, `ChatRateLimitProperties`), outbound 과부하 보호(아래 "outbound 과부하 보호": 포트 `ChatDeliveryBacklog`, `ChatSendOverloadPolicy`·`ChatOutboundProperties`), 방송 상태 알림(아래 "방송 상태 알림": 포트 `ChatBroadcastNoticePublisher`), 메시지 삭제(아래 "메시지 삭제": `ChatDeleteService`, 포트 `ChatDeletionPublisher`), 접속자 수(아래 "접속 상태·접속자 수"),
  `ChatRetentionProperties`(`chat.retention.period`, 기본 30일, 0 이하 기동 실패, 만료 기준 계산 `expiryCutoff(now)`, [CH-D013](decisions.md#1-확정-결정)), 만료 삭제(아래 "만료 삭제": `ChatRetentionCleanupService`·`ChatRetentionCleanupProperties`),
  `ChatSubscriptionService`(구독 대상 확인: `findStatus`가 있으면 구독 가능, 상태 무관, [CH-D017](decisions.md#1-확정-결정) (1)).
- in: `ApiV1ChatController`·`ApiV1ChatSpec`(Tag Chat)·`dto`(`ChatHistoryResponse`·`ChatMessageResponse`·`ChatConnectionCountResponse`), `ChatPublicEndpoints`
  (`GET /api/v1/broadcasts/{id:\d+}/chats`·`GET /api/v1/broadcasts/{id:\d+}/chats/connections`와 WebSocket 핸드셰이크 `GET /ws/chat`만 공개), `ChatBroadcastEventListener`(방송 이벤트 소비), `ChatRetentionCleanupRunner`(만료 삭제 예약), `ChatOpenApiConfig`(삭제 Spec의 보안 요구사항을 "쿠키 그리고 CSRF"로 합침).
- in/websocket: 아래 "WebSocket 연결·인증·인가"와 "메시지 전송"(`ChatSendController`·`ChatSendRequest`·`ChatPersonalErrorSender`).
- out: `ChatMessageRepositoryAdapter`·`ChatMessageJpaRepository`·`ChatMessageLockKey`, Topic 발행 `StompChatMessagePublisher`·`StompChatBroadcastNoticePublisher`·`StompChatDeletionPublisher`(봉투 `ChatTopicEvent`), 전송 제한 `RedisChatSendRateLimiter`(Lua `resources/redis/chat/send_rate_limit.lua`), outbound 대기 작업 수 `OutboundChannelBacklog`. 설계 세부는 아래 "저장 잠금". 기록 조회 쿼리는
  방향별 JPQL 메서드 3개(`findLatestVisible`·`findVisibleBefore`, 오름차순 `findVisibleAfter`)와 시각 기준 시작 ID를 찾는 `findVisibleIdsFrom`이고 `deleted_at IS NULL AND created_at > cutoff`를 조건에 넣은 뒤 `Limit`을 적용한다.
- 테스트: 도메인 단위(`MessageContentTest`·`ChatMessageTest`·`ChatMessageLockKeyTest`), app 단위(`ChatHistoryServiceTest`·`ChatHistoryPropertiesTest`·`ChatRetentionPropertiesTest`·
  `ChatSendServiceTest`·`ChatDonationServiceTest`·`ChatDeleteServiceTest`·`ChatMessagePropertiesTest`·`ChatRateLimitPropertiesTest`·`ChatOutboundPropertiesTest`·`ChatSendOverloadPolicyTest`·`ChatPresencePropertiesTest`·`ChatPresenceTrackerTest`·`ChatPresenceSynchronizerTest`·`ChatPresenceServiceTest`·`ChatRetentionCleanupPropertiesTest`·`ChatRetentionCleanupServiceTest`), in 단위(`UtcInstantEditorTest`·`ChatRetentionCleanupRunnerTest`·`ChatBroadcastEventListenerTest`·`ChatPresenceBroadcastListenerTest`·`ChatPresenceRefreshSchedulerTest`), out 단위(`RedisChatSendRateLimiterTest`·`OutboundChannelBacklogTest`), Redis(`RedisChatSendRateLimitScriptTest`·`RedisChatPresenceStoreTest`),
  PostgreSQL(`ChatMessageSchemaConstraintTest`·`ChatMessageRepositoryAdapterTest`·`ChatMessageAppendLockIntegrationTest`·`ChatMessageHistoryQueryTest`·`ChatHistoryFromConcurrencyTest`·`ChatReplayStartIndexTest`·`ChatReplayStartMigrationTimeoutTest`·
  `ChatMessageSendFailureIntegrationTest`·`ChatMessageConcurrentConflictIntegrationTest`·`ChatRetentionCleanupPersistenceTest`·`ChatMessageExpiryPlanTest`·`ChatDonationPersistenceTest`),
  app 통합(`chat.ChatRetentionCleanupIntegrationTest`·`chat.ChatRetentionCleanupIsolationIntegrationTest`·`chat.ChatHistoryApiIntegrationTest`·`chat.ChatHistoryFromLimitIntegrationTest`·`chat.ChatOpenApiIntegrationTest`). WebSocket은 in 단위(`ChatWebSocketPropertiesTest`·
  `ChatOriginHandshakeInterceptorTest`·`ChatMessageAuthorizationManagerTest`·`ChatSendAuthenticationCheckTest`·`ChatStompErrorHandlerTest`·`ChatSubscriptionReceiptInterceptorTest`·`ChatPresenceInterceptorTest`·`ChatPresenceSessionListenerTest`·`ChatConnectionLimiterTest`·`ChatConnectionLimitInterceptorTest`·`ChatConnectionSlotHandlerTest`·`ChatLimitWarningsTest`), 실제 Tomcat(`ChatConnectionSlotServerTest`),
  app 단위(`ChatSubscriptionServiceTest`), 실제 포트 app 통합(`chat.ChatOutboundOverloadIntegrationTest`·`chat.ChatWebSocketIntegrationTest`·`chat.ChatWebSocketSessionStoreFailureIntegrationTest`·
  `chat.ChatDonationIntegrationTest`·`chat.ChatMessageSendIntegrationTest`·`chat.ChatSendStateRaceIntegrationTest`·`chat.ChatSendRateLimitIntegrationTest`·`chat.ChatBroadcastEventIntegrationTest`·`chat.ChatMessageDeleteIntegrationTest`·`chat.ChatReconnectRecoveryIntegrationTest`·`chat.ChatPresenceIntegrationTest`·`chat.ChatPresenceOutageIntegrationTest`·`chat.ChatConnectionLimitIntegrationTest`·`chat.ChatConnectionLimitUntrustedProxyIntegrationTest`, 준비 도구 `chat.ChatSendFixtures`, 클라이언트는 `testsupport.RawStompClient`). 실행 결과는 [regression-log.md](regression-log.md).

**WebSocket 연결·인증·인가([CH-D015](decisions.md#1-확정-결정)~[CH-D017](decisions.md#1-확정-결정), CH-BE-03 ④ 설계 세부)**

- `ChatWebSocketConfig`: `@EnableWebSocketMessageBroker`·`@EnableWebSocketSecurity`. 엔드포인트 `/ws/chat`(SockJS 없음), Simple Broker
  `/topic`·`/queue`(selector 헤더 필터 끔), 애플리케이션 접두어 `/app`, 사용자 Destination 접두어 `/user`. 오류 처리기는 `ChatStompErrorHandler`. `csrfChannelInterceptor` 빈(원값 비교 `CsrfChannelInterceptor`)으로
  Spring Security 기본 XOR 인터셉터를 바꾸고, `AuthorizationManager<Message<?>>` 빈으로 인가 규칙을 넣는다. 인바운드 채널 순서는 Spring Security가
  정한 SecurityContext → CSRF → 인가 그대로다(통합 테스트로 확인). HTTP CSRF 구성은 바꾸지 않았다.
- 설정: `ChatWebSocketProperties`(`chat.websocket.allowed-origins` = 필수 환경변수 `CHAT_WEBSOCKET_ALLOWED_ORIGINS`, test 프로필은
  `application-test.yml`의 `https://app.test`). 항목을 브라우저 Origin 형식(소문자 scheme·host, IPv6는 WHATWG 압축형으로 DNS 조회 없이 직렬화·zone 거부, 기본 port 생략)으로 정규화하고 형식 오류·빈 목록은 기동 실패.
  공급처: 로컬 개발 `.env.example`, 로컬 E2E [frontend test-spec](../frontend/test-spec.md) 3장, e2e-ci `.github/workflows/e2e-ci.yml`, 실기기
  [media-protocol.md](../streaming/media-protocol.md) 5.1·streaming `.env.example` 안내, 변수 설명 [backend/README.md](../../backend/README.md) 4장.
- `ChatOriginHandshakeInterceptor`: Origin 헤더가 정확히 하나이고 그 값이 (설정 때 정규화한) 목록에 글자 그대로 있을 때만 통과, 아니면 403(들어온 값은 정규화하지 않으므로 대소문자·기본 port만 다른 값도 거부). Spring 기본 Origin 검사에도 같은 목록을 넣는다(우리 인터셉터 뒤에 실행).
- `ChatMessageAuthorizationManager`: CONNECT는 허용하고 세션 속성에 "CONNECT 통과"를 표시한다(CSRF 인터셉터 뒤에 실행되므로 CSRF를 통과한
  CONNECT만 표시된다). DISCONNECT·heartbeat는 바로 허용, 그 밖은 표시가 있을 때만. SUBSCRIBE는 `/topic/chat/{1 이상 정수}` + `ChatSubscriptionService`
  또는 정확히 `/user/queue/errors`이고 principal이 `AuthenticatedMember`인 로그인 연결([CH-D022](decisions.md#1-확정-결정) (5)), SEND는 `/app/chat/{1 이상 정수}/send` + `ChatSendAuthenticationCheck`, UNSUBSCRIBE는 허용, 나머지(ACK·NACK·BEGIN·COMMIT·ABORT, 개인 오류 큐 밖의 `/user/**` 등)는 거부.
  거부는 `ChatStompRejectedException(ErrorCode)`로 끝낸다. CONNECT 통과 표시 판정 `connected(headers)`는 ERROR 처리기도 같이 쓴다.
- `ChatSendAuthenticationCheck`: principal `AuthenticatedMember`와 details `AccessTokenExpiry`가 아니면 실패, `clock.instant() ≥ expiresAt`이면
  실패(세션 저장소를 부르지 않음), `LoginSessionVerifier`가 ACTIVE가 아니면 실패. 저장소 장애 예외는 그대로 올린다.
- `ChatStompErrorHandler`: ERROR 프레임 `message` 헤더에 code만, 본문은 비운다. 원인 사슬에서 `ChatStompRejectedException` → 그 code,
  `LoginSessionStoreUnavailableException` → `AUTH_SESSION_STORE_UNAVAILABLE`, `CsrfException` → `AUTH_CSRF_INVALID`, `AccessDeniedException` →
  `AUTH_ACCESS_DENIED`, 그 밖은 `COMMON_INTERNAL_ERROR`. Spring 7 `StompSubProtocolHandler`는 CONNECT 전 프레임을 채널에 넘기기 전에
  `IllegalStateException`으로 막으므로(S4 확인), "CONNECT 통과 표시가 없는 세션의 CONNECT 아닌 프레임"이면 `AUTH_ACCESS_DENIED`로 바꾼다(예외 메시지는 보지 않는다).
  브로커·서버가 만든 ERROR(`handleErrorMessageToClient`)도 다시 만든다: 알려진 공통 code면 그 code만, 아니면 `COMMON_INTERNAL_ERROR`, 본문·다른 헤더는 버린다.
  ERROR 프레임을 보낸 뒤의 종료는 `ErrorThenCloseSession`이 한다(아래 "ERROR 전송 뒤 종료").

**구독 등록 확인([CH-D041](decisions.md#1-확정-결정), CH-BE-08)**

- `ChatSubscriptionReceiptInterceptor`(`ExecutorChannelInterceptor`, `ChatWebSocketConfig`가 인바운드 채널에 등록): `SimpleBrokerMessageHandler`가
  SUBSCRIBE를 예외 없이 처리한 뒤, 등록 기록(`RecordedSubscriptionRegistry`, 아래 "등록 판정")에 요청한 WebSocket 세션 ID·구독 ID가 그
  Destination으로 있을 때만 `clientOutboundChannel`로 RECEIPT를 보낸다. 처리 완료만으로 판단하지 않는 이유는 브로커가 멈춰 있거나 구독 ID가
  이미 쓰이면 예외 없이 무시하기 때문이다. `receipt` 헤더가 없거나 채팅 Topic이 아니면 기록을 조회하지 않는다. 확인과 발행 사이는 잠그지
  않으므로, 확인한 뒤에 처리된 해제·연결 종료는 그 RECEIPT를 막지 못한다([CH-D066](decisions.md#1-확정-결정) (4)).
- 구독 ID는 연결마다 처음 쓴 한 번만 확인한다([CH-D041](decisions.md#1-확정-결정) (5), [CH-D066](decisions.md#1-확정-결정) (4)에서 유지). 등록 기록은
  다시 쓴 ID의 새 구독을 등록으로 보지 않지만, 인바운드 처리 순서가 보장되지 않아 늦게 처리된 UNSUBSCRIBE가 확인한 구독을 지울 수 있기 때문이다. `receipt` 유무와 Destination에 관계없이 ID 사용을 프레임이 인바운드 채널에 들어올 때(`preSend`) 세션 속성의
  `SubscriptionIdHistory`에 적는다. 개인 오류 큐는 다른 처리기(`UserDestinationMessageHandler`)가 등록하므로 브로커 작업 직전에 적으면 늦다.
- `SubscriptionIdHistory`는 상한([CH-D041](decisions.md#1-확정-결정) (6)) 확인·기록·비활성화와 "확인 가능 판정 + RECEIPT 발행"을 같은 잠금으로 묶는다.
  그래서 비활성화되거나 ID가 다시 쓰인 뒤에는 먼저 처리를 시작한 구독에도 확인이 나가지 않는다. 비활성화하면 ID를 비우고 상태만 남긴다.
- 이력은 세션 속성에만 있다. 정적 보관이나 종료 이벤트 처리가 없으므로, 연결이 정상·비정상으로 끝나거나 종료 뒤에 구독 처리가 이어져도 세션과
  함께 회수된다(통합 테스트로 확인). 종료 뒤 처리된 구독은 Spring registry와 등록 기록에 남지 않는다([CH-D067](decisions.md#1-확정-결정)).
- 확인 1건마다 등록 기록에서 세션과 구독 ID를 한 번씩 찾는다(Map 조회, 구독 목록 순회 없음, 잠금 없음). 이 비용만 따로 재지는 않았다(CH-BE-11은 연결을 모두 맺은 뒤의 전송을 측정했다). 브로커 스레드·순서 설정은 바꾸지 않았다.

**접속 상태·접속자 수([CH-D044](decisions.md#1-확정-결정)~[CH-D049](decisions.md#1-확정-결정), CH-BE-09, 등록 판정 [CH-D066](decisions.md#1-확정-결정), CH-BE-15)**

- 흐름: 브로커가 프레임을 처리한 뒤 `ChatPresenceInterceptor`(in/websocket, 인바운드 채널. 개인 오류 큐 구독은 `brokerChannel`) → `ChatPresenceService` → `ChatPresenceTracker`(메모리,
  근거 상태) → 신호 → `ChatPresenceSynchronizer`(전용 스레드 `chat-presence`) → `RedisChatPresenceStore`. 채팅 처리 스레드는 Redis·DB를 기다리지 않는다.
- 등록 판정: 알림의 종류가 아니라 브로커에 지금 그 구독이 등록돼 있는지로 정한다. 그래서 늦게 온 UNSUBSCRIBE 알림이 새로 등록된 구독을 지우지
  않는다. 판정은 조회 캐시를 거치지 않고 `RecordedSubscriptionRegistry`(in/websocket, `DefaultSubscriptionRegistry` 상속)의 기록으로 한다
  ([CH-D066](decisions.md#1-확정-결정), 구독 등록 확인과 공용). `ChatWebSocketConfig`가 이 registry를 빈 `chatSubscriptionRegistry`로 만들고
  `BeanPostProcessor`로 Simple Broker에 넣으며, 같은 인스턴스를 두 인터셉터에 준다. 넣을 때 브로커가 캐시 한도·selector 설정을 다시 적용한다.
  - 원인(spring-messaging 7.0.12): 구독 추가는 세션 registry에 `putIfAbsent` → 그때 있는 조회 캐시 항목에 추가, 두 단계다. 그 사이에 같은 구독의
    해제가 끝나면 해제된 구독이 캐시에 다시 들어가, 캐시를 거치는 조회가 등록되지 않은 구독을 돌려준다. 캐시 한도 0에서도 메시지 발행이 만든 항목이
    잠깐 있어 생긴다. 패턴 경로는 래치로 결정적으로, 리터럴 경로(채팅 Topic)는 시간 제한 경쟁으로 registry 수준에서 재현했다
    (`SubscriptionRegistrationRaceTest`, [regression-log.md](regression-log.md) 2026-12-18). 이미 쓰는 ID의 새 구독도 `putIfAbsent`는 실패하지만 캐시에는 들어간다.
  - 기록: 한 세션의 추가·해제·전체 해제를 세션 ID 키 하나의 `ConcurrentHashMap.compute` 안에서 Spring 처리와 함께 실행한다. 기록 값(구독 ID →
    Destination)은 불변 Map으로 통째로 바꾸고, 구독이 없는 세션은 지운다. 판정과 메시지 조회는 잠그지 않는다. 다른 세션은 같은 해시 칸일 때만
    잠깐 기다린다. 같은 세션 안에서는 두 단계 사이에 해제가 끼지 못하므로 위 경로로 조회 캐시가 오염되지도 않는다.
  - 이미 쓰는 ID의 추가는 Spring처럼 기록하지 않고 Spring 처리도 그대로 부른다(메시지 전달 동작은 바꾸지 않는다).
  - 연결 종료 뒤에 처리된 늦은 SUBSCRIBE는 Spring에도 넘기지 않는다([CH-D067](decisions.md#1-확정-결정). 넘기면 Spring이 그 세션의 구독을 다시 만들고, 다시 정리할 종료가 오지 않아
    남는다). `SessionEndMarker`가 인바운드 채널에 DISCONNECT가 들어올 때(정상 DISCONNECT, 비정상 종료·heartbeat 끊김 때 Spring이 보내는
    것 모두) 그 WebSocket 세션의 속성에 종료 표시를 달고, registry는 추가와 같은 세션 잠금 안에서 그 표시를 본다. 표시는 소켓이 닫힌 뒤 브로커가 그 세션의 구독을
    모두 지우는 마지막 정리보다 먼저 달리므로, 표시를 보지 못하고 들어간 추가는 그 정리가 지운다. heartbeat가 끊기면 브로커가 인바운드
    DISCONNECT 없이 먼저 한 번 지우고(표시 없음) 소켓이 닫힌 뒤 한 번 더 지운다. 그 사이에 처리된 추가도 두 번째 정리가 지운다. 끝난 세션 ID를 따로 보관하지 않는다(세션 속성은
    세션과 함께 사라진다).
- 조회 캐시 사용 안 함([CH-D049](decisions.md#1-확정-결정)): `ChatWebSocketConfig`가 브로커의 조회 캐시 한도를 0으로 둔다. 거부된 구독은 캐시에 남지 않아 메시지를 받지
  않는다. 대신 메시지마다 브로커의 전체 구독을 조회한다. 메시지 전달은 이 조회를 쓰므로, 조회하는 동안 잠깐 생기는 캐시 항목에 이미 쓰는 ID의 새
  구독이 들어가 거부된 구독에 메시지가 갈 수 있는 한계([CH-D049](decisions.md#1-확정-결정) (3) ①)는 남는다. 재검토에서 한도 0을 유지했다([CH-D060](decisions.md#1-확정-결정)).
- 개인 오류 큐와 같은 ID: `/user/queue/errors` 구독이 쓰는 ID를 해제 없이 Topic에 다시 쓴 경우도 세지 않는다. Spring은 이 구독을 세션별 이름으로 바꿔
  `brokerChannel`로 보내므로 그 채널에도 인터셉터를 건다. 추적기는 활성 구독만 기억한다. 오류 큐 구독 알림마다 등록 여부를 확인해, 해제된 뒤의 늦은
  알림은 기억하지 않는다. 구독 등록 확인의 ID 이력(`SubscriptionIdHistory`)과는 따로 관리한다. 먼저 해제한 뒤 다시 쓴 ID는 알림 순서가 바뀌어도 센다.
  한계: ID를 해제한 뒤 다시 써도 UNSUBSCRIBE보다 새 SUBSCRIBE를 브로커가 먼저 처리하면 새 구독이 거부되어, 메시지를 받지 못하고 세지도 않는다. 현재
  화면은 구독마다 다른 ID를 쓰므로 해당하지 않는다.
- 연결 객체 `ChatPresenceTracker.Connection`은 세션 속성에 두고, 한 연결의 등록·해제·종료는 그 객체의 잠금 안에서 처리한다(메모리 작업만).
  종료를 먼저 처리하면 늦게 온 구독은 무시한다. 종료는 브로커의 DISCONNECT 처리와 `ChatPresenceSessionListener`(`SessionDisconnectEvent`) 둘 다 알린다.
- 작업 예약: 신호는 바뀐 방송 ID 집합과 전체 갱신 표시로만 남고 예약 작업은 최대 하나다. 작업은 예약 표시를 내리고 변경 표시를 지운 **뒤에** 현재 상태를
  읽으므로, 쓰는 중에 온 변경은 다음 작업이 반영한다(그 사이 옛 값이 잠시 남을 수 있다). 한가할 때의 첫 변경은 바로 쓰고 이어지는 변경은 1초(갱신 주기가
  더 짧으면 그 주기) 간격으로 합친다. 이 간격은 정상 상황의 목표이고 최대 반영 지연이나, 아주 짧은 설정에서 만료 전 갱신을 보장하지 않는다.
- 주기 갱신: `ChatPresenceRefreshScheduler`가 공용 스케줄러에서 신호만 준다. 작업은 추적 중인 방송을 `BroadcastQueryApi.findStatus`로 한 번씩 먼저
  확인해 없는 방송을 추적에서 빼고, 그 뒤 기록을 쓴다. 확인이 한 번 실패하면 그 회차의 나머지 확인을 건너뛰고 기록은 계속 갱신한다.
- 방송 삭제: `ChatPresenceBroadcastListener`(AFTER_COMMIT)가 추적을 멈추고 기록 삭제를 신호한다. 실패는 WARN으로 격리한다.
- Redis: 키 `chat:presence:{broadcastId}` ZSET(항목 = 서버 WebSocket 세션 ID, 점수 = 만료 시각 ms). `presence_replace.lua`가 입력을 모두 확인한 뒤 키를 현재
  연결로 통째로 바꾸고 `PEXPIRE`를 건다(연결이 없으면 키 삭제). `presence_count.lua`는 만료 시각이 현재보다 큰 항목만 센다. 시각은 Redis `TIME`이다.
- 장애: 쓰기가 실패하면 그 회차를 멈추고 남은 방송을 버린다. 다음 전체 갱신이 모두 다시 쓴다. WARN은 장애가 시작될 때 한 번만 남긴다. 조회 실패는 200에
  `connectionCount` null이다. 앱이 종료될 때 연결 정리가 Redis 연결 종료보다 늦으면 이 WARN이 한 번 남을 수 있다.
- 설정: `chat.presence.ttl`(60초)·`refresh-interval`(20초)·`enabled`(켜짐, test 프로필만 끔), `chat.websocket.heartbeat-interval`(10초). heartbeat는 브로커
  기본 스케줄러 `messageBrokerTaskScheduler`를 쓰고 새 `TaskScheduler` 빈은 만들지 않는다.

**저장 잠금([CH-D008](decisions.md#1-확정-결정), CH-BE-01 ④ 설계 세부)**

- `append`는 호출자 트랜잭션 필수(`Propagation.MANDATORY`)이고, `pg_advisory_xact_lock(classid, objid)`를 얻은 뒤 INSERT로 ID를 발급받는다.
  잠금은 트랜잭션이 끝날 때(커밋·롤백) 풀린다.
- 키는 int4 2개 형태다. classid는 `0x43484154`(ASCII "CHAT")이고, objid는 방송 ID의 상위·하위 32비트 XOR이다(int 범위 안의 양수는 그대로).
  bigint 1개 키 공간(member 관리 변경 고정 키 등)과 겹치지 않는다. int4 2개 형태를 새로 쓰는 모듈은 이 classid와 다른 값을 써야 한다.
  접혀서 키가 같아진 두 방송은 서로 기다릴 뿐 데이터가 섞이거나 순서 보장이 깨지지 않는다.
- 잠금 대기 한도([CH-D021](decisions.md#1-확정-결정)): `lockBroadcast`는 잠금 전에 `select set_config('lock_timeout', '<ms>ms', true)`(= `SET LOCAL`)로
  이 트랜잭션의 한도를 정한다. 값은 `ChatMessageProperties.lockTimeoutMillis()`(`chat.message.lock-timeout`, 기본 2초, 밀리초 올림, 0 이하·overflow·
  2147483647ms 초과는 기동 실패)이고 어댑터의 `@EnableConfigurationProperties`가 등록한다. 잠금·INSERT 예외의 원인 사슬에 SQLSTATE 55P03이 있으면
  `ChatMessageLockTimeoutException`으로 바꾼다. 같은 멱등 키를 커밋하지 않은 다른 방송 트랜잭션의 UNIQUE 인덱스 대기도 같은 한도로 끝난다.
  대기·처리량 측정 결과는 [regression-log.md](regression-log.md) 2.1절.
- 멱등 판정 순서(CH-BE-01 S6 리뷰 반영): 호출자는 같은 트랜잭션에서 `lockBroadcast` → `findBySenderAndClientMessageId` → `matchRetry` →
  없을 때만 `append`를 부른다. 같은 방송의 동시 재전송은 늦은 쪽이 잠금을 기다린 뒤 먼저 커밋된 행을 보므로 기존 한 건이 된다. `append` 안의
  잠금 재획득은 같은 세션이라 막히지 않는다.
- 다른 방송으로 같은 키가 동시에 오면 방송 잠금은 막지 못하고 `uk_chat_messages_sender_client_message` 위반이 난다. UNIQUE 제약을 마지막
  방어선으로 두고 멱등 키 전용 잠금은 두지 않는다. 어댑터는 SQLSTATE 23505이고 Hibernate가 알려 준 제약 이름이 `uk_chat_messages_sender_client_message`일
  때만 `ChatMessageIdConflictException`으로 바꾸고, 다른 제약 위반·DB 오류는 그대로 던진다([CH-D022](decisions.md#1-확정-결정) (3)).

**메시지 전송([CH-D020](decisions.md#1-확정-결정)~[CH-D024](decisions.md#1-확정-결정), CH-BE-04 ④ 설계 세부 DQ1~DQ3)**

- `ChatSendController`(`@MessageMapping("/chat/{broadcastId}/send")`): 인가 재검증 뒤 실행된다. 작성자는 `Principal`(`Authentication`)의
  `AuthenticatedMember`에서만 정한다. 요청이 비었거나 clientMessageId가 없으면 개인 `COMMON_INVALID_INPUT`(id null). 본문 변환 실패
  (`MessageConversionException`, JSON 오류·UUID 아님)도 개인 `COMMON_INVALID_INPUT`(id null)이고 본문을 다시 해석하지 않는다. 업무 실패
  (`ChatSendRejectedException`)는 개인 오류(code, clientMessageId). 그 밖의 예외는 `ChatStompErrorHandler.codeFromCause`로 code를 정해
  ERROR 프레임을 `clientOutboundChannel`로 보내고(연결 종료는 `ErrorThenCloseSession`), 내부 오류면 예외 종류만 ERROR 로그로 남긴다.
- `ChatSendRequest`: `{clientMessageId(UUID), content}`, `@JsonIgnoreProperties(ignoreUnknown = true)`(이 DTO만).
- `ChatPersonalErrorSender`: `convertAndSendToUser(sessionId, "/queue/errors", {code, clientMessageId}, simpSessionId=sessionId)`. 사용자 이름 인자와
  `simpSessionId`가 같으면 `DefaultUserDestinationResolver`가 그 세션 하나(`/queue/errors-user{sessionId}`)로 보낸다(DQ1, spring-messaging 7.0.12
  바이트코드와 app 통합 테스트로 확인). Principal 이름은 `AuthenticatedMember` record 문자열이라 memberId로는 대상을 찾을 수 없다.
- `ChatSendService`(DQ3): 이미 트랜잭션 안에서 부르면 `IllegalTransactionStateException`. 본문을 먼저 `MessageContent.of`로 정규화·검증(위반은
  `COMMON_INVALID_INPUT`, 저장소·전송 제한을 부르지 않음)하고, 서버 과부하 판정(아래 "outbound 과부하 보호")과 전송 제한(아래)을 통과한 뒤 `TransactionTemplate`으로 잠금 → 멱등 조회(같으면 조용한 성공 `DUPLICATE`, 다르면
  `CHAT_MESSAGE_ID_CONFLICT`) → `findStatus`(없음·삭제 `BROADCAST_NOT_FOUND`, LIVE 아님 `CHAT_BROADCAST_NOT_LIVE`) → `append`(`clock.instant()`).
  잠금 초과·멱등 키 제약 위반은 롤백 뒤 `CHAT_SEND_BUSY`(WARN, broadcastId만)·`CHAT_MESSAGE_ID_CONFLICT`. 커밋 뒤 `ChatMessagePropagator`가 닉네임을 `MemberQueryApi.findById`로
  찾아 `ChatMessagePublisher`로 보낸다. 닉네임 없음·발행 실패는 `SENT`로 끝내고 WARN 1건(broadcastId·messageId만, 예외 미첨부)을 남긴다.
- `StompChatMessagePublisher`: `/topic/chat/{broadcastId}`에 `{type: "CHAT_MESSAGE", data: ChatHistoryItem}`(기록 조회 항목과 같은 필드,
  createdAt ISO-8601 UTC 마이크로초).

**전송 제한([CH-D025](decisions.md#1-확정-결정)~[CH-D027](decisions.md#1-확정-결정), CH-BE-05 ④ 설계 세부 DQ1·DQ2)**

- `ChatSendService.acquireSendQuota`: 본문 검증과 과부하 판정 뒤, 트랜잭션·저장 잠금 전에 `ChatSendRateLimiter.tryAcquire(senderId)`를 한 번 부른다. false면
  `COMMON_TOO_MANY_REQUESTS`, `ChatSendRateLimitUnavailableException`이면 WARN 1건(memberId·broadcastId·실패 종류, 예외 미첨부) 뒤
  `COMMON_RATE_LIMIT_UNAVAILABLE`. 둘 다 `ChatSendRejectedException`이라 컨트롤러가 개인 오류로 보낸다(연결 유지). 재호출·차감 복구 연산은 없다.
- `ChatSendRateLimiter`(app 포트): `tryAcquire(long memberId)` 하나이고 시각 인자가 없다.
- `ChatRateLimitProperties`(`chat.rate-limit.short`·`long`의 `limit`·`window`, Java 예약어라 `@Name`으로 바인딩): 비어 있으면 2건/1초·10건/10초. 창은
  마이크로초로 자르며 0 이하·변환 뒤 0·overflow·2^53µs(Lua·ZSET double 정밀도) 초과·변환 뒤 짧은 창 ≥ 긴 창은 기동 실패. TTL은 긴 창을
  밀리초로 올린 값. 등록은 어댑터의 `@EnableConfigurationProperties`. test 프로필은 넉넉한 값(1000건/1초·10000건/10초, DQ2).
- `RedisChatSendRateLimiter`: 키 `chat:send-rate:{memberId}`, 항목 값은 시도마다 `UUID.randomUUID()`. Lua 인자는 시도 ID·짧은 창(한도·µs)·
  긴 창(한도·µs)·TTL(ms)·고정 시각이고 운영은 고정 시각을 빈 문자열로 보내 Redis `TIME`을 쓴다(고정 시각은 테스트의 스크립트 직접 실행만, DQ1).
  Redis 호출의 런타임 예외(`DataAccessException`으로 바뀌지 않는 클라이언트 오류 포함)는 예외 클래스 이름만, null·List가 아님·길이 2 아님·Long 아님·0/1 아님은 형식 오류로 `ChatSendRateLimitUnavailableException`.
  Redis 명령 타임아웃은 공통 `spring.data.redis.timeout`(`MEMBER_REDIS_TIMEOUT`, 기본 2초)이다.
- Lua: 점수 = Unix µs. `ZREMRANGEBYSCORE -inf (now − 긴 창)`(경계 정확 항목 제거, 거부 때도 실행) → `ZCARD`(긴 창) → `ZCOUNT (now − 짧은 창 +inf`
  → 두 창 모두 한도 미만이면 `ZADD`·`PEXPIRE`. 거부면 기록·TTL 연장 없음. Redis에 넘기는 수는 `%.0f`로 만든다(Lua 5.1 `tostring`은 14자리라 µs
  점수의 정밀도를 잃는다).

**방송 상태 알림([CH-D028](decisions.md#1-확정-결정)~[CH-D032](decisions.md#1-확정-결정), CH-BE-06)**

- `ChatBroadcastEventListener`: 방송 공개 이벤트 5종을 `@TransactionalEventListener(AFTER_COMMIT)`으로 받아 커밋한 스레드에서 처리한다.
  `fallbackExecution`을 켜지 않아 트랜잭션 없이 발행된 이벤트는 받지 않는다. 시작·복구는 LIVE, 중단은 INTERRUPTED, 종료는 ENDED로 바꾸고
  `occurredAt`은 이벤트 값 그대로 쓴다. 상태를 다시 조회하지 않고, 메시지·연결은 건드리지 않는다.
- 실패 격리: 발행의 런타임 예외를 리스너에서 잡아 WARN 1건(broadcastId·eventId·이벤트 종류만, 예외 미첨부)을 남긴다. 재시도는 없다.
- `ChatBroadcastNoticePublisher`(app 포트): `publishStatusChanged(broadcastId, status, occurredAt)`·`publishDeleted(broadcastId, occurredAt)`.
- `StompChatBroadcastNoticePublisher`: `/topic/chat/{broadcastId}`에 `BROADCAST_STATUS_CHANGED`·`BROADCAST_DELETED`를 보낸다. Topic은 비로그인도
  구독하므로 소유자·송출 세션·이벤트 ID는 담지 않는다. 봉투 `ChatTopicEvent{type, data}`는 `StompChatMessagePublisher`와 같이 쓴다.
- 순서: Simple Broker의 클라이언트 발신 채널은 여러 스레드로 동작하고 순서 보존 설정을 켜지 않았다. 발행 순서와 도착 순서가 다를 수 있다([CH-D029](decisions.md#1-확정-결정)).

**메시지 삭제([CH-D034](decisions.md#1-확정-결정)~[CH-D039](decisions.md#1-확정-결정), CH-BE-07 ④ 설계 세부)**

- 순서(`ChatDeleteService`): 트랜잭션 시작 → `findStatus`(없음·삭제 404) → `findById` 뒤 방송 일치·만료 확인(404) → `canBeDeletedBy`(403) →
  `markDeleted` → 커밋 → 이 요청이 지웠을 때만 알림. 이미 트랜잭션 안이면 거부한다(커밋 전에 알림이 나가지 않게 한다).
- 동시성: `markDeleted`는 `id`·`broadcast_id`가 같고 `deleted_at IS NULL`인 행만 바꾸는 UPDATE 하나다. 겹친 요청은 행 잠금에서 기다린 뒤
  조건을 다시 평가해 0건이 되므로 최초 시각과 알림 1회가 유지된다. 방송별 저장 잠금은 쓰지 않는다. 벌크 UPDATE라 먼저 읽은 Entity의
  `deletedAt`은 갱신되지 않으며, 결과는 바뀐 행 수로만 판단한다. 0건이면 이미 삭제된 것으로 보고 204를 낸다(만료 삭제와의 경쟁은 [CH-D053](decisions.md#1-확정-결정)).
- 시각: 요청마다 `clock.instant()`를 한 번 읽어 만료 기준과 `deleted_at`(마이크로초로 자름)에 함께 쓴다.
- 권한: 유형별 `switch`에 `default`가 없어, 유형을 더하면 삭제 규칙을 정할 때까지 컴파일되지 않는다([CH-D036](decisions.md#1-확정-결정)).
- 알림: `StompChatDeletionPublisher`가 `/topic/chat/{broadcastId}`에 `MESSAGE_DELETED`를 보낸다. 실패하면 broadcastId·messageId만 WARN으로 남긴다.

**후원 메시지([CH-D071](decisions.md#1-확정-결정)~[CH-D078](decisions.md#1-확정-결정), CH-BE-12)**

- `ChatDonationService`가 donation의 `DonationCompletedConsumer`를 구현한다. 부르는 쪽은 donation의 Outbox 전달기뿐이다.
- 트랜잭션은 `TransactionTemplate`으로 직접 시작하고, 커밋이 끝난 뒤에만 결과를 돌려준다. 이미 트랜잭션 안이면 `IllegalTransactionStateException`으로 거부한다.
  저장 잠금은 일반 전송과 같은 방송별 잠금이라 같은 방송의 메시지 저장과 차례로 처리된다. 전파는 커밋 뒤 트랜잭션 밖에서 한다.
- 계약 위반은 저장소를 부르기 전에 `InvalidDonationEventException`으로 던진다. 사유: `DONATION_ID_NOT_POSITIVE`·`DONOR_ID_NOT_POSITIVE`·`AMOUNT_NOT_POSITIVE`·`OCCURRED_AT_MISSING`·`CONTENT_<본문 규칙 사유>`.
- 로그: 계약 위반 ERROR, 거부 WARN(`EXPIRED`·`BROADCAST_NOT_FOUND`), 저장·커밋 실패 WARN(예외 클래스 이름만, 같은 예외를 그대로 다시 던진다), 전파 실패 WARN. 본문·예외 메시지·회원 ID·금액은 남기지 않는다. 계약 위반과 저장 실패는 재전달 때마다 다시 남는다(간격은 Outbox 백오프).
- 응답: `ChatHistoryItem`·`ChatMessageResponse`에 `donationAmount`가 있고 후원 ID는 내보내지 않는다. DONATION의 `senderId`는 `ChatHistoryItem.of`가 null로 만든다. REST와 STOMP가 모두 이 경로를 쓰며, 닉네임 조회와 삭제 권한은 저장된 작성자를 쓴다([CH-D077](decisions.md#1-확정-결정)). 기록 조회 쿼리는 바뀌지 않았다.

**기록 조회([CH-D011](decisions.md#1-확정-결정)~[CH-D014](decisions.md#1-확정-결정), CH-BE-02 ④ 설계 세부)**

- 판정 순서: 파라미터 검증(size 1~100·before 1 이상·after 0 이상·둘을 함께 쓰지 않음, 위반 400) → 시각 기준 조회만 동시 실행 허가(없으면 503, [CH-D083](decisions.md#1-확정-결정)) → `findStatus`(없음·삭제 404, READY는 메시지·시각을 읽지 않고 빈 목록) →
  만료 기준 시각 계산 → size+1건 조회 → 반환할 메시지의 senderId 중복 제거 뒤 닉네임 일괄 조회. 잘못된 입력이면 방송을 조회하지 않는다.
- 형식 오류(`before=abc`, 경로·쿼리의 long 범위 초과 등 `MethodArgumentTypeMismatchException`)는 `ApiV1ChatController`의 지역 처리기가
  400 `COMMON_INVALID_INPUT`으로 바꾼다. 본문은 공통 형식(ProblemDetail + code, [G-D003](../policy.md#3-공통-결정-이력))이고 broadcast
  지역 처리기와 같은 방식으로 만든다(global `GlobalExceptionHandler`는 공개 API가 아니라 쓰지 않는다, CH-BE-02 S6 반영). detail에는 파라미터
  이름만 담는다. 전역 처리는 이 경우를 `COMMON_BAD_REQUEST`로 내며, 다른 모듈과의 차이는 별도 Issue로 다루지 않는다(사용자 결정, 2026-12-14).
- `before=`·`after=`·`size=`처럼 값이 비었거나 공백뿐인 파라미터는 생략이 아니라 400 `COMMON_INVALID_INPUT`이다(사용자 지시, CodeRabbit 리뷰
  반영 조건 2026-12-14. CH-D012 (2)의 "형식 오류"를 이렇게 적용한다). 기본 변환은 빈 값을 null로 바꾸고 공백 값도 결국 null이 되어
  생략과 구분하지 못하므로, `ApiV1ChatController`의 `@InitBinder({"before", "after", "size"})`가 빈 값을 거부하는 `CustomNumberEditor`를 등록해
  위 지역 처리기로 보낸다. 파라미터 타입(`Long`·`Integer`)과 Swagger 정수 계약, 서비스 범위 검증은 그대로이고, 생략하면 null(최신
  페이지·기본 크기)이다.
- 만료 기준 시각 = `clock.instant() − 보관기간`을 **뺀 뒤** 마이크로초로 자른 값이고, 요청마다 한 번 계산한다. `created_at`이 이보다 큰
  것만 반환한다. 계산은 `ChatRetentionProperties.expiryCutoff`에 있고 메시지 삭제도 쓴다. 만료 삭제도 같은 계산·같은 설정을 쓴다.
- 이후 방향([CH-D040](decisions.md#1-확정-결정)): `ChatHistoryService.findHistoryAfter`가 정렬·커서 방향만 다르고 나머지 처리(상태 판정·만료·size+1·닉네임)를
  `findHistory`와 같이 쓴다. 키가 `(broadcast_id, id)`인 인덱스로 읽는다(둘 중 무엇을 쓸지는 플래너가 정한다. 측정에서는 `ix_chat_messages_replay_start`였다).
- 시각 기준([CH-D080](decisions.md#1-확정-결정)~[CH-D082](decisions.md#1-확정-결정)): `ChatHistoryService.findHistoryFrom`이 SQL 둘을 쓴다. `findFirstVisibleIdFrom`으로 시작 ID를 찾고(없으면 둘째 SQL 없이 빈 목록),
  `시작 ID − 1`을 `after`로 넘겨 `findHistoryAfter`와 같은 조회를 한다. 시작 위치는 첫 SQL 시점 기준이며 다시 찾지 않는다. 두 SQL은 요청 시작 때(허가를 얻기 전) 계산한 같은 만료 기준을 쓰고 잠금·격리 수준은 바꾸지 않는다.
  `from`은 `@InitBinder("from")`의 `UtcInstantEditor`가 읽는다. 전역 `Instant` 변환은 그대로다. `before`·`after`와 함께 쓰면 방송을 조회하기 전에 400이다. 마이크로초 아래는 서비스가 버린다.
- 시각 기준 조회의 동시 실행 제한([CH-D083](decisions.md#1-확정-결정)): `findHistoryFrom`만 `Semaphore`(`ChatHistoryProperties`, `chat.history.from-max-concurrent`)의 허가를 얻은 뒤 `TransactionTemplate`(읽기 전용)으로
  트랜잭션을 열고, 끝난 뒤 허가를 돌려준다. `@Transactional`은 쓰지 않는다(이유는 메서드 Javadoc). 호출자는 컨트롤러뿐이고 트랜잭션 밖에서 부른다.
- 쿼리 모양([CH-D069](decisions.md#1-확정-결정)): 네 조회 모두 `(broadcast_id, id)`로 정렬한다. 방송 조건은 최신·`before`·시각 기준 시작 위치가 `between`, `after`가 행 비교다. 결과는 등호와 같다.
  실행 계획 때문에 이렇게 쓰므로 등호나 `between`으로 "정리"하지 않는다(이유는 CH-D069, 회귀 `ChatMessageHistoryCostTest`).
- 작성자를 찾지 못하면 `IllegalStateException`(broadcastId·senderId·messageId)을 던지고 전역 처리가 500 `COMMON_INTERNAL_ERROR`와 ERROR 로그를 낸다.

**만료 삭제([CH-D050](decisions.md#1-확정-결정)~[CH-D053](decisions.md#1-확정-결정), CH-BE-10 ④ 설계 세부)**

- 예약(`ChatRetentionCleanupRunner`): `enabled`가 참이면 기동이 끝난 뒤 전용 단일 스레드 `chat-retention-`에 `CronTrigger`(Asia/Seoul 고정)로 예약한다. 다음 시각은 앞 실행이 끝난 뒤
  계산하므로 겹치거나 쌓이지 않는다. 실행기는 빈이 아니라 공용 스케줄러(방송 자동 종료·접속 갱신 신호)와 스케줄러 빈 구성에 영향을 주지 않는다.
- 흐름(`ChatRetentionCleanupService`): 기준 시각을 한 번 계산 → 묶음마다 독립 트랜잭션으로 `deleteExpired` → **0건**이면 끝. 묶음 크기보다 적게 지운 것은 끝 신호로
  쓰지 않는다. 기준 시각이 고정이고 묶음마다 한 건 이상 줄어드므로 반복은 끝난다. 이미 트랜잭션 안이면 거부한다(묶음이 하나로 합쳐지지 않게 한다).
- 대상 순서: `created_at`, `id` 오름차순이다. 시각이 같아도 유일한 `id`로 순서가 정해진다. 매번 남은 행에서 다시 고르므로 커서나 진행 위치가 없다.
- 삭제 문장: `id = any(array(select … limit …))`이다. 대상은 `ix_chat_messages_created_at`, 삭제할 행은 기본 키로 찾는다. `id in (select …)`은 10만 행에서 테이블 전체를
  읽는 계획이 나와 쓰지 않는다(비교 수치는 [regression-log.md](regression-log.md)). 새 인덱스·Migration은 없다.
- 묶음 제한 시간: 트랜잭션 30초(내부 상수). 실제 DELETE에 걸리며, 넘으면 문장이 취소되고 그 묶음이 롤백된 뒤 재시도 대상이 된다. DB에 취소를
  요청하는 방식이라 DB와 통신이 끊긴 경우까지 막지는 못한다. 소켓 제한 시간은 앱 공통 커넥션 설정이며 이 작업에서 정하지 않았다.
- 재시도: 트랜잭션이 끝난 뒤 전용 스레드가 잔다. 커넥션을 쥐지 않는다.
- 종료: 스레드를 중단시켜 재시도 대기와 다음 묶음을 취소하고, 실행기가 끝나기를 최대 5초 기다린다. **이 대기는 실행 중인 DB 트랜잭션의 결과를 보장하지 않는다.** 스레드
  중단은 실행 중인 SQL을 멈추지 않으므로, 5초 안에 끝나지 않은 묶음은 뒤늦게 커밋될 수도, 연결이 닫혀 롤백될 수도 있다. 보장하는 것은 묶음 하나가 DELETE 한 문장의
  트랜잭션이라 일부만 지워진 채 남지 않는다는 것과, 남은 대상을 다음 실행이 다시 찾는다는 것이다.
- 설정(`chat.retention.cleanup.*`, `ChatRetentionCleanupProperties`): `enabled`(켜짐), `cron`(`0 0 4 * * *`, 실행 시각이 없는 식은 거부), `batch-size`(1000, 1~10,000), `retry-interval`(1m, 0 초과
  1시간 이하), `max-retries`(3, 0~10). 벗어나면 `enabled=false`여도 기동에 실패한다. **상한과 30초·1분·3번은 실측이 아니라 초기 안전 제한값이다.**
- 로그: 삭제 수·소요 시간·예외 종류만 남긴다. 재시도를 다 쓰면 WARN이다. 삭제 수는 커밋이 확인된 묶음만 센다.

**구독·연결 제한([CH-D054](decisions.md#1-확정-결정)·[CH-D055](decisions.md#1-확정-결정), CH-BE-13 ④ 설계 세부)**

- 설정: `chat.websocket.max-subscriptions-per-connection`·`max-connections-per-ip`(기본값과 구독 수의 최솟값은 위 결정, 연결 수는 1 이상). 범위를 벗어나거나 정수가 아니면 기동 실패.
- 구독: `ChatMessageAuthorizationManager`가 SUBSCRIBE를 받으면 Destination·방송 검사보다 먼저 `SubscriptionCounter`(세션 속성, 원자적 증가)를 센다. 인터셉터를 더하지
  않아 SecurityContext → CSRF → 인가 순서가 그대로다. 카운터는 CONNECT가 인가를 통과할 때 만들고 CONNECT를 다시 보내도 바꾸지 않는다. 연결된 세션에 카운터가 없으면 새로 만들지 않고
  `AUTH_ACCESS_DENIED`로 거부한다. 상한이 100 이하면 구독 ID 이력의 100개 한도([CH-D041](decisions.md#1-확정-결정) (6))에는 닿지 않는다.
- 연결 자리(`ChatConnectionLimiter.Slot`): 확보 → 성립 → 반환. 성립·시간 초과·종료가 경쟁해도 상태 확인과 변경·예약 취소·차감을 같은 잠금으로 묶어 한쪽만 이기고 한 번만 줄인다.
  IP별 증가·감소·0건 제거는 `ConcurrentHashMap`의 키 단위 원자 연산이다.

  | 시점 | 처리 |
  | --- | --- |
  | Origin 검사 통과 뒤(`ChatConnectionLimitInterceptor`) | 자리를 확보한다. 상한이면 429. 거부된 출처는 자리를 쓰지 않는다 |
  | 핸드셰이크 처리 끝 | 응답이 101이고 예외가 없으면 10초 반환 예약, 아니면 바로 반환. Spring은 일부 실패를 예외 없이 알려 상태로 판단한다 |
  | 연결 성립(`ChatConnectionSlotHandler`) | 예약 취소. 이미 반환됐거나 자리가 없으면 1013으로 닫고 STOMP 처리기에 넘기지 않는다 |
  | 연결 종료 | STOMP 정리 뒤 반환한다(정리가 실패해도) |

- 10초 예약이 필요한 이유: Tomcat은 101을 보내다 실패하면 WebSocket 시작·종료 통지를 모두 보내지 않을 수 있다(11.0.27 코드로 확인, 재현은 하지 않음). 예약은 브로커 스케줄러
  (`messageBrokerTaskScheduler`, 취소한 작업을 큐에서 제거)에 걸고, 예약하지 못하면 바로 반환한다. 10초는 측정값이 아닌 내부 상수다.
- 로그(`ChatLimitWarnings`): 사유와 억제 건수만, 사유별 60초에 한 번.
- 한계: heartbeat를 협상하지 않은 클라이언트가 조용히 사라지면 서버가 끊김을 알 때까지 자리가 남는다. 자리를 확보한 뒤 핸드셰이크 처리 중에 `Error`(예: 메모리 부족)가 나면
  Spring이 완료를 알리지 않아 그 자리는 재시작까지 남는다(코드로 확인, 재현하지 않음).

**outbound 과부하 보호([CH-D062](decisions.md#1-확정-결정)~[CH-D064](decisions.md#1-확정-결정), CH-BE-14)**

- 설정 `ChatOutboundProperties`(`chat.outbound.*`): `send-reject-threshold`(50,000)·`queue-capacity`(100,000)·`session-buffer-size`(128KB). 거부 기준이 1 미만이거나 상한 이상, 버퍼가 1byte 미만이거나
  int 범위를 넘으면 기동 실패. 버퍼 단위를 생략하면 byte다.
- SEND 거부: `ChatSendService`가 본문 검증 뒤, 전송 제한 앞에서 `ChatSendOverloadPolicy`(app)에 묻는다. 정책은 포트 `ChatDeliveryBacklog`(app)가 주는 대기 작업 수만 보고 Spring 실행기를 모른다.
  거부 WARN은 60초에 한 번, 사유와 억제 건수만 남긴다.
- 실행기: `ChatWebSocketConfig.configureClientOutboundChannel`이 전용 `ThreadPoolTaskExecutor`를 등록한다(스레드 CPU×2로 고정, Spring 기본값과 같은 수). 대기열이 가득 차면 실행기가 거부하고, 채널이
  그 거부를 받아 부른 스레드에서 바로 보낸다. 대기열만 제한하면 최대 스레드 수가 무제한이라 스레드가 계속 늘어난다.
- 기동 검증: Spring Boot는 공용 `applicationTaskExecutor`가 있으면 채널 실행기를 그것으로 바꾸고, 그때 `taskExecutor()`로 준 상한은 오류 없이 무시된다. 그래서 실행기를 직접 등록하고,
  `OutboundChannelBacklog`(out)가 기동할 때 자신이 읽는 실행기가 채널의 실행기인지, 대기열 용량이 설정과 같은지, 최대 스레드 수가 기본 수와 같은지 확인한다. 다르면 기동 실패.
- 느린 연결: 버퍼 한도나 전송 시간 10초(내부 상수)를 넘으면 Spring이 4500으로 닫는다. 한도는 앞 전송이 끝나지 않은 연결에 다음 프레임을 보내려 할 때만 검사한다(`ConcurrentWebSocketSessionDecorator`). 타이머가 없어 그 뒤 보낼 것이 없으면
  이 한도로는 끊기지 않고, 10초 안의 종료를 보장하지 않는다([CH-D064](decisions.md#1-확정-결정) (1)). ERROR를 보내고 닫는 연결만 마감 타이머가 있다(아래).
- 한계: 거부 판정과 저장 사이에 다른 작업이 들어올 수 있어 거부 기준은 대기 수의 엄격한 상한이 아니다. 최종 상한에서는 직접 보낸 프레임이 대기열의 앞선 프레임보다 먼저 도착할 수 있다.

**ERROR 전송 뒤 종료([CH-D070](decisions.md#1-확정-결정), CH-BE-16)**

- 구성: `ChatWebSocketConfig`의 `BeanPostProcessor`가 Spring의 `SubProtocolWebSocketHandler` 빈을 `ChatSubProtocolWebSocketHandler`로 바꾼다. 이 처리기는 `decorateSession`에서 연결마다
  `ErrorThenCloseSession`(Spring `ConcurrentWebSocketSessionDecorator` 확장)을 만든다. Spring이 ERROR 전송 직후 부르는 1002 종료는 받아들이지 않고, ERROR를 실제로 쓴 스레드가 닫는다.
- 종료 코드: ERROR를 쓴 스레드는 종료할 권리를 얻은 뒤 마감을 확인해, 지나지 않았으면 1002, 지났으면 4500으로 닫는다. 마감 직전에 다 썼어도 확인 전에 스레드가 멈추면 4500이 될 수 있다.
- 프레임 순서: 연결 버퍼는 넣은 순서대로 보낸다. ERROR 요청 확인과 겹쳐 ERROR 뒤에 들어간 프레임은 실제로 쓰는 곳(전송 잠금 안)에서 막는다.
- 요청 차단: 새 WebSocket 메시지는 `ChatSubProtocolWebSocketHandler`가 STOMP 처리 전에 버려 인가 검사(세션·방송 조회)도 하지 않는다. `ClosingSessionFilter`는 거부된 프레임과 한 메시지에
  묶여 온 나머지 프레임(`preSend`, 인가 검사 뒤)과 대기열에 있던 요청(`beforeHandle`)을 막는다. 연결이 끝날 때 서버가 만드는 DISCONNECT는 통과시킨다.
- ERROR 요청 시점: `ErrorThenCloseSession`이 ERROR를 받은 때다. 인증·인가 거부는 거부한 HTTP 스레드가 바로 넘긴다. SEND 처리 중의 예상하지 못한 오류는 outbound 채널을 거치므로,
  대기열이 밀린 동안에는 마감과 요청 차단이 아직 시작되지 않는다.
- 쓰기 실패: 일반 프레임이라도 한 번 실패한 연결에 ERROR가 요청되면 보내지 않고 바로 4500으로 닫는다. `Error`도 실패로 보며, 닫다가 다른 오류가 나도 원래 오류를 그대로 던진다.
- 마감 뒤의 시점과 확인한 범위(CH-T054, 같은 PC의 실제 Tomcat):

  | 시점 | 하는 곳 | 확인한 것 |
  | --- | --- | --- |
  | 타이머 만료 | 브로커 스케줄러 | 종료를 직접 하지 않아 다른 타이머를 막지 않는다. 스케줄러가 밀리면 만료도 늦어진다 |
  | 종료 작업 제출 | `ChatSessionCloser`(`chat-session-closer-`) | 대기열이 가득 차면 연결당 예약 하나로 최대 100번 다시 넘기고 그친다 |
  | 종료 시작 | 전용 스레드 4개 | 스레드가 비어 있을 때 시작한다. 앞에 밀린 종료가 있으면 그만큼 늦다 |
  | 정리 완료(`afterConnectionClosed`) | 닫은 스레드 | 막힌 연결 1건은 마감 뒤 0.1초 안, 동시 만료 40건은 약 0.5초에 끝났다. 수치 원본은 [regression-log.md](regression-log.md) 1장(CH-W17)이고 상한 보장이 아니다 |

- 종료 실행기를 쓰지 못할 때: 쓰던 스레드가 다음 프레임을 쓰기 전에 닫는다. 쓰는 중에 막혀 있으면 Tomcat이 그 쓰기를 시작한 지 약 20초에 끝낸다(실측 결과이며 엄격한 상한 보장이 아니다. 이때 종료 코드는 1006).
- 클라이언트가 먼저 끊으면 `afterConnectionClosed`에서 타이머와 대기 중인 종료 작업을 없앤다(둘 다 실제 Tomcat의 비정상 단절로 확인). 이미 시작한 종료는 멈추지 않지만 소켓은 한 번만 닫는다.
- 접속자 정리는 로컬 상태만 바꾸고 Redis 반영은 다른 스레드가 하므로, Redis 장애가 종료 스레드를 붙잡지 않는다(코드로 확인, 장애 상태의 실측은 하지 않음).
- 한계: 진행 중인 앞 전송이 없어도 소켓 버퍼가 가득 차 있으면 ERROR를 쓰는 요청 스레드가 막힐 수 있다. 마감에 연결은 닫히지만 막힌 스레드는 약 20초 잡혀 있을 수 있다.

**알려진 결함(CH-BE-11 측정, 수정 전)**

- 접속자 수를 실제보다 많게 셀 수 있다: 같은 구독의 등록과 해제가 경쟁할 때이며 그 연결이 끝나면 사라진다. 근거는 [regression-log.md](regression-log.md) 2.2절, 후속은 CH-BE-15.

**부하 측정 도구([CH-D057](decisions.md#1-확정-결정)~[CH-D059](decisions.md#1-확정-결정), CH-BE-11 ④ 설계 세부)**

- 위치: `backend/app/src/loadTest/java/chatload`(별도 소스 세트). 수동 태스크 `chatLoadTest`와 `chatRf08`(RF-08 SEND 단계·중복·구독·재연결·접속자 수)로만 측정하며 `build`·`check`·CI·WAR에 들어가지 않는다. 판정 코드의 단위 테스트, 측정 환경·연결 정리 테스트(`app/src/test/java/chatload`)와
  서버 재시작 테스트(CH-T038)만 `:app:test`에서 돈다.
- 실행(`backend/`, Docker 필요): `./gradlew :app:chatLoadTest --args="--runs=1000x20@0 --consistency=0"`. `--runs`는 `연결 수x초당 메시지@조회 캐시 한도`, `--consistency`는 집계·전달 대조를
  할 캐시 한도이고 둘 다 쉼표로 여러 개를 적는다. `--seconds=60/180/10`(워밍업/본 측정/수집, 기본값)으로 시간을 바꾼다. 결과는 `backend/app/build/chatload/<시각>-<임의 값>/`의 CSV이며 Git에 올리지 않는다. 빈 항목과 실행하지 못한 항목은 `ABORTED`로 남고, `consistency.csv`의 `order`는 로그 디렉터리 이름의 번호와 같다.
- 구성: 부하 도구(힙 2GB)가 서버(힙 1GB)를 별도 프로세스로 띄우고 측정 전용 PostgreSQL·Redis 컨테이너를 쓴다. DB·Redis는 전용 환경 표지를 확인한 뒤에만 초기화하고, 앞 회차의 서버가 아직 살아 있으면 초기화하지 않는다(남은 회차는 `ABORTED`). Redis는 127.0.0.1에만 연다. 비밀값은 실행마다 임의로 만든다.
- 서버 조건: 운영 설정 기본값을 쓰되 방송 자동 종료와 방송·스트리밍 대사는 끈다. 캐시 한도는 측정용 서버에 떠 있는 브로커 객체에만 적용하므로 운영 코드에 비교용 설정이 없다.
- 부하: 한 방송, 발신 회원 100명, 기존 메시지 10만 건. 연결 50개마다 다른 클라이언트 IP를 써 IP별 연결 제한을 지킨다. 전송은 같은 간격에 ±25% 흔들림을 주며 순서는 고정 seed다.
- 판정: 메시지·연결 조합마다 수신을 0·1·2번 이상으로 기록한다(2에서 멈춰 넘침이 없다). 실제 수신 수는 따로 센다. 처리량 허용 오차 1%는 목표 도달 판정에만 쓰고 정합성에는 쓰지 않는다.
- 대상과 마감([CH-D058](decisions.md#1-확정-결정) (2)): 연결이 프레임을 실제로 보내기 시작한 시각이 본 측정 구간 안인 SEND만 대상이며 처리량·저장·전달·지연이 모두 같은 집합을 쓴다. 시작하지 못한 예정 SEND는 `sendsNotStartedInWindow`로 남는다.
  수집 마감 뒤의 수신·오류는 판정에 넣지 않고, 마감 전에 온 수신의 처리가 모두 끝난 뒤에 판정하며, 판정과 요약 CSV는 한 번 읽은 같은 값을 쓴다. 워밍업의 전달이 끝난 뒤(최대 수집 시간만큼 기다림) 본 측정을 시작하고, 그때까지 끝나지 않은 전달 수를 `warmupUndeliveredAtStart`로 남긴다(0이 아니면 잠금 통계에 워밍업이 섞여 있다). 자원 표본이 모자라면 자원 값만 `NaN`·`-1`이다.
- 오류의 구간: 개인 오류는 `clientMessageId`로 찾은 SEND의 구간에 넣는다. 본 측정 중에 왔는데 SEND를 찾을 수 없으면 `unidentifiedErrors`로 따로 세고, 확인된 정합성 실패가 없으면 그 실행을 `INVALID`로 둔다. ERROR 프레임과 연결 종료는 온 시각으로 나눈다.
- 시간 제한(`--runs`): 연결 준비를 마친 뒤 Access Token의 남은 수명이 워밍업·최대 대기·본 측정에 여유 10초를 더한 시간보다 짧으면 시작하지 않는다(`ABORTED`). 토큰은 갱신하지 않는다.
- 구독 경쟁 대조: 확인용 메시지와 구독의 조합마다 누락·중복을 센다. 늦게 온 확인용 메시지(`lateProbes`)와 개인 오류(`failures`)는 따로 센다.
- 지연: 0.1ms 구간 히스토그램(30초 미만)이며 분위수는 구간의 위쪽 경계다. 30초 이상은 따로 세고, 분위수가 거기에 걸리면 실제 최댓값을 적는다.
- 잠금 값은 "Advisory Lock 획득 호출 소요 시간"(`lockBroadcast` 호출 전체)이며 순수 대기 시간이 아니다.
- 과부하 측정([CH-D065](decisions.md#1-확정-결정), `OverloadRun`·`OverloadJudge`): `--runs=overload:2000x50@0`. 기준 부하와 섞어 적을 수 있고 결과는 `overload-summary.csv`에 따로 쓴다. 순서는 20건/s 워밍업 → 과부하 →
  두 채널이 빌 때까지 대기(최대 60초) → 끊긴 연결 재연결과 `after` 조회 → 정상 전송 20건이다.
  재연결 대상은 복구 단계로 바꾼 직후 다시 정하므로 근거를 확정한 뒤 끊긴 연결도 들어가고, 그 종료도 서버 근거와 맞춘다. 복구 단계에서 끊긴 연결은 다시 연결하지 않고 복구 실패로 센다(재연결은 한 번).
  확정 때 유지됐다가 그 뒤 서버 한도로 끊긴 연결은 끊긴 연결로 판정한다. 그 연결의 누락은 재연결과 `after` 조회로 복구되면 허용된다. 세션 버퍼에 남은 프레임은 대기열 비우기 확인에 잡히지 않기 때문이다.
  정상 전송은 초당 10건이며, 회원이 적으면 한 회원의 간격이 1.2초 이상이 되도록 늦춰 전송 제한([CH-D025](decisions.md#1-확정-결정))에 걸리지 않게 한다. `--outbound=거부 기준/최종 상한/버퍼`로 작은 한도를 주어 도구를 점검할 수 있다(생략하면 운영 기본값).
  - SEND의 약 5%는 전달이 확인된 자기 메시지의 재전송이다. 일정의 한 자리를 대신하므로 회원별 요청 간격은 늘지 않고, 실제 전송 시각이 전송 제한을 넘었으면 그 실행은 `INVALID`다.
  - 정책에 따른 거부·종료는 서버 근거가 있을 때만 인정한다. 거부는 서버가 센 과부하 판정 수, 종료는 Spring이 한도 초과로 끊으며 남긴 로그의 세션을 도구의 연결 번호와 맞춘 것이다. 근거가 없으면 실패로 센다.
    서버가 센 거부보다 통지가 적으면 실패다. 다만 끊긴 발신자나 시작하지 못한 SEND가 있으면 빠진 통지가 누구의 것인지 알 수 없어 `INVALID`로 둔다(서버는 거부를 발신자별로 세지 않는다).
  - 신규·재전송 모두 근거를 확정할 때까지 실제로 보내기 시작한 SEND만 센다. 확정한 뒤에 시작한 SEND의 저장·전달·통지·지연은 집계에 넣지 않는다. 맡았지만 시작하지 못한 SEND는 `notStarted`로 남긴다. 유지된 연결의 것이 있으면 통과할 수 없고, 확인된 실패가 없으면 `INVALID`다.
    앞에서 막고 있던 SEND는 시작한 것으로 센다. 신규인데 저장도 거부도 확인되지 않으면, 발신자 연결이 유지된 경우 그 실행은 실패다. 발신자가 서버 한도로 끊겼다면 결과를 받을 수 없었던 것이므로 허용한다(`newUnknownWithSender`).
  - 서버가 답하지 않는 재전송은 성공을 직접 확인할 수 없어 `retryNotRejected`로만 적는다.
- 원인 조사 자료: 1초 표본에 두 채널의 대기열과 활성 스레드 수가 있다. outbound 대기열이 10,000건을 넘으면 스레드 덤프를 10초 이상 간격으로 최대 5번 남긴다(`threads-*.txt`). 덤프는 서버를 잠깐 멈출 수 있어 횟수와 걸린 시간을 함께 적는다.
  `threadDumps`는 파일로 남긴 수, `threadDumpAttempts`는 저장에 실패한 것까지 시도한 수다. 간격·최대 횟수는 시도를 기준으로 하고 `threadDumpMs`에는 실패한 시도의 시간도 들어간다.
- 한계: 과부하 측정의 복구 확인은 재연결·재구독, 저장된 메시지 전체의 `after` 조회(대표로 한 번), 그 뒤 정상 수신까지다. 화면마다 커서를 잡아 누락을 받아 합치고 중복을 없애는 과정은 실행하지 않는다. 그 검증은
  FE 테스트(`chatRecovery.test.ts`·`useChatLog.test.ts`, [E2E-23](../frontend/chat/test-spec.md))와 CH-FE-05의 몫이다.
- 한계: 측정 환경은 Redis 포트를 고정하므로 한 PC에서 동시에 둘을 띄울 수 없다(`LoadEnvironment`를 쓰는 테스트 포함).
- 한계: 서버·도구·DB·Redis가 한 PC의 CPU를 나눠 쓴다. 네트워크 지연과 실제 브라우저는 포함하지 않는다.

## 3. 공개 API

- 해당 없음 (다른 모듈에 여는 계약 없음, 2026-12-14 CH-W03 기준). REST 계약은 1.4와 Swagger Spec(`ApiV1ChatSpec`)이다.

## 4. 다른 모듈 의존

- global: JPA 공통 설정, Clock, 오류 응답(`ErrorCode`·`CommonErrorCode`·`BusinessException`, 변환은 global 처리기가 한다), 공개 경로(`PublicEndpointContributor`),
  인증(`AuthenticatedMember`·`AccessTokenExpiry`·`LoginSessionVerifier`·`LoginSessionStatus`·`LoginSessionStoreUnavailableException`, CH-W04).
- broadcast: `BroadcastQueryApi.findStatus`(기록 조회의 상태 판정 CH-W03, 후원 메시지의 방송 존재 확인 CH-W13, 구독 대상 확인 CH-W04, 전송의 상태 판정 CH-W05, 삭제의 방송 존재·소유자 확인 CH-W08, 접속자 수 조회·갱신의 존재 확인 CH-W10), 이벤트 `BroadcastStartedEvent`·`InterruptedEvent`·`ResumedEvent`·`EndedEvent`·`DeletedEvent`와 상태 값 `BroadcastState`(상태 알림 CH-W07, `DeletedEvent`는 접속 집계 중단 CH-W10에도).
- member: `MemberQueryApi.findAllByIds`(기록 조회의 닉네임, CH-W03)·`findById`(전파의 닉네임), `ClientIpApi.rateLimitSubject`(IP별 연결 제한의 단위, CH-W14).
- donation: 소비 포트 `DonationCompletedConsumer`(구현)·`DonationCompletedEvent`·`DonationDeliveryResult`(CH-W13). donation은 chat을 의존하지 않는다.
- Redis: 전송 제한 키 `chat:send-rate:{memberId}`(CH-W06), 접속 기록 키 `chat:presence:{broadcastId}`(CH-W10). 연결 설정(`spring.data.redis.*`)은 member와 함께 쓰고 chat 전용 설정은 없다.
- 경계는 app `ModuleBoundaryTest`가 검사한다(app.api 밖 참조 금지).

## 5. 데이터 모델

원안은 [source-plan.md](source-plan.md) 3장(`chat_messages`, Redis 키 3종)이다. 확정 규칙은 [CH-D006](decisions.md#1-확정-결정)~[CH-D010](decisions.md#1-확정-결정)(CH-BE-01)이고,
후원 유형과 컬럼은 [CH-D071](decisions.md#1-확정-결정)(CH-BE-12)이 더했다. 방송·회원·후원 ID는 다른 모듈 데이터를 가리키는 ID 참조다(원문 3장 참조 관계). 다른 모듈 Entity와 JPA 연관을 두지 않는 것은 모듈 경계 규칙([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙))을 따른다.

### 5.1 확정 스키마

원본은 [V20261213_1__chat_create_chat_messages.sql](../../backend/modules/chat/src/main/resources/db/migration/V20261213_1__chat_create_chat_messages.sql)과 [V20261227_2__chat_add_donation_messages.sql](../../backend/modules/chat/src/main/resources/db/migration/V20261227_2__chat_add_donation_messages.sql), 시작 위치 인덱스 [V20261227_4__chat_replay_start_index.sql](../../backend/modules/chat/src/main/resources/db/migration/V20261227_4__chat_replay_start_index.sql)이다.

| 컬럼 | 타입 | 제약 | 근거 |
| --- | --- | --- | --- |
| id | BIGINT | `GENERATED ALWAYS AS IDENTITY (CACHE 1)` PK, 직접 삽입 불가 | [CH-D008](decisions.md#1-확정-결정) |
| broadcast_id | BIGINT | NOT NULL, FK 없음(ID 참조) | 원문 C-01 |
| sender_id | BIGINT | NOT NULL, FK 없음(ID 참조) | [CH-D010](decisions.md#1-확정-결정) |
| client_message_id | UUID | TEXT 필수, DONATION은 NULL | [CH-D007](decisions.md#1-확정-결정)·[CH-D071](decisions.md#1-확정-결정) |
| message_type | VARCHAR(20) | NOT NULL, CHECK `IN ('TEXT', 'DONATION')` | [CH-D071](decisions.md#1-확정-결정) |
| content | VARCHAR(300) | TEXT 필수, 메시지 없는 후원만 NULL, CHECK `char_length(content) >= 1`. 나머지 입력 규칙은 Domain | [CH-D006](decisions.md#1-확정-결정)·[CH-D071](decisions.md#1-확정-결정) |
| donation_id | BIGINT | DONATION 필수(1 이상), TEXT는 NULL, FK 없음(ID 참조) | [CH-D071](decisions.md#1-확정-결정) |
| donation_amount | BIGINT | DONATION 필수(1 이상), TEXT는 NULL | [CH-D071](decisions.md#1-확정-결정) |
| created_at | TIMESTAMPTZ | NOT NULL | 원문 3장 |
| deleted_at | TIMESTAMPTZ | NULL 가능(논리 삭제) | 원문 C-06 |

- 유형별 필수 값은 `ck_chat_messages_text_values`·`ck_chat_messages_donation_values`가 강제한다.
- 제약·인덱스: `uk_chat_messages_donation_id` UNIQUE(donation_id), `uk_chat_messages_sender_client_message` UNIQUE(sender_id, client_message_id), `ix_chat_messages_broadcast_id_id`(broadcast_id, id)
  (방송별 조회·커서), `ix_chat_messages_replay_start`(broadcast_id, id) INCLUDE (created_at) WHERE deleted_at IS NULL(시각 기준 시작 위치, [CH-D082](decisions.md#1-확정-결정)), `ix_chat_messages_created_at`(created_at)(만료 삭제).
- 없는 컬럼: 닉네임([CH-D009](decisions.md#1-확정-결정)), `updated_at`([CH-D010](decisions.md#1-확정-결정), ④ 설계 세부).
