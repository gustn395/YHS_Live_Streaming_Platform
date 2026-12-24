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
| 회원 상태·닉네임 | `member.app.api.MemberQueryApi`(`isActive`, `findById`, `findAllByIds`) | [member module.md](../member/module.md) 3장 | 주문 생성 때 후원자·수신자 ACTIVE 확인([DN-D004](decisions.md#1-확정-결정)), 공개 내역 닉네임([DN-D015](decisions.md#1-확정-결정)) |
| 방송 상태·소유자 | `broadcast.app.api.BroadcastQueryApi.findStatus`(`BroadcastStatusView`: ownerId·status) | [broadcast module.md](../broadcast/module.md) 3장, [BC-D015](../broadcast/decisions.md#1-확정-결정), [BC-D056](../broadcast/decisions.md#1-확정-결정) | LIVE 판정·수신자 결정. 없거나 삭제된 방송은 빈 결과 |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 후원 목록·합계 |
| 오류 응답 | global ProblemDetail | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | 주문 생성·승인·결제 포기 |
| 스케줄 작업 | global `@EnableScheduling`, 모듈 설정값으로 끔 | [G-D016](../policy.md#3-공통-결정-이력) | 대사·Outbox 전달기 |
| 모듈 전용 보안 체인 | 경로 한정 `SecurityFilterChain` 선례 | [ST-D019](../streaming/decisions.md#1-확정-결정) | Webhook([DN-D009](decisions.md#1-확정-결정)) |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| 후원 확정 소비 포트 구현(후원 메시지 저장, 결과 반환) | Chat(CH-BE-12) | DN-BE-05 병합 뒤 | 대기([DN-D013](decisions.md#1-확정-결정), Chat 세부는 [CH-U14](../chat/decisions.md#2-미결)) |
| 후원 메시지 화면 | Chat(CH-FE-06) | CH-BE-12 뒤 | 대기 |
| 방송 상세 화면의 후원 영역 | Donation(DN-FE-03), 화면 파일은 frontend | DN-FE-03 | 대기([BC-D013](../broadcast/decisions.md#1-확정-결정)) |

### 1.4 데이터 모델

| 테이블 | 역할 | 확정 사항 | 세부 결정 |
| --- | --- | --- | --- |
| `donation_orders` | 후원 주문과 PG 상태 | 내부 BIGINT PK, 외부 `orderId`(UUID 문자열) UNIQUE, paymentKey UNIQUE, 방송·후원자·수신자 ID, 금액, 메시지, 상태 8개([DN-D003](decisions.md#1-확정-결정), [DN-D005](decisions.md#1-확정-결정), [DN-D006](decisions.md#1-확정-결정) (6)) | DN-BE-02 |
| `donations` | 확정 후원 | 주문 FK UNIQUE(주문당 최대 1건), 외부 취소 시각([DN-D010](decisions.md#1-확정-결정)) | DN-BE-03 |
| `donation_outbox` | 후원 확정 이벤트 전달 | 확정 트랜잭션에서 저장, 상태 PENDING·SENT·FAILED, 시도 횟수, 다음 시도 시각, 실패 사유, 최초 생성 시각 기준 기한([DN-D011](decisions.md#1-확정-결정)~[DN-D014](decisions.md#1-확정-결정)) | DN-BE-03(스키마·페이로드), DN-BE-05(전달) |

거래 행은 물리 삭제하지 않고 민감 결제정보를 저장하지 않는다([DN-D003](decisions.md#1-확정-결정) (5)).

### 1.5 승인 흐름

1. TX1: 주문 소유자·금액 확인 → PENDING → APPROVING 조건부 선점, paymentKey 저장.
2. 트랜잭션 밖: Toss 승인(서버 금액, 고정 Idempotency-Key). 결과 분류는 [DN-D017](decisions.md#1-확정-결정), 타임아웃은 [DN-D018](decisions.md#1-확정-결정).
3. 결과 성공 → 후원 확정 로직(TX2), 명확한 실패 → FAILED, 판단 불가 → UNKNOWN.
4. 확정 실패·UNKNOWN·오래된 APPROVING은 대사가 PG 조회(저장된 `paymentKey`)로 같은 확정 로직을 불러 복구한다.

원본: [DN-D006](decisions.md#1-확정-결정), [DN-D008](decisions.md#1-확정-결정). 응답 코드는 [DN-U03](decisions.md#2-미결).

### 1.6 REST API (원안, 원문 1의 4.1)

확정 계약은 구현 때 Swagger Spec과 이 표에 적는다. Controller와 Spec 인터페이스를 나누고, Webhook은 공개 REST 문서와 따로 둔다.
경로의 주문 식별자는 외부 `orderId`다([DN-D003](decisions.md#1-확정-결정)).

| Method | 경로 | 원안 권한 | 결정 시점 |
| --- | --- | --- | --- |
| POST | `/api/v1/donations/orders` | 로그인, Access 쿠키 + CSRF | DN-BE-02([DN-U02](decisions.md#2-미결)) |
| GET | `/api/v1/donations/orders/{orderId}` | 주문 소유자 | DN-BE-02 |
| (경로 미정) | 결제 포기 보고 | 주문 소유자, CSRF | DN-BE-02([DN-U02](decisions.md#2-미결)) |
| POST | `/api/v1/donations/orders/{orderId}/confirm` | 주문 소유자, CSRF | DN-BE-03([DN-U03](decisions.md#2-미결)) |
| GET | `/api/v1/broadcasts/{id}/donations` | 공개 | DN-BE-06([DN-U07](decisions.md#2-미결)) |
| GET | `/api/v1/broadcasts/{id}/donations/summary` | 공개 | DN-BE-06([DN-U07](decisions.md#2-미결)) |
| POST | Webhook 경로 | Donation 전용 보안 체인 | DN-BE-07([DN-U08](decisions.md#2-미결)) |

### 1.7 소비 포트와 이벤트 페이로드

- 소비 포트: Donation이 `donation.app.api`에 정의하고 Chat이 구현한다. 전달기는 결과(생성됨·이미 있음·영구 거부)로 Outbox 상태를 정한다
  ([DN-D012](decisions.md#1-확정-결정)~[DN-D014](decisions.md#1-확정-결정), 결과 타입은 [DN-U06](decisions.md#2-미결)).
- 페이로드 `DonationCompletedEvent`: 필드 목록은 [DN-D013](decisions.md#1-확정-결정) (2). 직렬화·버전은 [DN-U03](decisions.md#2-미결).

## 2. As-Is

2026-12-24 기준(DN-W02 Toss 클라이언트, #240).

- 빌드: [modules/donation/build.gradle.kts](../../backend/modules/donation/build.gradle.kts) — `yhs.domain-module-conventions`, `:modules:global`(Spring Web·설정 바인딩). 새 라이브러리 없음.
- `app`: 결제 포트 `PaymentGateway`(`approve`, `findPayment(paymentKey)`), 승인 결과 `PaymentApprovalResult`(Approved·Rejected·Uncertain), 조회 결과
  `PaymentLookupResult`(Found·Uncertain), 결제 `GatewayPayment`(`toString`에 `paymentKey` 없음). 아직 이 포트를 부르는 코드는 없다.
- `out`: `TossPaymentsClient`(승인 `POST /v1/payments/confirm`, 조회 `GET /v1/payments/{paymentKey}`, 멱등키 `donation-confirm-{orderId}`, 결과 분류
  [DN-D017](decisions.md#1-확정-결정)), `TossPaymentsProperties`(`toss.payments.*`, [DN-D018](decisions.md#1-확정-결정)·[DN-D019](decisions.md#1-확정-결정)). 통신·응답 오류는 예외가 아니라
  Uncertain으로 돌려준다. 환경변수는 [backend/README.md 4장](../../backend/README.md#4-설정과-환경변수).
- 키 노출 방지: 로그에는 HTTP 상태·형식을 확인한 오류 코드·예외 클래스 이름만 남긴다. JDK HttpClient 요청·내부 디버그 로거는 app `application.yml`에서 끈다.
  로거를 거치지 않고 요청 정보를 출력하는 JVM 옵션이 켜져 있으면 기동에 실패한다([DN-D025](decisions.md#1-확정-결정)).
- 계층 패키지 `in`·`domain`은 아직 없다.
- 테스트: `TossPaymentsClientTest`(로컬 HTTP 서버 대역), `TossPaymentsPropertiesTest`, app `TossHttpDebugOutputTest`(별도 JVM의 실제 출력).

## 3. 공개 API

- 해당 없음 (구현 전)

## 4. 다른 모듈 의존

- `global`(빌드 의존만, 쓰는 타입 없음)

## 5. 데이터 모델

- 해당 없음 (구현 전)
