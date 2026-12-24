# frontend/donation — regression-log

FE donation 모듈에서 실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 날짜 | 대상 | 명령 | 결과 |
| --- | --- | --- | --- |
| 2026-12-24 | DN-FE-01(Issue #246, 미커밋 작업 트리, 기준 main 0b307aa) | `npx vitest run` | 통과: 132개 파일, 2,734건(코드 리뷰 반영과 결제 잠금 확인 테스트 추가 뒤). 실측 서버를 함께 띄운 1회는 `eslintBoundaries` 1건이 5초를 넘겨 실패했고, 서버를 끈 뒤 전체 통과 |
| 2026-12-24 | 〃 | `npm run lint`, `npx tsc -b --noEmit` | 통과 |
| 2026-12-24 | 〃 빌드(키 없음·잘못 넣은 가짜 시크릿 키·가짜 클라이언트 키) | `npm run build` | 세 경우 모두 성공. 잘못 넣은 값은 로그와 번들에 없음, 올바른 형식만 번들에 있음 |
| 2026-12-24 | 〃 가짜 시크릿 키를 넣은 `dist` | `node scripts/checkDist.ts` | 의도대로 실패(종료 코드 1) |
| 2026-12-24 | 〃 실제 Toss 결제위젯(문서 예제용 테스트 키, 로컬 Backend, Chromium 1254, 퀵계좌이체) | Playwright 스크립트(저장소 밖) | 아래 "Toss 실측" |
| 2026-12-24 | 〃 결함 주입: 복원된 화면의 이전 결제를 구분하는 실행 번호 비교를 제거 | `npx vitest run src/app/pages/DonationPage.test.tsx` | 의도대로 실패(82건 중 2건), 되돌린 뒤 통과 |
| 2026-12-24 | 〃 의존성 추가 `@tosspayments/tosspayments-sdk` 2.11.0 | `npm view`, `npm audit`, lockfile diff | 아래 "의존성" |
| 2026-12-24 | 〃 CodeRabbit 리뷰 반영(기준 커밋 cd9c614, 자동 취소 제거·폼 오류 요약) | `npx vitest run`, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 통과: 132개 파일, 2,722건. 바꾼 테스트는 제품 코드를 고치기 전에 의도대로 실패했다 |
| 2026-12-24 | 〃 결함 주입: 이전 실패 화면을 다시 열 때 자동 취소 실행 | `npx vitest run src/app/pages/DonationPage.test.tsx` | 의도대로 재방문 테스트 실패, 되돌린 뒤 통과 |
| — | 〃 실기기 재빌드 절차([media-protocol 5.1.2](../../streaming/media-protocol.md#512-화면-다시-빌드)) 실행 | 수동 | 미실행(문서만) |
| — | 〃 실기기, 퀵계좌이체 외 수단의 취소, `PAY_PROCESS_ABORTED`·`REJECT_CARD_COMPANY` 실제 발생 | 수동 | 미실행 |

### Toss 실측 (2026-12-24)

- 창: 비로그인으로 링크를 누르면 창이 하나만 열리고 `window.opener`는 null. 로그인하면 후원 화면으로 돌아온다. PC 결제 오버레이는 650×650이라 폭 480에서는 양옆이 잘려 닫기 화살표가 보이지 않았다. 720×800으로 바꿔 전부 보이는 것을 확인했다.
- PC(화면 안 오버레이): 닫으면 SDK 오류 `USER_CANCEL`(주문 ID 없음). 같은 `orderId`로 다시 요청하면 결제창이 다시 열리고, 인증을 마치면 성공 URL로 이동한다. 성공 화면 주소에서 `paymentKey`가 지워진다.
- 모바일 크기(Pixel 7 에뮬레이션, 전체 화면 이동): 결제창의 뒤로 화살표를 누르면 실패 URL `code=PAY_PROCESS_CANCELED`(주문 ID 없음)로 오고 포기 보고가 1회 나가 CANCELED가 된다. 이 자동 보고는 실측 뒤 없앴다([FE-D214](decisions.md#1-확정-결정)). 브라우저 뒤로 가기는 빈 폼으로 돌아오고 보고하지 않는다.
- 카드사를 고르지 않으면 `NEED_CARD_PAYMENT_DETAIL`. 안내 문구를 추가했다.
- 실패 화면에서 "이어서 결제하기"로 같은 주문의 위젯을 다시 여는 경로는 실측 뒤에 추가해 SDK 대역으로만 확인했다(실제 Toss 미실행). DN-FE-04 수동 회귀에서 확인한다([FE-T118](test-spec.md#1-요구사항과-합격-기준)).

### 의존성 (2026-12-24, [FE-D008](../decisions.md#1-확정-결정)·[FE-D204](../decisions.md#1-확정-결정))

- `@tosspayments/tosspayments-sdk` 2.11.0(MIT): 2026-12-10 03:00(UTC) 공개, 2026-12-24 21:46(KST) 설치로 14일이 지났다. 결제위젯 V2 공식 패키지의 최신 버전이라 골랐다([FE-D209](decisions.md#1-확정-결정)).
- lockfile에는 이 패키지 하나만 추가됐다. 전이·peer 의존성과 설치 스크립트가 없다.
- `npm audit`에 이 패키지의 권고는 없다. 기존 `axios` moderate 1건은 이번 변경과 무관해 고치지 않았다.
