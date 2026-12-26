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
| 2026-12-25 | DN-FE-02(Issue #250, 미커밋 작업 트리, 기준 main 4e410d7) | `npx vitest run` | 통과: 135개 파일, 2,838건 |
| 2026-12-25 | 〃 | `npx tsc -b --noEmit`, `npm run lint`, `npm run build`(클라이언트 키 없음) | 통과 |
| 2026-12-25 | 〃 결함 주입 11종(202 뒤 PENDING, 불일치 PENDING, 중복 승인, 조회 겹침, 3분 초기화, 인증 실패 뒤 조회, 떠난 뒤 결과, 표시 정리, 주소·`history.state`의 `paymentKey`) | `npx vitest run`(승인 결과 테스트 2개 파일) | 10종은 의도대로 실패. 재승인의 진행 중 검사 하나만 뺀 것은 화면 상태 검사가 막아 통과했고, 둘 다 빼면 실패. 되돌린 뒤 통과 |
| 2026-12-25 | 〃 코드 리뷰 반영(숨은 탭의 3분 판정, 로그인 확인 전 불일치 표시, 조회 실패 때 불일치 안내, 떠난 뒤 응답) | `npx vitest run`, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 통과: 135개 파일, 2,842건 |
| 2026-12-25 | 〃 재로그인 뒤 주문 표시(FE-D220) | `npx vitest run` 2회, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 1회차 2,860건 중 1건 실패: `src/test/eslintBoundaries.test.ts`의 "shared → features"가 5초 제한 초과(6.6초). 단독 3회 통과(약 1초). 2회차 통과: 136개 파일, 2,860건. 나머지 명령 통과. 이전 작업에도 있던 간헐 실패이고 원인은 미확정이다. 사용자 결정으로 이번 수정 범위에서 제외했다 |
| 2026-12-25 | 〃 결함 주입 6종(회원 확인, 다른 회원 표시, 로그인 전 불일치 저장, 저장소·`history.state` 읽기, 최종 상태 정리) | `npx vitest run`(표시 저장·승인 결과 화면 테스트 2개 파일) | 모두 의도대로 실패, 되돌린 뒤 통과 |
| 2026-12-25 | 〃 Toss 테스트 키로 실제 승인 완료 확인(로컬 Backend, 카카오페이, 10,000원) | 수동 | 통과. 아래 "Toss 승인 실측" |
| 2026-12-25 | 〃 실측 뒤 최종 검증 | `npx vitest run`, `npx vitest run --maxWorkers=4`, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 1회차 2,861건 중 2건 실패: `eslintBoundaries.test.ts`의 "shared → features"(6.1초), `SignupForm.test.tsx`의 유출 비밀번호 오류 요약(5.0초)이 5초 제한 초과. 두 파일만 실행하면 96건 통과. 작업자 4개로 전체 재실행해 통과: 136개 파일, 2,861건. 나머지 명령 통과. 두 테스트는 이번에 바꾸지 않았고 이전 작업에도 있던 간헐 실패다(원인 미확정) |
| 2026-12-25 | 〃 재리뷰 반영과 FE-D221 결함 주입 8종(표시 합쳐 저장, 실패 화면 이동, `replace`, 최종 상태에서 불일치 유지, 겹칠 때 처리 중 조회, `history.state`·저장소 읽기, 막힌 `paymentKey` 폐기) | `npx vitest run`(표시·세션·승인 결과 화면 테스트 4개 파일) | 모두 의도대로 실패, 되돌린 뒤 후원 관련 343건 통과 |
| 2026-12-25 | 〃 FE-D221 뒤 전체 검증 | `npx vitest run --maxWorkers=4` 2회, `--maxWorkers=2` 1회, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 작업자 4개에서는 2회 모두 2,877건 중 1건 실패: `eslintBoundaries.test.ts`의 "shared → features"가 5초 제한 초과(18.0초, 5.0초). 이 파일만 실행하면 38건 통과, 작업자 2개로 전체 재실행하면 136개 파일 2,877건 통과. 나머지 명령 통과. 이번에 이 테스트와 ESLint 설정은 바꾸지 않았다(원인 미확정) |
| 2026-12-25 | 〃 CodeRabbit 대응(FE-D222: 클라이언트 키가 없으면 승인하지 않음)의 새 테스트 5건 | `npx vitest run`(세션·승인 결과 화면 테스트 2개 파일) | 수정 전 5건 모두 승인이 먼저 전송돼 실패(기존 74건 통과), 수정 뒤 후원 관련 10개 파일 348건 통과 |
| 2026-12-25 | 〃 main 6c10ae7(DN-BE-04) 반영과 FE-D222 뒤 전체 검증 | `npx vitest run --maxWorkers=2` 2회, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 1회차 2,882건 중 1건 실패: `eslintBoundaries.test.ts`의 "shared → features"가 5초 제한 초과(13.6초). 이 파일만 실행하면 38건 통과, 2회차 통과: 136개 파일, 2,882건. 나머지 명령 통과. 이 테스트와 ESLint 설정은 바꾸지 않았다(원인 미확정). Backend 코드는 main과 같고 Backend 테스트와 실제 Toss 대사는 실행하지 않았다 |
| 2026-12-26 | DN-FE-03(Issue #260, 미커밋 작업 트리, 기준 main bd62d32) | `npx vitest run --maxWorkers=2`, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 통과: 139개 파일, 2,972건. 나머지 명령 통과(클라이언트 키 없는 빌드) |
| 2026-12-26 | 〃 결함 주입 7종(신호 예외 처리, 첫 페이지만 갱신, 신호 합치기, 갱신의 "더 보기" 취소와 요청 취소, "더 보기" 중복 방지, 이전 방문 캐시 숨김) | `npx vitest run`(신호·승인 결과·후원 영역 테스트) | 모두 의도대로 실패, 되돌린 뒤 통과 |
| 2026-12-26 | 〃 코드 리뷰 반영(합계 로딩 안내를 status 영역으로 이동, 취소한 "더 보기"의 늦은 결과 확인 보강) 뒤 전체 검증 | `npx vitest run --maxWorkers=2`, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 통과: 139개 파일, 2,972건. 나머지 명령 통과. 로딩 안내 2건은 수정 전 실패를 확인했고, 늦은 결과를 버리는 검사를 지우면 보강한 테스트가 실패한다 |
| 2026-12-26 | 〃 두 창 사이의 완료 신호와 실제 Backend의 내역·합계 표시 확인([FE-D230](decisions.md#1-확정-결정)) | 수동(Playwright Chromium 스크립트, 로컬 Backend) | 통과. 아래 "후원 내역 실측" |
| 2026-12-26 | 〃 결정 번호 이동(FE-D225~FE-D230, 코드는 주석과 테스트 이름만 변경) 뒤 전체 검증 | `npx vitest run --maxWorkers=2` 2회, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 1회차 2,972건 중 1건 실패(출력을 남기지 않아 어떤 테스트인지 확인하지 못했다). 2회차 통과: 139개 파일, 2,972건. 나머지 명령 통과 |
| 2026-12-26 | 〃 main ef4afd6(DN-BE-07, CH-BE-12) 병합 뒤 전체 검증 | `npx vitest run --maxWorkers=2` 2회, `npx tsc -b --noEmit`, `npm run lint`, `npm run build` | 1회차 3,002건 중 5건 실패: `eslintBoundaries.test.ts`의 "shared → features" 1건과 `SignupForm.test.tsx` 4건이 5초 제한 초과. 두 파일만 실행하면 96건 통과, 2회차 통과: 139개 파일, 3,002건. 나머지 명령 통과. 두 테스트와 회원가입 코드·ESLint 설정은 바꾸지 않았다(원인 미확정. 다른 Java 프로세스가 함께 실행 중이었다). Backend 테스트는 실행하지 않았다 |

### Toss 실측 (2026-12-24)

- 창: 비로그인으로 링크를 누르면 창이 하나만 열리고 `window.opener`는 null. 로그인하면 후원 화면으로 돌아온다. PC 결제 오버레이는 650×650이라 폭 480에서는 양옆이 잘려 닫기 화살표가 보이지 않았다. 720×800으로 바꿔 전부 보이는 것을 확인했다.
- PC(화면 안 오버레이): 닫으면 SDK 오류 `USER_CANCEL`(주문 ID 없음). 같은 `orderId`로 다시 요청하면 결제창이 다시 열리고, 인증을 마치면 성공 URL로 이동한다. 성공 화면 주소에서 `paymentKey`가 지워진다.
- 모바일 크기(Pixel 7 에뮬레이션, 전체 화면 이동): 결제창의 뒤로 화살표를 누르면 실패 URL `code=PAY_PROCESS_CANCELED`(주문 ID 없음)로 오고 포기 보고가 1회 나가 CANCELED가 된다. 이 자동 보고는 실측 뒤 없앴다([FE-D214](decisions.md#1-확정-결정)). 브라우저 뒤로 가기는 빈 폼으로 돌아오고 보고하지 않는다.
- 카드사를 고르지 않으면 `NEED_CARD_PAYMENT_DETAIL`. 안내 문구를 추가했다.
- 실패 화면에서 "이어서 결제하기"로 같은 주문의 위젯을 다시 여는 경로는 실측 뒤에 추가해 SDK 대역으로만 확인했다(실제 Toss 미실행). DN-FE-04 수동 회귀에서 확인한다([FE-T118](test-spec.md#1-요구사항과-합격-기준)).

### Toss 승인 실측 (2026-12-25)

- 카카오페이 테스트 결제를 인증하자 완료 화면에 금액·메시지·창을 닫아도 된다는 안내가 나왔다. 서버는 주문 1건 `COMPLETED`, 후원 1건이다.
- 성공 화면 주소에 `paymentKey`가 없다. 새로고침해도 완료 화면이 유지되고 주문·후원은 1건 그대로다.
- 뒤로 가면 결제 화면으로 돌아가지만 결제창은 진행되지 않고, 닫으면 카카오페이 결제창이 "이미 종료된 세션입니다."라고 안내한다. 주문·후원은 늘지 않았다.
- 실행 로그에 테스트 키와 `paymentKey`가 없다.
- 확인하지 못한 것: 실제 202(처리 중)·거절·재로그인, Google 로그인, 카카오페이 외 수단. 자동 테스트로만 확인했다.

### 후원 내역 실측 (2026-12-26)

- 환경: 로컬에서만 접근하는 전용 PostgreSQL·Redis·Mailpit 컨테이너와 Backend, 빌드한 Frontend(가짜 클라이언트 키). 방송 2개와 후원은 SQL로 넣었다.
- 비로그인: 최신 20건과 "합계 325,000원 · 25건"이 보이고, "후원 더 보기"로 25건이 되면 버튼이 사라진다. `<b>` 메시지는 글자 그대로 보이고, 메시지가 없는 후원은 메시지 칸이 없다.
- 완료 신호: 25건을 모두 펼친 뒤 7,000원 후원 1건을 SQL로 추가했다. 3초 동안 재조회가 없었다. 후원 링크로 연 창(`window.opener` null)을 그 주문의 결과 화면으로 옮기자 방송 화면이 새로고침 없이 "합계 332,000원 · 26건"과 최신 20건으로 바뀌고 "후원 더 보기"가 다시 나왔다. 요청은 목록(커서 없음) 1회와 합계 1회였다. 다시 더 보면 새 커서로 26건이 되고 중복이 없다.
- 다른 방송을 연 창은 목록·합계를 다시 요청하지 않았다.
- 폭 320·1280px에서 50자 닉네임과 300자 메시지가 넘치지 않고 줄바꿈된다.
- 확인하지 못한 것: 실제 Toss 결제·승인부터 이어지는 갱신(주문을 SQL로 완료 상태로 만들어 승인 요청이 없었다). DN-FE-04에서 확인한다([FE-T118](test-spec.md#1-요구사항과-합격-기준)). Chromium 외 브라우저와 실기기는 미실행.

### 의존성 (2026-12-24, [FE-D008](../decisions.md#1-확정-결정)·[FE-D204](../decisions.md#1-확정-결정))

- `@tosspayments/tosspayments-sdk` 2.11.0(MIT): 2026-12-10 03:00(UTC) 공개, 2026-12-24 21:46(KST) 설치로 14일이 지났다. 결제위젯 V2 공식 패키지의 최신 버전이라 골랐다([FE-D209](decisions.md#1-확정-결정)).
- lockfile에는 이 패키지 하나만 추가됐다. 전이·peer 의존성과 설치 스크립트가 없다.
- `npm audit`에 이 패키지의 권고는 없다. 기존 `axios` moderate 1건은 이번 변경과 무관해 고치지 않았다.
