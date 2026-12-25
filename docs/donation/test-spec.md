# donation — test-spec

요구사항·합격 기준(`DN-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"원문" 열은 [source-plan.md](source-plan.md) 원문 1의 기능 요구사항(D-xx)·8장 테스트 명세(DON-xx)·절 번호와 10장 완료 기준(10장-n은 n번째 문장)이다.
"담당"은 구현·검증 책임 작업([PROGRESS.md](PROGRESS.md))이고 둘 이상이면 마지막이 최종 검증 책임이다. 합격 기준은 요구 수준으로 적고, 미결
([decisions.md](decisions.md) 2장)에 달린 값(상태 코드·오류 코드·만료 시간·페이지 형식 등)은 결정한 Issue가 이 표에 더한다. FE 화면 합격 기준의 원본은
[FE donation test-spec](../frontend/donation/test-spec.md)의 FE-T이고, 이 표는 원문 추적과 FE-T 링크만 둔다([FE-D091](../frontend/decisions.md#1-확정-결정) (3)).
외부 결제는 CI에서 대역만 쓰고 실제 Toss는 로컬 수동 회귀다([DN-D016](decisions.md#1-확정-결정)). 테스트 클래스 이름은 구현할 때 더한다.

이 표는 추적이다. 실행 결과는 [regression-log.md](regression-log.md)에만 적는다. 아직 구현하지 않은 행은 **미실행**이고, 실행한 행은 2장 집계에 있다.

| ID | 요구사항 | 합격 기준 | 원문 | 근거 | 담당 |
| --- | --- | --- | --- | --- | --- |
| DN-T001 | 후원 주문 생성 | 로그인 ACTIVE 회원이 LIVE 방송에 유효한 금액으로 주문하면 PENDING 주문이 저장되고, 수신자는 방송 소유자, `orderId`는 서버가 만든 UUID다. 응답은 201과 필드 7개다 | D-01, DON-01 | [DN-D003](decisions.md#1-확정-결정), [DN-D004](decisions.md#1-확정-결정), [DN-D024](decisions.md#1-확정-결정) | DN-W03 |
| DN-T002 | 비로그인 주문 거부 | 인증 없는 주문 생성은 401이고 주문이 생기지 않는다 | DON-02 | [G-D004](../policy.md#3-공통-결정-이력) | DN-W03 |
| DN-T003 | LIVE가 아닌 방송 주문 거부 | READY·INTERRUPTED·ENDED 방송은 409 `DONATION_BROADCAST_NOT_LIVE`, 없거나 삭제된 방송은 404 `BROADCAST_NOT_FOUND`이고 주문이 생기지 않는다. 판정은 생성 때 broadcast 공개 상태 조회다 | D-09, DON-03, DON-04 | [BC-D015](../broadcast/decisions.md#1-확정-결정), [DN-D004](decisions.md#1-확정-결정), [DN-D024](decisions.md#1-확정-결정) | DN-W03 |
| DN-T004 | 금액·메시지·자격 검증 | 1,000원 미만·1,000,000원 초과 금액과 메시지 규칙 위반(300자 초과·제어 문자·짝이 없는 surrogate)은 400 `COMMON_INVALID_INPUT`, JSON 정수가 아닌 금액은 400 `COMMON_BAD_REQUEST`다. 메시지가 없거나 공백·서식 문자뿐이면 NULL로 저장한다. 본인 방송은 409 `DONATION_SELF_NOT_ALLOWED`, ACTIVE가 아닌 후원자는 403, ACTIVE가 아닌 수신자는 409 `DONATION_RECIPIENT_UNAVAILABLE`이며 응답에 수신자의 상태·사유가 없다. 예상 회원이 다르면 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`이고 요청 횟수도 늘지 않는다 | D-01, D-05 | [DN-D004](decisions.md#1-확정-결정), [DN-D021](decisions.md#1-확정-결정), [DN-D024](decisions.md#1-확정-결정) | DN-W03 |
| DN-T005 | 수신자 변조 방지 | 요청에 수신자 값을 넣어도 무시되고, 승인 때도 주문의 수신자가 유지된다 | D-05, DON-08 | [DN-D004](decisions.md#1-확정-결정) | DN-W03, DN-W04 |
| DN-T006 | 주문 상태 조회 | 주문 소유자만 조회한다. 다른 회원의 주문과 없는 주문은 똑같이 404 `DONATION_ORDER_NOT_FOUND`다 | 4.1 | [DN-D005](decisions.md#1-확정-결정), [DN-D024](decisions.md#1-확정-결정) | DN-W03 |
| DN-T007 | 결제 포기 보고 | 만료 전 PENDING 주문만 CANCELED가 되고 200과 현재 주문을 받는다. 이미 CANCELED면 만료와 관계없이 200이고, 다른 상태의 주문은 바뀌지 않으며 409 `DONATION_ORDER_NOT_CANCELABLE`이다. 다른 회원의 주문은 404다. 실제 PostgreSQL에서 승인과 겹쳐도 하나의 전이만 성공하고, 결제 포기가 먼저면 Toss를 호출하지 않는다 | 3.4, D-12 | [DN-D005](decisions.md#1-확정-결정), [DN-D010](decisions.md#1-확정-결정), [DN-D024](decisions.md#1-확정-결정) | DN-W03, DN-W04 |
| DN-T008 | 정상 승인 | Toss 승인 성공이면 주문 COMPLETED, 후원 1건, Outbox 1건이 한 트랜잭션으로 저장되고, 하나라도 실패하면 모두 롤백된다. Toss를 호출할 때 DB 트랜잭션은 활성 상태가 아니고 선점은 이미 커밋돼 있다. 이미 트랜잭션 안에서 부르면 선점 전에 거부한다. 응답은 200과 주문이다 | D-03, 3.3, DON-05 | [DN-D006](decisions.md#1-확정-결정), [DN-D026](decisions.md#1-확정-결정) | DN-W04 |
| DN-T009 | 금액 변조 거부 | 요청 금액이 주문 금액과 다르면 Toss를 호출하지 않고 409 `DONATION_AMOUNT_MISMATCH`다. 승인 응답의 금액·orderId·`paymentKey`가 주문과 다르거나 통화가 주문 통화(KRW)가 아니면 확정하지 않고 UNKNOWN과 ERROR 로그를 남기며, 이미 확정된 주문은 바뀌지 않는다 | D-04, DON-06 | [DN-D004](decisions.md#1-확정-결정) (1), [DN-D006](decisions.md#1-확정-결정), [DN-D026](decisions.md#1-확정-결정), [DN-D027](decisions.md#1-확정-결정) | DN-W04 |
| DN-T010 | 주문 변조 거부 | Toss를 호출하지 않고 거부한다: 다른 회원의 주문과 없는 주문은 404 `DONATION_ORDER_NOT_FOUND`, 저장된 것과 다르거나 다른 주문이 쓴 `paymentKey`는 409 `DONATION_PAYMENT_KEY_MISMATCH`, FAILED는 409 `DONATION_PAYMENT_REJECTED`, CANCELED·EXPIRED·REFUNDED와 만료된 PENDING은 409 `DONATION_ORDER_NOT_CONFIRMABLE`이다. 금액과 저장된 `paymentKey`의 불일치는 주문 상태보다 먼저, 다른 주문이 쓴 `paymentKey`는 선점할 때(상태 뒤) 판정한다 | DON-07 | [DN-D006](decisions.md#1-확정-결정), [DN-D026](decisions.md#1-확정-결정) | DN-W04 |
| DN-T011 | 중복 승인 멱등 | 같은 주문을 여러 번 승인 요청해도 후원은 1건만 확정되고 이미 확정된 주문은 기존 결과를 200으로 돌려준다. 공통 확정 로직에 같은 결과가 반복·동시에 전달돼도 후원과 Outbox는 각각 1건이다. 늦게 도착한 결과로 전이가 0건이면 최신 주문 상태로 응답한다 | D-06, DON-09 | [DN-D006](decisions.md#1-확정-결정), [DN-D026](decisions.md#1-확정-결정), [DN-D027](decisions.md#1-확정-결정) | DN-W04, DN-W09 |
| DN-T012 | 동시 승인 | 같은 주문의 동시 승인 요청 중 선점한 하나만 Toss를 호출하고 후원은 1건만 확정된다. 선점하지 못한 요청은 최신 주문을 다시 조회해 요청 값을 재검증하고 그 상태로 응답한다(처리 중이면 202) | D-06, DON-10 | [DN-D006](decisions.md#1-확정-결정), [DN-D026](decisions.md#1-확정-결정) | DN-W04, DN-W09 |
| DN-T013 | Toss 명확한 실패 | 명확한 실패 응답이면 주문은 FAILED이고 거절 코드가 저장되며 후원·Outbox는 저장되지 않는다. 응답은 409 `DONATION_PAYMENT_REJECTED`이고 Toss 코드를 노출하지 않는다 | DON-11 | [DN-D006](decisions.md#1-확정-결정), [DN-D026](decisions.md#1-확정-결정), [DN-D029](decisions.md#1-확정-결정) | DN-W04 |
| DN-T014 | Toss 응답 불확실 | 타임아웃(응답 본문 수신 지연 포함)·5xx·연결 오류·역직렬화 실패·필수 필드 누락·Allowlist에 없는 오류 코드면 주문은 UNKNOWN이고 응답은 202이며, 임의로 완료·실패를 정하지 않고 대사가 PG 조회로 확정한다(판정은 DN-T046) | D-11, DON-12, 10장-3 | [DN-D006](decisions.md#1-확정-결정), [DN-D008](decisions.md#1-확정-결정), [DN-D017](decisions.md#1-확정-결정), [DN-D018](decisions.md#1-확정-결정) | DN-W02, DN-W04, DN-W05 |
| DN-T015 | 승인 뒤 DB 확정 실패 복구 | 승인 성공 뒤 확정 트랜잭션이 실패하면 주문은 APPROVING으로 남고, 대사가 같은 확정 로직으로 복구하며 중복 확정이 없다 | D-11, 5.4, DON-13, 10장-3 | [DN-D006](decisions.md#1-확정-결정), [DN-D008](decisions.md#1-확정-결정) | DN-W05, DN-W09 |
| DN-T016 | 서버 재시작 복구 | 재시작 뒤 DB 상태만으로 미완료 주문(APPROVING·UNKNOWN)과 전달 대기 Outbox를 이어서 처리한다 | D-11, DON-19 | [DN-D008](decisions.md#1-확정-결정), [DN-D014](decisions.md#1-확정-결정) | DN-W05, DN-W06, DN-W09 |
| DN-T017 | PENDING 만료 | 대사가 만료 시간이 지난 PENDING을 EXPIRED로 바꾸고 Toss 승인·조회를 호출하지 않는다. PG 장애 중에도 계속한다 | 3.4 | [DN-D005](decisions.md#1-확정-결정), [DN-D008](decisions.md#1-확정-결정) | DN-W05 |
| DN-T018 | 외부 전액 취소 | 완료된 결제가 Toss에서 전액 취소된 것을 감지하면 REFUNDED가 되고, 후원 행은 취소 시각과 함께 남으며 공개 내역·합계에서 빠진다(공개 조회는 DN-W07). 확정 전(UNKNOWN) 취소는 잔액 0·승인 시각·Allowlist 결제수단이 모두 있을 때만 후원 행 없이 REFUNDED가 되고, 하나라도 부족하면 UNKNOWN이다 | D-08, D-12, 5.5, DON-18 | [DN-D010](decisions.md#1-확정-결정), [DN-D034](decisions.md#1-확정-결정), [DN-D036](decisions.md#1-확정-결정) | DN-W05 |
| DN-T019 | 외부 부분 취소 | 부분 취소된 거래를 정상 완료나 전액 환불로 판정하지 않는다. COMPLETED·UNKNOWN을 유지하고 최초 감지 시각과 ERROR 로그를 한 번만 남긴다. 이후 늦은 DONE으로 확정되지 않고, 전액 취소가 확인되면 REFUNDED가 된다. 상태와 잔액이 모순되면 바꾸지 않는다 | D-12 | [DN-D010](decisions.md#1-확정-결정), [DN-D035](decisions.md#1-확정-결정) | DN-W05 |
| DN-T020 | Toss 클라이언트 | 승인은 서버 금액과 고정 Idempotency-Key로, 조회는 `paymentKey`로 호출하고 결과를 성공·명확한 실패·불확실로 분류한다. 명확한 실패는 Allowlist의 코드와 HTTP 상태가 함께 맞을 때뿐이다. 불확실해도 승인 요청은 한 번만 보낸다. 시크릿 키는 환경변수로만 받고 로그(요청·응답 원문 로그 포함)·예외 메시지·응답에 남지 않으며, 없거나 `test_gsk_`로 시작하지 않으면 기동에 실패한다. 결제 요청 정보를 로거 밖으로 출력하는 JDK 옵션이 켜져 있어도 기동에 실패한다. 오류 재현 헤더를 보내지 않는다 | 1장, 5.1 | [DN-D002](decisions.md#1-확정-결정), [DN-D017](decisions.md#1-확정-결정)~[DN-D019](decisions.md#1-확정-결정), [DN-D025](decisions.md#1-확정-결정) | DN-W02 |
| DN-T021 | 실제 Toss 테스트 결제 | 실제 테스트 키로 승인·조회와 결제위젯 결제를 로컬 수동 회귀로 실행해 기록한다(CI 아님) | 10장-1 | [DN-D016](decisions.md#1-확정-결정), [DN-D019](decisions.md#1-확정-결정) | DN-W02, DN-FE-04 |
| DN-T022 | 후원 목록 | 방송별 COMPLETED 후원만 페이지로 보이고 후원자 닉네임은 조회 시점의 값이다 | D-07, DON-14 | [DN-D015](decisions.md#1-확정-결정) | DN-W07 |
| DN-T023 | 후원 합계 | COMPLETED 후원만 정수로 합산한 금액·건수이고 원본 거래와 일치한다(REFUNDED 제외) | D-08, DON-15, 10장-4 | [DN-D015](decisions.md#1-확정-결정) | DN-W07 |
| DN-T024 | 삭제된 방송 | 삭제된 방송의 공개 내역·합계는 노출하지 않고 거래 데이터는 남는다 | B-05(broadcast) | [DN-D007](decisions.md#1-확정-결정) | DN-W07 |
| DN-T025 | Outbox 전달 | 소비자 대역이 저장 결과(생성됨·이미 있음)를 돌려주면 SENT로 표시하고, 예외나 null이면 PENDING을 유지해 재시도한다. null은 계약 위반임을 알 수 있는 로그를 남긴다. 부르는 동안 DB 트랜잭션과 Outbox 행 잠금이 없다. SENT 저장이 실패하거나 서버가 꺼진 뒤 같은 행을 재전달해 "이미 있음"을 받아도 SENT로 끝난다(실제 채팅 메시지 수는 DN-T027) | D-10, 7장, DON-16 | [DN-D011](decisions.md#1-확정-결정), [DN-D012](decisions.md#1-확정-결정), [DN-D043](decisions.md#1-확정-결정) | DN-W06 |
| DN-T026 | 재시도 기한·종결 | 새 시도의 시작 기한은 Outbox 최초 생성 시각 기준 24시간이고 전달 직전·재시작 뒤에도 같다. 대상을 고른 뒤 기한이 지나면 부르지 않고, 기한 안에 시작한 호출은 기한 뒤에 성공해도 SENT다. 기한 초과·영구 거부는 FAILED와 사유로 끝나고 WARN 로그가 남는다 | 5.4 | [DN-D014](decisions.md#1-확정-결정), [DN-D044](decisions.md#1-확정-결정) | DN-W06 |
| DN-T027 | Chat 중복 이벤트 | 같은 후원 이벤트가 여러 번 전달돼도 실제 채팅 후원 메시지는 1건이다. Chat 소비자 구현 뒤 검증하며 Chat 쪽 합격 기준은 [CH-T031](../chat/test-spec.md#1-요구사항과-합격-기준) | D-10, DON-17 | [DN-D012](decisions.md#1-확정-결정), [CH-U14](../chat/decisions.md#2-미결) | CH-W13, DN-FE-04 |
| DN-T028 | 알림 실패 격리 | 전달 실패·FAILED가 주문·후원 상태를 바꾸지 않는다 | D-10 | [DN-D011](decisions.md#1-확정-결정) | DN-W06 |
| DN-T029 | 모듈 경계 | Donation은 Chat을 참조하지 않고, 다른 모듈은 `donation.app.api`만 참조하며, `donation.app.api`는 내부 타입을 드러내지 않는다(모듈 경계 검사) | 6장 | [DN-D013](decisions.md#1-확정-결정), [G-D015](../policy.md#3-공통-결정-이력) | DN-W03, DN-W06 |
| DN-T030 | Webhook 처리 | Webhook 입력값을 그대로 반영하지 않고 저장된 `paymentKey`의 PG 조회 결과로만 상태를 바꾼다. 위조·중복·순서 역전 수신에도 결과가 같다. 자동 조회가 중단된 주문은 PG를 조회하지 않는다 | 4.6, D-06, D-11 | [DN-D009](decisions.md#1-확정-결정), [DN-D017](decisions.md#1-확정-결정), [DN-D041](decisions.md#1-확정-결정) | DN-W08 |
| DN-T031 | Webhook 보안 범위 | Donation 전용 보안 체인은 Webhook 경로 POST에만 적용되고 다른 경로의 인증·CSRF 규칙은 바뀌지 않는다 | 4.6 | [DN-D009](decisions.md#1-확정-결정) | DN-W08, DN-W09 |
| DN-T032 | Swagger 계약 | 문서화된 결제 REST API가 실제 요청·응답·오류와 일치하고, Webhook은 공개 문서에 없다 | 4.6, DON-20, 10장-5 | [DN-D001](decisions.md#1-확정-결정) | DN-W03, DN-W04, DN-W07, DN-W09 |
| DN-T033 | 승인·대사·Webhook 경합 | 같은 주문에 승인·대사·Webhook이 겹쳐도 후원은 1건만 확정된다 | 10장-2 | [DN-D006](decisions.md#1-확정-결정), [DN-D008](decisions.md#1-확정-결정) | DN-W09 |
| DN-T034 | 민감정보·보존 | 카드번호 등 민감 결제정보를 저장하지 않고 거래 행을 물리 삭제하지 않는다 | 5.5 | [DN-D003](decisions.md#1-확정-결정) | DN-W03, DN-W04, DN-W09 |
| DN-T035 | 후원 폼·결제위젯 화면 | [FE-T115](../frontend/donation/test-spec.md#1-요구사항과-합격-기준) | D-02 | [DN-D002](decisions.md#1-확정-결정) | DN-FE-01 |
| DN-T036 | 승인 결과 화면 | [FE-T116](../frontend/donation/test-spec.md#1-요구사항과-합격-기준) | D-03 | [DN-D006](decisions.md#1-확정-결정) | DN-FE-02 |
| DN-T037 | 후원 내역·합계 화면 | [FE-T117](../frontend/donation/test-spec.md#1-요구사항과-합격-기준) | D-07, D-08 | [DN-D015](decisions.md#1-확정-결정) | DN-FE-03 |
| DN-T038 | 통합 E2E | [FE-T118](../frontend/donation/test-spec.md#1-요구사항과-합격-기준) | 10장-1, 10장-4 | [DN-D016](decisions.md#1-확정-결정) | DN-FE-04 |
| DN-T039 | 주문 생성 멱등성 | 같은 후원자가 같은 `clientRequestId`로 같은 내용(방송·금액·정리한 메시지)을 다시 보내면 200과 기존 주문이고, 방송이 LIVE가 아니게 됐거나 기존 주문이 만료·CANCELED여도 새 주문이 생기지 않는다. 내용이 하나라도 다르면 409 `DONATION_REQUEST_ID_CONFLICT`다. 다른 후원자는 같은 키를 쓸 수 있다 | — | [DN-D023](decisions.md#1-확정-결정) | DN-W03 |
| DN-T040 | 주문 생성 동시 요청 | 실제 PostgreSQL에서 같은 키의 동시 요청이 겹쳐도 주문은 1건이고 모두 같은 주문을 받는다. 후원자 ID + `clientRequestId` 제약이 아닌 DB 오류는 멱등 재조회로 바꾸지 않는다 | — | [DN-D023](decisions.md#1-확정-결정) (4) | DN-W03 |
| DN-T041 | 주문 생성 요청 제한 | 회원당 10분에 10회까지 허용하고 11회째는 429와 `Retry-After`다. 실제 Redis에서 동시 요청도 한도까지만 허용하고, 증가와 최초 TTL 설정이 원자적이며 이후 요청이 TTL을 늘리지 않는다. 재요청과 자격 거부도 센다. Redis 장애는 503이고 주문이 생기지 않는다. 회원끼리 영향이 없고 조회·결제 포기에는 적용되지 않는다 | — | [DN-D022](decisions.md#1-확정-결정) | DN-W03 |
| DN-T042 | 주문 만료 판정 | 현재 시각이 `expiresAt`보다 앞이면 유효하고 같거나 지나면 만료다. 만료된 PENDING은 조회 때 EXPIRED로 보이고 결제 포기는 409이며 DB 상태는 바뀌지 않는다. 승인과 결제 포기의 UPDATE가 다른 트랜잭션(행 잠금, 승인은 `paymentKey` UNIQUE 검사 포함)을 기다리는 동안 만료되고 그 트랜잭션이 롤백하면 409이고, 주문은 PENDING 그대로이며 `paymentKey`가 남지 않고 Toss를 호출하지 않는다(DN-W04가 검증한다) | — | [DN-D020](decisions.md#1-확정-결정) | DN-W03, DN-W04 |
| DN-T043 | 승인 결과 저장 실패 | 선점이 커밋된 뒤 성공·거절·불확실 결과의 저장이나 커밋이 실패하면 202와 APPROVING 주문, ERROR 로그다. 주문을 강제로 되돌리지 않는다. 선점 단계의 DB 오류는 202가 되지 않고 Toss도 호출하지 않는다 | — | [DN-D028](decisions.md#1-확정-결정) | DN-W04 |
| DN-T044 | `paymentKey` 충돌 변환 | `payment_key` UNIQUE 위반만 409 `DONATION_PAYMENT_KEY_MISMATCH`로 바꾸고 다른 DB 오류는 바꾸지 않는다. 위반이 나도 로그와 응답에 `paymentKey`가 없다 | — | [DN-D026](decisions.md#1-확정-결정) (3), [DN-D027](decisions.md#1-확정-결정) (2) | DN-W04 |
| DN-T045 | Outbox 페이로드와 확정 시각 | 저장된 페이로드는 [DN-D013](decisions.md#1-확정-결정) (2)의 필드 9개이고 버전 컬럼은 1이다. 실제 PostgreSQL에 저장한 뒤 다시 읽어도 `completed_at`과 `occurredAt`이 같다 | — | [DN-D030](decisions.md#1-확정-결정) | DN-W04 |
| DN-T046 | UNKNOWN 조회 판정 | UNKNOWN 주문은 네 값(`paymentKey`·`orderId`·원래 금액·통화)이 맞을 때만 판정한다. DONE(잔액이 원래 금액)은 후원 확정, ABORTED·EXPIRED는 FAILED, 전액 취소와 승인 근거가 확인되면 REFUNDED(DN-T018·DN-T053), 나머지와 누락·불일치·조회 오류는 UNKNOWN 유지다(다른 주문의 결제면 조회만 멈춘다, DN-T055). 부분 취소가 감지된 주문은 예외로, 뒤이은 DONE·ABORTED·EXPIRED로 확정하거나 FAILED로 끝내지 않는다(DN-T019). 실패 상태는 거절 코드와 다른 컬럼에 저장되고 DB 제약이 동시 저장을 막는다 | — | [DN-D032](decisions.md#1-확정-결정), [DN-D034](decisions.md#1-확정-결정), [DN-D035](decisions.md#1-확정-결정) | DN-W05 |
| DN-T047 | 완료 주문 보호 | COMPLETED 주문은 조회 오류·결제 없음·DONE·ABORTED·EXPIRED·불일치 결과로 상태가 바뀌지 않는다 | — | [DN-D032](decisions.md#1-확정-결정), [DN-D034](decisions.md#1-확정-결정) | DN-W05 |
| DN-T048 | 결과 도착 순서 | 조회하는 동안 승인 요청이 먼저 COMPLETED로 끝내도 전액·부분 취소 결과를 잃지 않고, 늦은 승인 결과가 REFUNDED나 부분 취소 감지를 덮지 않는다. 후원과 Outbox는 각각 최대 1건이다 | — | [DN-D027](decisions.md#1-확정-결정), [DN-D034](decisions.md#1-확정-결정), [DN-D035](decisions.md#1-확정-결정) | DN-W05 |
| DN-T049 | 재조회 일정 | UNKNOWN은 다음 주기에 처음 조회하고 그 뒤 30초부터 2배씩 최대 24시간이다. 재시작 뒤에도 일정과 최초 진입 시각이 유지되고, 24시간 넘은 주문의 ERROR 로그는 정상 실행에서 주문마다 한 번이다. 기록 표시를 커밋하는 앞뒤에서 서버가 꺼져도 로그 호출이 빠지지 않고, 커밋 전에 꺼지거나 커밋이 실패한 경우에만 다음 주기에 다시 호출한다 | — | [DN-D033](decisions.md#1-확정-결정), [DN-D039](decisions.md#1-확정-결정) | DN-W05 |
| DN-T050 | 완료 거래 조회 일정 | 정상 승인과 대사 복구 모두 COMPLETED가 되면 하루 뒤로 새 일정을 잡고 UNKNOWN 때의 횟수를 버린다. 확정 뒤 30일이 지나면 자동 조회하지 않는다 | — | [DN-D034](decisions.md#1-확정-결정) (4) | DN-W05 |
| DN-T051 | 대사 실행 | 실행이 겹치지 않는다. PG 장애가 연속 3번이면 그 주기의 조회만 멈춘다. 계속 실패하는 주문이 다른 주문을 막지 않고, PG가 정상 응답하면 UNKNOWN이 많아도 완료 거래를 매 주기 1건 이상 조회한다. 실제 PostgreSQL에서 PG를 조회할 때 DB 트랜잭션이 없다. 고착 기준이 승인 타임아웃의 합 이하이면 기동에 실패한다. 승인 선점이 행 잠금이나 `paymentKey` UNIQUE 검사에서 고착 기준보다 오래 기다려도 그 뒤의 정상 승인을 고착으로 보지 않고, 명확한 거절은 FAILED와 거절 코드로 끝난다 | — | [DN-D031](decisions.md#1-확정-결정) | DN-W05 |
| DN-T052 | 기존 주문 이전 | 마이그레이션 전의 APPROVING·UNKNOWN·COMPLETED 주문이 복구·취소 감지 대상에 들어간다. 기존 UNKNOWN의 최초 진입 시각은 `updated_at`이다 | — | [DN-D033](decisions.md#1-확정-결정) (5) | DN-W05 |
| DN-T053 | 나눠서 모두 취소된 결제 | PARTIAL_CANCELED이고 잔액이 0이면 CANCELED와 같은 판정으로 REFUNDED가 된다. 부분 취소를 먼저 감지한 경우와 처음부터 잔액 0으로 조회된 경우 모두 같고, 이미 있는 최초 감지 시각은 보존한다. UNKNOWN은 후원·Outbox 없이, COMPLETED는 후원에 취소 시각을 남기고 끝난다. UNKNOWN에 승인 시각이나 Allowlist 결제수단이 없으면 유지한다 | — | [DN-D037](decisions.md#1-확정-결정) | DN-W05 |
| DN-T054 | 완료 거래의 마지막 구간 | 기한 1시간 전부터 15분 간격으로 조회하고, 다음 예정 시각이 기한 이상이면 예약하지 않는다. 다음 일정이 남아 있는 조회(마지막 조회 전)는 일정 저장 직후 서버가 꺼지거나 PG 조회·결과 저장이 실패해도 15분 뒤 다시 조회해 취소를 반영한다. 일정을 저장하는 동안 기한이 지나면 마지막 조회인지와 관계없이 PG를 호출하지 않고 일정을 끝낸다. 마지막 조회가 실패하거나 기한이 지나 못 했으면 `paymentKey` 없이 ERROR 로그를 한 번 남기고 다시 조회하지 않는다. 예외: 마지막 조회의 일정(NULL)을 저장한 직후 서버가 꺼지면 다시 조회하지 않고 로그도 남지 않는다([DN-D038](decisions.md#1-확정-결정) (4)). 정기 조회와 함께 처리할 예약을 확인하는 동안 기한이 지나도, 저장된 예약이 없으면(저장 실패 포함) PG를 부르지 않고 예약이 있으면 조회한다. 기한 안의 완료 거래와 UNKNOWN은 예약이 없거나 저장에 실패해도 정기 조회한다 | — | [DN-D038](decisions.md#1-확정-결정) | DN-W05 |
| DN-T055 | 다른 주문의 결제로 확인된 주문 | UNKNOWN 주문을 조회한 결제의 `paymentKey`가 저장된 값과 같고 유효한 `orderId`(영문·숫자·`-`·`_`·`=`, 6~64자)가 다른 주문이면 조회를 한 번으로 끝낸다. 상태·`paymentKey`·`unknown_since`는 그대로고 장기 미해결 로그도 한 번 남으며, 로그에 `paymentKey`와 다른 주문의 값이 없다. 조회 오류·404·금액·통화만 다름·`paymentKey` 다름·형식이 틀리거나 대소문자만 다른 `orderId`는 기존 일정으로 다시 조회하고, COMPLETED의 일정은 바뀌지 않는다. 대사가 대상을 고른 뒤나 조회하는 도중에 중단돼도 일정이 되살아나지 않는다. `unknown_since`와 `next_lookup_at`의 조합으로 재조회 중·의도한 중단·구버전 누락이 구분된다 | — | [DN-D041](decisions.md#1-확정-결정) | DN-W05 |
| DN-T056 | 재시도 간격과 전달 설정 | 간격은 5초부터 두 배씩 늘고 10분을 넘지 않으며 시도를 시작한 시각부터 잰다. 주기·건수·최초·최대 간격·주기 상한은 설정으로 바꿀 수 있고 잘못된 값이면 기동하지 않는다 | — | [DN-D044](decisions.md#1-확정-결정), [DN-D045](decisions.md#1-확정-결정) | DN-W06 |
| DN-T057 | 전달 순서·상한·격리 | 신규를 먼저 처리하되 신규 4건마다 재시도 1건을 처리하고, 한쪽에 대상이 없으면 다른 쪽이 이어서 쓴다. 호출이 느려 주기마다 1건만 처리하고 신규가 계속 들어와도 재시도가 처리된다. 신규와 재시도를 합쳐 건수·시간 상한을 지키고, 기한이 지난 행은 신규가 가득해도 다음 시도 시각과 관계없이 끝난다. 한 건의 실패가 다른 건을 막지 않는다. 전용 스레드 하나에서 돌고 예외 뒤에도 이어진다 | — | [DN-D044](decisions.md#1-확정-결정), [DN-D045](decisions.md#1-확정-결정) | DN-W06 |
| DN-T058 | 취소된 후원 | 전액·부분 취소가 감지된 후원은 소비자를 부르지 않고 FAILED와 취소 감지 사유로 끝난다. 기한도 지났으면 사유는 취소 감지다. 이미 SENT인 행은 뒤에 취소돼도 바뀌지 않는다 | — | [DN-D046](decisions.md#1-확정-결정) | DN-W06 |
| DN-T059 | 소비자가 없을 때 | 앱이 기동하고 WARN이 한 번 남으며, 기한이 지난 행을 포함해 상태·시도 횟수·다음 시도 시각이 그대로다. 구현체가 생기면 기한이 남은 행은 전달하고 지난 행은 FAILED로 끝낸다. 실제 구현체 연결은 CH-W13이 검증한다 | — | [DN-D042](decisions.md#1-확정-결정) | DN-W06 |
| DN-T060 | 읽을 수 없는 페이로드 | 지원하지 않는 버전·이벤트 이름, 빠지거나 형식이 틀린 필드면 소비자를 부르지 않고 재시도한다. 시도 횟수와 다음 시각은 남고, 고치면 전달된다. 기한이 지나면 기한 초과로 끝난다. 로그와 예외에 페이로드 값과 후원 메시지가 없고, 같은 행의 ERROR 로그는 시도 횟수가 2의 거듭제곱일 때만 남는다 | — | [DN-D047](decisions.md#1-확정-결정) | DN-W06 |
| DN-T061 | Webhook 수신 판정 | 주문 상태·값·이벤트별로 예약하거나 무시하고, 예약과 무시의 응답은 상태·헤더·본문이 같다. 형식 오류는 400, 저장 장애와 커밋 실패는 503이며 200은 커밋한 뒤에만 보낸다. COMPLETED의 DONE은 기존 예약을 바꾸지 않는다. 로그와 응답에 원문·`paymentKey`가 없다. 잘못된 UTF-8은 쓰지 않는 필드에 있어도 400이고 예약하지 않으며, 한글·이모지는 받는다 | 4.6 | [DN-D054](decisions.md#1-확정-결정) | DN-W08 |
| DN-T062 | Webhook 본문 상한 | 실제로 받은 본문이 64KB면 처리하고 넘으면 400이다. `Content-Length`가 없는 전송(chunked)도 같다. multipart 본문은 크기와 관계없이 400이다. 여러 바이트 글자도 바이트로 센다 | 4.6 | [DN-D054](decisions.md#1-확정-결정) (6) | DN-W08 |
| DN-T063 | 예약 합치기와 간격 | 동시·같은 마이크로초 수신에도 수신 번호가 빠짐없이 늘고 예약은 하나다. 반복 수신이 두 시각을 미루지 않는다. 조회에 성공하는 동안 온 알림은 새 예약으로 남고, 예약이 끝난 뒤의 새 수신도 최소 간격을 지킨다(실제 PostgreSQL) | D-06 | [DN-D055](decisions.md#1-확정-결정) | DN-W08 |
| DN-T064 | 예약의 재시작 복구 | 예약 저장 뒤, PG 호출 직전, 호출 뒤 결과 저장 전에 각각 서버가 꺼지거나, 정상 종료로 조회가 끊겨도 예약이 남아 다시 조회한다. 기한이 지난 예약도 같다. 결과 처리가 끝난 예약은 재시작해도 조회하지 않고, 재시작을 반복해도 간격보다 자주 조회하지 않는다 | D-11 | [DN-D055](decisions.md#1-확정-결정) (5), [DN-D057](decisions.md#1-확정-결정) (5) | DN-W08 |
| DN-T065 | 정기 조회와 예약 | 겹치면 PG를 한 번만 조회하고 정기 일정·횟수는 평소와 같다. 예약이 몰리거나 PG가 느려도 정기 조회를 먼저 하고 예약도 주기마다 1건 이상 처리한다. 조회가 중단되거나 REFUNDED가 된 주문의 예약은 PG를 부르지 않는다 | D-11 | [DN-D056](decisions.md#1-확정-결정), [DN-D055](decisions.md#1-확정-결정) (7) | DN-W08 |
| DN-T066 | 예약 조회의 실패 | 결과 분류마다 재시도·종료가 정한 대로다. 유효한 정기 일정이 있으면 재시도하지 않고, 마지막 정기 조회와 함께 실패하면 재시도한다. 실패하는 동안 온 알림은 기한을 늘리지 않으며, 기한이 끝나면 ERROR를 남기고 조회 중에 온 알림만 새 예약이 된다 | — | [DN-D057](decisions.md#1-확정-결정) | DN-W08 |
| DN-T067 | 실제 Webhook 수신 실측 | 국내 테스트 결제의 승인, 전액 취소, 부분 취소, 나눠서 모두 취소마다 `PAYMENT_STATUS_CHANGED`의 수신 여부·횟수·지연과 본문 `status`를 기록한다. 절차: 별도 승인 → 터널로 Webhook 경로만 공개 → 개발자센터에 URL과 이벤트 등록 → 결제위젯 테스트 결제와 개발자센터 취소 → 수신 기록과 주문 상태 확인 → URL 등록과 터널 제거. 원문과 `paymentKey`는 기록하지 않는다. 로컬 수동 회귀이고 CI가 아니다 | — | [DN-D058](decisions.md#1-확정-결정) (3) | DN-W08(별도 승인) |
| DN-T069 | Webhook의 동시 처리 제한 | 기본 2건까지만 동시에 저장하고 넘는 요청은 트랜잭션 없이 본문 없는 503이다. 거부를 되풀이하거나 저장·연결·커밋이 실패해도 한도가 늘거나 줄지 않는다. 실제 커넥션 풀(기본 10개)과 PostgreSQL에서 Webhook 2건이 연결을 쥔 채 행 잠금을 기다리고 풀 크기만큼 알림이 몰려도 다른 주문의 생성과 결제 승인이 끝난다 | — | [DN-D060](decisions.md#1-확정-결정) | DN-W08 |
| DN-T070 | 대사가 꺼졌을 때 | 기동이 끝난 뒤 멈추는 작업을 적은 WARN이 한 번 남고, 켜져 있으면 남지 않는다. 꺼진 동안 저장된 예약은 24시간이 지난 뒤에 켜도 한 번 조회하고, 그 조회가 실패하면 ERROR를 남기고 끝낸다 | — | [DN-D061](decisions.md#1-확정-결정) | DN-W08 |

## 2. 집계

2026-12-25 DN-W08(Issue #256) 기록 기준. 실행 결과는 [regression-log.md](regression-log.md)에 둔다.

| 구분 | 수 |
| --- | --- |
| DN-T 전체 | 69 (BE 합격 기준 65, FE 추적 4. DN-T039~DN-T042는 DN-W03(Issue #242), DN-T043~DN-T045는 DN-W04(Issue #245), DN-T046~DN-T055는 DN-W05(Issue #249), DN-T056~DN-T060은 DN-W06(Issue #253), DN-T061~DN-T067·DN-T069·DN-T070은 DN-W08(Issue #256)에서 추가. DN-T068은 DN-BE-06(Issue #254)이 쓴다) |
| 실행 | 50 전체(DN-T001~T010·T013·T014·T015·T017·T019·T020·T025·T026·T028·T030·T039~T066·T069·T070), 9 일부(DN-T011·T012의 DN-W04 몫, DN-T016의 DN-W05(APPROVING·UNKNOWN 복구)·DN-W06(전달 대기 Outbox) 몫, DN-T018의 공개 조회 제외 전부, DN-T021의 DN-W02 몫, DN-T029의 Chat 구현 전 몫(실제 구현체는 CH-W13), DN-T031의 DN-W08 몫, DN-T032의 DN-W03·DN-W04·DN-W08(Webhook 제외) 몫, DN-T034의 DN-W03·DN-W04 몫. T034는 민감 결제정보 열이 없는 것만 테스트로 확인). 나머지는 미실행 |
| 원문 기능 요구사항 D-01~D-12 | 12/12 추적 |
| 원문 테스트 명세 DON-01~DON-20 | 20/20 추적 |
| 원문 10장 완료 기준 5문장 | 5/5 추적 |
| 연결한 FE-T | 4 (FE-T115~FE-T118) |
