# frontend — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

확정된 설계 요소와 근거 결정이다. 구조는 FE-01 구현 계획(2026-11-26 승인)에서 정했다.

```text
frontend/
  src/main.tsx                 진입점. 운영 인증 어댑터를 조립한다(FE-05부터 실제 어댑터, FE-D045)
  src/app/                     라우터·Provider 조립, 앱 단일 API Client, 화면(pages/), 앱 레이아웃(layout/)
  src/features/auth/           인증 상태·Provider·가드·세대 관리·어댑터
  src/features/profile/        회원 프로필 공유 Context·내 정보 API·닉네임 수정(FE-07)
  src/features/password/       비밀번호 재설정 요청·확정·변경 폼, API·실패 분류·검증·재설정 토큰 읽기(FE-08)
  src/shared/api/              API Client, 오류 정규화, 요청 옵션·URL 검증
  src/test/                    테스트 전용(setup, MSW server, 가안 어댑터, lint 규칙 테스트)
  scripts/                     빌드 검사(모듈 그래프·dist 표지)
```

- 의존 방향은 `app → features → shared`만 허용한다. `axios`는 `src/shared/api`에서만, `src/test`·`msw`는 테스트에서만 import한다.
  ESLint `no-restricted-imports`(상대 경로·Alias 포함)로 막고, 운영 빌드 모듈 그래프 검사가 동적 import까지 막는다.
- `shared/api`는 `AuthBridge` 인터페이스만 알고, `features/auth`가 구현을 붙인다(순환 의존 없음).
- 저장소 루트 `.gitignore`가 `build/`를 제외하므로 빌드 검사 코드는 `frontend/scripts/`에 둔다.

