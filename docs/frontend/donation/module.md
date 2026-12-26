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
| 클라이언트 키 | 빌드 단계 검증과 명시적 주입, 문제가 있으면 후원만 끔(승인 포함) | [FE-D212](decisions.md#1-확정-결정), [FE-D222](decisions.md#1-확정-결정) |

### 1.2 승인 결과 (DN-FE-02)

Backend 계약은 [donation module](../../donation/module.md) 2.1의 승인·조회 REST이고 바꾸지 않는다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 값 받기 | 로그인 확인보다 바깥에서 주소의 값을 메모리로 옮기고 지움, 회원 변경 때 폐기 | [FE-D215](decisions.md#1-확정-결정) |
| 승인 | 들어올 때 한 번, 60초. 결과 불명이면 주문 조회 뒤 수동 재승인만. 클라이언트 키가 없으면 승인하지 않고 조회만 | [FE-D215](decisions.md#1-확정-결정), [FE-D222](decisions.md#1-확정-결정) |
| 처리 중 | 5초 간격 3분 자동 조회, 그 뒤 "다시 확인" | [FE-D216](decisions.md#1-확정-결정) |
| `paymentKey` 없는 PENDING | 같은 주문으로 이어서 결제하거나 취소 | [FE-D217](decisions.md#1-확정-결정) |
| 불일치 | 실제 상태만 표시, 결제·취소 없음 | [FE-D218](decisions.md#1-확정-결정) |
| 재로그인 뒤 표시 유지 | 202·불일치 표시를 주문별로 탭 저장소에도 두고 회원 변경 때 폐기 | [FE-D220](decisions.md#1-확정-결정) |
| 두 표시의 관리, 표시가 있는 주문의 실패 화면 | 독립 플래그, 최종 상태에서 202만 삭제. 실패 화면은 결과 화면으로 바꿈 | [FE-D221](decisions.md#1-확정-결정) |
| 완료 | 금액·메시지, 창을 닫아도 된다는 안내 | [FE-D219](decisions.md#1-확정-결정) |

### 1.3 후원 내역 (DN-FE-03)

Backend 계약은 [donation module](../../donation/module.md) 2장의 공개 목록·합계 REST이고 바꾸지 않는다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 위치·표시 | 방송 정보와 댓글 사이. LIVE·INTERRUPTED·ENDED, 비로그인과 키 없는 빌드 포함 | [FE-D225](decisions.md#1-확정-결정) |
| 목록 | "더 보기"로 20건씩, 갱신은 첫 페이지만 받아 성공했을 때 목록과 커서를 함께 교체 | [FE-D226](decisions.md#1-확정-결정) |
| 완료 신호 | 결과 화면이 COMPLETED를 확인하면 `broadcastId`만 발행, 같은 방송 화면이 재조회 | [FE-D227](decisions.md#1-확정-결정) |
| 실패·방송 삭제 | 목록과 합계를 따로 처리, 실패한 API만 다시 시도, 방송 없음은 상위 화면에 알림 | [FE-D228](decisions.md#1-확정-결정) |
| 조회 | 공개 목록·합계만 TanStack Query | [FE-D229](decisions.md#1-확정-결정) |

## 2. As-Is

DN-FE-01(Issue #246)·DN-FE-02(Issue #250)·DN-FE-03(Issue #260) 구현 상태다. 코드는 `frontend/src/features/donation/`, 화면은 `frontend/src/app/pages/`, 앱 전체에 두는 `DonationMarkOwner.tsx`는 `frontend/src/app/`에 있다.

### 2.1 화면과 경로

| 경로 | 화면 | 내용 |
| --- | --- | --- |
| `/broadcasts/:id` | `DonationEntryLink` | LIVE이고 본인 방송이 아닐 때 후원 링크. 클릭하면 `popup,noopener`(720×800, Toss PC 결제 오버레이가 650×650이라 그보다 넓게)로 한 번 열고 수동 새 탭 링크를 보인다 |
| 〃 | `DonationSection` | READY가 아니면 방송 정보와 댓글 사이에 후원 합계와 내역을 보인다(2.5) |
| `/app/broadcasts/:id/donation` | `DonationPage` → `DonationScreen` | 들어올 때 방송 상세를 한 번 조회해 자격 확인 → 입력(`DonationForm`) → 결제(`PaymentSection`) → 끝난 주문 안내(`OrderResult`) |
| `/app/donations/:orderId/fail` | `DonationFailPage` → `DonationFailure` | 사용자가 취소하거나 이어서 결제한다(2.2). 들어온 것만으로는 취소하지 않는다. Toss의 `message`는 표시하지 않는다. 202·불일치 표시가 있는 주문이면 결과 화면으로 `replace` 이동한다 |
| `/app/donations/:orderId/success` | `DonationSuccessPage` → `DonationConfirm` | 승인을 요청하고 결과를 보인다(2.4) |

- 세 `/app` 경로 모두 로그인이 필요하고 공통 Header가 없다. 공통 부모 `DonationFlow`가 다시 후원할 입력을 메모리로만 넘긴다.
- `RequireAuth` 바깥의 `DonationReturn`이 성공 경로의 쿼리를 메모리로 옮기고 주소를 지운다. 로그인 복귀 주소에 `paymentKey`가 남지 않고 공통 인증 코드는 그대로다. 로그인 화면으로 이동하면 값도 사라진다.

### 2.2 주문과 결제

- 주문 상태 구분(`orderPhase`): PENDING은 결제 가능, CANCELED·EXPIRED·FAILED는 새 후원 안내, APPROVING·COMPLETED·UNKNOWN·REFUNDED는 재결제를 유도하지 않는 안내만 한다. 생성 응답이 기존 주문(200)일 때도 같다.
- 만료 확인: 결제 요청과 위젯 다시 그리기 직전에 주문을 한 번 조회한다. Backend가 조회 시점의 만료를 상태에 반영하므로(`DonationOrder.statusAt`) `expiresAt`을 화면에서 따로 비교하지 않는다. 조회에 실패하면 진행하지 않는다.
- 이어서 결제하기: 위젯 화면에서 결제창을 닫으면(`USER_CANCEL` 등) "결제하기"를 다시 누른다. 실패 화면과 승인 결과 화면(`UnpaidOrder`를 함께 쓴다)에서는 주문을 한 번 조회해 PENDING이면 같은 주문의 위젯을 그린다. 새 주문을 만들지 않는다([FE-D213](decisions.md#1-확정-결정)). 주문 ID 불일치·클라이언트 키 없음이면 제공하지 않는다.
- 결제 포기 보고: 오류 코드와 관계없이 자동으로 하지 않고, 사용자가 후원 취소나 금액·메시지 수정을 누를 때만 한다([FE-D214](decisions.md#1-확정-결정)).
- 결제 잠금: 확인·결제·취소는 한 번에 하나다. 결제 화면으로 이동을 시작하면 잠금을 풀지 않고, 뒤로 가기로 복원된 화면(bfcache)에서만 푼다.
- 위젯 연결부는 `tossWidget.ts` 하나다. SDK가 화면마다 위젯을 하나씩만 허용하므로 앞 위젯을 지운 뒤 다음 위젯을 그린다.
- 회원 불일치 409는 댓글과 같이 재인증 필요로 보낸다([FE-D190](../comment/decisions.md#1-확정-결정)과 같은 방식). 회원이나 인증 세대가 바뀌면 화면을 새로 마운트해 주문과 키를 버린다.

### 2.3 클라이언트 키

- `frontend/scripts/tossClientKey.ts`(Vite 플러그인)가 `FRONTEND_TOSS_CLIENT_KEY`를 검사해 통과한 값만 `__TOSS_CLIENT_KEY__`로 넣는다. 아니면 null을 넣고 변수 이름과 이유만 경고하며, 화면은 링크를 숨기고 후원 화면에 사용할 수 없음을 보인다. 승인 결과 화면은 승인하지 않고 조회와 취소만 한다(2.4).
- `scripts/checkDist.ts`가 빌드 결과의 시크릿 키 형식 값을 찾으면 파일 이름만 출력하고 빌드를 실패시킨다. `dist`에 쓴 뒤의 검사라 제공 중인 `dist`의 공개는 막지 못한다. 실기기 재빌드 절차는 [media-protocol 5.1.2](../../streaming/media-protocol.md#512-화면-다시-빌드), 배포 단계의 교체 방식은 [FE-U01](../decisions.md#2-미결)이다.
- 테스트에는 개발자의 `.env`와 관계없이 키를 넣지 않는다.

### 2.4 승인 결과

- `paymentReturn.ts`: 성공 주소의 값을 결제 정보·없음·불일치로 나누고, 새로고침 뒤에도 남길 두 표시(`accepted`·`mismatch`, 각각 boolean)를 주문 ID와 함께 `history.state`에 적고 읽는다. `paymentKey`는 넣지 않는다.
- `DonationReturn`은 주소를 지우면서 불일치 표시를 남기고, 결제 정보는 처음 확인한 인증 세대·회원에게만 준다. 다른 회원이 요청하거나 성공 화면을 떠나면 버리고, 승인 결과가 확인되면 화면이 버린다.
- `orderMarkStore.ts`(FE-D220): 같은 표시를 `sessionStorage` `yhs.donation.orderMarks`에 `{ 주문 ID: { memberId, accepted, mismatch } }`로 둔다. 저장할 때 넘긴 표시만 바꾸고, 화면(`useOrderMarks`)은 두 곳의 표시를 각각 합쳐 읽는다(FE-D221). 회원이 정해질 때마다 `DonationMarkOwner`(`AppProviders`)가 이전 회원의 표시를 지운다. Google 로그인은 `/app`으로 돌아와 결과 화면을 거치지 않을 수 있어 앱 전체에 둔다. 읽기·쓰기 실패나 깨진 값은 표시가 없는 것으로 본다.
- `confirmSession.ts`: React 밖의 상태 기계다. 구독하면 승인(값이 있을 때)이나 조회를 시작하고, 구독이 끝나면 예약한 조회와 늦은 응답을 버린다. 승인과 조회를 합쳐 요청은 한 번에 하나다. 클라이언트 키가 없으면(`canConfirm` 거짓) 받은 값을 바로 버리고 조회로 시작한다([FE-D222](decisions.md#1-확정-결정)).
- 승인 실패(`classifyConfirmFailure`): 금액·`paymentKey` 불일치와 입력 형식 400은 불일치, 거절·승인 불가 409는 조회, 401(인증 갱신 최종 실패)은 자동 조회 없이 "다시 확인", 나머지는 결과 불명으로 조회한다.
- 조회 실패(`classifyCheckFailure`): 네트워크·타임아웃·5xx만 자동 조회를 계속한다. 형식이 틀린 응답이나 그 밖의 4xx는 처리 중을 유지한 채 자동 조회를 끝낸다.
- 자동 조회 3분은 처리 중을 처음 확인한 시각부터 벽시계로 잰다. 새로고침하면 새로 잰다. 숨은 동안에는 3분이 지나도 끝내지 않고, 돌아올 때 한 번 조회한 뒤 끝낸다.
- 불일치 화면은 끝난 주문이어도 "다시 후원하기"를 보이지 않는다. REFUNDED는 결제가 취소됐다고만 안내한다.
- 한계: 표시는 탭별이라 새 탭에 주소를 직접 열면 없다. 202를 받기 전에 새로고침하거나 로그인이 만료돼도 없다. 이때 PENDING이면 이어서 결제할 수 있지만 같은 주문만 쓴다. 불일치 표시가 있는 탭에서는 같은 주문의 올바른 성공 주소를 열어도 승인하지 않는다.

### 2.5 후원 내역·합계

- `publicDonationApi.ts`: 목록·합계를 인증과 무관한 요청(`authScope: none`)으로 조회하고 응답 형식을 검사한다. `hasNext`와 `nextCursor`가 맞지 않으면 형식 오류다.
- `donationQueries.ts`: Key는 `['donation', 'list' | 'summary', 방송 ID]`다. 목록은 펼친 페이지를 한 캐시에 순서대로 둔다.
- `usePublicDonations.ts`: 조회 시점을 정한다. 목록과 합계가 같은 진행 규칙(`useFetchState`)을 따로 하나씩 가진다. 화면은 캐시를 구독만 하므로(`enabled: false`) 자동 조회가 없다.
  - 갱신은 `queryClient.infiniteQuery`의 `pages: 1`이다. 펼친 수와 관계없이 첫 페이지만 요청하고 성공했을 때만 캐시를 그 한 페이지로 바꾼다(5.108.6 기준).
  - "더 보기" 중에 새로고침이나 완료 신호가 오면 그 요청을 취소하고 바로 첫 페이지를 조회한다. 첫 조회·갱신 중의 신호는 끝난 뒤 한 번으로 합치고, 그때의 새로고침 클릭은 무시한다.
  - 다시 들어오면 캐시가 남아 있어도 첫 응답 전에는 보이지 않는다.
- `donationSignal.ts`: 채널 `yhs-donation`에 `{ broadcastId }`만 보낸다. `confirmSession`이 COMPLETED를 화면에 반영한 뒤 `DonationConfirm`이 발행한다. 채널이 없거나 생성·발행·닫기가 실패해도 예외를 밖으로 내지 않아 완료 화면은 그대로다.
- 실패 안내: 갱신 실패 안내는 다음 갱신이 성공할 때까지 남는다. "더 보기" 실패는 목록 아래에 따로 보이고 같은 버튼으로 다시 시도한다.
- 한계: 신호는 같은 브라우저 안에서만 간다. 다른 시청자는 새로고침해야 새 후원을 본다. 완료 화면을 새로고침하면 신호가 다시 가지만 재조회할 뿐이다.

## 3. 공개 API

- 해당 없음. 다른 feature가 쓰지 않아 `index.ts`를 두지 않는다.

## 4. 다른 모듈 의존

- feature: `auth`(인증 상태·회원 ID), `broadcast`(상태 타입). 화면은 `broadcast`의 상세 Query를 쓴다. 후원 영역은 `broadcast`의 방송 없음 판정(`isBroadcastNotFound`)과 시각 형식을 쓴다.
- 외부: `@tosspayments/tosspayments-sdk` 2.11.0(정확한 버전). 실행 중 `https://js.tosspayments.com`에서 스크립트를 받는다.

## 5. 데이터 모델

- 공개 후원 목록·합계는 Query 캐시에만 있다(2.5).
- 주문·`clientRequestId`·입력·`paymentKey`는 화면 메모리에만 있다. `history.state`에는 주문 ID와 표시만, `sessionStorage`에는 여기에 회원 번호를 더해 둔다(2.4).
