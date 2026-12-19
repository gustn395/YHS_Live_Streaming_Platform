# donation — source-plan (기획안 원문)

Donation 모듈 기획안 원문을 **수정하지 않고** 보관하는 입력 기록이다([DN-D001](decisions.md#1-확정-결정)).
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 머리말

- **현재 규칙이 아니다.** 이 문서와 확정 정책이 다르면 [decisions.md](decisions.md)(`DN-D###`·`DN-U##`),
  [policy.md](../policy.md)(`G-D###`)와 다른 모듈 decisions(`MB-D`·`BC-D`·`CH-D`·`CM-D`·`FE-D`)가 우선한다. 원문 본문은 고치지 않고,
  바뀐 내용은 아래 정정표와 대조표에 결정 ID로만 적는다.
- **버전**: 2026-12-19 채팅으로 받은 두 문서다. (1) Donation 모듈 상세 기획서 수신본(제목 줄 없이 1~11장)은 아래 "원문 1"에 전부 보관한다.
  (2) 프로젝트 전체 Overview("00. 실시간 방송 플랫폼 — Overview")의 원본은 **이 저장소에 없다**(작성자가 2026-12-19 채팅으로 전달한 외부 문서로, 참조할 저장소 경로·공개 주소가 없다). 전체를 보관하지 않고
  Donation과 관련된 절만 "원문 2"에 장 번호와 함께 발췌한다. 다른 모듈의 source-plan([chat](../chat/source-plan.md)·[comment](../comment/source-plan.md))도
  Overview를 보관하지 않았다. 본문 표기(오탈자·강조 표시 포함)는 수신본 그대로다.
- **추적**: 기능 요구사항 D-01~D-12, 8장 테스트 명세 DON-01~DON-20, 10장 완료 기준은 [test-spec.md](test-spec.md)의 `DN-T###`(FE 화면은
  [FE donation test-spec](../frontend/donation/test-spec.md)의 `FE-T###`)로, 구현 순서는 [PROGRESS.md](PROGRESS.md)로 추적한다.
- **Issue 안**: 11장 "구현 우선순위 및 순서" 표(D-01~D-12)는 기획 당시 초안이다. 확정 구성은 [DN-D001](decisions.md#1-확정-결정)과
  [PROGRESS.md](PROGRESS.md)(DN-DOC-01, DN-BE-01~08, DN-FE-01~04)다. 11장의 순서 번호 D-01~D-12는 2장 기능 요구사항 번호와 같은 표기지만 다른 목록이다.
- **공개 저장소 검토**: 비밀 값·실제 개인정보·내부 주소가 없다(예시 값 `toss-payment-key`·`donation-order-001`·예시 금액만 있음).

### 정정표 ([DN-D001](decisions.md#1-확정-결정))

정정은 원문의 사실·표기 오류를 바로잡는 것이다. 사실만 적을 뿐 구현 방식의 채택이 아니다.

| # | 원문 위치 | 원문 | 정정 | 근거 |
| --- | --- | --- | --- | --- |
| 1 | 원문 1의 4.6 "Webhook 서명 검증 방식은 실제 사용하는 Toss 이벤트·API 버전의 계약을 기준으로 구현", 1장 "React + Toss 결제위젯" | 결제위젯을 쓰면서 Webhook 서명을 검증한다는 전제 | Toss Webhook 서명 헤더 검증용 보안 키는 API 개별 연동 키에만 발급된다. 결제위젯 연동 키로는 서명을 검증할 수 없고, `PAYMENT_STATUS_CHANGED` 본문에는 중복 판정용 eventId가 없다. 처리 방식은 [DN-D009](decisions.md#1-확정-결정) | Toss 개발자 문서 API 키·웹훅 이벤트(2026-12-19 확인) |
| 2 | 원문 2의 3장 기술 스택 "Spring Boot 3.5.x" | 실행 버전 | 이 저장소는 Spring Boot 4 계열로 실행하고 비즈니스 코드는 3.5 호환 API를 우선한다. 정확한 버전은 [backend/README.md](../../backend/README.md) 첫머리 표 | 루트 [AGENTS.md](../../AGENTS.md) 코드 절 |
| 3 | 원문 2의 13.2 ERD `donation_outbox` | `attempt_count` 컬럼이 없다 | 원문 1의 3.3·3.4에는 `attempt_count`가 있다. 두 원문이 다르며, 전달 상태 컬럼은 [DN-D014](decisions.md#1-확정-결정)와 DN-BE-03·DN-BE-05에서 정한다 | 원문 1 3.3, 원문 2 13.2 |

### 대조표 (원문과 다른 확정 결정)

| 원문 위치 | 확정 |
| --- | --- |
| 원문 1의 1장 "후속 처리 Spring Event + Transactional Outbox", 4.7 "Chat Donation Listener", 7장 전달 정책, 원문 2의 8.3 "중요 이벤트의 유실 가능성에 대비해 Outbox" | Outbox는 Donation 후원 확정 이벤트에만 쓰는 공통 정책 예외다([G-D024](../policy.md#3-공통-결정-이력)). 소유권·적용은 [DN-D011](decisions.md#1-확정-결정), 전달 완료·재시도는 [DN-D012](decisions.md#1-확정-결정)·[DN-D014](decisions.md#1-확정-결정). Chat 전달은 Spring Event 리스너가 아니라 Donation이 정의하고 Chat이 구현하는 소비 포트 호출이다([DN-D013](decisions.md#1-확정-결정)) |
| 원문 1의 3.1 `id UUID PK` + `order_id`, 4.1 `/orders/{id}`, 4.4 승인 확인 요청의 `orderId` | 내부 BIGINT PK + 외부 `orderId`(UUID 문자열) 하나만 노출하고 승인 요청 본문에서 `orderId`를 뺀다([DN-D003](decisions.md#1-확정-결정)) |
| 원문 1의 3.1 주문 상태 6개, 3.4 상태도, D-11 "UNKNOWN/RECONCILING" | 상태는 EXPIRED·REFUNDED를 더한 8개이고 RECONCILING은 대사 작업이다([DN-D005](decisions.md#1-확정-결정)). 3.4의 `PENDING → CANCELED`는 사용자 결제 포기 보고로 일어난다 |
| 원문 1의 D-01 "최소 금액·최대 금액 검증"(최대 금액 값 없음) | 최대 1,000,000원, 본인 방송 후원 금지, 후원자·수신자 ACTIVE 확인([DN-D004](decisions.md#1-확정-결정)) |
| 원문 1의 D-03·5.4 | 승인 선점·트랜잭션 밖 PG 호출·확정 트랜잭션, 정상 승인과 복구의 확정 로직 단일화([DN-D006](decisions.md#1-확정-결정)) |
| 원문 1의 D-09 "결제 진행 중 상태 변경 시 이미 생성된 주문의 처리 정책" | 승인 시점에는 방송 상태를 다시 판정하지 않고, 삭제된 방송의 공개 내역·합계는 노출하지 않는다([DN-D007](decisions.md#1-확정-결정)) |
| 원문 1의 D-11 처리, 4.7 `ReconcilePaymentUseCase` | 대사 스케줄러가 주 복구 수단이고 Webhook은 보조다([DN-D008](decisions.md#1-확정-결정)) |
| 원문 1의 4.6 Webhook, D-06 "중복 웹훅 처리" | Webhook 입력을 믿지 않고 PG 조회 결과로 판단, Donation 전용 보안 체인([DN-D009](decisions.md#1-확정-결정)) |
| 원문 1의 D-08 "취소·환불 거래 제외", D-12 "완료 후 환불 기능은 별도 UseCase로 확장", DON-18 "결제 취소 상태 반영" | 환불·부분 취소 기능은 없고, Toss 쪽 전액 취소 감지만 REFUNDED로 반영한다. 외부 부분 취소는 [DN-U05](decisions.md#2-미결)([DN-D010](decisions.md#1-확정-결정)) |
| 원문 1의 11장 D-01 선행 "Global HTTP Client" | Toss 클라이언트는 Donation `out`이 소유하고 Global 공통 HTTP 클라이언트를 만들지 않는다([DN-D002](decisions.md#1-확정-결정)) |
| 원문 1의 4.7·6장 클래스 구성(`DonationFacade`·`*UseCase`·`TossPaymentWebhookController` 등) | 패키지 규칙은 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)을 따르고 클래스 구성은 구현 Issue에서 정한다([DN-D001](decisions.md#1-확정-결정) (5)) |
| 원문 1의 11장 구현 순서, 원문 2의 14장 "Donation P1, 선행 Member·Broadcast·Chat 연계" | 13개 Issue 구성과 선행은 [PROGRESS.md](PROGRESS.md)이고, 구현은 Refactoring RF-09 뒤에 시작한다([DN-D001](decisions.md#1-확정-결정)) |
| 원문 1의 5.1 테스트 키, 원문 2의 10장 "Toss Payments 테스트 API" 통합 테스트 | CI는 대역만 쓰고 실제 테스트 결제는 로컬 수동 회귀로 기록한다([DN-D016](decisions.md#1-확정-결정)) |
| 원문 1의 D-07 "후원자 닉네임" | 닉네임은 저장하지 않고 조회 시점의 값을 쓴다([DN-D015](decisions.md#1-확정-결정)). 이벤트 페이로드에도 넣지 않는다([DN-D013](decisions.md#1-확정-결정)) |
| 원문 2의 13.2·13.5 `chat_messages.source_donation_id` UNIQUE | Chat 스키마는 Chat이 CH-BE-12에서 정한다([CH-D010](../chat/decisions.md#1-확정-결정), [CH-U14](../chat/decisions.md#2-미결)) |

# 원문 1 — Donation 모듈 상세 기획서

## 1. 모듈 개요

| 항목 | 내용 |
| --- | --- |
| 모듈명 | Donation |
| 책임 | 후원 주문, 결제 승인, 후원 확정 및 정합성 |
| 아키텍처 | in / app / domain / out |
| PG | Toss Payments |
| 결제 환경 | Test API |
| 프론트엔드 | React + Toss 결제위젯 |
| 백엔드 | Spring MVC + Toss Core API |
| 기본 데이터 접근 | Spring Data JPA |
| 선택적 MyBatis | 집계·통계 쿼리 |
| 데이터베이스 | PostgreSQL |
| 후속 처리 | Spring Event + Transactional Outbox |
| API 명세 | Swagger Spec Interface |
| 연계 | Member, Broadcast, Chat |

### 1.1 목표

- LIVE 방송에서 후원 주문을 생성한다.
- Toss Payments 테스트 결제를 수행한다.
- 서버에서 주문·금액·대상을 검증한다.
- 결제 승인 결과를 확인한다.
- 중복 승인과 동시 요청을 멱등 처리한다.
- 방송별 후원 내역·합계를 제공한다.
- 후원 완료를 Chat에 전달한다.
- 외부 결제 장애 후 거래 상태를 복구한다.

---

## 2. 기능 요구사항

### D-01. 후원 주문 생성

- 로그인 사용자만 가능
- 방송 존재 검증
- LIVE 방송만 신규 주문 생성
- 방송 소유자 ID를 후원 대상으로 설정
- 후원 금액과 메시지 입력
- 최소 금액·최대 금액 검증
- 고유 orderId 생성
- 주문 PENDING 저장

초기 금액 정책:

- 통화 KRW
- 최소 1,000원
- 정수 원 단위
- 메시지 최대 300자

### D-02. Toss Payments 테스트 결제

- Toss Payments 결제위젯 V2
- 테스트 클라이언트 키 사용
- 서버에서 발급한 orderId 사용
- 서버의 확정 금액 사용
- 성공·실패 Redirect 처리
- 결제 비밀키는 백엔드에서만 보관

### D-03. 결제 승인

1. 클라이언트에서 결제 인증 수행
2. paymentKey/orderId/amount 수신
3. 후원 주문 조회
4. 주문 소유자·금액 검증
5. Toss Payments 승인 API 호출
6. PG 거래 상태·주문·금액 확인
7. DB 후원 확정
8. Outbox 이벤트 저장
9. 후원 완료 반환

PG 승인 결과가 불확실한 경우 임의로 완료·실패를 확정하지 않는다.

### D-04. 금액 검증

- 클라이언트의 amount를 신뢰하지 않음
- 서버 저장 주문 금액 기준
- Toss 승인 응답 금액과 비교
- 결제 통화 검증
- 불일치 시 후원 확정 금지
- PG 상태 및 취소·보정 여부 확인

### D-05. 후원 대상 검증

- recipientId는 Broadcast 소유자로 결정
- 클라이언트가 임의로 제출한 recipientId 무시
- 주문 생성 시 수신자 확정
- 승인 시 원 주문의 수신자 유지

### D-06. 결제 멱등성

- orderId UNIQUE
- paymentKey UNIQUE
- donations.orderId UNIQUE
- 주문별 상태 전환 보호
- 동시 승인 요청 중복 처리
- 기존 성공 결제는 기존 결과 반환
- PG 중복 호출 방지
- 중복 웹훅 처리

### D-07. 후원 내역

- 방송별 후원 목록
- 후원자 닉네임
- 금액
- 메시지
- 완료 시각
- 페이지네이션

### D-08. 후원 합계

- COMPLETED 후원만 집계
- 취소·환불 거래 제외
- 서버 집계
- 정수 금액 계산
- 금액과 건수 제공

### D-09. 방송 INTERRUPTED 처리

- INTERRUPTED 동안 신규 주문 생성 금지
- ENDED에서도 신규 주문 생성 금지
- 결제 진행 중 상태 변경 시 이미 생성된 주문의 처리 정책 적용
- 유효한 기존 주문의 결제 승인·취소는 원 거래 상태에 따라 판단

### D-10. 채팅 후원 알림

- 결제 확정 후 DonationCompletedEvent 발행
- Chat에 후원 시스템 메시지 생성
- 후원자·금액·내용 표시
- donationId 중복 방지
- Chat 장애가 결제 확정을 롤백하지 않음

### D-11. 외부 결제 장애 복구

대상:

- Toss 승인 Timeout
- 승인 성공 후 DB 저장 실패
- 중복 Callback
- 중복 웹훅
- 결제 취소
- 네트워크 단절
- 서버 재시작

처리:

- 거래 상태 UNKNOWN/RECONCILING 관리
- Toss 거래 조회
- 재시도
- 상태 대사
- 완료 후 중복 적립 금지

### D-12. 취소·환불

초기 결제 정책에는 후원 주문 실패·사용자 취소 상태를 포함한다.

완료 후 환불 기능은 별도 UseCase로 확장할 수 있도록 거래 식별자와 기록을 보존한다.

후원 취소·환불 시 원 거래 내역을 임의 삭제하지 않는다.

---

## 3. 데이터 모델

### 3.1 donation_orders

| 컬럼 | 타입 | 제약 |
| --- | --- | --- |
| id | UUID | PK |
| order_id | VARCHAR(64) | UNIQUE |
| broadcast_id | BIGINT | NOT NULL |
| donor_id | BIGINT | NOT NULL |
| recipient_id | BIGINT | NOT NULL |
| amount | BIGINT | NOT NULL |
| message | VARCHAR(300) | NULL 허용 |
| status | VARCHAR(30) | NOT NULL |
| payment_key | VARCHAR(200) | UNIQUE, NULL 허용 |
| created_at | TIMESTAMPTZ | NOT NULL |
| updated_at | TIMESTAMPTZ | NOT NULL |

주문 상태:

- PENDING
- APPROVING
- COMPLETED
- FAILED
- CANCELED
- UNKNOWN

### 3.2 donations

| 컬럼 | 타입 | 제약 |
| --- | --- | --- |
| id | BIGINT | PK |
| order_id | UUID | UNIQUE |
| broadcast_id | BIGINT | NOT NULL |
| donor_id | BIGINT | NOT NULL |
| recipient_id | BIGINT | NOT NULL |
| amount | BIGINT | NOT NULL |
| message | VARCHAR(300) | NULL 허용 |
| completed_at | TIMESTAMPTZ | NOT NULL |

### 3.3 donation_outbox

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | UUID | PK |
| event_type | VARCHAR(100) | 이벤트명 |
| aggregate_id | BIGINT | 후원 ID |
| payload | JSONB | 이벤트 |
| status | VARCHAR(30) | 전달 상태 |
| attempt_count | INTEGER | 재시도 횟수 |
| created_at | TIMESTAMPTZ | 생성 |
| published_at | TIMESTAMPTZ | 처리 |

후원 확정과 Outbox 저장은 동일한 PostgreSQL 트랜잭션에서 처리한다.

### 3.4 **예상 ERD**

Donation 모듈은 후원 주문, 확정된 후원, 이벤트 전달 작업을 분리한다.

```mermaid
erDiagram
    direction LR

    donation_orders {
        UUID id PK
        VARCHAR order_id UK
        BIGINT broadcast_id
        BIGINT donor_id
        BIGINT recipient_id
        BIGINT amount
        VARCHAR message
        VARCHAR status
        VARCHAR payment_key UK
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
    }

    donations {
        BIGINT id PK
        UUID order_id FK,UK
        BIGINT broadcast_id
        BIGINT donor_id
        BIGINT recipient_id
        BIGINT amount
        VARCHAR message
        TIMESTAMPTZ completed_at
    }

    donation_outbox {
        UUID id PK
        VARCHAR event_type
        BIGINT aggregate_id
        JSONB payload
        VARCHAR status
        INTEGER attempt_count
        TIMESTAMPTZ created_at
        TIMESTAMPTZ published_at
    }

    donation_orders ||--o| donations : confirms
    donations ||--o{ donation_outbox : publishes
```

**관계 및 제약조건**

| 관계 | 내용 |
| --- | --- |
| donation_orders → donations | 하나의 주문에서 최대 하나의 확정 후원 |
| donations → donation_outbox | 후원 완료 후 이벤트 전달 기록 |
| donor_id | Member의 후원자 ID |
| recipient_id | Member의 방송 소유자 ID |
| broadcast_id | Broadcast의 방송 ID |

`donation_outbox.aggregate_id`는 후원 ID를 논리적으로 참조한다.

**멱등성 제약**

- `donation_orders.order_id`: UNIQUE
- `donation_orders.payment_key`: UNIQUE, NULL 허용
- `donations.order_id`: UNIQUE
- 동일 후원 확정 중복 저장 금지
- 후원 확정과 Outbox 기록은 동일 트랜잭션 처리

**주문 상태**

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> APPROVING: 승인 시작
    PENDING --> CANCELED: 결제 취소
    APPROVING --> COMPLETED: PG 승인 확인
    APPROVING --> FAILED: 승인 실패 확인
    APPROVING --> UNKNOWN: 결과 불확실
    UNKNOWN --> COMPLETED: 재조회 후 성공
    UNKNOWN --> FAILED: 재조회 후 실패
    COMPLETED --> [*]
    FAILED --> [*]
    CANCELED --> [*]

```

---

## 4. API, Swagger 설계, 아키텍처

### 4.1 REST API

| Method | Endpoint | 기능 | 권한 |
| --- | --- | --- | --- |
| POST | /api/v1/donations/orders | 후원 주문 생성 | 로그인 |
| POST | /api/v1/donations/orders/{id}/confirm | 승인 확인 | 주문 소유자 |
| GET | /api/v1/donations/orders/{id} | 주문 상태 | 주문 소유자 |
| GET | /api/v1/broadcasts/{id}/donations | 후원 목록 | 공개 |
| GET | /api/v1/broadcasts/{id}/donations/summary | 후원 합계 | 공개 |

### 4.2 Toss 승인 API

```
POST https://api.tosspayments.com/v1/payments/confirm
```

입력 필드:

- paymentKey
- orderId
- amount

### 4.3 주문 생성 요청

```
{
  "broadcastId": 10,
  "amount": 5000,
  "message": "방송 재미있게 보고 있습니다!"
}
```

### 4.4 승인 확인 요청

```
{
  "paymentKey": "toss-payment-key",
  "orderId": "donation-order-001",
  "amount": 5000
}
```

### 4.5 합계 응답

```
{
  "broadcastId": 10,
  "donationCount": 12,
  "totalAmount": 60000
}
```

### 4.6 Swagger

- ApiV1DonationController
- ApiV1DonationSpec
- Tag: Donation

문서화 항목:

- 주문 생성
- 결제 승인 확인
- 주문 상태
- 후원 목록·합계
- 로그인·주문 소유권
- 결제 상태
- 400/401/403/404/409/502/503
- 중복 승인 멱등성

TossPaymentWebhookController는 공개 REST API 문서와 별도 관리한다.

Webhook 서명 검증 방식은 실제 사용하는 Toss 이벤트·API 버전의 계약을 기준으로 구현한다.

### 4.7 Architecture

```mermaid
flowchart TD
    USER["React Donation UI"]
    TOSS["Toss Payments Test API"]
    DB[("PostgreSQL")]
    BROADCAST["Broadcast 공개 계약"]
    CHAT["Chat Donation Listener"]

    subgraph IN["Donation / in"]
        CTRL["ApiV1DonationController"]
        SPEC["ApiV1DonationSpec"]
        WEBHOOK["TossPaymentWebhookController"]
    end

    subgraph APP["Donation / app"]
        FACADE["DonationFacade"]
        ORDER["CreateDonationOrderUseCase"]
        CONFIRM["ConfirmDonationPaymentUseCase"]
        RECON["ReconcilePaymentUseCase"]
        OUTBOX["DispatchOutboxUseCase"]
    end

    subgraph DOMAIN["Donation / domain"]
        ORDER_ENTITY["DonationOrder"]
        DONATION["Donation"]
        EVENT["DonationCompletedEvent"]
    end

    subgraph OUT["Donation / out"]
        REPO["DonationOrderRepository"]
        DREPO["DonationRepository"]
        OREPO["DonationOutboxRepository"]
        CLIENT["TossPaymentsClient"]
    end

    USER --> CTRL
    CTRL -.->|"implements"| SPEC
    CTRL --> FACADE

    FACADE --> ORDER
    FACADE --> CONFIRM
    ORDER --> BROADCAST
    ORDER --> ORDER_ENTITY
    ORDER --> REPO

    CONFIRM --> CLIENT
    CLIENT --> TOSS
    CONFIRM --> DONATION
    CONFIRM --> EVENT
    DONATION --> DREPO
    EVENT --> OREPO

    WEBHOOK --> RECON
    RECON --> CLIENT
    RECON --> REPO
    OUTBOX --> OREPO
    OUTBOX -.->|"재처리 가능한 전달"| CHAT

    REPO --> DB
    DREPO --> DB
    OREPO --> DB
```

```mermaid
sequenceDiagram
    participant U as React
    participant D as Donation
    participant DB as PostgreSQL
    participant T as Toss Payments
    participant C as Chat

    U->>D: Create donation order
    D->>DB: Save PENDING order
    D-->>U: orderId and amount

    U->>T: Payment widget
    T-->>U: paymentKey and orderId

    U->>D: Confirm payment
    D->>DB: Validate stored order
    D->>T: Payments confirm API
    T-->>D: Payment result
    D->>DB: Save donation and outbox atomically
    D-->>U: Confirmed donation

    D-->>C: DonationCompletedEvent via outbox
    C->>C: Deduplicate by donationId

```

PG의 승인은 외부 시스템 작업이므로, PostgreSQL 트랜잭션과 하나의 원자적 트랜잭션으로 묶을 수 없다.

따라서 Timeout·승인 성공 후 DB 오류·서버 재시작 시에는 Toss 거래 조회와 상태 대사로 복구한다.

---

## 5. 결제·보안·정합성 정책

### 5.1 테스트 키

- 테스트 클라이언트 키: React
- 테스트 시크릿 키: 백엔드
- 운영 키와 분리
- Git 저장 금지
- 테스트 환경에서 결제 검증

### 5.2 서버 승인

- 주문 원본 데이터 DB 저장
- 서버 저장 amount 기준 검증
- PG 최종 결제 상태 확인
- orderId/paymentKey 관계 확인
- 완료 전 합계 미반영

### 5.3 멱등성

- DB UNIQUE 제약조건
- 트랜잭션 상태 전환
- 재시도 결과 일관성
- 승인 중복 시 재적립 금지
- 이벤트 중복 소비 방지
- Outbox 재전송 가능

### 5.4 장애 복구

- 승인 Timeout 시 거래 조회
- PG 승인과 DB 커밋 사이 실패 감지·복구
- 장시간 DB 트랜잭션을 잡고 PG 응답 대기하지 않음
- 불확실한 상태 분리
- 재처리 이력 기록

### 5.5 개인정보 및 금액

- 카드번호·민감 결제정보 직접 저장하지 않음
- 금액은 정수 원 단위
- 후원 내역 임의 물리 삭제 금지
- 결제 취소·환불 이력 분리 관리

---

## 6. 패키지 구조 및 모듈 경계

```
donation/
├── in/
│   ├── ApiV1DonationController.java
│   ├── ApiV1DonationSpec.java
│   ├── TossPaymentWebhookController.java
│   └── dto/
│       ├── DonationOrderRequest.java
│       ├── DonationConfirmRequest.java
│       ├── DonationResponse.java
│       └── DonationSummaryResponse.java
├── app/
│   ├── DonationFacade.java
│   ├── CreateDonationOrderUseCase.java
│   ├── ConfirmDonationPaymentUseCase.java
│   ├── ReconcileDonationUseCase.java
│   ├── DonationQueryService.java
│   └── DispatchDonationOutboxUseCase.java
├── domain/
│   ├── DonationOrder.java
│   ├── Donation.java
│   ├── DonationOrderStatus.java
│   ├── DonationException.java
│   └── event/
│       └── DonationCompletedEvent.java
└── out/
    ├── DonationOrderRepository.java
    ├── DonationRepository.java
    ├── DonationOutboxRepository.java
    ├── TossPaymentsClient.java
    └── mybatis/  (필요 시)
```

### Donation 소유

- 후원 주문
- 결제 승인·대사
- 후원 내역·합계
- 멱등성
- 결제 후속 이벤트

### Donation 비소유

- 회원 인증
- 방송 상태
- 채팅 메시지
- Toss 내부 결제 처리 시스템

---

## 7. 이벤트 정책

### 발행

DonationCompletedEvent

필드:

- eventId
- donationId
- orderId
- broadcastId
- donorId
- recipientId
- amount
- message
- occurredAt

### 소비

- Chat: 후원 시스템 메시지 생성

전달 정책:

- 후원 확정과 Outbox 기록 동시 커밋
- Outbox Dispatcher 재처리
- Chat sourceDonationId 멱등 처리
- 알림 실패 시 결제 상태 유지

---

## 8. 테스트 명세

| ID | 테스트 | 기대 결과 |
| --- | --- | --- |
| DON-01 | 정상 주문 | PENDING |
| DON-02 | 비로그인 | 401 |
| DON-03 | INTERRUPTED 주문 | 거부 |
| DON-04 | ENDED 주문 | 거부 |
| DON-05 | Toss 정상 승인 | COMPLETED |
| DON-06 | 금액 변조 | 거부 |
| DON-07 | 주문 변조 | 거부 |
| DON-08 | 수신자 변조 | 거부 |
| DON-09 | 중복 승인 | 1건 확정 |
| DON-10 | 동시 승인 | 1건 확정 |
| DON-11 | Toss 실패 | 미확정 |
| DON-12 | Toss Timeout | 상태 대사 |
| DON-13 | 승인 후 DB 실패 | 복구 |
| DON-14 | 후원 내역 | 정상 |
| DON-15 | 후원 합계 | 정확 |
| DON-16 | Outbox 재전송 | 안전 |
| DON-17 | Chat 중복 이벤트 | 알림 1건 |
| DON-18 | 결제 취소 | 상태 반영 |
| DON-19 | 서버 재시작 | 미완료 거래 복구 |
| DON-20 | Swagger 계약 | 실제 응답 일치 |

---

## 9. 개발 체크리스트

- [ ]  Toss 테스트 계정·키
- [ ]  React 결제위젯
- [ ]  TossPaymentsClient
- [ ]  DonationOrder Entity
- [ ]  Donation Entity
- [ ]  DonationOutbox Entity
- [ ]  JPA Repository
- [ ]  주문 생성
- [ ]  승인 API
- [ ]  금액·대상 검증
- [ ]  멱등성 DB 제약
- [ ]  동시 승인 제어
- [ ]  거래 대사
- [ ]  후원 내역·합계
- [ ]  DonationCompletedEvent
- [ ]  Outbox 재처리
- [ ]  Chat 후원 알림
- [ ]  ApiV1DonationSpec
- [ ]  Swagger 검증
- [ ]  결제 통합 테스트

---

## 10. 완료 기준

Toss Payments Test API로 결제를 수행하고, 서버에서 주문과 승인 결과를 검증해야 한다.

동일 결제를 여러 번 통지하거나 동시에 승인 요청해도 후원은 한 번만 확정되어야 한다.

결제 상태 불확실 상황을 복구할 수 있어야 한다.

후원 내역·합계 및 채팅 알림이 원본 거래와 일치해야 한다.

Swagger에 문서화된 결제 REST API가 실제 구현과 일치해야 한다.

---

## 11. **구현 우선순위 및 순서**

| 순서 | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| D-01 | Toss Test API POC | Global HTTP Client | 테스트 승인 성공 |
| D-02 | DonationOrder Entity | Member, Broadcast | 주문 저장 |
| D-03 | Donation Entity·제약조건 | D-02 | 확정 거래 저장 |
| D-04 | 후원 주문 생성 | D-02 | LIVE 방송 후원 |
| D-05 | React Toss 결제위젯 | D-01, D-04 | 결제창 실행 |
| D-06 | 서버 승인 검증 | D-03~D-05 | 승인 처리 |
| D-07 | DB 멱등성·동시성 | D-06 | 중복 확정 방지 |
| D-08 | 결제 실패·Timeout 대사 | D-06 | 상태 복구 |
| D-09 | 후원 내역·합계 | D-07 | 집계 정확성 |
| D-10 | Donation Outbox | D-07 | 이벤트 내구성 |
| D-11 | Chat 후원 알림 | Chat, D-10 | 중복 알림 없음 |
| D-12 | Swagger Spec·E2E | 각 API와 병행 | 결제 흐름 검증 |

**가장 중요한 구현 원칙**

- 후원 주문의 금액과 수신자는 서버에서 확정한다.
- 클라이언트 결제 성공 결과만으로 후원을 확정하지 않는다.
- 동일 결제에 대한 중복 승인 요청을 방어한다.
- PG 승인 이후 DB 저장 실패는 재조회·대사를 통해 복구한다.
- 결제 확정과 후원 알림 전달은 분리한다.

# 원문 2 — 프로젝트 Overview 중 Donation 관련 부분(발췌)

원본 제목은 "00. 실시간 방송 플랫폼 — Overview"이고 원본은 이 저장소에 없다. 아래 `##` 제목은 원본 절 번호·제목에 발췌 범위(— 뒤)를 붙인
표시이고 원문이 아니다. 그 아래 줄은 원본 줄을 고치지 않고 그대로 옮겼으며, 같은 절에서 떨어진 줄을 모은 곳은 원본 순서를 지켰다.
발췌하지 않은 절(다른 모듈·인증·CI·브랜치 전략 등)의 현재 규칙은 각 모듈 문서와 루트 [AGENTS.md](../../AGENTS.md)가 원본이다.

## 2.3 선택 기능 — Donation 부분

**Donation**

- 방송 후원
- Toss Payments 테스트 결제
- 서버 측 결제 승인 검증
- 결제 중복 처리 방지
- 후원 기록 및 합계
- 채팅 후원 알림

## 3. 기술 스택 — Donation 관련 행

| 영역 | 기술 | 역할 |
| --- | --- | --- |
| Framework | Spring Boot 3.5.x | 애플리케이션 실행 |
| Payment | Toss Payments Test API | 결제 및 후원 |
| Event | Spring ApplicationEvent | 도메인 후속 처리 |

## 4.2 모듈 구성 — Donation 행

| 모듈 | 책임 | 주요 데이터 |
| --- | --- | --- |
| Donation | 주문·결제·후원 | donation_orders, donations, outbox |

## 4.4 모듈 경계 — 관련 항목

- 비즈니스 사실 전달은 도메인 이벤트로 처리한다.
- 인증·결제·송출 제어 등 즉시 결과가 필요한 작업은 동기 처리한다.

## 5.4 DB 공통 원칙 — 관련 항목

- PK는 BIGINT 또는 UUID
- 금액은 정수형 최소 화폐 단위로 저장
- 멱등성은 DB UNIQUE 제약조건과 트랜잭션으로 보장
- 중요한 상태 전환은 조건부 UPDATE 또는 잠금으로 보호
- 교차 모듈 연관은 객체 연관관계보다 ID 참조를 우선한다.

## 7.2 실시간 채팅 — Donation 관련 항목

- Donation 채팅 알림도 채팅 보관정책 적용
- 원본 도네이션 거래 기록은 유지

## 7.4 도네이션 — 전체

- Toss Payments Test API 사용
- 로그인 사용자만 후원
- LIVE 방송에서 신규 후원 주문 허용
- INTERRUPTED/ENDED에서는 신규 주문 차단
- 승인 금액과 주문·후원 대상 서버 검증
- 중복 승인·중복 통지 멱등 처리
- 후원 내역 및 합계 제공
- DonationCompletedEvent로 Chat 알림 연계
- 이미 생성된 주문의 승인·취소·보정은 별도 거래 정책에 따라 처리

## 8.1 동기 처리 — 관련 항목

- 결제 주문 검증
- Toss Payments 결제 승인

## 8.2 이벤트 처리 — Donation 행

| 이벤트 | 발행 모듈 | 주요 소비 모듈 |
| --- | --- | --- |
| DonationCompletedEvent | Donation | Chat |

## 8.3 이벤트 계약 — 전체

이벤트는 발행 모듈이 소유한다.

기본 필드:

- eventId: UUID
- aggregateId: Long
- occurredAt: Instant
- 관련 비즈니스 식별자

Spring ApplicationEvent를 사용한다.

DB 커밋 이후 후속 작업에는 TransactionalEventListener를 사용할 수 있다.

중요 이벤트의 유실 가능성에 대비해 Outbox, 작업 상태 및 재처리 기능을 적용한다.

미디어 상태 확정과 결제 승인 등 핵심 처리는 Spring Event의 전달 성공에 의존하지 않는다.

## 10. 테스트 전략 — Donation 관련 항목

### 단위 테스트

- 도네이션 금액 검증 및 멱등성

### 통합 테스트

- Toss Payments 테스트 API

### E2E 테스트

- Toss 테스트 결제 후원
- 중복 결제 승인 방어

### **CI 자동 검증**

- Donation: 결제 멱등성·외부 API Mock 테스트

실제 외부 결제 및 실기기 WebRTC E2E 테스트는 일반 PR CI와 분리하여 필요 시 별도로 실행한다.

## 11. 개발 단계 — 관련 Phase

### Phase 0. 기술 검증

- Toss Payments Test API 검증

### Phase 7. Donation

- Toss Payments 테스트 결제
- 멱등성
- 거래 복구
- 후원 채팅 알림

## 12. 전체 완료 기준 — Donation 관련 항목

- [ ]  Toss Payments 테스트 후원
- [ ]  후원 승인 멱등성
- [ ]  도네이션 채팅 알림

## 13.2 전체 ERD — Donation 관련 엔터티·관계

```mermaid
erDiagram
    direction TB

    chat_messages {
        BIGINT id PK
        BIGINT broadcast_id
        BIGINT sender_id
        UUID client_message_id
        BIGINT source_donation_id
        VARCHAR message_type
        VARCHAR content
        TIMESTAMPTZ created_at
        TIMESTAMPTZ deleted_at
    }

    donation_orders {
        UUID id PK
        VARCHAR order_id UK
        BIGINT broadcast_id
        BIGINT donor_id
        BIGINT recipient_id
        BIGINT amount
        VARCHAR message
        VARCHAR status
        VARCHAR payment_key UK
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
    }

    donations {
        BIGINT id PK
        UUID order_id FK,UK
        BIGINT broadcast_id
        BIGINT donor_id
        BIGINT recipient_id
        BIGINT amount
        VARCHAR message
        TIMESTAMPTZ completed_at
    }

    donation_outbox {
        UUID id PK
        VARCHAR event_type
        BIGINT aggregate_id
        JSONB payload
        VARCHAR status
        TIMESTAMPTZ created_at
        TIMESTAMPTZ published_at
    }

    members ||--o{ donation_orders : pays
    members ||--o{ donations : sends
    broadcasts ||--o{ donation_orders : receives
    broadcasts ||--o{ donations : receives
    donation_orders ||--o| donations : confirms
    donations |o--o| chat_messages : announces
```

## 13.3 모듈별 테이블 — Donation 행

| 모듈 | 테이블 | 역할 |
| --- | --- | --- |
| Donation | donation_orders | 후원 주문 및 PG 상태 |
| Donation | donations | 확정 후원 내역 |
| Donation | donation_outbox | 후원 완료 이벤트 전달 |

## 13.4 주요 관계 설명 — Donation 관련

**Broadcast → Donation**

- 하나의 방송에서 여러 후원 주문이 발생할 수 있다.
- 주문 하나에서 확정 후원은 최대 하나만 발생한다.
- 후원 대상은 주문 생성 시 방송 소유자로 확정한다.
- 후원 확정 내역은 원본 결제 주문과 연결한다.

**Donation → Chat**

- 후원 완료 시 채팅 시스템 메시지를 생성할 수 있다.
- 하나의 확정 후원에 대한 알림 메시지는 최대 하나만 생성한다.
- 채팅 메시지가 만료되어도 후원 거래 데이터는 유지한다.

## 13.5 핵심 제약조건 — Donation 관련

**Chat**

- (sender_id, client_message_id): UNIQUE
- source_donation_id: UNIQUE
- 30일 경과 메시지 정기 삭제

**Donation**

- donation_orders.order_id: UNIQUE
- donation_orders.payment_key: UNIQUE, NULL 허용
- donations.order_id: UNIQUE
- 중복 결제 승인 및 동시 승인 요청 방어

## 14. 전체 모듈 구현 우선순위 — Donation 행과 의존관계

| 단계 | 영역 | 우선 순위 | 선행 조건 |
| --- | --- | --- | --- |
| 7 | Donation | P1 | Member, Broadcast, Chat 연계 |

### **전체 모듈 의존관계**

```mermaid
flowchart TD
    G["Global / Infrastructure"]
    M["Member"]
    B["Broadcast"]
    S["Streaming"]
    C["Chat"]
    CM["Comment"]
    D["Donation"]
    R["Recording"]

    G --> M
    M --> B
    B --> S
    M --> C
    B --> C
    M --> CM
    B --> CM
    M --> D
    B --> D
    S --> R
    B --> R

    D -.->|"DonationCompletedEvent"| C
    B -.->|"Broadcast 상태 이벤트"| C
    B -.->|"Broadcast 상태 이벤트"| R
```

점선은 이벤트 통신, 실선은 구현에 필요한 선행 의존성을 나타냅니다. 실제 코드에서는 각 모듈이 필요한 **공개 계약만 참조**하며, 이 도식이 양방향 코드 의존성을 뜻하지는 않습니다.
