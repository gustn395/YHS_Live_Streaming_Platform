# donation — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

기획안 원문은 [source-plan.md](source-plan.md)이고, 3~5장의 예정 내용은 이 절(1.2·1.4·1.7)에 둔다. 원문과 다른 확정 정책은 그 머리말 대조표에 있다. 결정 원문은 [decisions.md](decisions.md)에
두고 여기에는 설계 구조와 ID만 적는다. 미결의 후보안은 여기에 적지 않고 결정한 Issue가 이 절을 고친다([DN-D001](decisions.md#1-확정-결정) (5)).

### 1.1 책임과 경계

- 소유·비소유는 [CONTEXT.md](CONTEXT.md) 1장.
- 다른 모듈의 Entity·Repository를 쓰지 않고 공개 계약과 ID만 쓴다. 패키지는 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)을
  따르고, Toss 클라이언트는 `out`에 둔다([DN-D002](decisions.md#1-확정-결정)).
- 다른 모듈이 쓰는 공개 패키지는 `donation.app.api`(소비 포트·결과 타입·이벤트 페이로드)이고, 생기면 모듈 경계 검사에 규칙을 더한다
  ([G-D015](../policy.md#3-공통-결정-이력), [DN-D013](decisions.md#1-확정-결정)).
- 주문 생성·승인은 동기 처리이고, 후원 확정 뒤 Chat 알림은 Outbox 전달이다([G-D024](../policy.md#3-공통-결정-이력)).

### 1.2 기존 계약 재사용 (확정, 코드 기준 2026-12-19)

| 필요 | 쓰는 계약 | 원본 | 비고 |
| --- | --- | --- | --- |
| 현재 회원 | `@CurrentMember`(`AuthenticatedMember`) | [G-D006](../policy.md#3-공통-결정-이력) | 후원자 ID를 정한다 |
| 회원 상태·닉네임 | `member.app.api.MemberQueryApi`(`isActive`, `findById`, `findAllByIds`) | [member module.md](../member/module.md) 3장 | 주문 생성 때 후원자·수신자 ACTIVE 확인([DN-D004](decisions.md#1-확정-결정)), 공개 내역 닉네임([DN-D015](decisions.md#1-확정-결정), [DN-D052](decisions.md#1-확정-결정)) |
| 방송 상태·소유자 | `broadcast.app.api.BroadcastQueryApi.findStatus`(`BroadcastStatusView`: ownerId·status) | [broadcast module.md](../broadcast/module.md) 3장, [BC-D015](../broadcast/decisions.md#1-확정-결정), [BC-D056](../broadcast/decisions.md#1-확정-결정) | LIVE 판정·수신자 결정. 없거나 삭제된 방송은 빈 결과 |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 후원 목록·합계 |
| 오류 응답 | global ProblemDetail | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | 주문 생성·승인·결제 포기 |
| 스케줄 작업 | global `@EnableScheduling`, 모듈 설정값으로 끔 | [G-D016](../policy.md#3-공통-결정-이력) | 대사와 Outbox 전달기는 공용 스케줄러가 아니라 각자 전용 스레드를 쓴다([DN-D031](decisions.md#1-확정-결정), [DN-D045](decisions.md#1-확정-결정)) |
| 모듈 전용 보안 체인 | 경로 한정 `SecurityFilterChain` 선례 | [ST-D019](../streaming/decisions.md#1-확정-결정) | Webhook([DN-D009](decisions.md#1-확정-결정)) |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| 후원 확정 소비 포트 구현(후원 메시지 저장, 결과 반환) | Chat(CH-BE-12) | DN-BE-05 병합 뒤 | 완료(PR #261, [DN-D013](decisions.md#1-확정-결정), Chat 세부는 [CH-D071~CH-D078](../chat/decisions.md#1-확정-결정)) |
| 후원 메시지 화면 | Chat(CH-FE-06) | CH-BE-12 뒤 | 진행 중(Issue #263, [FE-D231~FE-D234](../frontend/chat/decisions.md#1-확정-결정)) |
| 방송 상세 화면의 후원 영역 | Donation(DN-FE-03), 화면 파일은 frontend | DN-FE-03 | 진행 중(Issue #260, [BC-D013](../broadcast/decisions.md#1-확정-결정)) |

### 1.4 데이터 모델

| 테이블 | 역할 | 확정 사항 | 세부 결정 |
| --- | --- | --- | --- |
| `donation_orders` | 후원 주문과 PG 상태 | 내부 BIGINT PK, 외부 `orderId`(UUID 문자열) UNIQUE, paymentKey UNIQUE(NULL 허용), 방송·후원자·수신자 ID, `clientRequestId`(후원자 ID와 복합 UNIQUE), 금액, 메시지(NULL 허용), 상태 8개, 만료 시각 `expiresAt`([DN-D003](decisions.md#1-확정-결정), [DN-D005](decisions.md#1-확정-결정), [DN-D006](decisions.md#1-확정-결정) (6), [DN-D020](decisions.md#1-확정-결정), [DN-D021](decisions.md#1-확정-결정), [DN-D023](decisions.md#1-확정-결정)). 대사용 최초 UNKNOWN 시각·다음 조회 시각·조회 횟수·부분 취소 감지 시각·조회로 확인한 실패 상태([DN-D032](decisions.md#1-확정-결정)~[DN-D035](decisions.md#1-확정-결정)). 조회 예약용 첫 수신 시각·조회 가능 시각·수신 번호([DN-D055](decisions.md#1-확정-결정)) | DN-BE-02, DN-BE-04, DN-BE-07 확정(5장) |
| `donations` | 확정 후원 | 주문 FK UNIQUE(주문당 최대 1건), 외부 취소 시각([DN-D010](decisions.md#1-확정-결정)), 후원 확정 시각([DN-D030](decisions.md#1-확정-결정) (2)) | DN-BE-03 확정(5장) |
| `donation_outbox` | 후원 확정 이벤트 전달 | 확정 트랜잭션에서 저장, 상태 PENDING·SENT·FAILED, 시도 횟수, 다음 시도 시각, 실패 사유, 최초 생성 시각 기준 기한([DN-D011](decisions.md#1-확정-결정)~[DN-D014](decisions.md#1-확정-결정)) | DN-BE-03 확정(스키마·페이로드, 5장), DN-BE-05 확정(전달, [DN-D042](decisions.md#1-확정-결정)~[DN-D047](decisions.md#1-확정-결정)) |

거래 행은 물리 삭제하지 않고 민감 결제정보를 저장하지 않는다([DN-D003](decisions.md#1-확정-결정) (5)).

### 1.5 승인 흐름

1. TX1: 주문 소유자·금액 확인 → 만료 전(`expiresAt`, [DN-D020](decisions.md#1-확정-결정) (4)) PENDING → APPROVING 조건부 선점, paymentKey 저장 → 현재 시각으로 만료 재검사(만료면 롤백) → 그 시각을 선점 시각(`updated_at`)으로 저장.
2. 트랜잭션 밖: Toss 승인(서버 금액, 고정 Idempotency-Key). 결과 분류는 [DN-D017](decisions.md#1-확정-결정), 타임아웃은 [DN-D018](decisions.md#1-확정-결정).
3. 결과 성공 → 후원 확정 로직(TX2), 명확한 실패 → FAILED, 판단 불가 → UNKNOWN.
4. 확정 실패·UNKNOWN·오래된 APPROVING은 대사가 PG 조회(저장된 `paymentKey`)로 같은 확정 로직을 불러 복구한다. 실행 방식은 [DN-D031](decisions.md#1-확정-결정), 판정은
   [DN-D032](decisions.md#1-확정-결정)~[DN-D041](decisions.md#1-확정-결정)이다.

원본: [DN-D006](decisions.md#1-확정-결정), [DN-D008](decisions.md#1-확정-결정). 응답과 검사 순서는 [DN-D026](decisions.md#1-확정-결정), 결과 비교와 전이 조건은 [DN-D027](decisions.md#1-확정-결정),
결과를 저장하지 못했을 때는 [DN-D028](decisions.md#1-확정-결정).

### 1.6 REST API (원안, 원문 1의 4.1)

확정 계약은 구현 때 Swagger Spec과 이 표에 적는다. Controller와 Spec 인터페이스를 나누고, Webhook은 공개 REST 문서와 따로 둔다.
경로의 주문 식별자는 외부 `orderId`다([DN-D003](decisions.md#1-확정-결정)).

| Method | 경로 | 원안 권한 | 결정 시점 |
| --- | --- | --- | --- |
| POST | `/api/v1/donations/orders` | 로그인, Access 쿠키 + CSRF | DN-BE-02 확정([DN-D022](decisions.md#1-확정-결정)~[DN-D024](decisions.md#1-확정-결정)) |
| GET | `/api/v1/donations/orders/{orderId}` | 주문 소유자 | DN-BE-02 확정([DN-D024](decisions.md#1-확정-결정)) |
| POST | `/api/v1/donations/orders/{orderId}/cancel` | 주문 소유자, CSRF | DN-BE-02 확정([DN-D024](decisions.md#1-확정-결정) (4)) |
| POST | `/api/v1/donations/orders/{orderId}/confirm` | 주문 소유자, CSRF | DN-BE-03 확정([DN-D026](decisions.md#1-확정-결정)~[DN-D029](decisions.md#1-확정-결정)) |
| GET | `/api/v1/broadcasts/{id}/donations` | 공개 | DN-BE-06 확정([DN-D048](decisions.md#1-확정-결정), [DN-D049](decisions.md#1-확정-결정), [DN-D051](decisions.md#1-확정-결정)~[DN-D053](decisions.md#1-확정-결정)) |
| GET | `/api/v1/broadcasts/{id}/donations/summary` | 공개 | DN-BE-06 확정([DN-D050](decisions.md#1-확정-결정), [DN-D051](decisions.md#1-확정-결정), [DN-D059](decisions.md#1-확정-결정)) |
| POST | `/api/v1/donations/webhooks/toss` | Donation 전용 보안 체인(인증·CSRF 없음) | DN-BE-07 확정([DN-D054](decisions.md#1-확정-결정)) |

### 1.7 소비 포트와 이벤트 페이로드

- 소비 포트: Donation이 `donation.app.api`에 정의하고 Chat이 구현한다. 전달기는 결과(생성됨·이미 있음·영구 거부)로 Outbox 상태를 정한다
  ([DN-D012](decisions.md#1-확정-결정)~[DN-D014](decisions.md#1-확정-결정), 호출 계약은 [DN-D043](decisions.md#1-확정-결정)).
- 페이로드 `DonationCompletedEvent`: 필드 목록은 [DN-D013](decisions.md#1-확정-결정) (2). 직렬화·버전·시각은 [DN-D030](decisions.md#1-확정-결정).

## 2. As-Is

2026-12-25 코드 기준(DN-W02 #240, DN-W03 #242, DN-W04 #245, DN-W05 #249, DN-W06 #253, DN-W07 #254, DN-W08 #256). 후원 주문의 생성·조회·결제 포기와 Toss 승인·후원 확정·Outbox 저장, 결제 대사, Outbox 전달기, 공개 후원 목록·합계, Toss Webhook 수신과 조회 예약이 있다. 소비 포트는 Chat의 `ChatDonationService`가 구현한다(CH-BE-12 #257).

- 빌드: [modules/donation/build.gradle.kts](../../backend/modules/donation/build.gradle.kts) — global·broadcast·member 의존, Swagger 어노테이션(springdoc), Redis, 영속성·Redis 테스트 의존.
- `domain`: `DonationMessage`(메시지 규칙, [DN-D021](decisions.md#1-확정-결정)), `InvalidDonationMessageException`(거부 사유), `DonationAmount`(허용 금액), `DonationOrderStatus`(8개), `DonationOrder`(Entity, setter 없음. `paymentKey`·거절 코드는 읽기만 하고 저장소의 조건부 UPDATE로만 쓴다),
  `Donation`(확정 후원 Entity, 주문 값을 옮겨 만든다).
  - `statusAt(now)`: 만료된 PENDING을 EXPIRED로 돌려준다. 저장된 상태는 바꾸지 않는다([DN-D020](decisions.md#1-확정-결정)).
  - `isSameRequest`: 방송·금액·정리한 메시지가 모두 같은지 본다([DN-D023](decisions.md#1-확정-결정)).
- `app`:
  - `DonationOrderCreateService`: 판정 순서는 [DN-D024](decisions.md#1-확정-결정) (3)이다. 요청 제한은 DB 트랜잭션 밖에서 한 번 세고, 기존 주문 조회부터 저장까지가 쓰기 트랜잭션 하나다. 트랜잭션 경계를 `TransactionTemplate`으로 직접 가지며,
    이미 트랜잭션 안이면 `IllegalTransactionStateException`이다. 멱등 키 충돌(`DuplicateDonationRequestException`)이면 롤백한 뒤 새 트랜잭션에서 기존 주문을 읽는다. 회원·방송은 잠그지 않는다.
  - `DonationOrderService`: 자기 주문 조회와 결제 포기. 결제 포기는 조건부 UPDATE(소유자·PENDING·만료 전) 뒤 항상 소유자 조건으로 다시 읽어 없거나 다른 회원의 주문이면 404, CANCELED면 200, 나머지는 409다. 승인과 같이 UPDATE 뒤 만료를 다시 검사하고 만료면 롤백한다.
  - `DonationConfirmService`: 결제 승인. 이미 트랜잭션 안이면 선점 전에 `IllegalTransactionStateException`이다. 트랜잭션 1에서 요청 값 검사와 선점을 하고(선점 UPDATE가 잠금·UNIQUE 검사를 기다리는 동안 만료될 수 있어, UPDATE 뒤 만료를 다시 검사하고 만료면 롤백한다. 아니면 그 시각을 선점 시각으로 저장해 기다린 시간이 고착 판정에 들어가지 않게 한다), 커밋한 뒤
    트랜잭션 밖에서 `PaymentGateway.approve`를 부르고, 결과 저장은 `DonationSettlementService`에 맡긴다. 선점하지 못하면 최신 주문으로 요청 값을 다시 검사한다([DN-D026](decisions.md#1-확정-결정)).
    결과 저장·커밋이 실패하면 선점 때의 APPROVING 주문으로 답하고 주문을 바꾸지 않는다([DN-D028](decisions.md#1-확정-결정)).
  - `DonationSettlementService`: 승인과 대사가 함께 쓰는 확정 로직([DN-D027](decisions.md#1-확정-결정)). `settleApproved`(주문 COMPLETED·후원·Outbox를 한 트랜잭션으로 저장, 결제가 주문과 다르면 UNKNOWN),
    `settleRejected`, `settleUncertain`, `settleLookup`(조회 결과. 주문 행을 잠근 뒤 그 시점의 상태로 판정한다. 조회하는 동안 승인 요청이 주문을 먼저 COMPLETED로 끝내도 취소 결과를 잃지 않는다. UNKNOWN 주문의 결제가 다른 주문의 것으로 확인되면 상태는 두고 자동 조회만 멈춘다, [DN-D041](decisions.md#1-확정-결정)). `settleLookup`은 예약을 다시 조회할지 정할 `LookupOutcome`(판정 끝, 근거 부족)을, 나머지는 반영 뒤 다시 읽은 주문을 돌려준다.
  - `DonationReconciliationService`: 대사 한 주기([DN-D031](decisions.md#1-확정-결정)). 만료·고착·장기 미해결 기록은 작업마다 트랜잭션 하나이고, PG 조회는 트랜잭션 밖이다. 조회하기 **전에** 다음 조회 시각을 미뤄 커밋하므로 조회·반영이 실패하거나 서버가 꺼져도 같은 주문이 대상을 계속 차지하지 않는다.
    완료 거래는 일정을 커밋한 뒤의 시각으로 기한을 다시 보고, 지났으면 PG를 호출하지 않고 일정을 끝낸다. 장기 미해결 로그는 기록했다는 표시를 커밋하기 전에 남긴다([DN-D039](decisions.md#1-확정-결정)). 간격 계산은 `LookupSchedule`(완료 거래는 기한 전 마지막 1시간에 간격을 줄인다. 근거와 남은 한계는 [DN-D038](decisions.md#1-확정-결정)), 설정은 `DonationReconciliationProperties`(`donation.reconciliation.*`)다.
    정기 조회 뒤에는 Webhook으로 예약된 조회를 한다([DN-D056](decisions.md#1-확정-결정)). 정기 조회할 주문에 예약이 있으면 한 번의 조회로 함께 처리한다. 완료 거래의 30일 기한은 일정을 저장한 뒤와 예약을 확인한 뒤에 다시 보고, 지났으면 예약이 있을 때만 조회한다.
  - `DonationLookupRequestService`: 조회 예약([DN-D055](decisions.md#1-확정-결정), [DN-D057](decisions.md#1-확정-결정)). `request`는 Webhook이 부르는 저장이다. 형식 검사 → 허가(`Semaphore`, 기본 2) → 트랜잭션(제한 5초) 순서이고, 허가가 없으면 `LookupRequestBusyException`을 던져 Controller가 503으로 답한다([DN-D060](decisions.md#1-확정-결정)). `start`는 PG 호출 전에 다음 가능 시각을 정하고 수신 번호를 돌려주며 예약을 끝내지 않는다. `finish`는 주문 행을 잠그고 조회 결과와 수신 번호로 종료·재시도·새 예약을 정한다.
    예약이 끝나는 곳은 `finish`와, 주문이 끝나거나 조회가 중단되는 UPDATE(`refund`·`failUnknown`·`stopLookup`)뿐이라 그 전에 서버가 꺼지면 예약이 남는다. 설정은 `DonationWebhookProperties`(`donation.webhook.*`)다.
  - `DonationOutboxDispatchService`: Outbox 전달 한 주기([DN-D045](decisions.md#1-확정-결정)). 기한이 지난 행을 먼저 끝내고, 신규와 재시도를 섞어 전달한다. 한 건은 취소·기한 확인과 시도 기록(횟수·다음 시각)을 한 트랜잭션으로 커밋한 뒤, 페이로드를 읽고 기한을 다시 확인하고 트랜잭션 밖에서 소비자를 부르고, 결과를 별도 트랜잭션에서 저장한다.
    시도를 먼저 커밋하므로 읽기 실패·소비자 실패·결과 저장 실패·서버 종료 뒤에는 PENDING인 채로 다음 시각에 다시 전달된다. 상태는 PENDING·SENT·FAILED 셋뿐이다([DN-D043](decisions.md#1-확정-결정)). FAILED는 메시지가 만들어지지 않았다는 뜻이 아니다([DN-D046](decisions.md#1-확정-결정) (5)). 신규 4건마다 재시도 1건의 순번은 메모리에 있어 재시작하면 처음부터 센다.
    간격 계산은 `OutboxBackoff`, 설정은 `DonationOutboxProperties`(`donation.outbox.*`), 실패 사유는 `OutboxFailureReason`이다.
  - `app.api`: 이벤트 페이로드 계약과 형식 버전(`DonationCompletedEvent`), 소비 포트(`DonationCompletedConsumer`), 결과(`DonationDeliveryResult`)(1.7).
  - `DonationErrorCode`(400·401·403·429·503은 global 코드를 쓴다), `InvalidDonationOrderException`(어긴 입력 규칙 전부), `DonationOrderProperties`(`donation.order.*`, 설정은 [backend/README.md 4장](../../backend/README.md#4-설정과-환경변수)).
  - 포트: `DonationOrderRepository`(`append`, `findByDonorAndClientRequestId`, `findByOrderIdAndDonor`, `findByOrderId`, `cancelPending`, `claimApproval`, `markClaimedAt`, `complete`, `failApproving`, `markApprovingUnknown`과 대사용 `findByOrderIdForUpdate`, `failUnknown`, `refund`, `markPartiallyCanceled`, `expirePending`, `markStuckUnknown`, `markUnresolvedLogged`, `findDueLookups`, `scheduleNextLookup`, `stopLookup`, 예약용 `requestLookup`, `findRequestedLookups`, `startRequestedLookup`, `findLookupRequestForUpdate`, `replaceLookupRequest`), `DonationRepository`(`append`, `markCanceled`), `DonationOutboxRepository`(`append`와 전달용 `endExpired`, `findDueFirstAttempts`, `findDueRetries`, `failIfCanceled`, `reserveAttempt`, `read`, `markSent`, `markFailed`), `DonationOrderRateLimiter`(`acquire`).
- `out`: `DonationOrderJpaRepository`, `DonationOrderRepositoryAdapter`(저장은 flush 뒤 refresh. UNIQUE 위반 가운데 제약 이름이 `uk_donation_orders_donor_client_request`인 것만 멱등 키 충돌로 바꾼다.
  승인 선점은 JDBC로 실행한다. 제약 위반 상세에 든 `paymentKey`가 Hibernate 오류 로그와 예외 원인으로 남지 않게 하기 위해서다. `uk_donation_orders_payment_key` 위반만 `DuplicatePaymentKeyException`으로 바꾼다. 대사용 컬럼은 Entity에 두지 않고 JDBC로만 읽고 쓴다. 묶음 전이는 `FOR UPDATE SKIP LOCKED`로 다른 트랜잭션이 잠근 주문을 건너뛴다),
  `DonationRepositoryAdapter`, `DonationOutboxRepositoryAdapter`(페이로드 JSON을 PostgreSQL `jsonb_build_object`로 만든다. 읽을 때는 필드를 문자열로 꺼내 Java에서 바꾸고, 실패하면 이벤트 ID·형식 버전·필드 이름만 담은 `UnreadableDonationEventException`을 던진다, [DN-D047](decisions.md#1-확정-결정)),
  `RedisDonationOrderRateLimiter`(키 `donation:order-rate:{memberId}`, [order_rate_limit.lua](../../backend/modules/donation/src/main/resources/redis/donation/order_rate_limit.lua)로 증가와 최초 만료 설정을 함께 한다. Redis 장애는 503).
- `in`: `DonationReconciliationRunner`(전용 단일 스레드 `donation-reconcile-`, 기동이 끝난 뒤 시작, 종료 때 최대 5초 대기. `donation.reconciliation.enabled=false`면 만들지 않는다. 자동 테스트 프로필과 부하 측정 서버는 false), `DonationOutboxDispatchRunner`(전용 단일 스레드 `donation-outbox-`, 시작·종료 방식과 끄는 방법은 대사와 같고 속성은 `donation.outbox.enabled`다. 소비 포트 구현체가 없으면 WARN을 한 번 남기고 돌지 않는다), `ApiV1DonationOrderController`·`ApiV1DonationOrderSpec`, `DonationOrderProblems`(입력 규칙 위반 → `errors[]`), `DonationOpenApiConfig`(보안 요구사항을 "쿠키 그리고 CSRF"로 합침), `in/dto`의 요청·응답.
  `DonationOrderCreateRequest`는 ID·금액을 JSON 정수, `message`를 JSON 문자열(또는 null), `clientRequestId`를 36자 표준 표기 UUID로만 받고, Bean Validation은 `expectedMemberId`에만 붙인다(판정 순서 유지).
  `DonationConfirmRequest`도 같은 방식이며(공통 변환 `StrictJson`) `toString`에 `paymentKey`가 없다.
  `TossWebhookController`(API 문서에 없음, [DN-D054](decisions.md#1-확정-결정))는 본문을 직접 64KB+1바이트까지 읽어 크기를 재고 엄격한 UTF-8로 디코딩하며, 예외를 공통 처리로 넘기지 않는다. 공통 처리는 예외를 로그에 남기기 때문이다. `TossWebhookSecurityConfig`는 이 POST만 맡는 보안 체인이다(순서 `HIGHEST_PRECEDENCE + 120`). Controller보다 먼저 해석되는 multipart 요청은 이 체인이 400으로 끝낸다. `DonationReconciliationOffNotice`는 대사 실행기가 없을 때 기동 WARN을 남긴다([DN-D061](decisions.md#1-확정-결정)).
  한계: 저장의 5초 제한은 DB 연결을 얻는 시간을 포함하지 않는다. DB가 내려가거나 연결 풀이 고갈되면 연결 대기(Hikari 기본 30초) 뒤에 503을 보내며, Toss는 그 전에 시간 초과로 보고 다시 보낸다.
  주문 ID 경로 값이 표준 표기 UUID가 아니면 없는 주문과 같은 404다.
- 테스트: 모듈의 `DonationMessageTest`, `DonationOrderTest`, `DonationOrderCreateServiceTest`, `DonationOrderServiceTest`, `DonationConfirmServiceTest`, `DonationSettlementServiceTest`, `DonationOrderPropertiesTest`,
  `DonationOrderSchemaTest`, `DonationOrderRepositoryAdapterTest`, `DonationSettlementPersistenceTest`, `DonationReconciliationPersistenceTest`, `DonationReconciliationMigrationTest`, `DonationOutboxDispatchPersistenceTest`, `DonationLookupRequestPersistenceTest`(일곱은 Testcontainers PostgreSQL), `LookupScheduleTest`, `DonationReconciliationPropertiesTest`, `DonationWebhookPropertiesTest`, `DonationLookupRequestServiceTest`, `TossWebhookControllerTest`, `DonationReconciliationOffNoticeTest`, `DonationReconciliationRunnerTest`, `OutboxBackoffTest`, `DonationOutboxPropertiesTest`, `DonationOutboxDispatchRunnerTest`,
  `RedisDonationOrderRateLimiterTest`(Testcontainers Redis)와 app의 `DonationOrderApiIntegrationTest`, `DonationOrderConcurrencyIntegrationTest`(겹친 트랜잭션을 실제 DB 잠금으로 만든다), `DonationOrderRedisUnavailableIntegrationTest`,
  교차 시나리오 `DonationHttpPaymentIntegrationTest`(실제 `TossPaymentsClient`와 HTTP 대역), `DonationPathRaceIntegrationTest`(승인·대사·Webhook 순서), `DonationRestartIntegrationTest`(앱을 닫고 다시 띄움), `DonationCancellationPublicViewIntegrationTest`(외부 취소와 공개 조회), `DonationSecurityIntegrationTest`(등록된 API 전체의 인증·CSRF·소유자), `DonationApiContractIntegrationTest`(응답과 OpenAPI 문서 대조),
  `DonationConfirmIntegrationTest`(결제는 `StubPaymentGateway` 대역, 경합·저장 실패·대사 복구 포함),
  `DonationOutboxDispatchIntegrationTest`(소비자는 대역. 실제 Chat 연결은 app `chat.ChatDonationIntegrationTest`), `DonationWebhookIntegrationTest`(수신·보안 체인, 본문 상한은 실제 HTTP 서버), `DonationWebhookPoolIntegrationTest`(실제 커넥션 풀에서 Webhook 점유 중, 합계와 Webhook이 함께 점유 중의 결제), `DonationOpenApiIntegrationTest`. 모듈 경계는 app의 `ModuleBoundaryTest`가 검사한다.

공개 후원 조회(DN-W07):

- `app`: `PublicDonationService`(`list`, `summarize`. 읽기 트랜잭션에서 입력 검사 → 방송 확인 → 후원 조회 → 닉네임 일괄 조회 순서다. 닉네임은 응답할 후원의 후원자만 중복 없이 한 번에 찾고, 빈 페이지와 합계는 회원을 조회하지 않는다. 합계는 `Semaphore` 허가를 얻은 뒤에 트랜잭션을 시작하고 한도를 넘으면 바로 503이다, [DN-D059](decisions.md#1-확정-결정)), 설정 `DonationSummaryProperties`,
  `DonationCursor`(형식과 거부 조건은 [DN-D049](decisions.md#1-확정-결정). 최대 64자, 앞에 0이나 부호를 붙인 숫자도 거부한다), 포트 `PublicDonationRepository`.
- `out`: `PublicDonationRepositoryAdapter`(JDBC, `donations`와 `donation_orders`만 조인. 공개 조건 SQL 하나를 목록과 합계가 함께 쓴다).
- `in`: `ApiV1PublicDonationController`·`ApiV1PublicDonationSpec`, `DonationPublicEndpoints`(공개 경로는 아래 두 GET뿐이고 방송 ID가 숫자일 때만이다).
- 테스트: `DonationCursorTest`, `PublicDonationServiceTest`, `PublicDonationRepositoryAdapterTest`(Testcontainers PostgreSQL, 깊은 페이지가 읽은 행 수 포함), `DonationSummaryPropertiesTest`, app `PublicDonationApiIntegrationTest`,
  `DonationSummaryLimitIntegrationTest`(실제 커넥션 풀에서 합계가 겹칠 때의 결제·목록).

| Method | 경로 | 권한 | 성공 | 실패 |
| --- | --- | --- | --- | --- |
| GET | `/api/v1/broadcasts/{broadcastId}/donations?cursor&size` | 공개 | 200 | 400 `COMMON_INVALID_INPUT`(커서·`size`·범위 밖 방송 ID), 404 `BROADCAST_NOT_FOUND`, 500 |
| GET | `/api/v1/broadcasts/{broadcastId}/donations/summary` | 공개 | 200 | 400 `COMMON_INVALID_INPUT`(범위 밖 방송 ID), 404 `BROADCAST_NOT_FOUND`, 500, 503 `DONATION_SUMMARY_BUSY`(동시 실행 한도) |

응답 필드는 [openapi.json](../api/openapi.json)의 `PublicDonationPageResponse`·`PublicDonationResponse`·`DonationSummaryResponse`다.

Toss 클라이언트(DN-W02):

- `app`: 결제 포트 `PaymentGateway`(`approve`, `findPayment(paymentKey)`, `maxApprovalTime`), 승인 결과 `PaymentApprovalResult`(Approved·Rejected·Uncertain), 조회 결과
  `PaymentLookupResult`(Found·Uncertain·Unavailable. Unavailable은 연결 오류·타임아웃·5xx·요청 제한), 결제 `GatewayPayment`(`toString`에 `paymentKey` 없음). 잔액·승인 시각·결제수단은 취소 판정의 근거일 뿐이라 없거나 형식이 달라도 승인 판정에 영향이 없다.
  승인은 `DonationConfirmService`, 조회는 `DonationReconciliationService`가 부른다.
- `out`: `TossPaymentsClient`(승인 `POST /v1/payments/confirm`, 조회 `GET /v1/payments/{paymentKey}`, 멱등키 `donation-confirm-{orderId}`, 결과 분류
  [DN-D017](decisions.md#1-확정-결정)), `TossPaymentsProperties`(`toss.payments.*`, [DN-D018](decisions.md#1-확정-결정)·[DN-D019](decisions.md#1-확정-결정)). 통신·응답 오류는 예외가 아니라
  Uncertain(조회의 PG 장애는 Unavailable)으로 돌려준다. 환경변수는 [backend/README.md 4장](../../backend/README.md#4-설정과-환경변수).
- 키 노출 방지: 로그에는 HTTP 상태·형식을 확인한 오류 코드·예외 클래스 이름만 남긴다. JDK HttpClient 요청·내부 디버그 로거는 app `application.yml`에서 끈다.
  로거를 거치지 않고 요청 정보를 출력하는 JVM 옵션이 켜져 있으면 기동에 실패한다([DN-D025](decisions.md#1-확정-결정)).
- 테스트: `TossPaymentsClientTest`(로컬 HTTP 서버 대역), `TossPaymentsPropertiesTest`, app `TossHttpDebugOutputTest`(별도 JVM의 실제 출력).

### 2.1 주문 REST

| Method | 경로 | 권한 | 성공 | 실패 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/donations/orders` | 로그인 ACTIVE 회원, CSRF | 201 새 주문, 200 같은 요청의 기존 주문 | 400 입력 오류, 401, 403(비활성 회원·CSRF), 404 `BROADCAST_NOT_FOUND`, 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`·`DONATION_REQUEST_ID_CONFLICT`·`DONATION_BROADCAST_NOT_LIVE`·`DONATION_SELF_NOT_ALLOWED`·`DONATION_RECIPIENT_UNAVAILABLE`, 429(`Retry-After`), 503 |
| GET | `/api/v1/donations/orders/{orderId}` | 주문 소유자 | 200 | 401, 404 `DONATION_ORDER_NOT_FOUND`, 503(세션 저장소) |
| POST | `/api/v1/donations/orders/{orderId}/cancel` | 주문 소유자, CSRF | 200 | 401, 403(CSRF), 404 `DONATION_ORDER_NOT_FOUND`, 409 `DONATION_ORDER_NOT_CANCELABLE`, 503(세션 저장소) |
| POST | `/api/v1/donations/orders/{orderId}/confirm` | 주문 소유자, CSRF | 200 COMPLETED, 202 APPROVING·UNKNOWN | 400 입력 오류, 401, 403(CSRF), 404 `DONATION_ORDER_NOT_FOUND`, 409 `DONATION_AMOUNT_MISMATCH`·`DONATION_PAYMENT_KEY_MISMATCH`·`DONATION_PAYMENT_REJECTED`·`DONATION_ORDER_NOT_CONFIRMABLE`, 500(선점 단계 저장 장애), 503(세션 저장소) |

요청·응답 필드는 [openapi.json](../api/openapi.json)의 `DonationOrderCreateRequest`·`DonationConfirmRequest`·`DonationOrderResponse`다.

## 3. 공개 API

- `donation.app.api.DonationCompletedEvent`: Outbox에 저장하는 페이로드 계약(1.7).
- `donation.app.api.DonationCompletedConsumer`·`DonationDeliveryResult`: 후원 확정 이벤트의 소비 포트와 결과([DN-D043](decisions.md#1-확정-결정)). 구현체가 지킬 조건은 인터페이스 Javadoc에 있다. 구현체는 chat의 `ChatDonationService`다([chat module](../chat/module.md) 2장).

## 4. 다른 모듈 의존

| 모듈 | 현재 사용 |
| --- | --- |
| global | `BaseTimeEntity`·JPA 감사 설정([G-D010](../policy.md#3-공통-결정-이력)), `@CurrentMember`, 오류 계약, OpenAPI 보안 스킴 이름 |
| broadcast | `BroadcastQueryApi.findStatus`(주문 생성의 방송 존재·LIVE·소유자 확인) |
| member | `MemberQueryApi.findById`(후원자 상태), `isActive`(수신자 상태) |

## 5. 데이터 모델

스키마 원본은 Flyway
[V20261224_1__donation_create_donation_orders.sql](../../backend/modules/donation/src/main/resources/db/migration/V20261224_1__donation_create_donation_orders.sql)(`donation_orders`)과
[V20261224_2__donation_create_donations_and_outbox.sql](../../backend/modules/donation/src/main/resources/db/migration/V20261224_2__donation_create_donations_and_outbox.sql)(거절 코드 열, `donations`, `donation_outbox`),
[V20261225_1__donation_add_reconciliation_columns.sql](../../backend/modules/donation/src/main/resources/db/migration/V20261225_1__donation_add_reconciliation_columns.sql)(대사 열·인덱스, 기존 주문 이전),
[V20261225_2__donation_add_outbox_delivery_rules.sql](../../backend/modules/donation/src/main/resources/db/migration/V20261225_2__donation_add_outbox_delivery_rules.sql)(Outbox 전달 제약·인덱스),
[V20261226_1__donation_public_list_index.sql](../../backend/modules/donation/src/main/resources/db/migration/V20261226_1__donation_public_list_index.sql)(공개 목록 인덱스),
[V20261227_1__donation_add_webhook_lookup_request.sql](../../backend/modules/donation/src/main/resources/db/migration/V20261227_1__donation_add_webhook_lookup_request.sql)(Webhook 조회 예약 열·인덱스)이다. 방송·회원 ID는 다른 모듈 데이터의 ID 참조이고 물리 FK를 두지 않는다([DN-D003](decisions.md#1-확정-결정) (4)).
`donation_orders`의 UNIQUE는 `order_id`, (`donor_id`, `client_request_id`), `payment_key`다. 대사 대상을 찾는 부분 인덱스가 5개 있다(PENDING `expires_at`, APPROVING `updated_at`, UNKNOWN·COMPLETED `next_lookup_at`, 예약이 있는 주문의 `webhook_lookup_allowed_at`). `donations`에는 공개 목록용 인덱스 (`broadcast_id`, `completed_at DESC`, `id DESC`)가 있다([V20261226_1](../../backend/modules/donation/src/main/resources/db/migration/V20261226_1__donation_public_list_index.sql), 근거 수치는 [regression-log](regression-log.md) 2장).

| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| `id` | BIGINT IDENTITY | PK. 외부에 내보내지 않는다 |
| `order_id` | UUID NOT NULL | 서버가 만드는 외부 주문 ID |
| `client_request_id` | UUID NOT NULL | 멱등 키([DN-D023](decisions.md#1-확정-결정)) |
| `broadcast_id`, `donor_id`, `recipient_id` | BIGINT NOT NULL | ID 참조. 후원자와 수신자가 같으면 거부(CHECK) |
| `amount` | BIGINT NOT NULL | 1,000~1,000,000(CHECK) |
| `message` | VARCHAR(300) | 없으면 NULL. 빈 문자열 금지(CHECK) |
| `status` | VARCHAR(20) NOT NULL | 상태 8개(CHECK) |
| `payment_key` | VARCHAR(200) | 승인 선점 때 저장 |
| `failure_code` | VARCHAR(100) | PG 거절 코드. FAILED일 때만 값을 가진다(CHECK). 응답에 내보내지 않는다([DN-D029](decisions.md#1-확정-결정)) |
| `lookup_failure_status` | VARCHAR(20) | 대사가 실패로 끝낸 근거인 결제 상태(ABORTED·EXPIRED). FAILED일 때만 있고 `failure_code`와 함께 있을 수 없다(CHECK). 응답에 내보내지 않는다([DN-D032](decisions.md#1-확정-결정) (5)) |
| `unknown_since` | TIMESTAMPTZ | 최초로 UNKNOWN이 된 시각([DN-D033](decisions.md#1-확정-결정) (2)) |
| `next_lookup_at`, `lookup_count` | TIMESTAMPTZ, INTEGER NOT NULL | 다음 조회 시각과 지금 상태에서의 조회 횟수. UNKNOWN과 확정 뒤 30일 안의 COMPLETED만 시각을 가지고, 조회를 멈춘 UNKNOWN은 NULL이다([DN-D041](decisions.md#1-확정-결정) (3), [DN-D033](decisions.md#1-확정-결정), [DN-D034](decisions.md#1-확정-결정) (4)) |
| `unresolved_logged_at` | TIMESTAMPTZ | 장기 미해결 ERROR 로그를 남긴 시각([DN-D033](decisions.md#1-확정-결정) (3), [DN-D039](decisions.md#1-확정-결정)) |
| `partial_canceled_at` | TIMESTAMPTZ | 외부 부분 취소를 처음 감지한 시각. REFUNDED가 된 뒤에도 지우지 않는다([DN-D035](decisions.md#1-확정-결정) (2), [DN-D037](decisions.md#1-확정-결정) (3)) |
| `webhook_first_received_at` | TIMESTAMPTZ | 처리하지 않은 조회 예약의 첫 수신 시각. NULL이면 예약이 없다([DN-D055](decisions.md#1-확정-결정) (2)) |
| `webhook_lookup_allowed_at` | TIMESTAMPTZ | 다음 예약 조회를 시작할 수 있는 시각. 최소 간격을 지키려고 예약이 끝나도 남긴다. 예약이 있으면 반드시 있다(CHECK) |
| `webhook_receipt_no` | BIGINT NOT NULL | 예약 대상 알림을 받을 때마다 1씩 느는 번호(0 이상 CHECK). 조회하는 동안 온 알림을 구분한다([DN-D055](decisions.md#1-확정-결정) (6)) |
| `expires_at` | TIMESTAMPTZ NOT NULL | 만료 시각([DN-D020](decisions.md#1-확정-결정)) |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | JPA 감사 |

`donations`(UNIQUE `order_id`):

| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| `id` | BIGINT IDENTITY | PK. 이벤트의 `donationId` |
| `order_id` | BIGINT NOT NULL | `donation_orders.id` FK. 외부 `orderId`(UUID)가 아니다 |
| `broadcast_id`, `donor_id`, `recipient_id`, `amount`, `message` | 주문과 같음 | 확정 때 주문 값을 옮긴다 |
| `completed_at` | TIMESTAMPTZ NOT NULL | 서비스의 후원 확정 시각. PG 승인 시각이 아니다([DN-D030](decisions.md#1-확정-결정) (2)) |
| `canceled_at` | TIMESTAMPTZ | 외부 전액 취소 감지 시각. 대사가 쓴다([DN-D010](decisions.md#1-확정-결정)) |

`donation_outbox`(UNIQUE `donation_id`, PENDING 행의 `next_attempt_at`·`created_at` 부분 인덱스):

| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| `id` | UUID | PK. 이벤트의 `eventId` |
| `event_type`, `payload_version`, `payload` | VARCHAR(100), INTEGER, JSONB | 이벤트 이름, 형식 버전, 페이로드([DN-D030](decisions.md#1-확정-결정) (1)) |
| `donation_id` | BIGINT NOT NULL | `donations.id` FK |
| `status` | VARCHAR(20) NOT NULL | PENDING·SENT·FAILED(CHECK). SENT·FAILED는 다시 바뀌지 않는다 |
| `attempt_count`, `next_attempt_at`, `failure_reason`, `sent_at` | INTEGER, TIMESTAMPTZ, VARCHAR(50), TIMESTAMPTZ | 시작한 시도 수, 다음 시도 시각, 실패 사유(EXPIRED·REJECTED·CANCELED, FAILED에만 있고 반드시 있다, CHECK), 전달 확인 시각(SENT에만 있고 반드시 있다, CHECK). [DN-D043](decisions.md#1-확정-결정)~[DN-D046](decisions.md#1-확정-결정) |
| `created_at` | TIMESTAMPTZ NOT NULL | 후원 확정 시각과 같다. 전달 기한의 기준([DN-D044](decisions.md#1-확정-결정)) |