| 구성 요소 | 설계 요지 | 근거 |
| --- | --- | --- |
| 실행 구조 | `frontend/` 독립 SPA, `/api` 상대 경로, 개발 중 Vite proxy | [FE-D002](decisions.md#1-확정-결정) |
| API Client | Axios 기반 공통 Client. 제한된 요청 옵션, `/api/` 경로 검증, Timeout, 오류 정규화, XSRF 자동 처리 비활성 | [FE-D007](decisions.md#1-확정-결정), [FE-D013](decisions.md#1-확정-결정), [FE-D014](decisions.md#1-확정-결정) |
| CSRF 토큰 | 공통 Client가 상태 변경 요청에 `X-XSRF-TOKEN`을 직접 부착, 쿠키가 없으면 `/api/v1/auth/csrf` single-flight 호출, CSRF 403 전용 오류 분류 | [FE-D020](decisions.md#1-확정-결정), [FE-D021](decisions.md#1-확정-결정) |
| 회원가입 화면 | 공개 경로의 가입 화면과 완료 안내 화면. 클라이언트 형식 검증, 서버 오류 필드 표시, 429·503 안내, 비밀번호 표시 토글. 파일·경로 구조는 2장 As-Is | [FE-D022](decisions.md#1-확정-결정)~[FE-D026](decisions.md#1-확정-결정), [FE-D028](decisions.md#1-확정-결정) |
| 스타일 기반 | CSS Modules + 전역 CSS 변수 토큰(`src/styles/tokens.css`), 시스템 라이트·다크 자동. 토큰 값은 아래 표 | [FE-D027](decisions.md#1-확정-결정), [FE-D031](decisions.md#1-확정-결정) |

| 토큰 | 라이트 | 다크 |
| --- | --- | --- |
| `--color-brand` / `--color-on-brand` | `#6D28D9` / `#FFFFFF` | `#A78BFA` / `#1A1033` |
| `--color-bg` / `--color-surface` | `#F7F7FA` / `#FFFFFF` | `#0F0F14` / `#1A1A22` |
| `--color-text` / `--color-text-muted` | `#1A1A22` / `#55556A` | `#EDEDF2` / `#A9A9BC` |
| `--color-border` | `#D4D4DE` | `#3A3A48` |
| `--color-danger` / `--color-danger-bg` | `#B42318` / `#FEF3F2` | `#F97066` / `#2A1414` |
| `--color-warning-bg` | `#FFFAEB` | `#2A2410` |
| `--color-focus` | `#6D28D9` | `#C4B5FD` |
| 간격·모서리·글꼴 | 4·8·12·16·24·32px, 8px, `system-ui, "Apple SD Gothic Neo", "Malgun Gothic", sans-serif` | 같음 |
| 인증 어댑터 | 인터페이스 + 실제 어댑터(운영, FE-05) + 가안 Mock(테스트 전용). 앱 시작 복원은 `/me` → 401이면 Refresh 1회 → `/me` | [FE-D005](decisions.md#1-확정-결정), [FE-D045](decisions.md#1-확정-결정) |
| 인증 상태 | Context + useReducer, Discriminated Union 3가지 상태 + initError, 순수 Reducer. 미인증 사유에 `reauthRequired` 추가(sessionStorage 비민감 표시로 탭 안에서 유지). 로그인 성공은 `LOGIN_SUCCEEDED`(세대+1, sessionScope 같은 세대). principal은 `memberId`·`role`(같은 회원의 새 세션·role 변경은 세대 유지) | [FE-D009](decisions.md#1-확정-결정), [FE-D034](decisions.md#1-확정-결정), [FE-D049](decisions.md#1-확정-결정), [FE-D050](decisions.md#1-확정-결정) |
| 탭 간 조정·동기화 (FE-05) | 인증 쿠키를 바꾸는 요청(`/me`·Refresh·로그아웃·OTP 확인)의 Web Locks 공통 잠금(보유 25초·대기 30초, 미지원 환경은 Refresh 없음) + 같은 탭 single-flight. BroadcastChannel 로그아웃·로그인 알림, 탭 재활성화 `/me` 확인(최소 60초) | [FE-D046](decisions.md#1-확정-결정), [FE-D051](decisions.md#1-확정-결정) |
| 만료 대응·로그아웃 (FE-05) | session 범위 401 → Refresh 1회 → GET만 1회 재요청, 실패 유형별 처리, Refresh 결과 불명은 재호출 없이 `/me`로만 확인. 로그아웃 버튼(204일 때만 미인증, FE-07부터 앱 레이아웃 Header에만 둠). 인증된 사용자의 `/signup`·`/signup/complete`는 `/app`으로 | [FE-D047](decisions.md#1-확정-결정), [FE-D048](decisions.md#1-확정-결정), [FE-D052](decisions.md#1-확정-결정), [FE-D053](decisions.md#1-확정-결정) |
| 앱 레이아웃·내 정보 (FE-07) | 인증 필요 영역에만 앱 레이아웃(Header: 서비스 이름·내 정보·닉네임·로그아웃), `/app` 홈, `/app/me` 내 정보 화면(계정 유형별 표시·닉네임 인라인 수정). 회원 프로필은 앱 레이아웃 범위 공유 Context(`session` 범위 GET, PATCH 응답으로 갱신, 메모리만), 응답 반영·렌더링 두 시점의 세대·`memberId` 검사. 다른 탭 변경은 실시간으로 맞추지 않음(한계) | [FE-D055](decisions.md#1-확정-결정)~[FE-D058](decisions.md#1-확정-결정) |
| 모든 기기 로그아웃 (FE-10) | `/app/me` 계정 관리 영역(LOCAL·GOOGLE 공통)에서 화면 안 확인(초기 포커스 `취소`) 뒤 revoke-all(`session` 범위·쿠키 잠금). 204면 로그아웃과 같은 전환(`signedOutAll`)·`/login`, 실패는 재시도·결과 불명으로 나눠 인증 유지, 재시도는 같은 세대·회원일 때만 | [FE-D075](decisions.md#1-확정-결정)~[FE-D078](decisions.md#1-확정-결정) |
| 비밀번호 변경·재설정 (FE-08) | 공개 `/password-reset/request`(로그인 화면 링크, 202 같은 안내)·`/password-reset`(fragment 토큰을 메모리에만 두고 주소에서 제거, 유지·폐기 기준, 성공 뒤 `/login`, 인증 상태 불변), 인증 필요 `/app/me/password`(LOCAL만 링크, GOOGLE 안내, 성공 뒤 `/app/me`). 새 비밀번호·확인 칸과 가입 검증 재사용, 현재 비밀번호 10~30자, 결과 불명 구분, 429 메모리 대기. 변경 PUT만 `session` 범위·쿠키 잠금 | [FE-D063](decisions.md#1-확정-결정)~[FE-D070](decisions.md#1-확정-결정) |
| 공개 방송 목록 (BC-FE-01) | 공개 `/broadcasts`(인증 초기화를 기다리지 않음, 첫 화면·로그인 뒤 홈·앱 Header 링크). URL 쿼리(`keyword`, 1부터 `page`)가 조회 조건의 원본, 제출할 때 검색, 이동은 push·정규화는 replace. 상태 배지 글자·제목·닉네임·시작 시각, 수동 새로고침. 검색어는 Java strip 기준 검사, `none` 범위, 자동 재시도 없음, 늦은 응답 무시. 조회 중에는 마지막 성공 목록을 busy로 유지, 끝 버튼은 `aria-disabled`, 오류 때 포커스 이동 | [FE-D093](decisions.md#1-확정-결정)~[FE-D096](decisions.md#1-확정-결정), [FE-D098](decisions.md#1-확정-결정) |
| 로그인·OTP 화면 (FE-04) | `/login`: 빈 값만 검사하는 로그인 폼, Google 시작 버튼, `?error=` 고정 문구 안내. `/login/otp`: 화면 지역 상태(만료 시각·재발송 대기), 입력 칸 하나·문자열 OTP, 확인·재발송, 코드별 오류 처리, 성공 뒤 `from` 또는 `/app` | [FE-D035](decisions.md#1-확정-결정)~[FE-D038](decisions.md#1-확정-결정) |
| 로컬 E2E (FE-04, 실행 기록은 regression-log) | Playwright(Chromium, CI 제외), `infrastructure/docker/e2e/compose.yml`(`yhs-e2e`), Mailpit API로 OTP 확인, `down -v` 초기화 | [FE-D039](decisions.md#1-확정-결정) |
| 401·오류 처리 | 요청별 인증 영향 범위 필수 지정, 인증 세대·초기화 요청 ID, 선택적 취소, 단계별 세대 비교(이미 전달된 요청·Set-Cookie는 취소 불가) | [FE-D010](decisions.md#1-확정-결정), [FE-D011](decisions.md#1-확정-결정), [FE-D050](decisions.md#1-확정-결정) |
| 라우팅 | React Router v7 data 모드, 공개·인증 필요 레이아웃, Auth Guard, 라우팅 오류 전용 `errorElement` | [FE-D012](decisions.md#1-확정-결정) |

## 2. As-Is

2026-11-29, 브랜치 `feature/45-frontend-password`(기준 main 0efb8a4) 작업 트리(커밋 전) 기준. FE-01(#14) 이후 FE-03(#23)에서 바뀐 것은
CSRF 부착·오류 분류·회원가입 화면·스타일 기반이고, FE-04(#26)에서 바뀐 것은 로그인 성공 전환·로그인·OTP 화면·공용 마감 대기·로컬 E2E다.
FE-05(#35)에서 바뀐 것은 실제 인증 어댑터·인증 복원·자동 복구·공통 인증 잠금·탭 간 알림·재인증 필요·로그아웃·가입 화면 리다이렉트다.
FE-07(#40)에서 바뀐 것은 앱 레이아웃·내 정보 화면·공유 회원 프로필·화면 요청의 세션 종료 보고(`reportSessionEnd`)·화면 요청의 인증 쿠키 잠금(FE-D061)이다.
FE-08(#45)에서 바뀐 것은 비밀번호 재설정 요청·확정 화면과 비밀번호 변경 화면, 로그인·내 정보 화면의 진입 링크와 성공 안내다.
FE-09(#50, 브랜치 `feature/50-frontend-auth-verification`, 기준 main 005b1d1, 커밋 전 작업 트리)에서 바뀐 것은 E2E 지원(가짜 OIDC 공급자·Google E2E·
globalSetup 확인)과 E2E CI 단계뿐이고 앱 소스(`src`)는 바뀌지 않았다.
FE-10(#55, 브랜치 `feature/55-frontend-logout-all`, 기준 main fc0c25d, 커밋 전 작업 트리)에서 바뀐 것은 모든 기기 로그아웃(내 정보 화면의 영역·revoke-all
요청·결과 분류·성공 전환 `completeSignOutAll`·미인증 사유 `signedOutAll`)과 E2E-14다.
FE-13(#60, 브랜치 `feature/60-frontend-expected-member-id`, 기준 main db5cdf4, 커밋 전 작업 트리)에서 바뀐 것은 모든 기기 로그아웃 요청 본문의
`expectedMemberId`, 409 불일치의 재인증 필요 처리, 화면 주체 확인과 E2E-14 본문 단언이다.
FE-11(#63, 브랜치 `feature/63-frontend-withdrawal`, 기준 main 87525be, 커밋 전 작업 트리)에서 바뀐 것은 회원 탈퇴 화면(`/app/me/withdrawal`, 새
`features/withdrawal`), 미인증 사유 `withdrawn`과 그 가드 이동, 내 정보 화면의 탈퇴 링크, E2E-15다.
BC-FE-01(#73, 브랜치 `feature/73-broadcast-public-list-fe`, 기준 main 623a375, 커밋 전 작업 트리)에서 바뀐 것은 공개 방송 목록(`/broadcasts`, 새
`features/broadcast`)과 첫 화면·로그인 뒤 홈·앱 Header의 진입 링크다.

- 빌드: Vite 8.3.8 + TypeScript 6.0.3, React 19.3.1, React Router 7.18.5(data 모드), Axios 1.21.1. 의존성 버전·선정 근거는
  [regression-log.md](regression-log.md). Node `^24.15.0`(`engines`), `.nvmrc` 24.
- 개발 서버: 5173 `strictPort`, `/api` proxy 대상은 저장소 루트 `.env`의 `FRONTEND_API_PROXY_TARGET`(없으면 `http://localhost:8080`,
  예시는 루트 `.env.example`). `VITE_` 변수는 쓰지 않는다.
- 스크립트: `lint`(ESLint), `typecheck`(`tsc -b --noEmit`: app·test·node·e2e 4개 tsconfig), `test`(Vitest, jsdom, `src/**`·`scripts/**`·`e2e/support/**`의
  `*.test.ts`), `build`(`tsc -b` → `vite build` → `node scripts/checkDist.ts`), `e2e`·`e2e:smoke`(Playwright. CI는 `.github/workflows/e2e-ci.yml`이
  `e2e`에 `--grep-invert @slow`(PR) 또는 인자 없이(main push·수동) 실행, [FE-D044](decisions.md#1-확정-결정)).
- E2E([FE-D039](decisions.md#1-확정-결정), [FE-D040](decisions.md#1-확정-결정), CI [FE-D044](decisions.md#1-확정-결정)): `@playwright/test` 1.65.0(devDependency), `playwright.config.ts`
  (Chromium 하나, `testMatch` `**/*.spec.ts`, workers 1, 재시도 0, timeout 30초, webServer 없음, `baseURL`은 `E2E_BASE_URL`, 실패한 테스트만 trace·스크린샷을 OS 임시 폴더
  `yhs-e2e/test-results`에, 리포터 `list`), `e2e/globalSetup.ts`(Frontend `/`·프록시 경유 `/api/v1/auth/csrf` 204·Mailpit `/api/v1/info`·가짜 OIDC 공급자 `/healthz` 확인, Backend Google 시작
  `GET /api/v1/auth/oauth2/authorization/google`(이동하지 않음)의 302 Location이 `{E2E_OIDC_STUB_URL}/authorize?`로 시작하는지 확인(Location은 출력하지 않음),
  요청마다 5초 제한, 아니면 이유를 밝히고 중단, [FE-D071](decisions.md#1-확정-결정) (4)·(5)),
  `e2e/support/env.ts`(기본값 없는 `E2E_BASE_URL`·`E2E_MAILPIT_URL`·`E2E_OIDC_STUB_URL`), `accounts.ts`(테스트마다 `/csrf` → `POST /signup`으로 새 계정, 쿠키·헤더 직접 전송),
  `mailpit.ts`(수신자 검색 → 요청 전 ID 목록에 없던 메일 1통만 읽고 `로그인 인증 번호: NNNN` 줄에서 추출, 15초 폴링), `login.spec.ts`(E2E-01~03, E2E-03은 `@slow`. 단언 실패 출력에 OTP·쿠키 값이 찍히지 않게
  쿠키는 속성만, 입력은 길이만, 두 OTP는 같음 여부만 비교), `hibpStub.ts`(CI용 HIBP range API 스텁, Node 내장 `http`, 127.0.0.1, 통계 파일, FE-T040),
  `oidcStub.ts`(가짜 OIDC 공급자, Node 내장 `http`·`crypto`, 127.0.0.1, `OIDC_STUB_*` 기본값 없음, `/authorize`·`/authorize/decision`·`/token`·`/jwks`·`/healthz`,
  메모리 RSA 키·RS256 ID Token, 1회용 요청 ID·code, 횟수만 담는 통계 파일, FE-T071), `google.spec.ts`(E2E-12·13, `@google`, 실제 Google 호스트 요청을
  context route로 중단·0건 단언, E2E-13은 `browser.newContext()` 2개로 격리, 콜백 302 Location은 경로·쿼리만 비교).
  ESLint는 e2e가 앱 소스(`src`)를 import하지 못하게 막는다. 서버 묶음은 `infrastructure/docker/e2e/compose.yml`(프로젝트 `yhs-e2e`, postgres·redis·mailpit
  고정 태그, `127.0.0.1` 15432·16379·11025·18025, 볼륨 선언 없음 — postgres·redis 이미지가 익명 볼륨을 선언해 초기화는 `down -v`, 비밀번호 `${E2E_POSTGRES_PASSWORD:?}`,
  healthcheck 2초 간격).
- E2E CI: `.github/workflows/e2e-ci.yml`(Gate `e2e-ci`, 처음에는 필수 체크 아님 [FE-U12](decisions.md#2-미결)). 구성·판정·로그·Cleanup의 원본은
  [fe06-e2e-ci.md](../testing/fe06-e2e-ci.md) 2~3장이다. GitHub 실행 기록은 같은 문서 6장이다. FE-09에서 더한 단계: `Start OIDC stub`(18098),
  `Block real Google OAuth hosts`(`/etc/hosts` loopback 고정 + `getent ahosts` 확인), `Check OIDC endpoint settings`(`.github/ci/oidc_env_check.py`, Endpoint별 완전 일치, `SPRING_APPLICATION_JSON`·JVM 옵션의 oauth 덮어쓰기 금지),
  `Verify OIDC stub calls`(`.github/ci/oidc_stub_check.py`), HIBP 최소 호출은 `e2e_report.py`의 `hibp_min_ok`(`@google` 제외), loopback 점검 포트 18098 추가(기준 FE-T072).
- API Client(`src/shared/api/apiClient.ts`): `createApiClient()`가 Axios 인스턴스를 감싼다. 인스턴스 보안 기본값 `AXIOS_SECURITY_DEFAULTS`
  (`baseURL: '/api'`, `allowAbsoluteUrls: false`, `withXSRFToken: false`, XSRF 쿠키·헤더 이름 빈 값, `withCredentials: false`, XHR 어댑터),
  `clarifyTimeoutError`. 요청 옵션은 `ApiRequest`(method·path·authScope 필수, timeoutMs·signal·data·params)뿐이다. 경로 검증
  `toApiPath`, Timeout 검증 `resolveTimeoutMs`(기본 10000ms, 1~60000 정수), 오류 `ApiError.failure`(`http`(+ `retryAfterSeconds`)·`invalid-response`·
  `network`·`timeout`·`csrf-unavailable`·`canceled`), `parseRetryAfterSeconds`(1 이상 안전 정수 초만), 응답 형식 검증은 선택 인자 `parse(data, status)`(응답 상태 코드도 받음, 동기·비동기, 실패는 `invalid-response`이되 세대가 바뀌었으면 `canceled`, 파싱 뒤 세대를 다시 확인).
  ProblemDetail 판별은 `Content-Type`의 미디어 타입(매개변수 앞)이 정확히 `application/problem+json`일 때만. session 요청은 시작 세대를 기억해 세대가 바뀌면 결과를
  `canceled`로 버린다. session 요청이 401 `AUTH_UNAUTHENTICATED`를 받으면 `AuthBridge.recoverSession(세대)`를 한 번 기다리고(이동 없음), 결과가 `usable`이고 세대가
  같으면 GET만 1회 다시 보낸다(내부 `send(…, retried)`, 재요청의 401은 다시 복구하지 않음). 복구 절차는 공유하되, 그 요청의 기다림은 호출자 signal이 취소되거나 세대가 바뀌면
  바로 `canceled`로 끝난다(`untilAborted`). GET이 아니면 다시 보내지 않고 `session-renewed` 실패로 끝내며,
  `unavailable`이면 원래 401로 끝낸다. `none`·`initialization` 범위는 복구를 요청하지 않는다([FE-D047](decisions.md#1-확정-결정)).
- CSRF(`src/shared/api/csrfToken.ts` + `apiClient.ts`): POST·PUT·PATCH·DELETE이면 `instance.getUri`로 만든 최종 URL을
  `isCsrfTargetAllowed`(같은 출처·`/api/`)로 확인하고(아니면 `ApiRequestError`), `createCsrfTokenSource`의 `obtain`으로 토큰을 받아
  `X-XSRF-TOKEN`을 내부에서 붙인다. `obtain`은 쿠키를 읽고, 없거나 복구가 필요하면 `GET /api/v1/auth/csrf`를 single-flight로 호출한다
  (개별 signal 취소는 그 요청만 빠짐, 끝나면 공유 Promise를 비움, 발급 뒤 쿠키가 없으면 `csrf-unavailable`). 기다린 뒤 세대를 다시 확인한다.
  복구 요구는 번호로 센다: 403 `AUTH_CSRF_INVALID`를 받으면 `markInvalid(보낸 토큰)`이 번호를 올리고(쿠키가 이미 다른 값이면 무시),
  발급은 시작할 때 번호를 기억해 성공하면 그 번호까지 복구로 본다. 진행 중 발급이 최신 번호를 덮지 못하면 그 발급 뒤에 새 발급을 이어 붙인다.
  실패한 발급은 복구 요구를 남긴다. 세대가 바뀐 응답도 `markInvalid`를 먼저 거친 뒤 `canceled`로 버린다(재전송 없음).
- 오류 표시 분류(`errorPresentation.ts`): forbidden(403, CSRF 제외)·retry-later(503 `AUTH_SESSION_STORE_UNAVAILABLE`)·common(`csrf-unavailable` 포함)·
  caller(`session-renewed` 포함)·csrf-retry(403 `AUTH_CSRF_INVALID`)·silent. `classifyInitFailure`는 `csrf-unavailable`·`session-renewed`를 `unexpected` initError로,
  `AuthInitFailure`(실제 어댑터의 `refresh-unknown`·`lock-timeout`)는 그 initError로 둔다.
- 회원가입(`src/features/signup/`): `signupValidation.ts`(Backend 규칙 재현 범위는 [FE-D031](decisions.md#1-확정-결정), 비밀번호 길이 상수는 [FE-D033](decisions.md#1-확정-결정)(MB-D026), `javaStrip`·
  `normalizeUsername`·필드별 검증, 이메일은 마지막 `@` 기준·local part의 따옴표 조각과 그 안의 백슬래시 이스케이프 허용), `signupApi.ts`(`submitSignup`, 상태 201과 본문을 함께 검사),
  `SignupForm.tsx`(React state, blur·재검사·제출 시 전체, 서버 오류 코드별 고정 문구, 코드별 안내는 계약 상태와 함께(중복 409, 유출 400), CSRF가 아닌 403도 화면에 머물러 공통 배너([FE-D032](decisions.md#1-확정-결정)), 동기 플래그로 제출 1건, 언마운트 시 요청 취소·타이머 정리, 비밀번호 토글은 글자 "표시" 고정·`aria-pressed`·눌림 스타일 `togglePressed`).
  서버 필드 오류는 제출 때 값과 지금 값을 Backend가 판정하는 값(username 소문자, 이메일 strip·소문자, 닉네임 strip, 비밀번호 원문)으로
  비교해 바뀌지 않은 필드에만 붙인다(비밀번호 오류는 아이디에도, 확인 오류는 비밀번호에도 의존, 유출 비밀번호는 비밀번호만). 붙일 오류가 없으면
  `role="status"` 고정 안내만 보인다. 붙인 서버 오류는 의존 필드를 `serverDepsRef`에 함께 기억해, 입력이 그 의존 필드를 바꾸면 지우고,
  클라이언트·서버 오류가 표시됐던 필드는 입력마다 다시 검사한다. 서버 오류가 오면 포커스는 표시 중인 클라이언트 오류와 합친 목록의 첫 필드로 옮긴다. 이벤트 처리는 최신 값·오류 ref(`valuesRef`·`clientErrorsRef`·`serverErrorsRef`) 위에 쌓고,
  오류 변경은 입력·blur·제출·서버 응답 모두 `updateErrors` 한 경로로 한다. 오류 요약은 개수 없는 고정 문구 `role="alert"`이고 실패할 때마다
  새 요소로 다시 알리며, 오류가 0건이 되면 꺼진다(다음 제출 실패까지 다시 켜지지 않음). 429는 마감 시각을 기억하고 공용 `shared/time/deadline.ts`의 `waitUntil`로
  기다리며(FE-04에서 바꿈, 동작 같음), 마감 전에는 버튼과 submit 이벤트를 모두 막는다. 화면은 `src/app/pages/SignupPage.tsx`(성공 시
  `/signup/complete`로 replace, state `{ signupCompleted: true }`)와 `SignupCompletePage.tsx`(state 없으면 `/signup`으로 replace),
  배치는 `AuthLayout.module.css`.
- 공용 마감 대기(`src/shared/time/deadline.ts`, [FE-D040](decisions.md#1-확정-결정) (3)): `deadlineAfter`·`remainingUntil`(Date.now 벽시계),
  `waitUntil(마감, onDone, {tickMs, onTick}?)`(지난 시각은 즉시, `setTimeout` 최대값(2^31-1ms) 이하로 나눠 대기, tick 간격마다 남은 ms, 취소 함수 반환).
  로그인·OTP·회원가입 폼이 쓴다.
- 로그인·OTP 폼 공용(FE-04 S6 리뷰 반영): `src/shared/api/formFailure.ts`(`classifyFormFailure`: 취소·CSRF 403·CSRF 쿠키 실패·전송(network·timeout·형식 오류)·
  429(`Retry-After`)·503·그 밖의 HTTP(403 포함, 권한 없음 화면으로 보내지 않음)), `src/shared/ui/formFeedback.ts`(`useBanner`: 보일 때마다 key를 올려 다시 알림,
  `useRetryBlock`: 429 대기·이벤트 처리의 동기 차단·언마운트 정리), `FormBanner.tsx`(폼 안내와 로그인 화면의 사유·Google 오류 안내가 함께 씀), `commonText.ts`(계정 사용 중지·CSRF 쿠키·429 공통 문구),
  `retryMinutes`(초 → 분 올림)는 `shared/time/deadline.ts`,
  `AuthForm.module.css`(로그인·OTP 공용 폼 스타일). 회원가입 폼은 이 공용 모듈을 쓰지 않는다(리뷰 Q1=a).
- 로그인(`src/features/login/`): `loginApi.ts`(`submitLogin`, 입력 그대로 전송, 200 `OTP_REQUIRED` 계약), `LoginForm.tsx`(빈 값만 막음·첫 빈 필드 포커스,
  401·400 같은 문구, 403 DISABLED 안내, 그 밖의 403·5xx·형식 오류 공통 문구로 화면 유지, 429 `Retry-After` 대기, 503 안내, 입력 유지, 처리 중 1건,
  `ready=false`면 제출 없음, 언마운트 때 요청 취소), `loginText.ts`(고정 문구), `googleLoginError.ts`(6개 코드 고정 문구·그 밖은 일반 문구).
  의존 방향은 login → otp 한쪽이다(`OtpRequired`·`parseOtpRequired`).
- OTP(`src/features/otp/`): `otpApi.ts`(`verifyOtp`는 `features/auth/memberAuthApi`의 `verifyOtpCode`에 맡김: 문자열 code·200 `LoginSuccessResponse` 검사 →
  `LoginPrincipal`(= `AuthPrincipal`, memberId·role). `accessTokenExpiresAt`은 시각 형식만 검사하고 버린다(규칙은 test-spec FE-T031, 시각 파서는 `shared/time/isoInstant.ts`),
  의존 방향은 otp → auth 한쪽,
  `resendOtp` 본문 없음, `parseOtpRequired` 로그인·재발송 공용, 재발송 간격 `RESEND_INTERVAL_SECONDS` 60초), `OtpForm.tsx`(입력 칸 하나·숫자만 4자리·`maxLength` 없음,
  4자리일 때만 확인, 확인·재발송 배타(`pendingRef`), 남은 시간 분:초와 재발송 대기 초를 `useCountdown`으로 1초마다 갱신, 코드별 처리와 다시 시작 사유 `onRestart`,
  확인 429는 확인 버튼만·재발송 429는 재발송 대기로 막음, `onVerified`가 false면 반영 실패 안내·진행 중 해제([FE-D042](decisions.md#1-확정-결정) (1)),
  언마운트 때 요청 취소·타이머 정리, 확인 함수 `verify`를 받으면 그것으로 확인하고 없으면 `verifyOtp`로 직접 보냄), `otpText.ts`(고정 문구, 다시 시작 사유 목록 `OTP_RESTART_REASONS`와 타입·`isOtpRestartReason`).
- 스타일: `src/styles/tokens.css`(1장 토큰 표, `prefers-color-scheme: dark`)를 `main.tsx`에서 불러오고, 화면은 CSS Modules를 쓴다.
  `index.html`에 `color-scheme` meta.
- 인증(`src/features/auth/`): 순수 Reducer `authReducer`, `AuthProvider`(Context + useReducer, 초기화 Deadline 60000ms(FE-05에서 15000ms에서 변경), 요청 ID별
  AbortController, StrictMode에서 이전 초기화 취소, 진행 중인 재시도가 있으면 `retry`를 동기적으로 무시, 초기화가 결과로 끝난 뒤에는
  adapter가 바뀌어도 재초기화하지 않음 — 초기화 중 adapter·deadlineMs가 바뀌면 커밋 시점(layout effect)에 기록한 설정 토큰과 다른 이전 요청의 결과를 버리고
  새 설정으로 다시 시작, Suspense 숨김에도 진행 중 초기화를 유지, [FE-D016](decisions.md#1-확정-결정)), `createSessionScope`(세대·세대별 AbortController·세션 상실 중복 방지, 리스너 1개),
  `classifyInitFailure`, `unavailableAuthAdapter`(네트워크 없음, 항상 미인증), `RequireAuth`, `safeRedirect`, `managePath`(`isManagePath` 세그먼트 경계 판정·`replaceDocument` = `location.replace`,
  [FE-D089](decisions.md#1-확정-결정), #71 작업 트리: `OtpPage` 성공 때 관리 경로면 문서 이동, `LoginPage`는 인증됨일 때만 "관리 화면으로 계속" 버튼, `vite.config.ts` 프록시 `^/manage(?:[/?]|$)`).
  로그인 성공은 Context의 `completeLogin(principal)`이 반영한다([FE-D034](decisions.md#1-확정-결정)): 초기화가 결과로 끝나기 전이면 false,
  아니면 `scope.markAuthenticated(현재 세대)`로 이전 세대 session 요청을 취소한 뒤 Reducer `LOGIN_SUCCEEDED`(`unauthenticated`·`authenticated`에서
  세대 +1, 다른 세대·`initializing`은 무시).
- 인증 생명주기(FE-05, [FE-D045](decisions.md#1-확정-결정)~[FE-D053](decisions.md#1-확정-결정)):
  - 상태: 미인증 사유 `initial`·`sessionLost`·`reauthRequired`·`signedOut`·`signedOutAll`(FE-10)·`withdrawn`(FE-11)·`accountDisabled`. `SESSION_LOST`는 사유를 받고(생략하면 sessionLost) 세대 +1,
    `PRINCIPAL_UPDATED`는 세대 유지(memberId 비교는 Provider). 초기화 결과 미인증도 사유(`reauthRequired`·`accountDisabled`)를
    가질 수 있다. `sessionScope.endSession(세대, 사유)`가 인증 상태에서만 세대를 올리고 리스너에 (세대, 사유)를 알린다(`reportSessionLost`는 sessionLost).
  - `authMarkers.ts`: 재인증 필요 표시(sessionStorage `yhs.auth.reauthRequired`=`1`, 탭별)와 Refresh 진행 중·결과 불명 표시(localStorage
    `yhs.auth.refreshState`=`pending`|`unknown`, 같은 출처 탭 공유). 값은 고정 문자열뿐이다. 읽기 예외·저장소 없음·모르는 값은 모두 "표시 있음", 진행 중 표시를 쓰지
    못하면 Refresh를 보내지 않는다. 결과 불명을 공유 저장소에 쓰지 못하면 그 탭의 메모리로 막고, 썼다면 다른 탭이 지운 것을 따른다. 재인증 필요 표시는 쓰기 실패 때도
    탭 메모리로 유지하지만 새로고침 뒤에는 유지하지 못한다. 한계(FE-D049 (4)): sessionStorage를 **읽을 수 없는** 환경에서는 표시가 늘 "있음"이라
    로그인한 뒤에도 표시를 지울 수 없고, 새로고침할 때마다 자동 복원 없이 다시 로그인해야 하며, 미인증 상태에서 다른 탭 로그인 알림으로 복원하지 않는다.
    localStorage를 읽을 수 없으면 Refresh를 하지 않아 Access 만료 뒤 재인증 필요가 된다.
  - `authLock.ts`: Web Locks 래퍼(`yhs-auth` exclusive, 대기 30초·보유 25초, steal·ifAvailable 미사용). 잠금을 쥔 절차는 `HeldLock`을 넘겨 안쪽 호출이 다시 얻지 않는다.
    결과는 acquired·wait-timeout·aborted·unsupported.
  - `memberAuthApi.ts`: `fetchMe`(initialization 범위), `refreshSession`·`logoutRequest`(204만)·`verifyOtpCode`(none 범위), `revokeAllSessions(client, expectedMemberId)`(FE-10, POST
    `/members/me/sessions/revoke-all`, session 범위·`authCookieLock`, 본문 `{expectedMemberId}`(FE-13), 204만), principal 파서(memberId 양의 안전 정수·role 비지
    않은 문자열, `/me`의 다른 회원 정보는 버림).
  - `refreshCoordinator.ts`: 같은 세대·같은 종류(Refresh 허용 여부)의 확인은 Promise 하나를 공유한다. Refresh를 허용하지 않는 확인은 진행 중인 허용 확인 결과를 써도 되지만,
    Refresh가 필요한 확인은 진행 중인 `/me` 전용 확인을 재사용하지 않고 그것이 끝난 뒤 이어서 실행한다. 잠금 안에서 `/me` → 401이면 결과 불명·진행 중 표시 확인(있으면 재인증 필요) → 진행 중 표시 →
    Refresh → 성공이면 표시 해제, Refresh 응답의 memberId가 기대와 다르면 재인증 필요, 같으면 `/me` → principal. `allowRefresh: false`(로그인 알림 확인)면
    `/me` 401에서 Refresh 없이 일시 장애로 끝난다. Refresh 실패는 `classifyRefreshFailure`가 [FE-D048](decisions.md#1-확정-결정) (4) 분류대로 세션 상실(`sessionLost`, 알림)·
    계정 사용 중지(알림)·일시 장애(표시 해제)·결과 불명(표시 `unknown`)으로 나눈다. 결정에 적히지 않은 응답의 처리: 그 밖 4xx는 일시 장애, 전송 전 실패(`ApiError.beforeSend`·
    요청 검증 실패 `ApiRequestError`)는 일시 장애, 그 밖의 예상 밖 예외는 결과 불명. Refresh 전·성공 뒤 `/me` 실패는
    일시 장애(403 DISABLED만 계정 사용 중지). memberId가 다르면 재인증 필요. 잠금 획득 뒤·Refresh 직전·반환 직전에 세대를 비교한다. Web Locks가 없으면 잠금 없이 `/me`만
    하고 401이면 재인증 필요. 전송 전 실패 구분: 공통 Client가 CSRF 토큰 확보 실패와 전송 전 취소를 `ApiError.beforeSend=true`로 표시하고, 확인 절차는 이를 결과 불명이 아닌
    일시 장애로 본다.
  - `authChannel.ts`: BroadcastChannel `yhs-auth`. 메시지는 `{type, id, sender}`(+세션 상실 `reason`)뿐이고, 자기 탭 메시지 무시·같은 id 한 번(최근 100개)·받은
    메시지를 다시 보내지 않음·형식이 다르면 무시·`close`로 정리. 없으면 아무것도 하지 않는다.
  - `memberAuthAdapter.ts`(+`authInitFailure.ts`): 운영 어댑터. `initialize`는 재인증 필요 표시가 있으면 요청 없이 `reauthRequired`, 아니면 확인 절차 결과를 초기화
    결과로 바꾼다(세션 종료는 미인증+세션 상실 알림, 계정 사용 중지는 `accountDisabled`+알림, 재인증 필요는 표시를 남기고 `reauthRequired`, 결과 불명·잠금 대기 초과는
    `AuthInitFailure`, 그 밖 일시 장애는 원래 `ApiError`). `lifecycle`(attach·check·post·markers·verifyOtp·logout)을 Provider에 준다. OTP 확인·로그아웃은 잠금 안,
    Web Locks가 없으면 잠금 없이 보낸다. 잠금 대기 초과는 요청 없이 `timeout` 실패.
  - `AuthProvider`(lifecycle이 있을 때): 브리지 `recoverSession`이 확인 절차를 돌려 인증 상태에 반영한다(같은 회원이면 principal만 갱신·`usable`, 세션 종료·계정
    사용 중지는 `endSession`+알림, 재인증 필요는 표시+`endSession`, 결과 불명·일시 장애·취소는 상태 유지). 이때 session 요청은 원래 401로 끝나므로, 일시 장애·결과 불명
    원인은 화면까지 전달되지 않는다(FE-07의 내 정보 화면은 조회 실패를 `다시 시도`로, PATCH 401 실패를 일반 저장 실패로 안내한다. 401은 서버가 거부한 것이라 미반영이다). 같은 회원의 role 변경만 `PRINCIPAL_UPDATED`(memberId 다름은 확인 절차가
    재인증 필요로 돌려줌). 채널: 로그아웃 → `signedOut`, 세션 상실 → 그 사유(미인증 탭은 변화 없음), 로그인 → 인증 탭은 `/me`만 확인(재인증 필요 표시와 무관),
    미인증 탭은 재인증 필요 표시가 있으면 무시, 없으면 `/me`만 확인 뒤 `LOGIN_SUCCEEDED`(확인 결과가 쿠키 삭제 확정(`/me` 403)이면 세션 상실 알림을 보내고, 확인 도중
    로그아웃·세션 상실 알림을 받았으면 결과를 버린다 — 미인증 탭은 세대가 오르지 않으므로 알림 번호로 구분. 앱 시작 확인도 같은 번호로, 도중에 알림을 받았으면 늦은 인증 결과 대신 미인증(`initial`)으로 끝낸다. 초기화 중 마지막 종료 알림 뒤에 받은 로그인 알림은 초기 결과가 커밋된 뒤 한 번 처리한다: 인증이면 `/me`로 주체를 맞추고, 미인증이면 위 미인증 탭 규칙대로 `/me`만 확인한다). `visibilitychange`(visible, 마지막 확인 뒤 60초 이상)와
    `pageshow`(persisted)에 인증 상태면 재확인(401이면 Refresh 절차). `logout()`은 진행 중이면 `busy`, 생명주기가 없거나 미인증이면 `failed`, 204면 결과 불명 표시 해제·`endSession(signedOut)`·로그아웃 알림, 실패면 `failed`(상태 유지).
    FE-10에서 204 뒤 전환을 내부 `finishSignOut(세대, 사유)`로 묶어 `logout()`과 `completeSignOutAll(세대)`가 함께 쓴다(`logout()` 동작은 그대로). `completeSignOutAll`은
    인증 상태이고 세대가 같을 때만 결과 불명 표시 해제·`endSession(signedOutAll)`·로그아웃 알림을 하고 true, 요청은 보내지 않는다.
    FE-11에서 `completeSignOutAll(세대, 사유 = 'signedOutAll')`로 사유(`ServerSignOutReason`: `signedOutAll`·`withdrawn`)를 받는다. 알림 종류는 그대로다.
    `completeLogin`은 두 표시를 지우고 로그인 알림을 보낸다. Context에 `logout`·`verifyOtp`(lifecycle이 있을 때만)를 더했다. FE-07에서 `reportSessionEnd(epoch, reason)`을
    더했다: 인증 상태이고 세대가 같을 때만, `accountDisabled`는 `endSession`+결과 불명 표시 해제(FE-D048 (5))+세션 상실 알림, `reauthRequired`는 재인증 표시+`endSession`(알림 없음), 서버 로그아웃 없음. lifecycle이 없는 어댑터(테스트 가안)는
    401이면 FE-04처럼 세션 상실만 한다.
  - `LogoutButton.tsx`(+`logoutText.ts`): 진행 중 비활성·동기 플래그, `signedOut`이면 `/login` replace, `failed`면 `role="alert"` 안내.
    `LogoutAllSection.tsx`(+`logoutAllText.ts`·`logoutAllOutcome.ts`, FE-10): 버튼 → 화면 안 확인 `role="group"`(초기 포커스 `취소`, 취소하면 버튼으로 포커스) →
    `revokeAllSessions`. 동기 플래그로 1건, 처리 중 두 버튼 비활성. 204면 같은 마이크로태스크 흐름에서 `completeSignOutAll(시작 세대)`가 true일 때 `/login`
    replace(잠금을 놓은 뒤 다른 작업이 끼어들지 않음). 실패는 `classifyLogoutAllFailure`: 취소면 `silent`(401 뒤 인증이 끝난 경우 포함), 그 밖의 전송 전 실패(`beforeSend`)는
    상태 코드와 관계없이 `retry`(CSRF 발급 500·503 포함, CodeRabbit CR-1), 전송 뒤에는 `retry`(session-renewed·인증 유지된 401·CSRF 403·세션 저장소 503·
    429·그 밖 4xx)와 `unknown`(network·timeout·예상 밖 2xx·그 밖 503·5xx)이고 `role="alert"` 안내만 한다.
    FE-13([FE-D080](decisions.md#1-확정-결정)): 화면 주체 `owner`(`{epoch, memberId}`, 내 정보 화면의 회원 프로필 주체)를 prop으로 받아 그 memberId를
    `expectedMemberId`로 보낸다. 보낼 때마다(처음·다시 시도) 화면 주체와 현재 인증 주체(세대·memberId)가 다르면 보내지 않고 처음 상태로 돌아간다.
    409 `MEMBER_EXPECTED_MEMBER_MISMATCH`는 `mismatch`로 분류해 `reportSessionEnd(화면 세대, 'reauthRequired')`만 부르고 이동은 가드가 한다(알림·추가 요청 없음).
    회원 불일치의 서버 검증은 member MB-D048(BE-14 #61)이 한다. `RequireAuth.tsx`: 미인증이면 `/login?from=` replace, 사유가 `withdrawn`(FE-11)이면
    from 없이 `/login` replace(탈퇴 성공 뒤 이동은 가드 한 곳). `RedirectIfAuthenticated.tsx`:
    인증이면 `/app` replace, 초기화 중(오류 없음)이면 로딩, 그 밖은 자식 화면.
  - 앱 조립: `src/app/authAdapter.ts`의 `createAppAuthAdapter()`(앱 단일 Client + `navigator.locks`(없으면 미지원 규칙) + 브라우저 BroadcastChannel)를 `main.tsx`가 쓴다.
    `unavailableAuthAdapter`는 테스트에서만 쓴다.
- 로그인·OTP 화면(`src/app/pages/`): `LoginPage.tsx`(`?from=`을 safeRedirect로 검사, 미인증 사유(initial 제외)별 안내·다시 시작 사유·Google 오류 안내, `?error=`와 다시 시작 사유는
  처음 값으로 문구를 정한 뒤 `error` 쿼리와 history state를 replace로 지움(`from` 유지, FE-D038·FE-D042 (2)), 성공하면 `/login/otp`로
  `{otpExpiresAt, resendAvailableAt(지금 + RESEND_INTERVAL_SECONDS), from}` state를 넘겨 이동, Google 시작 `<a href>`),
  `loginPageText.ts`, `loginFlowState.ts`(두 화면 사이 history state 타입 `OtpPageState`·`LoginPageState`, `loginPath(from)`), `OtpPage.tsx`(state 모양 확인·`from` 재검사, Context의 `verifyOtp`가 있으면 OtpForm에 넘겨 잠금 안에서 확인, 성공하면 `completeLogin`이 true일 때만 `from ?? '/app'`으로 replace(false면 이동 없음),
  재발송하면 history state를 새 값으로 replace, 다시 시작이면 `/login?from=`으로 replace하고 사유 state, 처음부터 다시 로그인 링크는 `from`을 유지). history state는 브라우저가 새로고침에도 유지하므로 일반 로그인 뒤 새로고침해도 저장된
  만료 시각·재발송 가능 시각을 그대로 쓴다(마감 시각이라 새로고침으로 늘어나지 않음).
- 앱 레이아웃·내 정보(FE-07, FE-D055~FE-D058):
  - `src/features/profile/memberProfileApi.ts`: `fetchProfile`(GET `/me`, `session`)·`updateNickname`(PATCH `/me` `{nickname}`, `session`, CSRF는 공통 Client). 둘 다
    `authCookieLock: true`로 인증 쿠키 공통 잠금 안에서 보낸다(FE-D061).
    파서는 memberId를 먼저 비교해 다르면 `memberMismatch`(형식 오류에 가려지지 않음), 그다음 8개 필드·`accountType`·`accountStatus` 열거값·LOCAL만 username을 검사한다.
    role은 비어 있지 않은 문자열만 본다(FE-D060 예외, 인증 응답의 principal 파서는 그대로).
  - `MemberProfileProvider.tsx`(+`memberProfileContext.ts`·`useMemberProfile.ts`): 주체(`{epoch, memberId}`)별 상태 `loading`·`ready`·`error`. 현재 주체의 상태가 없을 때만
    조회한다(실패도 상태라 자동 재조회 없음). 같은 주체의 조회가 진행 중이면 다시 보내지 않는다. 응답은 마지막 요청이고 시작 주체가 지금 주체와 같을 때만 반영한다.
    렌더할 때도 저장된 주체가 지금 주체와 다르면 프로필을 내주지 않는다. memberId 불일치는 `reportSessionEnd(시작 세대, 'reauthRequired')`, 403 DISABLED는
    `'accountDisabled'`. 언마운트(StrictMode 가상 언마운트 포함)하면 진행 중 조회를 abort한다. `replaceProfile`은 PATCH 성공 응답 전용이다.
  - `NicknameEditor.tsx`(+`profileText.ts`): 지역 상태(수정 모드·입력·필드 오류·저장 중). `validateNickname`·`javaStrip`(가입 화면)을 재사용한다. 오류는
    `classifyFormFailure`로 나누고 `session-renewed`는 먼저 다시 저장 안내, transport(network·timeout·2xx 형식 오류)는 결과 불명, 503·5xx는 미반영을 단정하지 않는
    안내(전송 전 실패 `beforeSend`면 저장하지 못했다고 안내). 저장 중 입력 칸은 `readOnly`(제출값 고정, 오류 칸 포커스는 가능). 늦은 응답은 시작 주체와 비교해 버린다.
    화면이 주체별 `key`로 다시 만든다.
  - 공통 Client의 인증 쿠키 잠금(FE-D061): `ApiRequest.authCookieLock`(session 범위만)이면 `AuthBridge.runWithAuthLock` 안에서 전송 직전 검사(세대·취소)·CSRF 읽기·전송·응답
    수신을 하고, 401 복구는 잠금을 놓은 뒤 한다(GET 재요청은 다시 잠금). 잠금 메서드가 없으면 `ApiRequestError`로 보내지 않는다. 실패 분류는 FE-D061 (4)이고,
    보유 상한은 lockSignal의 이유(`TimeoutError`)로만 판정한다. AuthProvider는 생명주기가 있을 때만 `runWithAuthLock`을 붙이고(잠금 안에서 인증 상태 재확인),
    생명주기의 `runExclusive`는 대기 초과 timeout·대기 중 취소 canceled를 beforeSend로 던지며 Web Locks 미지원이면 잠금 없이 실행한다.
  - `src/app/layout/AppLayout.tsx`(+CSS·`layoutText.ts`): `MemberProfileProvider`(앱 단일 Client) + Header(서비스 이름·`방송 보기`(BC-FE-01)·`내 정보`·닉네임 말줄임·`LogoutButton`) + `Outlet`.
    `src/app/pages/MyInfoPage.tsx`(+CSS): 표시 항목 `dl`, 조회 중 `status`, 실패 `alert`+`다시 시도`. FE-10부터 프로필이 있으면 `LogoutAllSection`(주체별 `key`, FE-13부터 화면 주체 `owner` 전달),
    FE-11부터 `회원 탈퇴` 링크(LOCAL·GOOGLE 공통).
  - 회원 탈퇴(FE-11, [FE-D081](decisions.md#1-확정-결정)~[FE-D084](decisions.md#1-확정-결정)·[FE-D086](decisions.md#1-확정-결정)): `src/app/pages/WithdrawalPage.tsx`(공유 프로필로 로딩·실패·다시 시도,
    폼은 주체별 `key`, `내 정보로 돌아가기` 링크). `features/withdrawal/`: `withdrawalApi.ts`(`issueWithdrawalOtp`: `POST /members/me/withdrawal/otp`,
    본문 `{expectedMemberId}`, 202와 `otpExpiresAt` ISO 시각만 성공. `withdraw`: `POST /members/me/withdrawal`, 본문 `{password | otp, expectedMemberId}`, 204만.
    둘 다 session 범위·`authCookieLock`), `withdrawalOutcome.ts`(`classifyWithdrawFailure`: `silent`·`mismatch`·`disabled`·`notice`(문구 키·필드·`Retry-After`)·`unknown`과
    OTP 처리 `keep`·`clearInput`·`discard`. `classifyIssueFailure`: 발급 결과 불명은 `issueUnknown`), `withdrawalText.ts`, `WithdrawalForm.tsx`(경고 목록·필수
    체크박스·LOCAL `PasswordField`(FE-D067 (3) 검사)·GOOGLE 발급 버튼(체크 전 비활성, 60초 재발급 대기·429 `Retry-After` 대기)과 4자리 입력·남은 시간·만료 안내.
    비밀번호·OTP는 컴포넌트 상태에만 있고 언마운트·주체 변경(`key`)으로 사라진다. 보내기 전에 화면 주체와 인증 주체(세대·memberId)를 비교해 다르면
    보내지 않고 입력을 모두 지운다. 화면 상태는 화면이 남아 있고 시작 세대·주체가 지금과 같을 때만 바꾼다(발급 응답 포함). 동기 플래그로 1건.
    언마운트하면 발급 요청만 abort하고 탈퇴 요청은 계속한다. 재발급 결과 불명이면 기존 발급 상태도 버리고 남은 재발급 대기는 유지하며, 발급 버튼은
    대기 중이면 남은 초를 보인다(FE-D086 (1)·(2)). 발급을 보낸 뒤 503 `MEMBER_OTP_DELIVERY_UNAVAILABLE`·`AUTH_SESSION_STORE_UNAVAILABLE`이면 기존 발급 상태도 버린다(FE-D087·FE-D088). 칸 오류로 끝난 제출은
    `FormBanner` 오류 요약(`fieldSummary`)과 칸 오류를 함께 보이고 그 칸으로 포커스, 칸을 고치면 요약을 지운다(FE-D028).
    204면 같은 흐름에서 `completeSignOutAll(시작 세대, 'withdrawn')`만 부르고 이동은 `RequireAuth`가 한다. 화면을 떠난 뒤의 204는 화면 주체 비교 없이
    Provider의 세대 검사만 거친다(같은 세대는 같은 회원, FE-D086 (3)). 실패 응답은 화면이 없으면 버린다. 409 불일치·403 사용 중지는 입력을 지우고
    `reportSessionEnd(시작 세대, reauthRequired | accountDisabled)`. GOOGLE에서 OTP가 소비됐을 수 있는 실패는 발급 상태를 버리고 재발급을 안내한다(마지막 ADMIN은
    사유만). 자동 재요청·자동 `/me`·결과 불명 알림 없음).
    한계(FE-11 CodeRabbit 3차 AR-3, 코드 변경 없음): 탈퇴 OTP 발급 상태는 폼 컴포넌트 지역 상태이고 탭 간 알림([FE-D051](decisions.md#1-확정-결정))은
    login·logout·session-lost만 보내므로 탭끼리 발급 상태가 맞춰지지 않는다. Backend는 클라이언트가 발급 ID를 보내지 않아 최신 발급 기준으로 검증하므로,
    같은 브라우저(같은 로그인 세션)의 한 탭에서 재발급한 뒤 다른 탭에서 옛 번호를 내면 불일치로 새 OTP의 시도 횟수와 24시간 실패 횟수(로그인 OTP와
    합산)가 소모된다. 후속 개선 후보: ① 탭 알림에 발급 사실 공유(FE-D051 계약 변경) ② Backend가 발급 ID를 받아 다른 발급이면 무효 처리(member 결정
    필요) ③ 화면에 "다른 탭에서 다시 받았다면 최신 메일의 번호를 입력" 안내.
  - 한계: 세대가 바뀌기 전에 서버에 전달된 PATCH는 취소되지 않는다. 다른 탭의 닉네임 변경은 새로고침·레이아웃 재마운트 때 반영된다.
- 비밀번호 변경·재설정(FE-08, FE-D063~FE-D070), `src/features/password/`:
  - `passwordApi.ts`: `requestPasswordReset`(POST `/auth/password-reset` `{email}`, none, 202만 성공)·`confirmPasswordReset`(POST `/auth/password-reset/confirm`
    `{token,newPassword}`, none, 204만)·`changePassword`(PUT `/members/me/password` `{currentPassword,newPassword}`, session·`authCookieLock`, 204만). 그 밖의 2xx는
    파서가 던져 `invalid-response`가 된다. 값은 원문 그대로 보낸다.
  - `passwordOutcome.ts`: `classifyPasswordFailure(api, error)`가 `classifyFormFailure`를 바탕으로 API별 의미를 정한다. transport는 `beforeSend`면 `notSent`,
    아니면 `unknown`(`invalid-response` 포함), 503은 API별 허용 코드만 `retryLater`(그 밖은 `unknown`), 5xx는 `unknown`, 400·403·409 코드는 해당 API에서만 의미를 갖는다.
    `ApiRequestError`는 `notSent`. 토큰·입력값 처리는 폼이 한다(FE-D048과 별개).
  - `passwordValidation.ts`: 현재 비밀번호(필수, NFC code point 10~30, trim 없음)와 새 비밀번호(`validatePassword` 재사용, 재설정은 아이디 `''`). 길이 상수는
    `signupValidation`의 `PASSWORD_MIN`·`PASSWORD_MAX`(export만 추가).
  - `resetToken.ts`: `readResetToken(hash)`(순수, `token=` 하나·Base64url 43자만 토큰, 키 없음은 누락, 그 밖은 형식 오류, 디코딩 없음)·`clearResetFragment()`
    (`history.replaceState(history.state, '', pathname+search)`, fragment가 없으면 아무것도 안 함).
  - `PasswordField.tsx`(가입 화면 CSS·표시 토글 방식), `PasswordResetRequestForm.tsx`, `PasswordResetConfirmForm.tsx`, `PasswordChangeForm.tsx`, `passwordText.ts`.
    세 폼 공통: 동기 플래그로 1건, 처리 중 입력 `readOnly`, 실패 칸 포커스, `useRetryBlock`(429 마감 시각, 저장 안 함), 언마운트 때 abort, 자동 재전송 없음.
    확정 폼은 살아 있는지(`aliveRef`)와 abort를 응답 반영 전에 보고, 토큰 무효·결과 불명은 화면에 알려 토큰을 버리게 한다. 변경 폼은 제출 때 시작 주체
    (`{epoch, memberId}`)를 기록해 응답 반영·이동 전에 현재 주체와 비교하고, 403 DISABLED는 시작 세대로 `reportSessionEnd`, 결과 불명은 세 칸을 비운다.
  - `src/app/pages/PasswordResetRequestPage.tsx`, `PasswordResetPage.tsx`(토큰은 `useState` 초기화에서 순수하게 읽고 Effect에서 주소 정리, `hashchange`로 같은
    경로의 새 토큰을 받으면 폼을 `key`로 새로 만듦, 토큰을 쓸 수 없게 되면 토큰 없는 안내 상태로 바꿈, 성공 뒤 `/login` replace와 `LoginPageState`
    `passwordReset` 안내), `PasswordChangePage.tsx`(공유 프로필로 로딩·실패·GOOGLE 분기, 주체별 `key`, 성공 뒤 `/app/me` replace와 `myInfoFlowState.ts` 안내).
    `LoginPage.tsx`는 `비밀번호를 잊으셨나요?` 링크와 재설정 안내(status, 한 번 보인 뒤 지움), `MyInfoPage.tsx`는 LOCAL만 `비밀번호 변경` 링크와 변경 안내.
  - 한계(후속 수정 후보, FE-10 CodeRabbit CR-1과 같은 패턴): `classifyPasswordFailure`는 CSRF 발급 실패처럼 전송 전(`beforeSend`)에 끝난 5xx·
    정해지지 않은 503을 `unknown`으로 본다(보내지 않았으므로 반영 안 됨이 맞다). 아직 고치지 않았다.
  - 한계: 재설정 확정 뒤 이 탭이 재설정한 회원이었다면 인증 상태는 다음 인증 요청의 401·Refresh 실패로 정리된다(FE-D065). 서버에 이미 전달된 요청은
    abort로 취소되지 않는다.
- 공개 방송 목록(BC-FE-01, FE-D093~FE-D096), `src/features/broadcast/`:
  - `keywordRule.ts`: `javaStrip`(Java `Character.isWhitespace` 집합으로 앞뒤 제거. JS `trim()`과 달리 U+001C~U+001F는 지우고 U+00A0·U+2007·U+202F·U+FEFF는 남김)·
    `checkKeyword`(strip 뒤 비면 `none`, Cc·Cf 문자·150 code point 초과는 `invalid`). 짝 없는 서로게이트 거부는 Backend 규칙이 아니라 UTF-8 URL로 보낼 수 없는
    FE 직렬화 제약이다. 최종 판정은 Backend다.
  - `listQuery.ts`: `readListQuery`(URL 쿼리 → `{keyword, page}`, 값은 첫 번째 것, page는 1부터. `^[0-9]+$`가 아니거나 1 미만이거나 `MAX_PAGE`(107374183, Backend의
    `(page−1)×20 ≤ Integer.MAX_VALUE`)를 넘으면 1(앞자리 0은 같은 숫자), 규칙을 어긴 keyword는 해제, 앞뒤 공백은 strip. page·keyword가 표준 표기(기본값 생략·하나만·
    앞자리 0 없음)와 다르면 그 둘만 고친 `normalized`(다른 쿼리 유지), FE-D098 (2))·`toSearchParams`(1페이지·검색어 없음은 생략).
  - `broadcastApi.ts`: `fetchPublicBroadcasts`(GET `/v1/broadcasts`, `none` 범위, `page`는 URL page−1, `keyword`는 있을 때만, `size`는 보내지 않음)·`isInvalidListInput`
    (400 `COMMON_INVALID_INPUT`)·`parsePublicBroadcastPage`(200만, status는 LIVE·INTERRUPTED만, id·ownerId 양의 안전한 정수, 시각은 공용 `parseIsoInstant`(FE-D043, UTC `Z`만,
    원문 문자열 유지, nullable 3개는 null 허용),
    `page`가 요청과 같음, size 1~100, 항목 수 ≤ size, totalPages = ceil(totalElements / size). 어긋나면 던져 `invalid-response`).
  - `BroadcastSearchForm.tsx`(제출할 때만 검사, 위반이면 요청하지 않고 `aria-invalid`·`aria-describedby`·`role="alert"` 오류와 입력 칸 포커스, 서버 400도 같은 문구·포커스,
    입력을 고치면 오류를 지움), `BroadcastList.tsx`(조회 중 `aria-busy`, 응답 순서대로 상태 배지 글자·제목·닉네임·`<time dateTime>` 시작 시각(`Intl` ko-KR 날짜·시:분), 상세 링크 없음), `broadcastText.ts`,
    `BroadcastList.module.css`.
  - `src/app/pages/BroadcastListPage.tsx`(+`BroadcastListPage.module.css`): `useSearchParams`가 조회 조건의 원본이다. `normalized`가 있으면 `<Navigate replace>`만 하고 조회하지 않는다. 검색·페이지 이동은
    `setSearchParams`(push), 같은 조건으로 다시 제출하면 새로고침과 같이 다시 조회한다. 결과는 요청 키(조건 + 다시 조회 횟수)와 함께 두고 키가 다른 결과는 보이지 않으며,
    조건이 바뀌거나 화면을 떠나면 이전 요청을 abort하고 abort된 요청의 결과는 반영하지 않는다. 400 `COMMON_INVALID_INPUT`은 입력 오류, 그 밖의 실패는 오류 안내와
    `다시 시도`(자동 재요청 없음, `canceled`는 abort로만 생겨 반영 안 됨). 빈 결과는 검색어 유무로 문구를 나누고, 2페이지 이상이 비면 목록이 바뀌었다는 안내와 첫 페이지
    링크를 보인다. 검색 폼은 URL keyword를 `key`로 받아 뒤로 가기 때 입력값을 다시 만든다.
    조회 중에는 마지막 성공 응답(`lastLoaded`)의 목록·`n / N`을 busy로 남기고 항상 DOM에 있는 `role="status"`에 로딩 문구만 바꾼다. 표시는 그 응답 기준, 이전·다음 이동은 URL의 현재
    page 기준(응답 전 연속 이동 가능), 끝 버튼은 `aria-disabled`(클릭 무시). 실패면 목록을 지우고 오류를 보이며, 결과 영역 안의 포커스가 사라졌으면(활성 요소가 문서 본문)
    `다시 시도` 또는 결과 영역(`tabIndex=-1`)으로 옮긴다(FE-D098 (1)).
  - 진입 링크: `PublicHome`·`ProtectedHome`·`AppLayout` Header의 `방송 보기`(`LAYOUT_TEXT.broadcastsLink`).
- 라우팅(`src/app/router.tsx`): `/`(공개, 가입 링크), `/login`(로그인), `/login/otp`(OTP, 일반·Google 공용), `/signup`·`/signup/complete`(공개, `RedirectIfAuthenticated`로 감쌈, FE-D053),
  `/password-reset/request`·`/password-reset`(공개, FE-D063), `/broadcasts`(공개, 인증 초기화를 기다리지 않음, FE-D093),
  `/forbidden`, `RequireAuth` → `AppLayout` 아래 `/app`(`ProtectedHome`: 환영 문구·내 정보·방송 보기 링크)·`/app/me`(`MyInfoPage`)·`/app/me/password`(`PasswordChangePage`)·`/app/me/withdrawal`(`WithdrawalPage`, FE-11), `*`(404),
  루트 `errorElement`(`RouteError`, 오류 상세 미노출).
- 빌드 검사: `scripts/forbidTestModules.ts`(Vite build 플러그인, `enforce: 'pre'`, `src/test`·`*.test.*`·`msw` 모듈 load 시 실패. `?raw`·`?url` 포함),
  `scripts/checkDist.ts`(dist에서 가안 표지·경로 검색).
- 테스트: 수와 대응은 [test-spec.md](test-spec.md) 2장, 실행 결과는 [regression-log.md](regression-log.md).

## 3. 공개 API

- 다른 모듈이 import하는 공개 API는 없다. frontend 안에서 화면 코드가 쓰는 진입점은 `app/apiClient.ts`의 `apiClient`, `features/auth`의
  `useAuth`(`completeLogin`·`logout`·`completeSignOutAll`·`verifyOtp`·`reportSessionEnd` 포함)·`RequireAuth`·`RedirectIfAuthenticated`·`LogoutButton`·`LogoutAllSection`, `features/profile`의 `MemberProfileProvider`·`useMemberProfile`·`NicknameEditor`(client 주입), `features/withdrawal`의 `WithdrawalForm`(client 주입), `features/signup`의 `SignupForm`·`features/login`의 `LoginForm`·`features/otp`의 `OtpForm`(client 주입),
`shared/api`의 `ApiRequest`·`ApiError`·`presentApiFailure`, `shared/time`의 마감 대기 함수다.

## 4. 다른 모듈 의존

| 대상 | 의존 내용 | 근거 |
| --- | --- | --- |
| Backend 공통 오류 응답 | ProblemDetail + `code`·`errors[]`, 401 `AUTH_UNAUTHENTICATED`, 503 `AUTH_SESSION_STORE_UNAVAILABLE` ([docs/global/module.md](../global/module.md)) | [G-D003](../policy.md#3-공통-결정-이력), [G-D007](../policy.md#3-공통-결정-이력) |
| Backend 인증 계약 | 로그인·OTP·Google 로그인: `POST /api/v1/auth/login`·`/otp/resend`·`/otp/verify`, `GET /api/v1/auth/oauth2/authorization/google`, 실패 이동 `/login?error=`·성공 이동 `/login/otp`. 인증 복원·만료 대응·로그아웃(FE-05): `GET /api/v1/members/me`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, 모든 기기 로그아웃(FE-10) `POST /api/v1/members/me/sessions/revoke-all`(요청·응답·오류 코드는 [member module.md](../member/module.md) API 표) | [FE-D034](decisions.md#1-확정-결정)~[FE-D038](decisions.md#1-확정-결정), [FE-D045](decisions.md#1-확정-결정)~[FE-D052](decisions.md#1-확정-결정), [FE-D076](decisions.md#1-확정-결정) |
| Backend CSRF | `GET /api/v1/auth/csrf`(204), `XSRF-TOKEN` 쿠키·`X-XSRF-TOKEN` 헤더, 403 `AUTH_CSRF_INVALID` | [G-D014](../policy.md#3-공통-결정-이력) |
| Backend 내 정보 | `GET`·`PATCH /api/v1/members/me`(응답 `MemberProfileResponse`, 오류 코드는 [member module.md](../member/module.md) API 표), 닉네임 규칙 MB-D008 | [FE-D056](decisions.md#1-확정-결정)~[FE-D058](decisions.md#1-확정-결정), MB-D028 |
| Backend 회원가입 | `POST /api/v1/auth/signup` 요청·응답·오류 코드([member module.md](../member/module.md) API 표), 검증 규칙(MB-D004·D005·D008) | [FE-D022](decisions.md#1-확정-결정), [FE-D031](decisions.md#1-확정-결정) |

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 클라이언트 전역 상태는 인증 상태 `AuthState<P>` 하나이고, 운영 principal `P`는 `AuthPrincipal`(`memberId`·`role`)이다
  ([FE-D050](decisions.md#1-확정-결정)).
- 회원 프로필(`MemberProfile`)은 전역 상태가 아니라 앱 레이아웃 범위 Context의 메모리 값이고, 브라우저 저장소에 저장하지 않는다([FE-D056](decisions.md#1-확정-결정)).
- 브라우저 저장소의 인증 표시(값은 고정 문자열, Token·회원 정보 없음): sessionStorage `yhs.auth.reauthRequired`(재인증 필요, 탭별, [FE-D049](decisions.md#1-확정-결정)),
  localStorage `yhs.auth.refreshState`(Refresh 진행 중·결과 불명, 같은 출처 탭 공유, [FE-D048](decisions.md#1-확정-결정) (5)). 2장 As-Is의 `authMarkers.ts` 참조.
