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
| 현재 회원 | `@CurrentMember`(`AuthenticatedMember`: memberId·role·sessionId) | [G-D006](../policy.md#3-공통-결정-이력) | REST에 쓴다. WebSocket에서 인증 주체를 얻는 방식은 [CH-U03](decisions.md#2-미결) |
| 로그인 세션 유효성 | global `LoginSessionVerifier.verify(sessionId, memberId)` | [G-D007](../policy.md#3-공통-결정-이력) | 세션 폐기 반영. Access Token 유효기간과 별개([CH-D002](decisions.md#1-확정-결정) (1)) |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 기록 조회·WebSocket 연결 경로 등록 |
| 회원 닉네임 | `member.app.api.MemberQueryApi`(`findById`, `findAllByIds` 최대 100개) | [member module.md](../member/module.md) 3장, [MB-D029](../member/decisions.md#1-확정-결정) | 탈퇴 회원은 고정 닉네임. 닉네임은 저장하지 않고 표시할 때 조회([CH-D009](decisions.md#1-확정-결정)) |
| 방송 상태·소유자 | `broadcast.app.api.BroadcastQueryApi.findStatus` | [broadcast module.md](../broadcast/module.md) 3장, [BC-D015](../broadcast/decisions.md#1-확정-결정)·[BC-D056](../broadcast/decisions.md#1-확정-결정) | 삭제된 방송은 빈 결과. 현재 코드는 잠금 없이 읽는다 |
| 방송 상태 변화 | `BroadcastStarted`·`Interrupted`·`Resumed`·`Ended`·`DeletedEvent` | [BC-D058](../broadcast/decisions.md#1-확정-결정)·[BC-D061](../broadcast/decisions.md#1-확정-결정), Deleted는 [broadcast module.md](../broadcast/module.md) 2장, [G-D019](../policy.md#3-공통-결정-이력) | AFTER_COMMIT 소비, 유실 가능([CH-U19](decisions.md#2-미결)) |
| 오류 응답 | global ProblemDetail 형식 | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | REST 삭제. STOMP 적용은 [CH-U03](decisions.md#2-미결) |
| 정기 작업 | global 스케줄링, 모듈 설정값으로 자동 실행 끔 | [G-D016](../policy.md#3-공통-결정-이력) | 만료 삭제 |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다. 필요한 변경과 담당만 적는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| `DonationCompletedEvent` 공개 계약 | Donation | CH-BE-12 착수 전 | 없음(Donation 미구현, [PROGRESS.md](PROGRESS.md) 2장 차단 요소) |
| 실기기 Caddy 허용 목록에 WebSocket 경로 라우팅 추가(기존 접속 경로, Chat 전용 인프라 없음) | 변경은 Chat(CH-BE-03), 설정 파일은 Streaming 인프라(streaming Issue #134에서 작업 중, main 미병합) | Issue #134 병합 뒤 CH-BE-03 | 대기([CH-D005](decisions.md#1-확정-결정) (3), [CH-U17](decisions.md#2-미결)) |
| Vite 개발 프록시 WebSocket 연결 | Chat(CH-FE-01), 파일은 frontend | CH-FE-01 | 대기([CH-U17](decisions.md#2-미결)) |
| Broadcast 이벤트 유실 허용 범위 표시([BC-U06](../broadcast/decisions.md#2-미결) Chat 몫) | Chat(결정), broadcast decisions 행 갱신 | CH-BE-06 | 대기([CH-U19](decisions.md#2-미결)) |
| Member 탈퇴·닉네임 변경 알림 | — | — | 불필요(닉네임을 저장하지 않음, [CH-D009](decisions.md#1-확정-결정)) |

### 1.4 REST API (원안, 원문 4.1)

확정 계약은 구현 때 Swagger Spec(`ApiV1ChatSpec`, Tag Chat)과 이 표에 적는다. 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력)이다.

| Method | 경로 | 원안 권한 | 결정 시점 |
| --- | --- | --- | --- |
| GET | `/api/v1/broadcasts/{id}/chats` | 공개 | CH-BE-02([CH-U01](decisions.md#2-미결)·[CH-U02](decisions.md#2-미결)), 누락 복구 조회는 CH-BE-08([CH-U09](decisions.md#2-미결)) |
| DELETE | `/api/v1/broadcasts/{id}/chats/{messageId}` | 작성자·방송 소유자, Access 쿠키 + CSRF | CH-BE-07([CH-U10](decisions.md#2-미결)) |

### 1.5 WebSocket/STOMP

계약 원본은 [stomp-protocol.md](stomp-protocol.md)다.

## 2. As-Is

2026-12-13 CH-W02(CH-BE-01, Issue #139) 코드 기준. REST·STOMP·저장 유스케이스는 아직 없다(`in` 패키지 없음).

- 빌드: [modules/chat/build.gradle.kts](../../backend/modules/chat/build.gradle.kts) — `:modules:global`(JPA 공통 설정), 테스트용
  data-jpa-test·Testcontainers PostgreSQL·Flyway(streaming과 같은 묶음).
- domain: `MessageContent`(본문 입력 규칙의 유일한 구현, [CH-D006](decisions.md#1-확정-결정). 생성자 직접 호출도 같은 검사),
  `InvalidMessageContentException`(사유 CONTROL_CHARACTER·MALFORMED_SURROGATE·BLANK·TOO_LONG·NOT_NORMALIZED, 오류 코드 연결은
  CH-BE-04), `MessageType`(TEXT), `RetryMatch`(SAME·CONFLICT), `ChatMessage` Entity(`text(...)` 생성, `matchRetry`([CH-D007](decisions.md#1-확정-결정)),
  `visibleContent()`는 논리 삭제면 빈 값. 논리 삭제 동작은 CH-BE-07). 생성 시각은 호출자가 `Instant`로 넘기고 마이크로초로 자른다(Entity는
  Clock에 의존하지 않는다). `BaseTimeEntity`를 쓰지 않아 `updated_at`이 없다.
- app: `ChatMessageRepository` 포트(`lockBroadcast`·`append`·`findBySenderAndClientMessageId`·`findById`). 모듈 안에서만 쓰며 공개 API가 아니다.
- out: `ChatMessageRepositoryAdapter`·`ChatMessageJpaRepository`·`ChatMessageLockKey`. 설계 세부는 아래 "저장 잠금".
- 테스트: 도메인 단위(`MessageContentTest`·`ChatMessageTest`·`ChatMessageLockKeyTest`), PostgreSQL(`ChatMessageSchemaConstraintTest`·
  `ChatMessageRepositoryAdapterTest`·`ChatMessageAppendLockIntegrationTest`). 실행 결과는 [regression-log.md](regression-log.md).

**저장 잠금([CH-D008](decisions.md#1-확정-결정), CH-BE-01 ④ 설계 세부)**

- `append`는 호출자 트랜잭션 필수(`Propagation.MANDATORY`)이고, `pg_advisory_xact_lock(classid, objid)`를 얻은 뒤 INSERT로 ID를 발급받는다.
  잠금은 트랜잭션이 끝날 때(커밋·롤백) 풀린다.
- 키는 int4 2개 형태다. classid는 `0x43484154`(ASCII "CHAT")이고, objid는 방송 ID의 상위·하위 32비트 XOR이다(int 범위 안의 양수는 그대로).
  bigint 1개 키 공간(member 관리 변경 고정 키 등)과 겹치지 않는다. int4 2개 형태를 새로 쓰는 모듈은 이 classid와 다른 값을 써야 한다.
  접혀서 키가 같아진 두 방송은 서로 기다릴 뿐 데이터가 섞이거나 순서 보장이 깨지지 않는다.
- 잠금 대기 시간 한도(`lock_timeout`)는 두지 않았다. CH-BE-04(CH-W05)에서 저장 트랜잭션·오류 형식과 함께 정하고 CH-BE-11에서 대기·처리량을 잰다.
- 멱등 판정 순서(CH-BE-01 S6 리뷰 반영): 호출자는 같은 트랜잭션에서 `lockBroadcast` → `findBySenderAndClientMessageId` → `matchRetry` →
  없을 때만 `append`를 부른다. 같은 방송의 동시 재전송은 늦은 쪽이 잠금을 기다린 뒤 먼저 커밋된 행을 보므로 기존 한 건이 된다. `append` 안의
  잠금 재획득은 같은 세션이라 막히지 않는다.
- 다른 방송으로 같은 키가 동시에 오면 방송 잠금은 막지 못하고 `uk_chat_messages_sender_client_message` 위반이 난다. UNIQUE 제약을 마지막
  방어선으로 두고 멱등 키 전용 잠금은 두지 않는다. 위반의 충돌 오류 변환과 트랜잭션 롤백은 CH-BE-04(CH-W05)가 처리하고 CH-T016으로 검증한다.

## 3. 공개 API

- 해당 없음 (다른 모듈에 여는 계약 없음, 2026-12-13 CH-W02 기준)

## 4. 다른 모듈 의존

- global(JPA 공통 설정)만 쓴다. member·broadcast 공개 계약은 쓰는 Issue(CH-BE-02·CH-BE-04 등)에서 더한다. 경계는 app `ModuleBoundaryTest`가 검사한다.

## 5. 데이터 모델

원안은 [source-plan.md](source-plan.md) 3장(`chat_messages`, Redis 키 3종)이다. 확정 규칙은 [CH-D006](decisions.md#1-확정-결정)~[CH-D010](decisions.md#1-확정-결정)(CH-BE-01)이고,
후원 전용 컬럼과 TEXT 외 유형은 그 기능의 Issue가 Flyway로 추가한다([CH-D010](decisions.md#1-확정-결정)). 방송·회원·후원 ID는 다른 모듈 데이터를 가리키는 ID 참조다(원문 3장 참조 관계). 다른 모듈 Entity와 JPA 연관을 두지 않는 것은 모듈 경계 규칙([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙))을 따른다.

### 5.1 확정 스키마

원본은 [V20261213_1__chat_create_chat_messages.sql](../../backend/modules/chat/src/main/resources/db/migration/V20261213_1__chat_create_chat_messages.sql)이다.

| 컬럼 | 타입 | 제약 | 근거 |
| --- | --- | --- | --- |
| id | BIGINT | `GENERATED ALWAYS AS IDENTITY (CACHE 1)` PK, 직접 삽입 불가 | [CH-D008](decisions.md#1-확정-결정) |
| broadcast_id | BIGINT | NOT NULL, FK 없음(ID 참조) | 원문 C-01 |
| sender_id | BIGINT | NOT NULL, FK 없음(ID 참조) | [CH-D010](decisions.md#1-확정-결정) |
| client_message_id | UUID | NOT NULL | [CH-D007](decisions.md#1-확정-결정)·[CH-D010](decisions.md#1-확정-결정) |
| message_type | VARCHAR(20) | NOT NULL, CHECK `IN ('TEXT')` | [CH-D010](decisions.md#1-확정-결정) |
| content | VARCHAR(300) | NOT NULL, CHECK `char_length(content) >= 1`. 나머지 입력 규칙은 Domain | [CH-D006](decisions.md#1-확정-결정) |
| created_at | TIMESTAMPTZ | NOT NULL | 원문 3장 |
| deleted_at | TIMESTAMPTZ | NULL 가능(논리 삭제) | 원문 C-06 |

- 제약·인덱스: `uk_chat_messages_sender_client_message` UNIQUE(sender_id, client_message_id), `ix_chat_messages_broadcast_id_id`(broadcast_id, id)
  (방송별 조회·커서), `ix_chat_messages_created_at`(created_at)(만료 삭제).
- 없는 컬럼: 닉네임([CH-D009](decisions.md#1-확정-결정)), 후원 전용 컬럼·`updated_at`([CH-D010](decisions.md#1-확정-결정), ④ 설계 세부).
