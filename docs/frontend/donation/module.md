# frontend/donation — module

FE donation 모듈(donation Backend 계약을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)
Backend REST 계약(원안)은 [donation module.md](../../donation/module.md) 1.6절이다.

## 1. To-Be 설계

### 1.1 후원 폼과 결제 요청 (DN-FE-01)

Backend 계약은 [donation module](../../donation/module.md) 2.1의 주문 REST이고 바꾸지 않는다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 진입 | 방송 상세의 링크. PC는 작은 팝업, 모바일은 새 탭, 수동 새 탭 링크 | [FE-D206](decisions.md#1-확정-결정), [FE-D207](decisions.md#1-확정-결정) |
| 후원 화면 | 로그인이 필요한 별도 화면. 들어올 때 방송 상태와 본인 방송 여부 확인 | [FE-D206](decisions.md#1-확정-결정), [FE-D207](decisions.md#1-확정-결정) |
| 주문 | 입력 검사 → "다음"에서 생성, 화면 메모리의 `clientRequestId`, 회원 변경 때 폐기 | [FE-D208](decisions.md#1-확정-결정) |
| 결제위젯 | 주문 응답의 금액으로 표시, Redirect 방식 요청, 기존 주문으로 초기화 재시도, 만료 확인 | [FE-D209](decisions.md#1-확정-결정) |
| 실패 화면 | 사용자가 이어서 결제하거나 취소. 자동 결제 포기 보고 없음 | [FE-D213](decisions.md#1-확정-결정), [FE-D214](decisions.md#1-확정-결정) |
| 다시 후원하기 | 결제 포기 응답으로 입력 복원, 새 주문 | [FE-D211](decisions.md#1-확정-결정) |
| 성공 화면 | 후원 미완료 임시 안내, 승인 호출 없음 | [FE-D211](decisions.md#1-확정-결정) |
| 클라이언트 키 | 빌드 단계 검증과 명시적 주입, 문제가 있으면 후원만 끔 | [FE-D212](decisions.md#1-확정-결정) |

### 1.2 승인 결과와 후원 내역 (DN-FE-02·DN-FE-03)

세부는 [DN-U09](../../donation/decisions.md#2-미결)에서 정한다.

## 2. As-Is

DN-FE-01(Issue #246) 구현 상태다. 코드는 `frontend/src/features/donation/`, 화면은 `frontend/src/app/pages/`에 있다.

### 2.1 화면과 경로

| 경로 | 화면 | 내용 |
| --- | --- | --- |
| `/broadcasts/:id` | `DonationEntryLink` | LIVE이고 본인 방송이 아닐 때 후원 링크. 클릭하면 `popup,noopener`(720×800, Toss PC 결제 오버레이가 650×650이라 그보다 넓게)로 한 번 열고 수동 새 탭 링크를 보인다 |
| `/app/broadcasts/:id/donation` | `DonationPage` → `DonationScreen` | 들어올 때 방송 상세를 한 번 조회해 자격 확인 → 입력(`DonationForm`) → 결제(`PaymentSection`) → 끝난 주문 안내(`OrderResult`) |
| `/app/donations/:orderId/fail` | `DonationFailPage` → `DonationFailure` | 사용자가 취소하거나 이어서 결제한다(2.2). 들어온 것만으로는 취소하지 않는다. Toss의 `message`는 표시하지 않는다 |
| `/app/donations/:orderId/success` | `DonationSuccessPage` | 미완료 임시 안내. 승인을 호출하지 않는다 |

- 세 `/app` 경로 모두 로그인이 필요하고 공통 Header가 없다. 후원·실패 화면의 공통 부모 `DonationFlow`가 다시 후원할 입력을 메모리로만 넘긴다.
- 성공 경로는 `DropPaymentQuery`가 `RequireAuth`보다 먼저 쿼리를 지운다. 로그인 복귀 주소에 `paymentKey`가 남지 않고 공통 인증 코드는 그대로다. 승인을 구현할 때(DN-FE-02) 값을 받는 방법과 함께 바꾼다.

### 2.2 주문과 결제

- 주문 상태 구분(`orderPhase`): PENDING은 결제 가능, CANCELED·EXPIRED·FAILED는 새 후원 안내, APPROVING·COMPLETED·UNKNOWN·REFUNDED는 재결제를 유도하지 않는 안내만 한다. 생성 응답이 기존 주문(200)일 때도 같다.
- 만료 확인: 결제 요청과 위젯 다시 그리기 직전에 주문을 한 번 조회한다. Backend가 조회 시점의 만료를 상태에 반영하므로(`DonationOrder.statusAt`) `expiresAt`을 화면에서 따로 비교하지 않는다. 조회에 실패하면 진행하지 않는다.
- 이어서 결제하기: 위젯 화면에서 결제창을 닫으면(`USER_CANCEL` 등) "결제하기"를 다시 누른다. 실패 화면에서는 주문을 한 번 조회해 PENDING이면 같은 주문의 위젯을 그린다. 새 주문을 만들지 않는다([FE-D213](decisions.md#1-확정-결정)). 주문 ID 불일치·클라이언트 키 없음이면 제공하지 않는다.
- 결제 포기 보고: 오류 코드와 관계없이 자동으로 하지 않고, 사용자가 후원 취소나 금액·메시지 수정을 누를 때만 한다([FE-D214](decisions.md#1-확정-결정)).
- 결제 잠금: 확인·결제·취소는 한 번에 하나다. 결제 화면으로 이동을 시작하면 잠금을 풀지 않고, 뒤로 가기로 복원된 화면(bfcache)에서만 푼다.
- 위젯 연결부는 `tossWidget.ts` 하나다. SDK가 화면마다 위젯을 하나씩만 허용하므로 앞 위젯을 지운 뒤 다음 위젯을 그린다.
- 회원 불일치 409는 댓글과 같이 재인증 필요로 보낸다([FE-D190](../comment/decisions.md#1-확정-결정)과 같은 방식). 회원이나 인증 세대가 바뀌면 화면을 새로 마운트해 주문과 키를 버린다.

### 2.3 클라이언트 키

- `frontend/scripts/tossClientKey.ts`(Vite 플러그인)가 `FRONTEND_TOSS_CLIENT_KEY`를 검사해 통과한 값만 `__TOSS_CLIENT_KEY__`로 넣는다. 아니면 null을 넣고 변수 이름과 이유만 경고하며, 화면은 링크를 숨기고 후원 화면에 사용할 수 없음을 보인다.
- `scripts/checkDist.ts`가 빌드 결과의 시크릿 키 형식 값을 찾으면 파일 이름만 출력하고 빌드를 실패시킨다. `dist`에 쓴 뒤의 검사라 제공 중인 `dist`의 공개는 막지 못한다. 실기기 재빌드 절차는 [media-protocol 5.1.2](../../streaming/media-protocol.md#512-화면-다시-빌드), 배포 단계의 교체 방식은 [FE-U01](../decisions.md#2-미결)이다.
- 테스트에는 개발자의 `.env`와 관계없이 키를 넣지 않는다.

## 3. 공개 API

- 해당 없음. 다른 feature가 쓰지 않아 `index.ts`를 두지 않는다.

## 4. 다른 모듈 의존

- feature: `auth`(인증 상태·회원 ID), `broadcast`(상태 타입). 화면은 `broadcast`의 상세 Query를 쓴다.
- 외부: `@tosspayments/tosspayments-sdk` 2.11.0(정확한 버전). 실행 중 `https://js.tosspayments.com`에서 스크립트를 받는다.

## 5. 데이터 모델

- 브라우저 저장소를 쓰지 않는다. 주문·`clientRequestId`·입력은 화면 메모리에만 있다.
