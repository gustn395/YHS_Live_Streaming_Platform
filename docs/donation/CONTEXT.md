# donation — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 역할 원문: [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 `donation/` 항목과
  [modules/donation/build.gradle.kts](../../backend/modules/donation/build.gradle.kts) 주석(후원: 후원 요청·결제(TossPayments)·내역).
- 소유: 후원 주문, 결제 승인·대사, 확정 후원 내역·합계, 후원 확정 이벤트의 Outbox와 전달기([source-plan.md](source-plan.md) 원문 1의 6장,
  [DN-D011](decisions.md#1-확정-결정)).
- 소유하지 않음: 회원 인증(member·global), 방송 상태(broadcast), 채팅 메시지(chat), Toss 내부 결제 처리.

## 2. 액터

| 액터 | 설명 |
| --- | --- |
| 후원자 | 로그인한 ACTIVE 회원. LIVE 방송에 후원 주문을 만들고 결제한다([DN-D004](decisions.md#1-확정-결정)) |
| 수신자 | 방송 소유자. 주문 생성 때 서버가 정한다 |
| 시청자 | 비로그인 포함. 방송별 공개 후원의 내역·합계를 본다([DN-D015](decisions.md#1-확정-결정)) |
| Toss Payments | 외부 PG. 결제위젯 인증, 승인·조회 API, Webhook 발신([DN-D002](decisions.md#1-확정-결정)) |
| 대사 스케줄러 | 불확실·미완료 거래를 PG 조회로 확정하는 서버 작업([DN-D008](decisions.md#1-확정-결정)) |
| Outbox 전달기 | 후원 확정 이벤트를 Chat 소비 포트로 전달하는 서버 작업([DN-D011](decisions.md#1-확정-결정)) |

## 3. 유스케이스

| 유스케이스 | 액터 | 결정 | 작업 |
| --- | --- | --- | --- |
| 후원 주문 생성 | 후원자 | [DN-D003](decisions.md#1-확정-결정), [DN-D004](decisions.md#1-확정-결정) | DN-BE-02 |
| 주문 상태 조회 | 후원자(주문 소유자) | [DN-D005](decisions.md#1-확정-결정) | DN-BE-02 |
| 결제 포기 보고(→ CANCELED) | 후원자 | [DN-D005](decisions.md#1-확정-결정), [DN-D010](decisions.md#1-확정-결정) | DN-BE-02 |
| 결제 승인 | 후원자 | [DN-D006](decisions.md#1-확정-결정), [DN-D007](decisions.md#1-확정-결정) | DN-BE-03 |
| 거래 대사(만료·UNKNOWN 확정·외부 취소 감지) | 대사 스케줄러 | [DN-D008](decisions.md#1-확정-결정), [DN-D010](decisions.md#1-확정-결정), [DN-D031](decisions.md#1-확정-결정)~[DN-D041](decisions.md#1-확정-결정) | DN-BE-04 |
| 후원 확정 이벤트 전달 | Outbox 전달기 | [DN-D011](decisions.md#1-확정-결정)~[DN-D014](decisions.md#1-확정-결정), [DN-D042](decisions.md#1-확정-결정)~[DN-D047](decisions.md#1-확정-결정) | DN-BE-05 |
| 방송별 후원 내역·합계 조회 | 시청자 | [DN-D015](decisions.md#1-확정-결정), [DN-D048](decisions.md#1-확정-결정)~[DN-D053](decisions.md#1-확정-결정) | DN-BE-06 |
| Webhook 수신(재조회 트리거) | Toss Payments | [DN-D009](decisions.md#1-확정-결정), [DN-D041](decisions.md#1-확정-결정) (4), [DN-D054](decisions.md#1-확정-결정)~[DN-D058](decisions.md#1-확정-결정), [DN-D060](decisions.md#1-확정-결정), [DN-D061](decisions.md#1-확정-결정) | DN-BE-07 |

## 4. 모듈 용어

두 모듈 이상이 쓰는 용어는 [GLOSSARY.md](../GLOSSARY.md)에 둔다. 아래는 donation 안에서만 쓰는 용어다.

| 용어 | 뜻 |
| --- | --- |
| 후원 주문 (`donation_orders`) | 결제 전에 서버가 금액·수신자·방송을 확정해 둔 주문. 외부 식별자는 `orderId`([DN-D003](decisions.md#1-확정-결정)) |
| 후원 (`donations`) | 승인이 확정된 후원. 주문당 최대 1건 |
| 공개 후원 | 누구나 볼 수 있는 내역·합계에 들어가는 후원. 주문이 COMPLETED이고 부분 취소가 감지되지 않은 것이다. COMPLETED여도 부분 취소가 감지됐으면 아니다([DN-D050](decisions.md#1-확정-결정)) |
| 주문 상태 | PENDING·APPROVING·COMPLETED·FAILED·CANCELED·EXPIRED·UNKNOWN·REFUNDED([DN-D005](decisions.md#1-확정-결정)) |
| 주문 만료 | 현재 시각이 주문의 `expiresAt`과 같거나 지난 것. DB 상태가 아직 PENDING이어도 만료다([DN-D020](decisions.md#1-확정-결정)) |
| `clientRequestId` | 화면이 후원 시도마다 만드는 UUID. 같은 시도의 재요청을 알아보는 주문 생성 멱등 키이며 Toss 승인의 Idempotency-Key와 다르다([DN-D023](decisions.md#1-확정-결정)) |
| 승인 선점 | PENDING → APPROVING 조건부 전이. 선점한 요청만 Toss 승인을 호출한다([DN-D006](decisions.md#1-확정-결정)) |
| 승인 결과 | Toss 승인 호출 한 번의 판정: 성공·명확한 실패·불확실([DN-D017](decisions.md#1-확정-결정)). 주문 상태가 아니다 |
| 명확한 실패 | 결제가 승인되지 않았음을 Toss 오류 코드로 확인한 승인 결과. 주문을 FAILED로 끝낼 수 있다 |
| 불확실 | 결제됐는지 판단할 수 없는 승인·조회 결과. 승인에서 나오면 주문은 UNKNOWN이 된다. UNKNOWN은 주문 상태이고 불확실은 호출 결과다 |
| `paymentKey` | Toss가 결제마다 만드는 식별자. 승인 전에 서버에 저장하고 승인·조회에 쓴다([DN-D006](decisions.md#1-확정-결정)) |
| 후원 확정 로직 | 주문 COMPLETED·후원 저장·Outbox 저장을 한 트랜잭션에서 하는 단일 로직. 정상 승인과 대사가 함께 쓴다 |
| 후원 확정 시각 | 서비스가 후원을 확정한 시각(`completed_at`, 이벤트의 `occurredAt`). 실제 PG 승인 시각이 아니다([DN-D030](decisions.md#1-확정-결정)) |
| 대사 | PG 조회 결과로 서버 주문 상태를 맞추는 작업. 상태 이름이 아니다(원문 RECONCILING, [DN-D005](decisions.md#1-확정-결정)) |
| 정기 조회 | 대사가 정해진 간격으로 하는 PG 조회. 다음 시각은 주문의 `next_lookup_at`이다([DN-D033](decisions.md#1-확정-결정), [DN-D034](decisions.md#1-확정-결정)). 조회 예약과 구분한다 |
| 조회 예약 | Webhook을 받고 대사에 맡긴 PG 조회 1건. 정기 조회의 일정·횟수와 따로 저장하고, 그사이 온 알림은 하나로 합친다([DN-D055](decisions.md#1-확정-결정)) |
| Outbox 행 상태 | PENDING(전달 대기·재시도)·SENT(Chat 저장 또는 기존 처리 확인)·FAILED(전달 종결, 사유로 기한 초과·영구 거부·취소 감지 구분. Chat 메시지가 없다는 뜻은 아니다)([DN-D012](decisions.md#1-확정-결정), [DN-D014](decisions.md#1-확정-결정), [DN-D046](decisions.md#1-확정-결정)) |
| 전달 기한 | 후원 확정 뒤 새 전달 시도를 시작할 수 있는 24시간. 이미 시작한 시도의 결과는 기한이 지나도 받는다([DN-D044](decisions.md#1-확정-결정)) |
| 영구 거부 | 소비자가 다시 받아도 처리할 수 없다고 알린 전달 결과. 다시 하면 될 수 있는 일시 실패와 구분한다([DN-D043](decisions.md#1-확정-결정)) |
| 결제 포기 | 결제위젯에서 사용자가 결제를 끝내지 않은 것. 주문은 CANCELED |
| 외부 취소 | Toss 쪽(개발자센터 등)에서 일어난 결제 취소. 전액이면 REFUNDED([DN-D034](decisions.md#1-확정-결정)), 부분이면 주문 상태를 유지하고 감지 시각만 남긴다([DN-D035](decisions.md#1-확정-결정)) |
| 고착 | 주문이 승인 호출의 최대 대기 시간을 넘겨 APPROVING에 머문 것. 대사가 UNKNOWN으로 바꾼다([DN-D031](decisions.md#1-확정-결정)) |
| REFUNDED | 결제된 뒤 전액 취소된 주문. 한 번에 취소했는지 나눠서 취소했는지는 구분하지 않는다([DN-D037](decisions.md#1-확정-결정)). 확정 전에 취소됐으면 후원(`donations`) 행이 없다([DN-D034](decisions.md#1-확정-결정)) |
| 잔액 | Toss 결제의 `balanceAmount`. 취소하고 남은 금액이며 원래 결제 금액(`totalAmount`)은 취소해도 바뀌지 않는다 |
