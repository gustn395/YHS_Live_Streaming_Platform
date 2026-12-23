# frontend — regression-log

실제로 실행한 테스트 결과만 적는다. 자동 테스트와 수동 확인(M-01)은 구분해 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

### 2026-11-26 FE-01(Issue #11) 구현 — 브랜치 `feature/11-frontend-auth-foundation`, 커밋 전 작업 트리

환경: Windows 10, Node v24.19.0, npm 11.17.0.

**의존성 선정(FE-D008)** — 설치 전 2026-11-26 `npm view`로 확인. 기준: 2026-11-12 이전 공개(14일).

| 패키지 | 버전 | 공개일 | 확인 |
| --- | --- | --- | --- |
| axios | 1.21.1 | 2026-11-09 | engines·peer 없음 |
| react / react-dom | 19.3.1 | 2026-10-14 | react-dom peer `react ^19.3.1` |
| react-router | 7.18.5 | 2026-10-27 | engines `node >=20`, peer `react >=18` |
| vite / @vitejs/plugin-react | 8.3.8 / 6.3.0 | 2026-11-11 / 2026-11-09 | engines `^20.19.0 \|\| >=22.12.0`, plugin peer `vite ^8` |
| typescript | 6.0.3 | 2026-04-16 | typescript-eslint peer `<6.1.0` 안 |
| vitest | 5.1.0 | 2026-11-02 | engines `^24.0.0` 포함, peer `vite ^8` |
| msw | 3.0.5 | 2026-11-11 | engines `>=22.12.0` |
| jsdom | 31.0.0 | 2026-11-05 | engines `^24.15.0` |
| @testing-library/react / dom / jest-dom / user-event | 16.3.3 / 10.4.2 / 7.0.1 / 14.6.10 | 08-27 / 09-13 / 08-09 / 11-12(04:41Z) | user-event 14.6.10은 설치 시각 기준 14일 경과 |
| eslint / @eslint/js | 10.14.0 / 10.0.1 | 2026-10-30 / 2026-02-06 | @eslint/js peer `eslint ^10` |
| typescript-eslint / globals | 8.72.2 / 17.14.0 | 2026-11-09 / 2026-11-01 | |
| eslint-plugin-react-hooks / react-refresh | 7.1.1 / 0.5.7 | 2026-04-17 / 2026-09-14 | peer `eslint ^10` 포함 |
| @types/react / react-dom / node | 19.3.0 / 19.3.0 / 24.19.2 | 09-09 / 09-09 / 10-09 | @types/node는 Node 24 계열 |

- 전이 의존성: `npm install --package-lock-only --before=2026-11-12T09:27:00Z --ignore-scripts`로 2026-11-12 이전 버전만 해석해 lockfile을
  만들었다(294개). 설치 스크립트가 있는 패키지는 `fsevents`(macOS 전용)뿐. `npm ls --all` exit 0.
- `--force`, `--legacy-peer-deps`, `npm audit fix`는 쓰지 않았다.

**npm audit — 미해결(FE-D015 위험 수용)**

- 결과: moderate 9, high 0, critical 0. 원인 권고 1건: `minimatch` [GHSA-g3hv-75wg-m249](https://github.com/advisories/GHSA-g3hv-75wg-m249)
  (`>=7.0.0 <11.0.1`, 설치 10.2.6). 경로: `eslint`, `@eslint/config-array`, `@typescript-eslint/*`(typescript-estree·parser·utils·
  type-utils·eslint-plugin), `typescript-eslint`. 모두 개발 전용 lint 체인이고 운영 번들에 없다.
- 수정 버전 `eslint` 10.15.0(2026-11-13)·`typescript-eslint` 8.74.0(2026-11-23)은 14일 미만이라 올리지 않았다(후속은 [FE-D015](decisions.md#1-확정-결정)).

**FE-T001 (2026-11-26 18:57 KST)**

| 명령 | 결과 |
| --- | --- |
| `npm ci` | exit 0 (audit 경고는 위와 같음) |
| `npm run lint` | exit 0, 오류·경고 0 |
| `npm run typecheck` (`tsc -b --noEmit`) | exit 0. app 23파일, test(테스트·src/test·scripts 테스트), node(`vite.config.ts`·scripts) 3개 tsconfig. 프로젝트 TS 파일 중 어느 tsconfig에도 없는 파일 0개 |
| `npm test` | exit 0, 16파일 193건 통과, 실패 0 |
| `npm run build` | exit 0, 경고 0, `dist/assets/index-*.js` 378.93 kB(gzip 122.73 kB), `check-dist: 가안 표지 없음`. dist에 `msw`·`PROVISIONAL`·`/src/test/`·`setupServer` 문자열 없음(grep) |

- Vite 설정의 `./scripts/forbidTestModules` 확장자 없는 import에 대해 Vite 8 native 설정 로더 경고가 나와 `.ts`를 붙였고, 다시 실행한 lint·
  typecheck·build는 exit 0, 경고 0.

**TDD RED → GREEN 기록**

| 순서 | 대상 | RED(실행 결과) | GREEN |
| --- | --- | --- | --- |
| 1 | FE-T005·T006·T003 일부 | `urlGuard`·`requestOptions` 모듈 없음으로 2파일 실패 | 31건 통과 |
| 2 | FE-T002·T003·T004·T005 | `apiClient` 모듈 없음으로 실패 | 44건 통과(대조군: 기본 Axios는 jsdom에서 `X-XSRF-TOKEN` 첨부, 공통 Client는 미첨부) |
| 3 | FE-T007·T009·T011·T014 | 12건 실패(`attachAuthBridge is not a function`, 브리지 없는 session 요청이 전송됨) | 64건 통과. `signals.test.ts` 8건은 2단계에서 먼저 작성한 `signals.ts`의 검증이라 RED 없이 처음부터 통과 |
| 4 | FE-T017·T010·T009·T008(Reducer) | `authState` 모듈 없음 | 16건 통과 |
| 5 | FE-T008·T009·T010·T011·T014·T015 일부 | `AuthProvider`·`sessionScope`·`classifyInitFailure` 모듈 없음 | 51/53 → 테스트 기대값 오류 수정(아래 S4) 뒤 53건, 3회 연속 통과 |
| 6 | FE-T012·T013, FE-D010 오류 표시 | 4파일 모듈 없음 | 전체 154건 통과 |
| 7 | FE-T016·T015 | ESLint 설정 없음(25건 실패), 빌드 검사 모듈 없음(2파일) | 37건 통과 |
| 8 | 리팩터링: 세션 상실 구독(`react-hooks/refs` lint 오류 해소) | 4건 실패(`subscribeSessionLost is not a function`) | 전체 193건 통과 |
| 9 | 자체 리뷰 지적: `safeRedirect` Open Redirect 우회(FE-T012) | 4건 실패(`/.//evil.example`·`/x/..//evil.example`·`/%2e//evil.example`이 `//evil.example` 반환, `/app/./x` 허용) | 19건 통과, 전체 198건 통과 |
| 10 | 자체 리뷰 지적: `AuthProvider` 초기화 성공 뒤 `markAuthenticated(epoch)`가 false면 dispatch 없이 끝나 Deadline 보장이 깨지는 분기 | RED 없음 — 전용 회귀 테스트를 만들지 못했다(초기화 중에는 세대가 바뀌지 않아 현재 구조에서 도달 경로가 없음) | `INIT_FAILED(unexpected)`를 내도록 수정. **이 분기는 미검증**이며 전체 회귀(198건)만 통과 |

- FE-T006 변이 확인: `ApiRequest.authScope`를 선택 필드로 바꾸자 `tsc -b`가 `TS2578 Unused '@ts-expect-error'`로 실패했고, 원래대로
  되돌리자 exit 0.
- 원인 분석: 5단계의 실패 2건은 상태 로그에 초기 상태(요청 ID 0)와 `INIT_STARTED` 뒤 상태(요청 ID 1)가 각각 `initializing`으로
  남아 기대값과 달랐던 것이다. 제품 동작(세션 상실 전이 1회, epoch 1→2)은 맞았고, 단언을 "인증 뒤 전이 1회"로 고쳤다.
- 구현 중 같은 단계에서 고친 비의도 실패: `apiClient.ts`의 `ApiRequestError` import 누락(ReferenceError),
  `exactOptionalPropertyTypes`로 `params`·`signal`에 undefined 전달(tsc), `isCurrentInit` 타입 가드 누락(tsc), msw 3의 `listen`
  옵션 이름 변경(`onUnhandledRequest` → `onUnhandledFrame`, tsc), node 환경 테스트에서 공용 setup의 `document` 접근.

**미실행·미검증**

- M-01: 아래 "M-01 수동 확인" 절에 기록(2026-11-26 실행).
- Backend `:app:build`, Gradle clean build: **미실행(Backend 변경 없음, FE-01 구현 승인 조건)**.
- 개발 서버의 실제 Backend proxy 연결: 미실행.

**자체 리뷰 반영 뒤 재검증 (2026-11-26 19:13 KST)**

| 명령 | 결과 |
| --- | --- |
| `npm ci` | exit 0 (audit moderate 9 그대로, FE-D015) |
| `npm run lint` | exit 0 |
| `npm run typecheck` | exit 0 |
| `npm test` | exit 0, 16파일 198건 통과 |
| `npm run build` | exit 0, 경고 0, `check-dist: 가안 표지 없음` |

**기준 갱신 뒤 재검증 (2026-11-26 19:19 KST, HEAD 5f46869)**

- `git merge --ff-only origin/main`(81e78c8 → 5f46869, 겹치는 파일 없음) 뒤 실행.

| 명령 | 결과 |
| --- | --- |
| `npm ci` | exit 0 (audit moderate 9 그대로, FE-D015) |
| `npm run lint` | exit 0 |
| `npm run typecheck` | exit 0 |
| `npm test` | exit 0, 16파일 198건 통과 |
| `npm run build` | exit 0, 경고 0, `check-dist: 가안 표지 없음` |

**M-01 수동 확인 — 실제 브라우저 (2026-11-26 19:27 KST, HEAD 5f46869 + 작업 트리)**

- 환경: Chrome 151(Windows, 확장 도구로 조작), `npx vite --port 5173 --strictPort` 개발 서버. Backend는 띄우지 않았다.
- 절차: 페이지 `http://localhost:5173/`에서 `document.cookie = 'XSRF-TOKEN=m01-check; path=/'` → 페이지의 `XMLHttpRequest.prototype.setRequestHeader`를
  감싸 실제로 설정되는 요청 헤더를 기록 → `import('/src/app/apiClient.ts')`의 `apiClient.request({ method: 'get', path: '/v1/m01-probe', authScope: 'none' })`
  → 대조군으로 Vite가 번들한 기본 Axios(`axios.create({ adapter: 'xhr' })`)로 `/api/v1/m01-control` 요청.
- 결과: 공통 Client 요청 헤더는 `Accept`뿐, `X-XSRF-TOKEN` 없음. 대조군 요청에는 `X-XSRF-TOKEN: m01-check`가 붙었다. 두 요청 모두 Vite proxy
  `/api/...`로 나갔고 Backend가 없어 502(`http proxy error: /api/v1/m01-probe`, `/api/v1/m01-control`).
- 판정: **PASS(수동)**. 공통 Client는 실제 브라우저에서 XSRF 쿠키가 있어도 헤더를 붙이지 않는다.
- 한계: Network 탭 기록은 도구의 추적이 요청 뒤에 시작돼 남지 않았다. 헤더는 XHR `setRequestHeader` 호출 기록으로 확인했다(브라우저가 추가하는
  헤더는 대상이 아니다). 운영 빌드(`vite preview`)는 `/src`를 불러올 수 없어 개발 서버로만 확인했다. 확인 뒤 쿠키를 지우고 탭·개발 서버를 종료했다.

### 2026-11-26 CodeRabbit 리뷰 반영 — 기준 커밋 ecb851f, 커밋 전 작업 트리

| 지적 | RED(실행 결과) | GREEN |
| --- | --- | --- |
| `forbidTestModules`에 `enforce: 'pre'` 없음 | `?raw`·`?url`로 `src/test` 모듈을 들여오면 빌드 성공(2건 실패: "promise resolved … instead of rejecting") | `enforce: 'pre'` 추가 뒤 빌드 실패로 차단 |
| ProblemDetail `includes` 판별 | `application/json; profile="application/problem+json"` 등 3건을 ProblemDetail로 처리 | 미디어 타입 정확 비교, `; charset=utf-8`·대소문자는 허용 |
| 비동기 `parse` 미대기 | reject가 `Error: 형식 오류`로 그대로 전파, 파싱 중 세대 전환에도 결과 반환("요청이 성공했다") | `await parse` + `invalid-response` 변환 + 파싱 뒤 세대 재확인(`canceled`) |
| `retry` 중복 호출 | 같은 렌더의 `retry`를 두 번 부르면 요청 ID 불일치로 `initializing`에 머묾(무한 로딩 재현) | 진행 중 재시도 동기 차단. 변이 확인: 차단 줄을 지우면 이 테스트가 실패 |
| 초기화 뒤 adapter 교체 시 재초기화(minor) | 새 adapter가 다시 호출되고 scope 세대만 올라 세션 상실 401 뒤에도 인증 상태가 남음 | 초기화가 결과로 끝나면 재초기화하지 않음. 초기화 중 교체는 새 adapter로 시작(테스트 추가) |

| 자체 리뷰(Bot 반영분): 세대가 바뀐 뒤 parse가 reject하면 `invalid-response` | 1건 실패(`expected { kind: 'invalid-response' } … { kind: 'canceled' }`) | catch에서도 세대를 먼저 확인해 `canceled`(FE-D011) |
| 자체 리뷰(Bot 반영분): Deadline 뒤 재시도 테스트 없음 | RED 없음 — 기존 코드가 이미 허용(`finish()`가 진행 중 표시를 비움)을 확인하는 테스트로 처음부터 통과 | 테스트 추가 |

- 재검증 결과는 아래 "Bot 리뷰 반영 뒤 재검증" 절.

**Bot 리뷰 반영 뒤 재검증 (2026-11-26 19:51 KST, 기준 커밋 ecb851f + 작업 트리)**

| 명령 | 결과 |
| --- | --- |
| `npm ci` | exit 0 (audit moderate 9 그대로, FE-D015) |
| `npm run lint` | exit 0 |
| `npm run typecheck` | exit 0 |
| `npm test` | exit 0, 17파일 213건 통과 |
| `npm run build` | exit 0, 경고 0, `check-dist: 가안 표지 없음` |

- M-01은 XSRF 설정(`AXIOS_SECURITY_DEFAULTS`)을 바꾸지 않아 다시 실행하지 않았다(19:27 결과 유지).

**자체 리뷰 반영 뒤 재검증 (2026-11-26 19:55 KST, 기준 커밋 ecb851f + 작업 트리)**

| 명령 | 결과 |
| --- | --- |
| `npm ci` · `npm run lint` · `npm run typecheck` | exit 0 · exit 0 · exit 0 |
| `npm test` | exit 0, 17파일 215건 통과 |
| `npm run build` | exit 0, `check-dist: 가안 표지 없음` |

### 2026-11-26 CodeRabbit 2차 리뷰 반영 — 기준 커밋 a12d2bd, 커밋 전 작업 트리

| 지적 | RED(실행 결과) | GREEN |
| --- | --- | --- |
| 초기화 중 adapter 교체 시 새 adapter 커밋 뒤·새 effect 전에 끝난 이전 요청이 반영됨 | 이전 adapter가 then 콜백을 잡는 thenable을 돌려주고, AuthProvider 뒤 형제의 `useLayoutEffect`(커밋 중, passive effect 전)에서 완료시킴 → `expected 'authenticated' to be 'unauthenticated'`, 새 adapter 미호출 | adapter 변경 시 `useLayoutEffect` cleanup으로 커밋 시점에 진행 중 초기화를 무효화. 3회 연속 24/24 통과. 변이 확인: 이 줄을 지우면 새 테스트 실패 |
| 자체 리뷰: 위 수정(layout cleanup 취소)은 Suspense·Activity 숨김 때 layout cleanup만 돌아 초기화가 멈출 수 있음 | Suspense로 숨겼다가 다시 보인 뒤 진행 중 초기화를 완료 → `expected 'initializing' to be 'authenticated'` | layout cleanup 취소를 없애고, adapter·deadlineMs·scope 설정 토큰을 layout effect에서 기록해 완료 시 비교 |
| 자체 리뷰: 같은 커밋 창이 deadlineMs 변경에도 열려 있음 | deadlineMs 변경 커밋 직후 이전 요청 완료 → `expected '' to be 'deadline'`(이전 결과가 authenticated로 반영) | 설정 토큰 비교로 함께 차단 |

- 최종 확인: AuthProvider 테스트 3회 연속 26/26 통과. 변이 확인: 토큰 비교를 지우면 커밋 창 테스트 2건(adapter·deadlineMs)이 실패.

**CodeRabbit 2차 반영 뒤 재검증 (2026-11-26 20:59 KST, 기준 커밋 a12d2bd + 작업 트리)**

| 명령 | 결과 |
| --- | --- |
| `npm ci` · `npm run lint` · `npm run typecheck` | exit 0 · exit 0 · exit 0 |
| `npm test` | exit 0, 17파일 218건 통과 |
| `npm run build` | exit 0, 경고 0, `check-dist: 가안 표지 없음` |

- M-01은 XSRF 설정을 바꾸지 않아 다시 실행하지 않았다(19:27 결과 유지).

### 2026-11-26 FE-02(Issue #16) Frontend CI 구성 — 브랜치 `feature/16-frontend-ci-split`, 기준 커밋 b236ffd + 작업 트리(커밋 전)

frontend 코드·의존성 변경 없음. Frontend CI가 실행할 명령(FE-T001, FE-T018)과 audit 판정을 로컬에서 확인했다. Node v24.19.0, npm 11.17.0.

| 명령 | 결과 |
| --- | --- |
| `npm ci` · `npm run lint` · `npm run typecheck` | exit 0 · exit 0 · exit 0 (`npm ci` audit 경고 moderate 9, FE-D015) |
| `npm test` | exit 0, 17파일 218건 통과 |
| `npm run build` | exit 0, `check-dist: 가안 표지 없음` |
| `npm audit --omit=dev --audit-level=high --json` → `npm_audit_report.py --mode blocking` | npm exit 0, 판정 PASS(운영 의존성 취약점 0건) |
| `npm audit --json` → `npm_audit_report.py --mode report` | npm exit 1, 판정 FOUND(moderate 9건, 비차단, FE-D015) |

- GitHub Actions 실행(FE-T018 실검증)은 PR 이후다. 결과는 [fe02-ci-split.md](../testing/fe02-ci-split.md) 6장에 기록한다.

**main 병합 뒤 재검증 (2026-11-26, `272c47a` = 구현 커밋 `5084d00` + `origin/main` `3b0f46a` merge)**

| 명령 | 결과 |
| --- | --- |
| `npm ci` · `npm run lint` · `npm run typecheck` · `npm run build` | 모두 exit 0 |
| `npm test` | exit 0, 17파일 218건 통과 |

**FE-T018 GitHub Actions 실행 (PR #18)**

공통 감지·Gate·Ruleset 결과와 Run 링크는 [fe02-ci-split.md](../testing/fe02-ci-split.md) 6장이 원본이다. 여기에는 Frontend 실행 결과만 적는다.

| 실행 | Frontend 결과 | 근거 |
| --- | --- | --- |
| L3-1 `272c47a` | `frontend-build`(npm ci·lint·typecheck·test·build·audit 2단계) 성공, Artifact 없음, npm 캐시 저장 | 공개 API + 사용자 로그 |
| L3-3 `97d9c68`(감지 FALLBACK) | `frontend-build` 성공. Node 24.22.3, npm 캐시 복원(49,302,846 B, 저장 키와 같음), 차단 audit PASS(전 심각도 0), 전체 audit FOUND(moderate 9, FE-D015) | 사용자 로그 |
| L3-4b `7bf8907`(FE만 실패) | Vitest 5.1.0 17파일 중 1개·218건 중 1건 실패(`safeRedirect.test.ts > 허용: /app`, expected `/app-l3-4b` received `/app`), Build·차단 audit 건너뜀, 전체 audit 실행, `frontend-ci` FAILED | 사용자 화면·로그 + 공개 API |
| L3-4b 원복 `f688b91` | Test·Build·audit 2단계·`Post Set up Node` 성공, `frontend-ci` `NORMAL (PASS)` | 사용자 화면 |

- L3-1 실행의 audit 상세 Summary와 L3-2 원복 실행의 캐시 복원 로그는 미확인이다(같은 기능은 L3-3 실행에서 확인).
- React Router `HydrateFallback` 경고와 Vitest 환경 생성 비용 안내는 L3-4b 실패와 무관하며 FE-02에서 고치지 않았다.

### 2026-11-27 FE-03(Issue #20) 회원가입 화면·CSRF 연동 — 브랜치 `feature/20-frontend-signup`, 기준 커밋 d47736c + 작업 트리(커밋 전)

환경: Windows 10, Node v24.19.0, npm 11.17.0. Worktree `YHS_Live_Streaming_Platform-fe03`. 새 의존성 없음(lockfile 변경 없음).

| 명령 | 결과 |
| --- | --- |
| `npm ci` | exit 0(lockfile 그대로) |
| `npm audit --omit=dev --audit-level=high` | exit 0(운영 의존성 high 이상 0건) |
| `npm audit --json` | moderate 9건, high·critical 0건(FE-D015 위험 수용 대상 lint 체인). `npm audit fix` 미실행 |
| TDD RED(구현 전) | `apiClient.csrf.test.ts` 14건·`errorPresentation.test.ts` 2건·`classifyInitFailure.test.ts` 1건·`signupValidation.test.ts` 50건·`signupApi.test.ts` 10건·`SignupForm.test.tsx` 23건·`SignupPage.test.tsx` 8건이 기능이 없어 실패함을 확인 |
| `npx vitest run` | exit 0, 22파일 338건 통과(shared/api 113, features/auth 87, features/signup 83, app 16, src/test 25, scripts 14) |
| `npm run typecheck` · `npm run lint` | 모두 exit 0 |
| `npm run build` | exit 0, `check-dist: 가안 표지 없음`(JS 393.01 kB, CSS 3.56 kB) |

- 의도된 기존 테스트 변경 1건: `apiClient.test.ts`의 "ProblemDetail의 code·title·detail·errors[]를 꺼낸다"는 POST를 보내므로 준비 단계에 CSRF 쿠키를
  넣었다(이제 POST는 토큰이 없으면 `/csrf`를 먼저 호출한다, FE-D020). 검증 내용은 바꾸지 않았다.
- 미실행: M-02(실제 Backend 수동 확인, 별도 승인 대기), M-01(FE-01부터 미실행), Safari 확인, FE-T018 GitHub Actions(PR 이후),
  Backend `:app:build`(Backend 변경 없음).

**S6 리뷰 반영 뒤 재검증 (2026-11-27, 같은 작업 트리)**

| 명령·확인 | 결과 |
| --- | --- |
| TDD RED(수정 전) | `csrfToken.test.ts` 3건·`apiClient.csrf.test.ts` 1건·`signupValidation.test.ts` 2건·`SignupForm.test.tsx` 8건이 기대한 이유로 실패 |
| 뮤테이션 확인(처음부터 통과한 회귀 테스트) | 제출 가드(`submittingRef`)·대기 시각 가드·언마운트 타이머 정리·언마운트 요청 취소를 하나씩 지우면 각 테스트가 실패함을 확인한 뒤 되돌림. 대기 시각 가드 테스트는 처음에 즉시 단언해 가드를 못 잡아서 200ms 대기 뒤 단언하도록 고침 |
| Backend 이메일 판정 확인 | 로컬 Gradle 캐시의 Hibernate Validator 9.1.6·9.1.3 `EmailValidator`를 저장소 밖 임시 Java 파일로 실행. `"a b"@example.com`·`"a@b"@example.com` VALID, `a@@b.com`·`a b@c.com`·`a@b c.com` INVALID(두 버전 같음). 클라이언트 규칙을 이 결과에 맞춤 |
| `npx vitest run` | exit 0, 23파일 366건 통과(shared/api 121, features/auth 87, features/signup 103, app 16, src/test 25, scripts 14) |
| `npm run lint` | 첫 실행 exit 1(react-hooks purity: 컴포넌트 안 `Date.now()` 2곳) → 시간 계산을 컴포넌트 밖 함수로 옮긴 뒤 exit 0 |
| `npm run typecheck` · `npm run build` | 모두 exit 0, `check-dist: 가안 표지 없음` |

**S6 재리뷰(R1~R5)·후속 확인 반영 뒤 최종 재검증 (2026-11-27, 같은 작업 트리)**

| 명령·확인 | 결과 |
| --- | --- |
| TDD RED(수정 전) | `signupValidation.test.ts` 이메일 4건(점으로 이은 따옴표 조각)·1건(따옴표 안 `\"`), `SignupForm.test.tsx` 2건(모두 낡은 결과 안내 R3, blur 요약 재알림 R2)이 기대한 이유로 실패 |
| RED 미재현(회귀 감시로 둠) | R1·후속(렌더 사이 없는 연속 입력의 값·서버 오류 덮어쓰기), 재제출 뒤 요약 키 미리셋: React가 discrete 이벤트마다 반영하고 입력 change가 먼저 키를 끄므로 DOM 이벤트로 재현되지 않음. 코드는 ref·`updateErrors` 단일 경로로 바꿈 |
| 뮤테이션 확인 | 언마운트 타이머 정리를 지우면 `clearTimeout` spy 테스트가 실패함을 확인 후 되돌림 |
| Backend 이메일 판정 추가 확인 | Hibernate Validator 9.1.6 실행: `"a b".c@x.com`·`c."a b"@x.com`·`"a\"b"@x.com`·`"a\\b"@x.com` VALID, `"a""b"@x.com`·`a"b c"@x.com`·`""@x.com`·`"a\ b"@x.com`·`a\b@x.com`·`a..b@x.com`·`"a"b@x.com` INVALID |
| 간헐 실패 | 중간 실행 1회에 기존 FE-01 테스트 `AuthProvider.test.tsx:271`("오류 상태에서 retry를 연달아 두 번 불러도…")이 `expected 'initializing' to be 'authenticated'`로 실패. 같은 파일 단독 6회·전체 이후 6회는 모두 통과. FE-03은 AuthProvider를 바꾸지 않았다. 부하 시 타이밍 문제로 보고 범위 밖 후속 후보로 남김(PASS로 숨기지 않음) |
| `npx vitest run` | 최종 3회 연속 exit 0, 23파일 379건 통과(shared/api 121, features/auth 87, features/signup 116, app 16, src/test 25, scripts 14) |
| `npm run lint` · `npm run typecheck` · `npm run build` | 모두 exit 0, `check-dist: 가안 표지 없음` |
| 보이지 않는 문자 검사(`src`) | 0건 |

**M-02 실제 Backend 수동 확인 (2026-11-27, 수동 — 자동 결과와 구분)**

환경: Chrome 151.0.7922.138(공식 빌드, 64비트), Windows. Frontend `npm run dev`(localhost:5173, 프록시 대상 18080) — fe03 작업 트리(커밋 전).
Backend: fe03 Worktree의 `backend/`(기준 커밋 `d47736c`), `:app:bootRun --no-daemon`(Java 17 toolchain), 포트 18080. 컨테이너
`postgres:17-alpine`·`redis:7.4-alpine`·`axllent/mailpit:v1.21.0`(`--rm`, 루프백 전용 포트, 비밀번호 없는 구성). 비밀 키 3종은 실행 명령 안에서
`openssl rand`로 만든 임시 값이고 어디에도 기록하지 않았다. 보안 설정·Rate Limit·HIBP는 바꾸지 않았다(HIBP 실제 호출).
Backend 기준을 `origin/main`(`cea2deb`, BE-04 #19 포함)이 아닌 `d47736c`로 둔 근거(사용자 결정 Q1=a): BE-04의 Backend 변경은 refresh·logout API와
`NullAuthenticatedSessionStrategy`(인증된 요청의 XSRF 쿠키 삭제 결함 수정)이고, 회원가입 API·`/csrf` 발급·익명 요청의 CSRF 검증은 바꾸지 않았다
(`git diff d47736c origin/main`의 `GlobalSecurityConfig`·`ApiV1AuthController` 확인). 최신 main 위에서 실행한 것은 아니다.

기동 확인(Claude 실행): health `UP`, Flyway `v20261126.1` 적용, 프록시 경유 `GET /api/v1/auth/csrf` 204 + `Set-Cookie: XSRF-TOKEN=…; Path=/; Secure; SameSite=Strict`, `Cache-Control: no-store`.

| M-02 항목 | 결과(사용자 Chrome 확인) |
| --- | --- |
| 1 가입 201, CSRF 쿠키와 요청 헤더, 완료 화면 | PASS |
| 2 완료 화면 새로고침·뒤로 가기·직접 접근 | PASS |
| 3 `GET /csrf`에 `X-XSRF-TOKEN` 없음(M-01 범위와 같음) | PASS |
| 4 중복 아이디 409: 필드 오류·요약·포커스 | PASS |
| 5 유출 비밀번호 안내 | PASS |
| 6 CSRF 403: 보안 확인 만료 안내·입력 유지·자동 재전송 없음 | PASS(유도 방법 아래) |
| 7 재제출 → `GET /csrf` 204 → `POST /signup` 201 → 완료 화면 | PASS |
| 8 잘못된 이메일의 실제 Backend 400 필드 표시 | 미실행(사용자 생략). 같은 동작은 자동 테스트 FE-T026으로만 검증 |
| 9 폭 320px 가로 스크롤 없음(`scrollWidth <= clientWidth` = true)·다크 모드·대비 | PASS. 구체적인 대비 수치는 기록하지 않음 |
| 추가: 429 대기 안내 | "요청이 많습니다. 약 58분 뒤 다시 시도해 주세요." 표시를 사용자가 확인. 그때 버튼 비활성 여부는 미확인 |

- 429 경위: 가입 IP 카운터가 7(허용 5 + 거부 2로 추정, 모든 요청이 프록시를 거쳐 `127.0.0.1` 하나로 집계)이 되어 한도(시간당 5회, MB-D018)에 걸렸다.
  사용자 결정으로 M-02 전용 Redis의 `ratelimit:signup:*` 키 1개만 지워 시험 데이터를 1회 초기화했다(한도·설정은 그대로).
- CSRF 403 유도: 처음 안내한 "DevTools Override headers"는 요청 헤더를 바꾸지 못해 쓸 수 없었다(안내 오류). Console에서 `path=/signup`인 가짜
  `XSRF-TOKEN` 쿠키를 더해 가입 화면 JS가 가짜 값을 헤더에 싣게 하고(서버에는 `Path=/` 진짜 쿠키만 전달) 403을 유도했다. 복구는 그 쿠키를 지운 뒤
  다시 제출했다. 가짜 쿠키를 지우지 않으면 `/csrf` 재확보 뒤에도 403이 반복된다(같은 이름 쿠키가 여러 Path에 있는 경우, S6 1차 리뷰 보류 항목과 같음).
- 미확인: Safari, CSRF 토큰 값이 갱신됐는지(Backend는 쿠키가 있으면 같은 값을 쓴다), 429 때 버튼 비활성 상태.
- 정리: Frontend·Backend 프로세스 종료(TaskStop 뒤 남은 Java PID 24848·Vite PID 16312를 명령줄로 확인하고 종료), 컨테이너 3개 정지(`--rm`로 삭제),
  포트 18080·5173·15432·16379·11025·18025 해제 확인. 다른 컨테이너는 건드리지 않았다.

### 2026-11-27 FE-03(Issue #20) CodeRabbit 리뷰 반영 — 기준 커밋 acf2c7e + 작업 트리(커밋 전)

대상: CodeRabbit CR-1~CR-10(CR-7 거부·주석만), 결정 [FE-D032](decisions.md#1-확정-결정). 모두 Claude가 실행했고 Backend는 실행하지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/features/signup src/shared/api/apiClient.test.ts` | 새 테스트 10건 실패(기대한 이유): signupApi 200·202 성공 처리, apiClient parse 상태 코드 미전달, CR-4 토글 글자, CR-3 포커스, CR-5 서버 오류 필드 재검사, CR-6 폼 200, CR-9 400 + 중복 코드, CR-10 2건 |
| 처음부터 통과(RED 아님) | 같은 명령 | CR-2 부재 단언 보강 2건, CR-8 비CSRF 403, CR-10 유출 오류 유지, signupApi 204 |
| GREEN | 같은 명령 | 144건 통과 |
| Mutation | 임시 변경 뒤 해당 테스트만 실행, 파일 복원(`cmp` 일치) | 늦은 오류 필터 끔 → CR-2 테스트 실패. 403에서 배너 없이 종료 → CR-8 실패. 유출 오류 의존에 username 추가 → CR-10 유지 테스트 실패. 상태 201 검사 제거·이어서 null 본문 검사 제거 → 204 테스트는 계속 통과(본문 형식 검사가 따로 막음). 상태 검사 자체는 200·202 RED로 확인 |
| S5 | `npm --prefix frontend run lint` | 종료 0 |
| S5 | `npm --prefix frontend run typecheck` | 종료 0 |
| S5 | `npm --prefix frontend run test -- --run` | 23파일 392건 통과(FE-01 포함 전체) |
| S6 반영 | 제품 코드 주석의 CR 번호를 결정 ID로 교체 뒤 lint·typecheck·test·build | 종료 0, 392건 통과, build 0 |
| S6 재리뷰 Q1=a RED | `npm --prefix frontend run test -- --run src/features/signup/SignupForm.test.tsx -t "유출 코드라도 400이 아니면"` | 1건 실패(기대한 이유: 409 + 유출 코드에 공통 배너 없음) |
| S6 재리뷰 Q1=a GREEN·S5 | lint·typecheck·`test -- --run`·build | 종료 0, 23파일 393건 통과, build 0 |
| S5(최종) | lint·typecheck·`test -- --run`·build, 보이지 않는 문자 검사, `git diff --check` | 종료 0, 23파일 393건 통과, build 0, 0건, 오류 없음 |

- S7(이해도 퀴즈)은 사용자 결정으로 생략했다(질문 1/6만 출제, 답 없음). Skill 게이트 확인은 S7 미완료 1건으로 종료 코드 1이다.
| S5 | `npm --prefix frontend run build` | 종료 0, check-dist 가안 표지 없음 |
| S5 | 보이지 않는 문자 검사(Python, `frontend/src`·`docs/frontend`), `git diff --check` | 0건, 오류 없음 |

- 수 집계용 JSON 실행(`npm --prefix frontend exec -- vitest run --reporter=json`)은 저장소 루트에서 실행돼 Vitest 설정(jsdom)을 읽지 못하고
  167건이 `document is not defined`로 실패했다. 실행 방법 오류라 결과로 쓰지 않고 파일별 테스트 수만 셌다.
- 미실행: CR-1(`overflow-wrap: anywhere`) 긴 아이디 안내 줄바꿈과 토글 눌림 스타일의 브라우저 수동 확인. 실제 Backend 연동(M-02) 재실행.

### 2026-11-27 FE-03(Issue #20) member BE-06 가입 정책 반영 — 기준 커밋 23fc681 + 작업 트리(커밋 전)

대상: [FE-D033](decisions.md#1-확정-결정)(비밀번호 길이 MB-D026, 가입 제한 MB-D027). Backend 계약 근거는 `origin/feature/24-member-signup-policy`
(`dd071d6`, main 미병합)의 `PasswordPolicy`(10~30)·`PasswordViolation`(문구)·`MemberLimitProperties`(10분 20회)를 읽기 전용으로 확인했다.
모두 Claude가 실행했고 Backend는 실행하지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npm --prefix frontend run test -- --run src/features/signup` | 6건 실패(기대한 이유): 10·9자, code point(이모지 9·10·30·31), 30·31자, 공백 포함 10·9자, 오류 문구, 안내 문구 |
| 처음부터 통과(RED 아님) | 같은 명령 | NFC 정규화 뒤 길이(NFD 9·30자), Retry-After 600·601·3600초 3건 |
| Mutation | 임시 변경 뒤 해당 테스트만 실행, 파일 복원(`cmp` 일치) | NFC 정규화 제거 → NFC 테스트 실패. `Math.ceil` → `Math.round` → 601초 테스트 실패. `blockUntil` 제거 → Retry-After 3건 실패 |
| GREEN 첫 전체 실행 | `npm --prefix frontend run test -- --run` | 1건 실패: `src/test/eslintBoundaries.test.ts` "shared → features"(15691ms). 단독 실행 25건 통과, 바로 다시 한 전체 실행 397건 통과. 원인 미확정(이번 변경과 무관한 파일), 간헐 실패로 기록 |
| S5 | `npm --prefix frontend run lint` / `typecheck` | 종료 0 / 종료 0 |
| S5 | `npm --prefix frontend run test -- --run` 2회 | 23파일 397건 통과 2회 |
| S5 | `npm --prefix frontend run build` | 종료 0, check-dist 가안 표지 없음 |
| S5 | 보이지 않는 문자 검사, `git diff --check`, 제한 수치 grep(`20회`·`10분`·`시간당`·`600`, 테스트 제외) | 0건, 오류 없음, 가입 제한 수치 없음(요청 Timeout 주석 1건만) |

- FE-D033 (5) 계약 확인(BE-06 main 병합 뒤): `origin/main` `774b493`(#25)의 Backend는 `dd071d6`과 diff 없음. `PasswordPolicy`는 `PasswordNormalization.nfc` 뒤 `codePointCount`로 10~30, `PasswordViolation` 문구 2개가 Frontend `MESSAGES`와 같음, `MemberLimitProperties` signup은 `Window(20, 10분)`이고 Frontend 코드에는 수치 없음. main은 `d47736c` 이후 Frontend 파일을 바꾸지 않았다. 함께 실행한 Vitest 전체는 위 S5(397건)다.
- 이 브랜치의 `docs/member/decisions.md`에는 MB-D026·D027이 없다(main에만 있음). main 반영(병합·rebase)은 승인 범위 밖이라 하지 않았고, Squash Merge 뒤 main에서 링크가 이어진다.
- S6 반영(문서 3건) 뒤 S5 재실행: lint·typecheck 0, 23파일 397건 통과, build 0, 보이지 않는 문자 0건, `git diff --check` 오류 없음.
- S7(이해도 퀴즈)은 사용자 결정으로 생략했다(질문 1/6만 출제, 답 없음). Skill 게이트 확인은 S7 미완료 1건으로 종료 코드 1이다.
- 미실행: 실제 Backend 연동(FE-D033 (5)에 따라 코드 비교 + Vitest 전체로 대신함), 안내 문구의 브라우저 표시 확인.

### 2026-11-27 FE-04(Issue #26) 로그인·이메일 OTP 화면·로컬 E2E — 브랜치 `feature/26-frontend-login-otp`, 기준 커밋 8953906 + 작업 트리(커밋 전)

대상: [FE-D034](decisions.md#1-확정-결정)~[FE-D040](decisions.md#1-확정-결정). 모두 Claude가 실행했다. 바로 아래 표의 단계는 Backend·Docker 컨테이너 없이 실행했다. 실제 Backend를 쓴 E2E는 그다음 "E2E 실행" 표에 따로 적었다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 설치 | `npm ci` | 293 packages |
| RED 인증 상태 | `npx vitest run src/features/auth/authState.test.ts` | 5건 실패(이벤트 미처리 → `undefined`) |
| RED Provider | `npx vitest run src/features/auth/AuthProvider.test.tsx` | 5건 실패(`completeLogin is not a function`) |
| RED API 계약 | `npx vitest run src/features/login src/features/otp` | 모듈 없음 → 셸 뒤 24건 실패(`미구현`) |
| RED 공용 대기 | `npx vitest run src/shared/time` | 7건 실패 |
| 리팩터링 확인 | `npx vitest run src/features/signup src/app` | SignupForm을 공용 대기로 바꾼 뒤 기존 테스트 무수정 149건 통과 |
| Mutation | `waitUntil` 완료 조건을 `remaining <= 120_000`으로 임시 변경 뒤 `SignupForm.test.tsx`, 복원 | 429 대기 2건 실패 → 복원 뒤 통과(기존 테스트가 리팩터링 경로를 검증함) |
| RED 로그인 폼·Google 오류 | `npx vitest run src/features/login` | 셸에서 30건 실패 |
| RED OTP 폼 | `npx vitest run src/features/otp/OtpForm.test.tsx` | 셸에서 22건 실패. 구현 뒤 2건 실패: ① `maxLength=4`가 숫자를 거르기 전 붙여넣은 원문을 잘라 `"04"`가 됨(실제 결함, `maxLength` 제거) ② 남은 타이머 1개는 MSW `delay` 타이머(테스트 결함, 검사를 둘로 나눔). 테스트 헬퍼가 가짜 타이머 없이 `advanceTimers`를 넘기던 결함도 수정 |
| RED 페이지·라우터 | `npx vitest run src/app/pages/LoginPage.test.tsx` | 셸에서 13건 실패. 테스트 기대 1건 수정: 안전하지 않은 `from`은 FE-D012대로 `/`(처음 테스트가 `/app`을 기대함) |
| GREEN 정적 검사 | `npm run lint` / `npm run typecheck` | 1차 실패: lint `react-refresh/only-export-components` 3건(컴포넌트 파일의 문구 상수 → `loginText.ts`·`otpText.ts`·`loginPageText.ts`로 분리), typecheck `RequireAuth.test.tsx` Context 값에 `completeLogin` 없음 3건(타입만 추가). 수정 뒤 종료 0 / 0 |
| GREEN 전체 | `npm test` | 30파일 505건 통과 |
| 빌드 | `npm run build` | 종료 0, check-dist 가안 표지 없음 |
| Playwright 설치 | `npm install -D --save-exact @playwright/test@1.65.0` | 1.65.0(2026-11-05 공개, `node >=20`, 의존 `playwright` 1.65.0, peer 없음). 1.65.1은 2026-11-13 공개라 14일 미만(FE-D008)이어서 쓰지 않음. lockfile +46행 |
| audit | `npm audit --omit=dev --audit-level=high` / `npm audit` | 운영 0건 / 전체 moderate 9(모두 기존 FE-D015 lint 체인, Playwright 관련 없음) |
| 브라우저 | `npx playwright install chromium` | 사용자 캐시(`%LOCALAPPDATA%\ms-playwright`)에 설치, 저장소 변경 없음 |
| E2E 구성 확인 | `npx playwright test --list` | 3건(E2E-01~03) |
| E2E 빠른 실패 | 환경변수 없이 / 없는 서버(`127.0.0.1:1`)로 `npx playwright test` | "E2E 환경변수 E2E_BASE_URL가 없습니다…" / "E2E 환경 미기동: Frontend dev 서버에 연결할 수 없습니다…"로 테스트 전 중단 |
| Compose 확인 | `docker compose -p yhs-e2e -f infrastructure/docker/e2e/compose.yml config --quiet`(임시 비밀번호 값 있음/없음) | 종료 0 / `required variable E2E_POSTGRES_PASSWORD is missing a value`. 컨테이너는 띄우지 않음 |
| 이미지 확인 | `docker image inspect`(로컬 이미지) | postgres `/var/lib/postgresql/data`·redis `/data` 익명 볼륨 선언, mailpit 볼륨 없음·내장 healthcheck `/mailpit readyz` |

**E2E 실행 (2026-11-27, 사용자 승인 "E2E 승인합니다", 자동 — Playwright 1.65.0 Chromium)**

환경: fe04 작업 트리(기준 커밋 8953906 + 커밋 전 변경). Backend는 fe04 `backend/` `:app:bootRun --no-daemon`(포트 18080), Frontend `npm run dev`(5173,
프록시 대상 `http://127.0.0.1:18080`), 서버 묶음은 `infrastructure/docker/e2e/compose.yml`(`yhs-e2e`). 비밀 값(DB 비밀번호, JWT·OTP HMAC·pepper 키, 더미
Google ID·Secret)은 Python `secrets`로 만들어 세션 전용 임시 폴더의 파일에만 두었다가(명령이 여러 번이라 같은 값이 필요) 끝난 뒤 지웠다. 값은 출력·기록하지 않았다.
가입은 Backend 설정대로 실제 HIBP를 호출했다. 보안 설정·Rate Limit은 바꾸지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 사전 | 포트 15432·16379·11025·18025·18080·5173 확인 | 모두 비어 있음, `yhs-e2e` 프로젝트 없음 |
| 1회차 기동 | `docker compose -p yhs-e2e -f infrastructure/docker/e2e/compose.yml down -v` → `up -d --wait` → bootRun → dev | 3개 healthy, health UP, 프록시 경유 `/csrf` 204 |
| 1회차 | `npm --prefix frontend run e2e`(Full) | **3건 통과**(E2E-01 7.3초, E2E-02 5.6초, E2E-03 1.1분, 합계 1.4분) |
| E2E-ENV 초기화 | bootRun 종료 → `down -v` → `yhs-e2e` 볼륨 0개 확인 → `up -d --wait` → bootRun | Flyway `Successfully applied 1 migration`(빈 DB에서 다시 적용), `/csrf` 204 |
| 2회차 | `npm --prefix frontend run e2e`(Full) | **3건 통과**(9.0초, 6.6초, 1.1분, 합계 1.4분) |
| 정리 | bootRun·dev 종료 → `down -v` → 남은 것 확인 | 컨테이너 0·볼륨 0. 5173에 남은 Vite node 프로세스(fe04 `vite.js` 확인) 1개를 종료한 뒤 포트 6개 모두 비어 있음. 비밀 값 파일 삭제 |

- E2E-ENV: 통과(`down -v`를 사이에 둔 2회 모두 통과, 끝난 뒤 `yhs-e2e` 컨테이너·볼륨 0개). Playwright 결과물은 실패가 없어 남지 않았고 저장소 안에도 없다.
- 관찰: bootRun 뒤 `backend/build-logic/.kotlin/`(Gradle Kotlin 세션 데이터)가 추적 외 파일로 생겼다. `.gitignore`에 없다. 지우지 않았고 커밋 대상이 아니다(후속 검토, 규칙 파일 변경은 승인 필요).
- 미실행: M-03(수동, 실제 Google 로그인 포함, 별도 승인), Safari.

**S6 자체 리뷰 반영 (2026-11-27, 사용자 결정 리뷰 Q1=a·Q2=a·Q3=a, [FE-D042](decisions.md#1-확정-결정))**

S6(Standards·Spec) 지적 12건 중 수용 1·2·4·5·6·8, Q1(로그인·OTP 공용 훅·실패 분류·공통 문구, SignupForm 제외), Q2, Q3를 반영했다. 지적 11은 거부, 12는 PR 본문 대상. S10은 0건.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/app/pages` | 5건 실패(기대한 이유): Q2 `completeLogin` false 안내·다시 로그인 링크 2건(`Unable to find role="alert"`·`role="link"`), Q3 사유 history state 3건(`expected { notice: … } to be null`) |
| 리팩터링·GREEN | `npx vitest run src/app src/features/login src/features/otp src/shared` | 20파일 251건 통과(공용 `formFailure`·`formFeedback`·`FormBanner`·`commonText`, 스타일 `shared/ui`로 이동, `RESEND_INTERVAL_SECONDS` → `otpApi.ts`, 사유 목록 `OTP_RESTART_REASONS`). `formFailure.test.ts`는 추출과 함께 쓴 특성 테스트(처음부터 통과, RED 아님) |
| Mutation | `OtpPage`의 `completeLogin` 결과 확인 제거 뒤 `OtpPage.test.tsx`, 복원 | 1건 실패 → 복원 뒤 2건 통과 |
| 전체 | `npm run lint` / `npm run typecheck` / `npm test` / `npm run build` | 0 / 0 / 32파일 520건 통과 / 0(check-dist 가안 표지 없음) |
| S5 재검증 | 같은 4개 명령, `git diff --check`, 변경 46파일 보이지 않는 문자·줄 끝 공백·비밀 값 패턴 | 0 / 0 / 520건 통과 / 0, 오류 없음, 0건 |
| S6 재리뷰 반영 | 지적 1~6 수용(배너 `FormBanner` 공용 사용, history state 타입 `loginFlowState.ts`, module 60초 → 상수 이름, `retryMinutes` → `shared/time`, 다시 로그인 링크 `from` 유지, 확인 429 테스트에 재발송 활성 단언), 7·9 거부, 8 오탐(`safeRedirect`가 `/login` 하위를 `/`로 바꿈). RED: `npx vitest run src/app/pages/OtpPage.test.tsx` 1건 실패(링크 `href`가 `/login`) → GREEN 3건 | 전체 lint 0, typecheck 0, 32파일 522건 통과, build 0 |
| S5 재검증 중 간헐 실패 → S4 | `npm test`(전체) | 1건 실패: `router.test.tsx` "인증 필요 경로 /app 은 미인증이면 /login?from=/app 으로 간다"(105ms, 상세 메시지는 남기지 않음). 단독 10회·동시 부하 24회·전체 6회 재현 0. 측정: 이 테스트는 평소 49~72ms라 `waitFor` 1초 초과는 아님(기각). 임시 진단 테스트(`[DEBUG-fe04r]`, 삭제 확인)로 "`router.state`가 `/login`이 된 직후 로그인 제목이 DOM에 아직 없는" 경합을 300회 중 3·4·10회 재현, 기다렸다가 찾으면(`findByRole`) 0회 |
| S4 원인·수정 | 테스트만 수정 | 원인: 라우터 상태가 화면 커밋보다 먼저 바뀌는데 테스트가 바로 `getBy`로 동기 조회. 제품 결함 아님. 같은 패턴 3곳을 기다렸다가 찾도록 바꿈: `router.test.tsx:31`, `LoginPage.test.tsx`(인증 표시), FE-03 테스트 `SignupPage.test.tsx:78`. 이번 LoginPage가 이전 Placeholder보다 무거워 드러난 것으로 추정(이전 코드와 비교 측정은 하지 않음) |
| S5 재검증 | `npm run lint` / `typecheck` / `npm test` 3회 / `build`, `git diff --check`, 변경 파일 스캔 | 0 / 0 / 522건 통과 3회 / 0, 오류 없음, 보이지 않는 문자·줄 끝 공백·비밀 값 0 |
| E2E 재실행(사용자 지시) | 위 "E2E 실행"과 같은 절차(새 비밀 값, `down -v` → `up -d --wait` → bootRun → dev → `npm --prefix frontend run e2e`) | **3건 통과**(7.7초, 6.0초, 1.1분, 합계 1.4분). 정리: `down -v` 뒤 컨테이너 0·볼륨 0, 남은 fe04 Vite node 1개 종료, 포트 6개 해제, 비밀 값 파일 삭제 |

### 2026-11-27 FE-04(Issue #26) CodeRabbit 리뷰 반영 — 기준 커밋 2f98e52 + 작업 트리(커밋 전)

인라인 2건을 지금 코드로 확인했고 둘 다 수용했다(S8). 모두 Claude가 실행했다. Backend·Docker는 실행하지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| CR-2 RED | `npx vitest run src/features/otp/otpApi.test.ts` | 6건 실패(기대한 이유: RFC 1123·시간대 없음·날짜만·오프셋·소수 초 10자리·로그인 성공 응답 RFC 1123을 받아들임). 정상 ISO 3건(`Z`, 소수 3·9자리)은 처음부터 통과 |
| CR-2 GREEN | `parseInstant`가 Backend Instant 형식(`^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,9})?Z$`)을 먼저 확인. `npx vitest run src/features/otp src/features/login src/app` | 119건 통과 |
| CR-1 재현 | 연결만 받고 응답하지 않는 임시 로컬 서버(127.0.0.1:18999, scratchpad) 대상으로 `timeout 25 npx playwright test` | 25초 안에 끝나지 않아 강제 종료(rc 124) |
| CR-1 수정 확인 | 점검 `fetch`에 `AbortSignal.timeout(5_000)`, 같은 명령 | 8초 만에 "E2E 환경 미기동: Frontend dev 서버에 연결할 수 없습니다…"로 종료(rc 1). 임시 서버 종료·포트 해제 확인 |
| 검증(S5) | `npm run lint` / `typecheck` / `npm test` / `build`, `git diff --check` | 0 / 0 / 32파일 531건 통과 / 0, 오류 없음 |

| S6·S10 | Standards·Spec 하위 리뷰, 보안 리뷰 | Spec 0건, S10 후보 0건, Standards 판단 3건: 1 FE-T030·로그인 경로 테스트 누락(수용: 테스트 2건 추가 — 공용 파서라 처음부터 통과, 형식 검사를 뺀 뮤테이션에서 2건 실패·복원 뒤 89건 통과), 2 형식 규칙 중복(수용: module은 FE-T031을 가리킴), 3 결정 ID 없음(Q1=a: [FE-D043](decisions.md#1-확정-결정) 기록, FE-T030·T031 근거 갱신) |

- 미실행: 실제 Backend E2E 재실행(이번 변경은 응답 시각 형식 검사와 E2E 사전 점검 시간 제한이며, 실제 Backend의 Instant 형식은 이전 E2E 3회에서 통과함).

### 2026-11-27 FE-04(Issue #26) CodeRabbit 2차 리뷰 반영 — 기준 커밋 faf88f4 + 작업 트리(커밋 전)

인라인 1건(`otpApi.ts:26` 없는 날짜 거부)을 지금 코드로 확인하고 수용했다(S8). Backend·Docker는 실행하지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 사실 확인 | `node -e`로 정규식·`Date.parse` 결과 출력 | `2026-02-30`→3월 2일, `2026-04-31`→5월 1일, `2023-02-29`→3월 1일, `T24:00:00`→다음 날 00시로 넘어가 통과. 13월·0월·32일·60분·60초는 이미 NaN으로 거부 |
| RED | `npx vitest run src/features/otp/otpApi.test.ts` | 4건 실패(위 4개 입력이 통과). 윤일 `2024-02-29T23:59:59.999999999Z`와 기존 정상 3건은 통과 |
| GREEN | 해석 결과 `toISOString()` 앞 19자(초 단위)를 입력과 비교. `npx vitest run src/features/otp src/features/login` | 94건 통과 |
| 검증(S5) | `npm run lint` / `typecheck` / `npm test` / `build`, `git diff --check` | 0 / 0 / 32파일 538건 통과 / 0, 오류 없음 |
| S6·S10 | Standards·Spec 하위 리뷰, 보안 리뷰 | S10 0건, Spec 0건(참고: 밀리초를 넘는 소수 초는 엔진마다 다를 수 있음, Safari·Firefox 미검증), Standards 판단 2건(근거 표기 → "FE-D043 (1) 세부"로 수정, throw 반복 → 아래 재구현으로 정리) |
| 엔진 의존 제거(Q1=a, 사용자 보완: 없는 날짜 자동 보정·0~99년) | `node -e` 실측 | `Date.UTC(50, …)` → 1950년(0~99년 함정 확인). 기대값은 구현과 무관하게 `setUTCFullYear`·`setUTCHours`로 미리 계산해 테스트에 고정 |
| RED | `Date.parse`를 NaN으로 바꾼 상태에서 `npx vitest run src/features/otp/otpApi.test.ts` | 6건 실패(정상 시각 6건이 `Date.parse`에 기댐). 범위를 넘는 값 7건(0·13월, 0·32일, 60분·60초, 1900-02-29)은 처음부터 거부 |
| GREEN | 정규식 그룹으로 연·월·일·시·분·초·소수를 꺼내 `new Date(0)`에 `setUTCFullYear`·`setUTCHours`로 넣고(소수는 밀리초로 잘라냄) 넣은 값과 `getUTC*`를 비교, `npx vitest run src/features/otp src/features/login` | 108건 통과 |
| Mutation | ① `setUTCFullYear` → `Date.UTC` ② 자동 보정 비교 끄기, 각각 `otpApi.test.ts` 실행 뒤 복원 | ① 0·50·99년 3건 실패 ② 12건 실패 → 복원 뒤 41건 통과 |
| 검증(S5) | `npm run lint` / `typecheck` / `npm test` / `build`, `git diff --check` | 0 / 0 / 32파일 552건 통과 / 0, 오류 없음 |

- 미실행: 실제 Backend E2E 재실행(정상 Instant 값은 그대로 허용, 이전 E2E 3회에서 통과), Safari·Firefox 확인(이번 재구현으로 엔진의 날짜 문자열 해석에는 기대지 않음).

### 2026-11-28 FE-06(Issue #32) E2E CI 연동 — 브랜치 `feature/32-frontend-e2e-ci`, 기준 커밋 b8b789c + 작업 트리(커밋 전)

로컬 L1·L2만 실행했다(Windows, Python 3.12.4, Node 24.19.0). Docker·Backend·E2E 환경은 띄우지 않았다. 결정·구성 원본은
[fe06-e2e-ci.md](../testing/fe06-e2e-ci.md)와 [FE-D044](decisions.md#1-확정-결정).

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED 감지 | e2e 분류·출력 테스트 추가 뒤 `python -B -I .github/ci/run_tests.py` | 16건 실패(`Result`에 `e2e` 없음, e2e 경로가 `both`) |
| GREEN 감지 | `detect_changes.py`에 `e2e` 영역·출력 | 113건 통과(기존 판정 테스트는 기대값 그대로, 출력 줄 테스트만 `e2e=run` 추가) |
| RED·GREEN Gate | 3개 대상 조합·`area=e2e`·`E2E_TARGET` 누락 테스트(기존 판정 사례는 e2e 인자만 더함) | 19건 실패 → 121건 통과 |
| RED·GREEN 결과 검증 | `e2e_report.py`(목록 대비 필수 집합) | 모듈 없음 → 143건 통과 → 뮤테이션 생존 2건을 잡는 테스트 2건 추가 |
| RED·GREEN 로그 필터 | `log_filter.py`(spring·compose·playwright Allowlist) | 모듈 없음 → 통과. 고친 것: 테스트 픽스처 공백 1곳, `cause=…Exception`이 긴 토큰으로 가려짐, `(1.4m)` 시간 형식, 빈 줄 |
| GREEN 스텁 검증 | `hibp_stub_check.py` | 통과. 테스트를 먼저 썼지만 RED 실행 결과는 따로 보지 않았다(다른 작업의 뮤테이션 실행을 멈춘 직후). 뮤테이션으로 대신 확인 |
| RED·GREEN 스텁 | `npx vitest run e2e/support/hibpStub.test.ts` | 모듈 없음 → MSW가 요청을 가로채 15건 실패(테스트를 TCP 소켓 요청으로 바꿈) → 응답 chunked로 1건 실패(`Content-Length` 명시) → 17건 통과 |
| Mutation | 감지 3, Gate 2, 결과 검증 7, 로그 필터 10, 스텁 검증 6, 스텁 9(매번 원본 복원) | 37건 모두 실패로 잡힘. 첫 로그 필터 실행은 중간에 멈춰 JWT 규칙 1줄이 지워진 채 남았고, 발견해 복구한 뒤 백업을 남기는 방식으로 다시 실행 |
| L1 Python | `python -B -I .github/ci/run_tests.py` | 182건 통과(기존 98건 포함) |
| L1 Frontend | `npm run lint` / `typecheck` / `npm test` / `build` | 0 / 0 / 33파일 569건 통과 / 0(checkDist 통과) |
| L1 수집 | `npx playwright test --list`, `--grep-invert @slow`, `npm run e2e:smoke -- --list` | 3건(스텁 단위 테스트 미수집) / 2건(E2E-01·02) / 1건(E2E-01) |
| L1 YAML | SchemaStore `github-workflow.json`·`github-action.json`(draft-07) 검증, run 블록 `bash -n`(Git Bash) | 5개 파일 오류 0, run 블록 18개 문법 오류 0·`${{ }}` 없음 |
| 실제 데이터 | 실제 `--list` JSON으로 `e2e_report` 판정, FE-04 로컬 E2E 출력·Backend 로그로 `log_filter` | PR 필수 2·FULL 필수 3 계산, 범위가 맞지 않으면 실패. 결과·집계 줄과 Spring 줄만 남고 그 밖은 가려짐 |
| 스텁 단독 | `node e2e/support/hibpStub.ts`(환경변수 없음 / 있음) | 종료 코드 1과 안내 / `/healthz` 200·통계 `health 1`. Windows Git Bash `kill`은 Node의 SIGTERM 처리기로 가지 않아 종료 코드 143 |
| 기타 | `git diff --check` | 오류 없음 |

- 미실행: L3·L4(GitHub), 필수 체크 전환(FE-U12). Linux 러너에서의 `ss`·`openssl`·`docker compose --wait` 동작과 단계별 시간은
  L3에서 확인한다.

로컬 E2E 회귀(2026-11-28, 사용자 승인 뒤, Windows·Docker 29.8.0·Chromium). 실행마다 새 비밀 값 파일(저장소 밖, 값 미출력),
시작 전·끝난 뒤 `yhs-e2e` `down -v`. 다른 Docker 프로젝트는 건드리지 않았다.

| 회차 | 구성 | 결과 |
| --- | --- | --- |
| 1 | test-spec 3장(dev 5173·`bootRun`·실제 HIBP), `npm run e2e` | 3 passed(1.4m). 첫 Backend 기동은 실행자가 `SPRING_DATASOURCE_PASSWORD`를 넘기지 않아 DB 인증 실패(절차 실수, 코드 결함 아님, CI는 두 변수를 함께 설정) → 넘겨서 다시 기동 |
| 2 | CI와 같은 방식: `:app:bootWar`(실행 WAR 1개) → HIBP 스텁(18099) → `java -jar`(`SERVER_ADDRESS=127.0.0.1`) → `npm run build` → `vite preview --host localhost --port 4173 --strictPort` | 준비 확인: 스텁 `/healthz` 200·health 200·preview 200·프록시 `/api/v1/auth/csrf` 204. 리스너 `127.0.0.1:18080`·`127.0.0.1:18099`·`[::1]:4173`(Windows는 localhost가 ::1) |
| 2 | 목록 JSON → `PLAYWRIGHT_JSON_OUTPUT_FILE` + `--reporter=list,json` 전체 → `log_filter --kind playwright` → `e2e_report --scope full` → `hibp_stub_check --min-ok 3` | 3 passed(1.2m). 필터 출력은 시작·결과 3줄·집계만. report PASS(실행 3·필수 3·@slow 1). 같은 결과를 `--scope pr`로 판정하면 FAIL(범위 밖 실행, PR의 @slow). 스텁 ok 3·unexpected 0·health 1(스텁이 떠 있는 동안 읽음) |
| 2 | PR 범위 `--grep-invert @slow` → `e2e_report --scope pr` → `hibp_stub_check --min-ok 5`(누적) | 2 passed, report PASS(실행 2·필수 2·@slow 0), 스텁 ok 5·unexpected 0 |
| 3 | 단언 3곳을 하나씩 일부러 실패(`sameSite 'Lax'`, 길이 1, 같음 true)시켜 `--grep E2E-0n`, 필터 없는 원본 출력 검사, 매번 복원 | 3건 모두 실패. 출력은 쿠키 속성 4개 차이, `Expected: 1 / Received: 0`, `Expected: true / Received: false`뿐이고 JWT·쿠키 `value`·4자리 OTP 문자열 없음. spec 복원 확인 |
| 정리 | 프로세스 종료(1회차 bootRun·Vite 자식 프로세스는 명령줄로 fe06 Worktree 것임을 확인한 뒤 종료), `down -v`, 실패 trace(OS 임시 `yhs-e2e`)·스텁 통계·비밀 값 파일 삭제 | 컨테이너·볼륨 0개, 15432·16379·11025·18025·18080·5173·4173·18099 닫힘 |

S5·S6(2026-11-28): S5 통과(Python 182, Frontend 0·0·569·0, 수집 3, YAML 5, diff 0) 뒤 S6 Standards·Spec 하위 리뷰에서 반영 10건(R1~R10),
유지 2건(FE-U11 상태·Q4 그 자리 정정은 사용자 결정), 보류 2건(스크립트 중복·감지 필드 묶음). 반영과 로컬 모의 검증:

| 항목 | 명령·방법 | 결과 |
| --- | --- | --- |
| R4 실패 단계 | `failed_step.py` 테스트 추가 → `python -B -I .github/ci/run_tests.py` | RED(모듈 없음) → GREEN 191건. Mutation 3건(취소 무시, 부분 일치 허용, 빈 표시) 모두 실패로 잡힘 |
| R2 대기 시간 | 스텁 대기 루프와 같은 줄을 서버 없는 18099(연결 거부)와 응답 없는 서버(18999)에 실행 | 두 경우 모두 42초에 자체 `::error`로 종료(Step 제한 60초). Backend·preview는 계산으로 최대 약 154초·45초(제한 180·60초) |
| R5 볼륨 확인 | Cleanup과 같은 줄을 로컬 `yhs-e2e`로 실행: 정상 `down -v` / `-v` 없이 `down` | 기동 중 컨테이너 3개, Mounts의 Docker 볼륨 2개, **두 볼륨 모두 프로젝트 라벨 없음**(라벨 검사만으로는 0개로 보여 잔존을 못 잡음). 정상: 남은 볼륨 0·실패 0. 남긴 경우: "볼륨 남음" 2건을 잡음 → 그 2개만 이름으로 삭제. 끝난 뒤 컨테이너·네트워크 0, 포트 닫힘 |
| R1·R3·R6~R10 | 문서·설명·import·이름 수정, 진단 `ps`·`logs`에만 임시 비밀번호 값 | — |
| S5 재검증 | Python / lint / typecheck / Vitest / build / `playwright --list` / YAML 스키마 / run 블록 `bash -n` / `git diff --check` | 191 통과 / 0 / 0 / 33파일 569 / 0 / 3건 / 5개 OK / 18개 OK / 오류 없음 |

- GitHub에서만 확인할 수 있는 것(실제 실패 실행의 실패 단계 기록, 러너의 볼륨 라벨 동작)은 fe06 Q15대로 L3·L4 실제 실행과 FE-U12로 넘긴다.
- S10 보안 리뷰(2026-11-28, 하위 리뷰): 기준(HIGH·MEDIUM, 신뢰도 8 이상)을 넘는 후보 0건. 확인 범위: 실행별 비밀 생성·마스킹·GITHUB_ENV
  (한 줄 값, 마스킹 먼저), `run:`의 PR 입력 사용 없음, GITHUB_OUTPUT 값(정수·고정값), 로그 필터 우회·워크플로 명령 삽입(접두어·`::` 끊기),
  결과·실패 단계·스텁 검증 출력(개수·고정 토큰), 스텁·preview·Backend loopback.
- S7 퀴즈: 미실행(사용자 결정 Q1=b, 수동 예외).

### 2026-11-29 FE-05(Issue #35) 인증 생명주기 — 브랜치 `feature/35-frontend-auth-lifecycle`, 기준 커밋 56fe9d6 + 작업 트리(커밋 전)

Windows, Node 24.19.0, Docker, Chromium. 결정 원본은 [FE-D045~FE-D054](decisions.md#1-확정-결정), 요구사항은 [test-spec.md](test-spec.md) FE-T042~FE-T052·E2E-04~08.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 단위 | 모듈마다 테스트를 먼저 쓰고 `npx vitest run <파일>` | authMarkers(모듈 없음 → 16 통과), authLock(모듈 없음 → 8), memberAuthApi(모듈 없음 → 통과, 테스트 쪽 MSW 204 본문 오류 1건 고침), refreshCoordinator(모듈 없음 → 29, 세대 다른 확인의 기대값 1건을 정책대로 고침), authState·sessionScope(13건 실패 → 43), apiClient 자동 복구(6건 실패 → 통과), authChannel(모듈 없음 → 13), memberAuthAdapter(모듈 없음 → 12, 테스트 헬퍼 기본값 1건 고침), classifyInitFailure(2건 실패 → 통과), AuthProvider 생명주기(17건 실패 → 20), OTP principal·verify 주입(3건 실패 → 통과), RedirectIfAuthenticated·LogoutButton(모듈 없음 → 10), 로그인 사유 안내(3건 실패 → 통과), router(3건 실패 → 통과), app 어댑터(모듈 없음 → 2) |
| RED 미관찰 | authMarkers의 "다른 탭이 지우면 따른다"·"결과 불명 메모리 대체" 2건은 수정 직후에 썼다 | 뮤테이션(메모리 표시를 항상 설정)으로 1건이 실패하는 것을 확인하고 복원 |
| 기존 테스트 기대값 변경 | 결정 변경에 따른 것만 | Deadline 15초 → 60초(FE-D046 (4)), OTP principal에서 `accessTokenExpiresAt` 제외(FE-D050), 세션 상실 리스너 인자에 사유 추가, 브리지 `reportSessionLost` → `recoverSession`, 인증된 상태의 가입 시나리오 → `/app` 이동(FE-D053), 가입 화면은 초기화 끝난 뒤 입력(로딩 표시) |
| lint·typecheck | `npm run lint` / `npm run typecheck` | 0 / 0(중간에 refs·react-refresh·unused 6건과 테스트 Context 목 타입을 고침) |
| Vitest 전체 | `npx vitest run` | 44파일 722건 통과(실패 0) |
| build | `npm run build` | 성공, checkDist 가안 표지 없음 |
| 수집 | `npx playwright test --list` / `--grep-invert @slow` | 8건 / 7건 |
| 로컬 E2E 1회차 | Full 8 → PR 7(HIBP 스텁, dev 서버) | **8 실패 / 7 실패**(기존 E2E-01~03 포함). 증상: 로그인 버튼이 "로그인 중…"에 10초 넘게 머묾 |
| S4 원인 분석 | 가입→로그인을 Backend에 직접 보내는 스크립트, Backend 스레드 덤프 | 로그인 응답이 FE와 무관하게 약 21초. 스레드가 SMTP 연결의 EHLO 이름과 Message-ID 생성에서 로컬 호스트 역방향 DNS(`InetAddress.getCanonicalHostName`)를 기다림. 이 PC의 이름 조회 지연이 원인(FE 회귀 아님). 실행 환경에만 `SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST=localhost`·`SPRING_MAIL_PROPERTIES_MAIL_HOST=localhost`를 넣자 21초 → 12초(EHLO만) → 약 3초. 저장소 코드·설정은 바꾸지 않음 |
| E2E-07 뮤테이션 | 잠금 안 `/me` 재확인을 건너뛰게 바꾼 뒤 E2E-07만 실행 | Refresh 2건으로 실패(기대 1). 복원 뒤 `MUTATION-` 표지 0건 |
| 로컬 E2E 2회차(공식) | 시작 전 `down -v` → Full 8 → PR 7(HIBP 스텁, dev 서버, 위 메일 환경변수) | **Full 8 통과(114초, E2E-03 66초) / PR 7 통과(47초)**. Backend 기동 20초. 스텁 `ok 15·unexpected 0`(`hibp_stub_check --min-ok 15` 통과). 끝난 뒤 `yhs-e2e` 컨테이너·볼륨 0, 포트 5173·18080·18099 닫힘, 임시 폴더·실패 trace 삭제 |
| 기타 | `git diff --check` | 오류 없음(줄바꿈 변환 경고만) |

자체 리뷰 반영(S6 Standards·Spec, S10 보안)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | Refresh 응답 memberId 비교, `allowRefresh:false`, 인증 탭의 로그인 알림 확인, 미인증 탭의 `/me`만 확인 테스트 4건 | 4건 실패 |
| GREEN | coordinator(Refresh 응답 주체 비교·`allowRefresh`), Provider(`checkInUse` 공용화, 로그인 알림 규칙) | 통과. 미인증 탭 테스트의 `/me` 기대 횟수 1건(3 → 2)을 고침 |
| 뮤테이션 | 미인증 탭 로그인 알림 확인을 `allowRefresh:true`로 되돌림 | Refresh 2건으로 실패(기대 1). 복원 |
| 정리 | `sessionEnded`→`sessionLost` 통일, `REASON_CHANGED`·`lock-timeout` 결과 삭제, 로딩 문구 `authText.ts`, principal 직접 비교, 생명주기 없는 logout `failed`, `send`의 불필요한 블록 제거 | 동작 변화 없음(기존 테스트 통과) |
| S10 | 보안 리뷰(하위 작업) | 신뢰도 8 이상 후보 0건 |
| S5 재검증 | lint / typecheck / `npx vitest run` / build / `git diff --check` / `MUTATION-`·`DEBUG-` 표지 검색 | 0 / 0 / 44파일 726건 통과 / 성공·checkDist 통과 / 오류 없음 / 0건 |
| 로컬 E2E 3회차(수정 코드) | 시작 전 `down -v` → Full 8 → PR 7(HIBP 스텁, dev 서버, 메일 환경변수) | **Full 8 통과(125초) / PR 7 통과(44초)**, E2E-07 6.6초 통과. Backend 기동 27초. 스텁 `ok 15·unexpected 0`(`--min-ok 15` 통과). 컨테이너·볼륨 0, 포트 닫힘, 임시 폴더·trace 삭제 |

- 미실행: GitHub CI(구현 PR 뒤), vite preview(4173) 방식 로컬 실행(CI 방식은 PR CI가 확인), 실제 HIBP 호출(이번 변경과 무관, 로컬 기본 절차의 실제 HIBP는 실행하지 않음), Safari·Firefox 수동 확인.
- 기록: S4 원인 정리를 처음 보고할 때 eli5(E1) 설명을 먼저 만들지 않았고, ⑤ 요청 단계에서 사후 보완했다(재실행 없음).

### 2026-11-29 FE-05(Issue #35) CodeRabbit 리뷰 반영 — 기준 커밋 a86ae5b + 작업 트리(커밋 전)

CodeRabbit 인라인 6건·범위 밖 1건·nitpick 1건, 모두 현재 코드에서 유효해 반영했다(S8). 이어서 반영분만 S6(Standards·Spec) 재리뷰와 S10을 했다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | coordinator(Refresh 허용 확인의 재사용 금지, 전송 전 CSRF 확보 실패), apiClient(복구 대기 중 호출자 취소), Provider(미인증 탭 `/me` 403 알림, Web Locks 미지원 로그아웃 경쟁) 테스트 5건 | 5건 실패. 로그아웃 경쟁 테스트는 처음에 준비 단계가 틀려(재인증 표시가 탭 메모리에 남음) 다른 이유로 실패 → 첫 `/me`를 403으로 바꿔 의도한 이유(늦은 `/me` 200으로 인증됨)로 실패하는 것을 확인 |
| GREEN | `ApiError.beforeSend`, `untilAborted`, inflight 키 `세대:refresh\|me`와 이어 실행, `adoptOtherTabLogin`의 세션 상실 알림·`endNoticeSeqRef` | 통과(auth·api 382건) |
| S6 재리뷰 반영 | 이어 실행이 앞선 확인 거부에도 진행, `ApiRequestError`만 전송 전 실패·그 밖 예외는 결과 불명, 쓰지 않는 `csrf-unavailable` 분기 정리, test-spec 테스트 파일 근거·module 분류 중복(FE-D048 참조로 축약) | RED 2건(예상 밖 예외, 거부 전파) → GREEN |
| 문서 | module(분류·single-flight·복구 대기·로그인 알림), test-spec(FE-T015 운영 어댑터 기준, FE-T044·045·048, 테스트 파일 근거), PROGRESS(결과 수치 제거) | — |
| S10 | 반영분 보안 리뷰(하위 작업) | 신뢰도 8 이상 후보 0건 |
| S5 | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 44파일 734건 통과 / 성공·checkDist 통과 / 오류 없음 |
| 로컬 E2E 4회차(CodeRabbit 반영 코드) | Full 8 → PR 7 | 통과(116초 / 44초) |
| 로컬 E2E 5회차(최종 코드) | 시작 전 `down -v` → Full 8 → PR 7(HIBP 스텁, dev 서버, 메일 환경변수) | **Full 8 통과(111초) / PR 7 통과(41초)**. Backend 기동 22초. 스텁 `ok 15·unexpected 0`(`--min-ok 15` 통과). 컨테이너·볼륨 0, 포트 닫힘, 임시 폴더·trace 삭제 |
| main 병합 시뮬레이션 | `git merge-tree --write-tree` (HEAD·작업 트리 vs `origin/main` f098089, BE-09) | 충돌 없음(실제 병합하지 않음) |

- 미실행: GitHub CI(PR에서 확인. CI는 BE-09가 병합된 main 기준으로 실행됨), `coderabbit review --agent`(CLI 미설치, 사용자 지시).
- 관찰: 이 PC는 Backend 메일 발송의 역방향 DNS 조회가 느려 로컬 E2E에 위 메일 환경변수가 필요했다. CI(Linux 러너)에는 해당하지 않는다고 보며 확인하지 않았다. test-spec 3장 절차 반영 여부는 후속 판단.

### 2026-11-29 FE-05(Issue #35) CodeRabbit 2차 리뷰 반영 — 기준 커밋 c2623a9 + 작업 트리(커밋 전)

CodeRabbit 인라인 4건, 모두 현재 코드에서 유효해 반영했다(S8). 이어서 반영분만 S6(Standards·Spec) 재리뷰와 S10을 했다. 모두 Claude가 실행했고 Backend는 실행하지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | Provider(앱 시작 확인 중 로그아웃 알림 뒤 늦은 `/me` 200, Web Locks 미지원), apiClient(복구 대기 중 세대 변경) 테스트 2건 | 2건 실패(늦은 결과로 `auth:7:USER:1`, 복구가 끝나지 않아 3초 시간 초과) |
| GREEN | `startInit`의 종료 알림 번호(`endNoticeSeqRef`) 비교, 복구 대기에 호출자 signal과 `sessionSignal(epoch)` 결합 | 통과(두 파일 47건) |
| S5 | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 44파일 736건 통과 / 성공·checkDist 통과 / 오류 없음 |
| S6 재리뷰 반영 | 시작 중 로그아웃 뒤 재로그인이면 미인증으로 남는 회귀(Spec), 세션 상실 경우 테스트 누락, 미인증 사유를 `initial`로 고정 확인, 복구 대기 타입·이름 정리(Standards) | RED 1건(재로그인 뒤 `unauth:initial:0`) → GREEN. 반영 안 함: 두 곳 확인의 헬퍼 추출(최소 변경), 사유를 알림 사유로 바꾸기(인증된 적 없는 탭은 FE-D051의 미인증 탭과 같게 `initial`) |
| 문서 | test-spec(FE-T041 PR 7건·전체 8건, 3장 기본 명령과 CI PR 범위 구분, FE-T045·FE-T048, 집계), module(복구 대기·앱 시작 알림 번호) | — |
| S5(재리뷰 반영 뒤) | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 44파일 738건 통과 / 성공·checkDist 통과 / 오류 없음 |
| S10 | 반영분 보안 리뷰(하위 작업) | 신뢰도 8 이상 후보 0건 |
| 로컬 E2E 6회차(최종 코드) | Full 8 → PR 7(HIBP 스텁, dev 서버, 메일 환경변수) | **Full 8 통과(1.9분) / PR 7 통과(42.7초)**. Backend 기동 20초. 스텁 `ok 15·unexpected 0`(`--min-ok 15` 통과). 컨테이너·볼륨 0, 포트 닫힘, 임시 폴더 삭제 |

- 미실행: GitHub CI(PR에서 확인), `coderabbit review --agent`(CLI 미설치, 사용자 지시).
- 차이 정리: [FE-D044](decisions.md#1-확정-결정) (2)의 실행 범위 문장(PR E2E-01·02, 전체 01~03)이 [FE-D054](decisions.md#1-확정-결정) (1)로 E2E-04~08이 더해진 뒤의 실제 범위(PR 7건, 전체 8건)와 달라, 사용자 결정(Q2=a)으로 FE-D044 (2)에 반영 문장을 덧붙였다(새 ID 없음, 규칙 변경 없음).
- Gate: check_skills가 S6·S10 앞 S5 Skill 호출 기록 없음(순서 위반 2건)을 보고했다. S5 명령은 S6 전에 실행했고(736건 통과) 반영 뒤 S5도 마쳤으므로, 사용자 결정(Q1=a)으로 충족으로 인정했다.

### 2026-11-29 FE-05(Issue #35) CodeRabbit 3차 리뷰 반영 — 기준 커밋 deabd61 + 작업 트리(커밋 전)

CodeRabbit 인라인 2건, 모두 현재 코드·문서에서 유효해 반영했다(S8). 순서는 S5 → S6 → 반영 → S5 → S10. 모두 Claude가 실행했고 Backend는 실행하지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | Provider: 앱 시작 결과가 미인증·인증일 때 확인 중 받은 로그인 알림, 종료 알림만 받은 경우(Web Locks 미지원 포함) 3건 | 2건 실패(미인증 결과에서 `/me` 재확인 없음, 인증 결과에서 다른 회원 미검출). 종료 알림만은 기존 동작 확인이라 처음부터 통과. 미인증 테스트는 처음에 준비 단계가 틀려(Web Locks 미지원 `/me` 401은 재인증 필요라 알림 무시가 맞음) `/me` 403 계정 사용 중지로 바꿔 의도한 이유로 실패하는 것을 확인 |
| GREEN | 초기화 중 받은 로그인 알림을 초기 결과 커밋 뒤 effect에서 한 번 처리(`loginAfterEndNoticeRef`) | 통과(auth·api 392건) |
| S5 | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 44파일 741건 통과 / 성공·checkDist 통과 / 오류 없음 |
| S6 재리뷰 반영 | 로그인 알림 처리 중복을 `handleOtherTabLogin`으로 정리, FE-D051 근거 열에 출처 추가(Standards) | 반영 안 함: `checkInUse` boolean 인자(기존 패턴), module·test-spec 서술(역할이 다른 문서), 초기 결과 커밋 직전 틈의 중복 `/me`·기존 경쟁(Spec, 결정적 재현 테스트 없음, 아래 관찰) |
| S5(재리뷰 반영 뒤) | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 44파일 741건 통과 / 성공·checkDist 통과 / 오류 없음 |
| S10 | 반영분 보안 리뷰(하위 작업) | 신뢰도 8 이상 후보 0건 |
| 로컬 E2E 7회차(최종 코드) | Full 8 → PR 7(HIBP 스텁, dev 서버, 메일 환경변수) | **Full 8 통과(1.9분) / PR 7 통과(42.5초)**. Backend 기동 23초. 스텁 `ok 15·unexpected 0`(`--min-ok 15` 통과). 컨테이너·볼륨 0, 포트 닫힘, 임시 폴더 삭제 |

- 문서: [FE-D051](decisions.md#1-확정-결정) (2)에 BFCache 복원의 60초 간격 예외를 보완(2-5 사용자 보완·FE-T048·코드와 같은 내용, 정책 변경 아님, 새 ID 없음). module·test-spec FE-T048·집계 갱신.
- 관찰(알려진 한계): `initDoneRef`가 켜진 뒤 초기 결과가 커밋되기 전의 짧은 틈에 로그인 알림이 오면 `/me`를 한 번 더 부를 수 있고(세대·인증 확인으로 무해), 같은 틈에 인증 탭 확인이 이전 principal 없이 돌 수 있다(이번 변경 전부터 있던 경쟁).
- 미실행: GitHub CI(PR에서 확인), `coderabbit review --agent`(CLI 미설치, 사용자 지시).

### 2026-11-28 FE-06(Issue #32) CodeRabbit 리뷰 반영 — 기준 커밋 ae0ac44 + 작업 트리(커밋 전)

인라인 2건을 지금 코드와 실제 데이터로 확인했다(S8). Docker·Backend는 실행하지 않았다.

| 단계 | 명령·방법 | 결과 |
| --- | --- | --- |
| CR-1 사실 확인 | 로컬 2회차 실제 목록·결과 JSON(FULL·PR)의 spec `id`·`file`·`line`·`column` 비교 | 세 테스트 모두 목록과 결과에서 같다 → 키에 넣어도 연결이 깨지지 않음. 지적 유효: 기존 키(파일, 제목)는 다른 describe의 같은 제목 테스트를 하나로 합친다 |
| CR-1 RED | 같은 파일·같은 제목·다른 줄(하나만 `@slow`) 테스트, 위치 필드 누락 테스트 추가 → `python -B -I .github/ci/run_tests.py` | 2건 실패("FULL에서 @slow 미실행", 위치 없는 결과 통과) |
| CR-1 GREEN | `_key`를 (id, file, line, column, title)로, 목록·결과가 같은 함수 사용, 형식이 다르면 해석 실패 | 193건 통과. 실제 JSON 재판정 FULL PASS(3·3·@slow 1), PR PASS(2·2·0) |
| CR-1 Mutation | 키를 (file, title) / (file, line, title)로 되돌림 | 1 실패로 잡힘 / 2 통과(이 회귀 테스트는 줄로도 구분됨, id·column은 같은 줄 두 테스트용 보조 구분자) |
| CR-2 경로 확인 | Backend main 로그 호출 검색, 로컬 2회차 실제 Backend 로그 검색, CI 비밀·테스트 비밀번호 형식 확인 | 공백 있는 인용 비밀 값이 필터로 가는 경로 없음(로그 호출은 memberId·stage·reason·예외 클래스, 실제 로그 일치 2줄은 `keyvalue` 클래스 이름, 비밀은 Base64·hex·base64url). 지시대로 **미적용** |
| 검증 | `git diff --check` | 오류 없음 |

### 2026-11-29 FE-07(Issue #40) 내 정보 화면·앱 레이아웃 — 브랜치 `feature/40-frontend-my-info-layout`, 기준 커밋 9735eab + 작업 트리(커밋 전)

Windows, Node 24.19.0, Docker, Chromium. 결정 원본은 [FE-D055~FE-D059](decisions.md#1-확정-결정), 요구사항은 [test-spec.md](test-spec.md) FE-T053~FE-T060·E2E-09.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 단위 | 모듈마다 테스트를 먼저 쓰고 `npx vitest run <파일>` | reportSessionEnd 4건 실패(`reportSessionEnd is not a function`) → 통과. memberProfileApi(모듈 없음 → 19 통과, 테스트 쪽 오류 2건: 요청 본문 옵션 이름 `data`·브리지 없는 session 요청은 `ApiRequestError`로 고침), MemberProfileProvider(모듈 없음 → 14), NicknameEditor(모듈 없음 → 13), AppLayout·라우팅(Header·`/app/me` 없음 7 실패 → 8) |
| 테스트 설계 수정(구현 결함 아님) | Provider StrictMode·세대 변경 테스트 | StrictMode에서 AuthProvider 초기화 `/me`도 두 번 돌아 호출 순서 가정이 틀림 → 고정 인증 Context로 분리. 가상 언마운트로 취소된 요청은 서버에 닿지 않을 수 있어 "서버에 닿은 마지막 요청의 값만 보인다"로 단언. 시간 지연(40ms) 대신 응답을 붙잡는 hold로 바꿈(폴링 간격보다 짧아 세대 변경 전에 도착) |
| 기존 테스트 변경 | 테스트용 Context 값에 `reportSessionEnd` 추가(5파일), E2E-04·05 `/me` 수 | 타입 맞춤만. E2E-04 `/me` 1 → 2, E2E-05 2 → 3(아래 S4), 프로필 로드(Header 닉네임) 뒤 집계 |
| Mutation | Provider 렌더링 시점 검사 제거(`visible = stored`) | 2건 실패로 잡힘(세대 변경 직후 이전 프로필 렌더, 세션 종료 뒤 렌더) → 되돌림 |
| lint·typecheck | `npm run lint` / `npm run typecheck` | 0 / 0 |
| Vitest 전체 | `npx vitest run` | 49파일 799건 통과(실패 0) |
| build | `npm run build` | 성공, checkDist 가안 표지 없음 |
| 수집 | `npx playwright test --list` / `--grep-invert @slow` | 9건 / 7건 |
| 로컬 E2E 1회차 | Full 9(HIBP 스텁, dev 서버) | 7 통과·**2 실패**(E2E-04 `/me` 기대 1·실제 2, E2E-05 기대 2·실제 3). E2E-09 통과 |
| S4 원인 분석 | E2E-04·05만 반복(결정적), 임시 진단 spec(`[DEBUG-a4f2]`, 삭제함)으로 `/me` 요청·응답 순서 기록 | `/app` 새로고침: 인증 복원 `/me` 200(+261ms) 뒤 앱 레이아웃 프로필 조회 `/me`(+285ms) 순차 1회. 공개 화면 `/` 새로고침은 1회, 중복 요청 없음. 원인 = FE-D056의 설계된 추가 조회, 제품 결함 아님. 해결 = 기대값 갱신 + Header 닉네임 표시 뒤 집계. E2E-04·05 `--repeat-each 3` 6건 통과 |
| 로컬 E2E 2회차(공식) | `down -v` 뒤 다시 기동(1회차 환경에서 가입 19회라 가입 IP 제한 10분 20회에 근접), Full 9 → PR 7 | **9 통과(118s 실측, 1.9m 보고) / 7 통과(42s)**. HIBP 스텁 `hibp_stub_check --min-ok 16` → ok 16·unexpected 0 |
| 정리 | Frontend·Backend·스텁 종료, `docker compose -p yhs-e2e ... down -v` | `yhs-e2e` 컨테이너 0·볼륨 0. 스텁 통계 파일 삭제 |
| 로컬 실행 환경 | 이 PC의 역방향 DNS 지연 회피 `SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST`·`SPRING_MAIL_PROPERTIES_MAIL_HOST`=localhost(FE-05 S4와 같음) | 저장소 변경 없음 |
| 미실행 | CI(`e2e-ci`·`frontend-ci`) | PR 이후. Backend 제품 코드 변경이 없어 `:app:build`·Gradle clean build는 실행하지 않음(④ 승인 7) |
| S6 반영 RED·GREEN | 지적 1(FE-D028 오류 필드 포커스)·지적 9(LOCAL username 빈 문자열 규칙 제거, FE-D060) 테스트 먼저 | RED 3건(지적 1: 2건, 지적 9: 1건) → 반영 뒤 통과. 나머지 지적(중복·타입·경계·문구 분리·문서 위치)은 동작 변화 없음 |
| S5 재검증(S6 반영 뒤) | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 49파일 799건 통과 / 성공·checkDist 통과 / 오류 없음(줄바꿈 경고만) |
| S10 보안 리뷰 | 1차(S6 반영 전 코드)·재실행(S6 반영·S5 재검증 뒤) | 두 번 모두 후보 0건(신뢰도 8 이상 없음) |
| S5 최종 | lint / typecheck / `npx vitest run` / build | 0 / 0 / 49파일 799건 통과 / 성공·checkDist 통과 |
| 로컬 E2E 3회차(최종) | `down -v` 뒤 기동, Full 9 → PR 7(HIBP 스텁, dev 서버) | **9 통과(118s 실측) / 7 통과(44s 실측)**. `hibp_stub_check --min-ok 16` → ok 16·unexpected 0 |
| 정리(최종) | Frontend·Backend·스텁 종료, `down -v` | `yhs-e2e` 컨테이너 0·볼륨 0, 스텁 통계 파일 삭제 |

#### Phase 5 CodeRabbit 1차(CR1·CR2) — 커밋 24b1cf9 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| CR1 RED·GREEN | 저장 중 입력 시도 단언 추가 → `npx vitest run src/features/profile/NicknameEditor.test.tsx` | 1건 실패(값이 바뀜) → `readOnly={saving}` 뒤 통과 |
| CR2 RED(공통 Client) | `apiClient.cookieLock.test.ts` 13건 | 11건 실패(옵션 없음), 2건 통과(옵션 없는 요청 회귀, 복구 사이 세대 변경 시 재요청 없음 — 기존 동작) |
| CR2 RED(인증) | `AuthProvider.authCookieLock.test.tsx` 7건 | 6건 실패(`runExclusive`·브리지 메서드 없음), 1건 통과(생명주기 없는 어댑터는 공통 Client가 이미 막음). 대기 중 로그아웃 테스트는 잠금이 요청 순서(FIFO)라는 점을 반영해 다른 탭 로그아웃 알림으로 다시 씀 |
| CR2 RED(프로필) | 명시적 가짜 잠금 브리지(`src/test/fakeAuthBridge.ts`)로 교체 후 profile 테스트 | 5건 실패(잠금 미사용, 전송 전/후 실패 구분 없음) |
| GREEN | `authCookieLock`·`runWithAuthLock`·`runExclusive`·AuthProvider 브리지·프로필 옵션·`beforeSend` 안내 | shared/api 155, features/auth 261, features/profile 50 통과 |
| Mutation | 잠금 우회(`if (false && runWithAuthLock …)`) / 전송 뒤 보유 상한 판정 제거 | 11건 실패 / 1건 실패로 잡힘 → 되돌림 |
| Vitest 전체 | `npx vitest run` | 51파일 823건 통과(실패 0) |
| lint·typecheck | `npm run lint` / `npx tsc -b --noEmit` | 0 / 0 |
| S6(CR 반영분) RED·GREEN | 보유 signal이 상한 아닌 이유(AbortError)로 끊긴 경우 테스트 추가 | 1건 실패(timeout으로 분류) → 보유 상한을 lockSignal 이유(`TimeoutError`)로만 판정하게 고친 뒤 통과. 함께 추가한 직렬화·해제 검증(같은 탭 로그아웃이 잠금을 쥔 동안 대기 뒤 세대 변경으로 미전송, PATCH 대기·최신 CSRF, 대기 취소 뒤 대기열 비움, 호출자 취소 뒤 잠금 해제)은 처음부터 통과(기존 동작 확인용 회귀) |
| S6 반영 뒤 | `npx vitest run` / lint / typecheck | 51파일 826건 통과 / 0(테스트 파일의 렌더 중 바깥 변수 대입 1건을 effect로 고친 뒤) / 0 |
| S10(CR 반영분) | 보안 리뷰 1회(S6 반영·S5 재검증 뒤) | 후보 0건 |
| `origin/main` 확인 | `git fetch` 뒤 `git merge-tree --write-tree HEAD origin/main`(main 3c882e6 = BE-10 #41) | 충돌 없음(main 쪽 변경은 backend·docs/member·global·policy) |
| S5 최종(CR 반영분) | lint / typecheck / `npx vitest run` / build | 0 / 0 / 51파일 826건 통과 / 성공·checkDist 통과 |
| 로컬 E2E 4회차 | 1차 기동 실패: Backend `member.otp.hmac-key가 Base64 형식이 아니다` — 원인은 로컬 실행 스크립트(저장소 밖)에서 Git Bash(MSYS)가 `/`로 시작한 난수 키 환경변수를 Windows 경로로 바꾼 것. 키가 `/`로 시작하지 않게 생성하도록 스크립트만 고침(제품·저장소 변경 없음) | 재기동 뒤 **Full 9 통과(135s 실측) / PR 7 통과(54s 실측)**. `hibp_stub_check --min-ok 16` → ok 16·unexpected 0 |
| 정리 | Frontend·Backend·스텁 종료, `down -v` | `yhs-e2e` 컨테이너 0·볼륨 0, 스텁 통계 파일 삭제 |

#### Phase 5 CodeRabbit 2차(CR3) — 커밋 e4cf778 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| CR3 RED·GREEN | `reportSessionEnd` 결과 불명 표시 테스트 2건 추가 → `npx vitest run src/features/auth/AuthProvider.reportSessionEnd.test.tsx` | 1건 실패(accountDisabled 뒤 표시가 남음, 나머지 1건은 reauthRequired·이전 세대 유지 확인으로 통과) → `clearRefreshState()` 추가 뒤 통과. features/auth 265 통과, lint·typecheck 0 |
| S6(CR3) | Standards·Spec 하위 리뷰 | 규칙 위반 0·Spec 지적 0. 판단 사항 중 테스트 구조(두 경우 분리, 제목의 작업 이력 제거) 반영 → 7건 통과. 공용 헬퍼로 묶기(여러 파일 리팩토링)·해제 순서 통일(`endSession` 성공 뒤 해제가 이전 세대 보고에 더 안전)은 보류 |
| S5 재검증·S10(CR3) | lint / typecheck / `npx vitest run` / build, 보안 리뷰 | 0 / 0 / 51파일 829건 통과 / 성공·checkDist 통과, S10 후보 0건 |
| S5 최종·로컬 E2E 5회차(CR3) | `down -v` 뒤 기동, Full 9 → PR 7(HIBP 스텁) | **9 통과(121s 실측) / 7 통과(44s 실측)**, `hibp_stub_check --min-ok 16` ok 16·unexpected 0, `yhs-e2e` 컨테이너·볼륨 0 |

#### Phase 5 CodeRabbit 3차(CR4, 문서만) — 커밋 e4730c2 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| CR4 유효성 | FE-D060 (1)·`memberProfileApi.ts` 45행 파서·`memberProfileApi.test.ts`(GOOGLE username 있음 거부, LOCAL 빈 문자열 허용)와 FE-T060 대조 | 유효: FE-T060이 "LOCAL만 username을 검사"로 GOOGLE null 조건을 빠뜨림 → FE-T060 문장만 FE-D060 (1)과 같게 고침(GOOGLE null, LOCAL 문자열·빈 문자열 포함). 제품·테스트 코드 변경 없음 |
| 검증(축소, 사용자 승인) | `git diff --check`, 변경 파일·diff 확인 | 오류 없음, 변경은 test-spec·regression-log뿐. lint·typecheck·Vitest·build·E2E·HIBP·Docker·Backend build는 이번 회차 미실행(문서만 변경, 사용자 승인 생략). 직전 실행 결과는 CR3 행 그대로 |

### 2026-11-29 FE-08(Issue #45) 비밀번호 변경·재설정 화면 — 브랜치 `feature/45-frontend-password`, 기준 커밋 0efb8a4 + 작업 트리(커밋 전)

Windows, Node 24.19.0, Docker, Chromium. 결정 원본은 [FE-D063~FE-D070](decisions.md#1-확정-결정), 요구사항은 [test-spec.md](test-spec.md) FE-T062~FE-T070·E2E-10·11.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED 1단위 | 검증·토큰 읽기·API·실패 분류 테스트를 먼저 쓰고 `npx vitest run src/features/password` | 4파일 실패(모듈 없음) |
| GREEN 1단위 | `passwordText`·`passwordValidation`·`resetToken`·`passwordApi`·`passwordOutcome`, `signupValidation` 길이 상수 export | `src/features/password`·`src/features/signup` 7파일 201건 통과(가입 검증 회귀 포함) |
| RED 2단위 | 화면·경로 테스트를 먼저 쓰고 실행 | 페이지 테스트 46건 실패(경로·화면 없음), 폼 테스트 2파일 실패(모듈 없음) |
| GREEN 2단위 | 폼 3개·페이지 3개·라우팅·로그인/내 정보 진입점 | 8파일 135건 통과 |
| 테스트 격리 수정(구현 결함 아님, S4) | CSRF 403 뒤 테스트들이 두 번째 요청을 못 보냄(MSW 핸들러 없는 `/csrf`) | 원인: 앱 단일 `apiClient`의 CSRF 무효 번호가 테스트 사이에 남음(FE-D021 정상 동작). 두 테스트 최소 재현 red 확인 → 테스트마다 새 XSRF 값과 `/csrf` 재발급 핸들러. 3회 47/47 통과, 임시 재현 파일 삭제 |
| lint·typecheck | `npm run lint` / `npm run typecheck` | 미사용 import 1건 수정 뒤 0 / 0 |
| Vitest 전체 | `npx vitest run` | 59파일 964건 통과(실패 0) |
| build | `npm run build`(checkDist 포함) | 성공, `check-dist: 가안 표지 없음` |
| 로컬 E2E 1회차 | 3장 절차(HIBP 스텁), Full | 11건 실패(기존 E2E-01~09 포함): 로그인 응답 대기 초과. S4: Backend 로그인 응답 약 21.6초(직접 측정 2회), jstack에서 Angus Mail이 EHLO 이름·Message-ID용 로컬 호스트 이름을 `InetAddress.getCanonicalHostName()`으로 구하며 로컬 주소 역방향 DNS 조회에 약 20초 대기. 이 PC의 환경 원인이며 FE-08 코드와 무관 |
| 로컬 실행 조건 변경(사용자 Q1=a) | 이번 로컬 실행의 Backend 기동 환경변수에만 `SPRING_APPLICATION_JSON={"spring":{"mail":{"properties":{"mail.smtp.localhost":"localhost","mail.host":"localhost"}}}}`를 더함. 처음에는 `mail.smtp.localhost`만 줬다가(로그인 약 12초) jstack으로 Message-ID 생성(`InternetAddress.getLocalHostName`)의 같은 조회를 확인해 `mail.host`를 더함. 저장소 코드·설정·절차 문서는 바꾸지 않음 | 로그인 응답 약 2.9초 |
| 로컬 실행 조건(공통) | 3장 절차 + 8번 HIBP 스텁(`MEMBER_PASSWORD_HIBP_BASE_URL=http://127.0.0.1:18099`), Backend `:app:bootRun`(Java 17, `BACKEND_PORT=18080`, `SERVER_ADDRESS=127.0.0.1`, `MEMBER_PASSWORD_RESET_LINK_BASE_URL`·`MEMBER_OAUTH_PUBLIC_BASE_URL=http://localhost:5173`, Google ID·Secret 더미, 키 3종·DB 비밀번호는 실행마다 난수로 만들고 출력하지 않음), Frontend dev 서버 5173(`FRONTEND_API_PROXY_TARGET=http://127.0.0.1:18080`), 실행 스크립트는 저장소 밖(세션 임시 폴더). 실행 사이마다 `down -v` 뒤 다시 기동 | — |
| 로컬 E2E 2·3회차(테스트 설계 수정) | Full | E2E-01~09 통과. E2E-10: 가입 직후 PENDING 계정은 재설정 메일 대상이 아님(MB-D034, 정상) → 첫 로그인으로 활성화한 뒤 진행하도록 수정. E2E-11: 로그아웃 뒤 주소가 `/login?from=…`라 주소 단언을 고침. 두 건 모두 다시 로그인 단계에서 429: 회원 단위 OTP 발급 간격 60초가 새 로그인에도 적용(MB-D017, 정상) → 첫 로그인 뒤 61초가 지난 뒤 다시 로그인하도록 수정 |
| 로컬 E2E 4회차 | `down -v` 뒤 기동, Full | 10 통과, E2E-07 1건 실패(Page A 잠금 상태 조회가 `held 0·pending 0`, 이 작업이 바꾸지 않은 테스트). 분류: 원인 미확인(간헐) |
| E2E-07 재현 확인 | `down -v` 뒤 기동, `--grep "E2E-07" --repeat-each 3` | 3/3 통과 |
| 로컬 E2E 5회차(최종) | `down -v` 뒤 기동, Full → `down -v` 뒤 기동, PR(`--grep-invert @slow`) | **Full 11 통과(4.3m) / PR 7 통과(43.1s)**. `hibp_stub_check --min-ok 11` ok 13·unexpected 0, `--min-ok 7` ok 7·unexpected 0 |
| 정리 | Frontend·Backend·스텁 종료, `down -v` | `yhs-e2e` 컨테이너 0·볼륨 0, 포트 18080·5173·18099 닫힘. 실패 실행의 trace·스냅샷(`yhs-e2e/test-results`)과 스텁 통계·임시 로그 삭제 |
| 관찰(노출 경로) | 실패한 E2E의 `test-results/*/error-context.md` | 접근성 스냅샷에 입력 칸 값(일회용 테스트 비밀번호)이 평문으로 들어감. 로컬 OS 임시 폴더이고 CI는 Artifact를 올리지 않음(FE-D044). 이번 실행분은 삭제함 |
| S6 리뷰 반영 | 결과 불명 안내를 변경·요청 화면도 alert로 통일, 재설정 화면 `onSuccess`에 진입 번호 검사, GOOGLE 판정 조건 주석, `current()` → `isCurrentRequest()`, 길이 문구를 `PASSWORD_MIN`·`PASSWORD_MAX`로 | 관련 8파일 135건 통과. Mutation: 요청 화면을 `statusBanner`로 되돌리면 role 단언 1건 실패 → 되돌림 |
| S5(S6 반영 뒤) | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 59파일 964건 통과 / 성공·checkDist 통과 / 0 |
| S10 보안 리뷰 | 1회(S6 반영·S5 재검증 뒤) | 후보 0건(신뢰도 8 이상 없음) |
| 비밀 정보 검사 | 변경·새 파일 35개에서 긴 토큰·키 형태, 비밀 이름 대입, 실제 이메일, 개인 키 머리줄 검색 | 실제 비밀값 0. 걸린 것은 테스트용 가짜 토큰 상수·화면 문구·테스트 비밀번호 문자열·예시 이메일 |
| 로컬 E2E 6회차(최종, S6 반영 코드) | `down -v` 뒤 기동, Full → `down -v` 뒤 기동, PR(`--grep-invert @slow`) | **Full 11 통과(4.3m) / PR 7 통과(43.4s)**. `hibp_stub_check --min-ok 11` ok 13·unexpected 0, `--min-ok 7` ok 7·unexpected 0 |
| 정리(최종) | Frontend·Backend·스텁 종료, `down -v`, 결과물 삭제 | `yhs-e2e` 컨테이너 0·볼륨 0, 포트 18080·5173·18099 닫힘, `yhs-e2e/test-results`·스텁 통계·임시 로그 없음 |

#### Phase 5 CodeRabbit 1차·PR CI 실패 — 커밋 3e7a9f9 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| PR CI e2e-ci(PR 범위) | GitHub Actions(사용자 전달) | 6 통과·E2E-07 1 실패 → `e2e_report` 필수 누락, Gate `e2e-ci` FAILED. 공개 로그는 Allowlist 줄만 보였고 오류 원문은 가려짐 |
| CodeRabbit 1·3 RED·GREEN | 제출 실패 오류 요약(`role="alert"`, FE-D028) 단언 추가 → 관련 Vitest | 6건 실패(요약 없음) → 세 폼에 요약 구현 뒤 8파일 137건 통과 |
| CodeRabbit 2 근거 | 대기 중 언마운트 → 204 → `onSuccess` 미호출 테스트 추가 | 현재 코드에서 바로 통과(언마운트 때 `ownerRef`가 null이라 이미 막힘). 코드 변경 없음 |
| E2E-07 재현(S4) | `down -v` 뒤 기동, `--grep "E2E-07" --repeat-each 20` | 18 통과·2 실패(약 10%) |
| E2E-07 원인(S4) | 임시 진단 테스트(요청 출처·잠금 상태 기록, 원인 확인 뒤 삭제) 15회 | 실패 회차: Page B의 앱 레이아웃 회원 프로필 `GET /me`(FE-D056)가 쿠키 삭제 뒤 나가 401 → B가 먼저 Refresh, 테스트는 이를 A의 Refresh로 붙잡음. 성공 회차는 조회가 삭제보다 먼저 끝남. FE-07부터 있던 테스트 경쟁 조건(제품 결함 아님). E2E-05도 같은 형태. 진단 중 가입 IP 제한(10분 20회, MB-D027) 429가 한 번 나 환경을 다시 기동함 |
| E2E-05·07 수정(사용자 Q1=a) | 쿠키 삭제 전 해당 Page의 Header 닉네임 표시(프로필 조회 완료) 대기 | `down -v` 뒤 E2E-07 15회 통과, 다시 `down -v` 뒤 E2E-05·07 각 8회 통과(E2E-07 누적 23/23) |
| S6(Phase 5 반영분) | Standards·Spec 하위 리뷰 | 문서 표준 위반 0, 명세 누락·범위 초과 0. 반영: test-spec FE-T064~066에 오류 요약 합격 조건, E2E-07 주석의 재현율 중복 기록 제거. 보류: 오류 요약 공통 컴포넌트화(리팩토링 금지 조건), `banner [title]` 선택자(E2E-04·05와 같은 기존 방식) |
| S5(Phase 5 반영 뒤) | lint / typecheck / `npx vitest run` / build / `git diff --check` | 0 / 0 / 59파일 966건 통과 / 성공·checkDist 통과 / 0 |
| S10(Phase 5 반영분) | 보안 리뷰 1회 | 후보 0건 |
| 로컬 E2E 7회차(Phase 5 최종) | `down -v` 뒤 기동, Full → `down -v` 뒤 기동, PR(`--grep-invert @slow`), 로컬 SMTP 조건은 위와 같음 | **Full 11 통과(4.3m) / PR 7 통과(43.2s)**. `hibp_stub_check --min-ok 11` ok 13·unexpected 0, `--min-ok 7` ok 7·unexpected 0. 정리: 컨테이너 0·볼륨 0·포트 닫힘·결과물 삭제 |

### 2026-11-30 FE-09(Issue #50) 인증 연동 검증 마무리 — 브랜치 `feature/50-frontend-auth-verification`, 기준 커밋 005b1d1 + 작업 트리(커밋 전)

Windows, Node 24.19.0, Python 3(anaconda), Docker 29.8.0, Chromium. 결정 원본은 [FE-D071~FE-D073](decisions.md#1-확정-결정), 요구사항은
[test-spec.md](test-spec.md) FE-T041·FE-T071·FE-T072·E2E-12·13. 앱 소스(`src`)와 Backend 코드는 바꾸지 않았다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED(CI 스크립트) | `test_oidc_stub_check.py`·`test_oidc_env_check.py` 작성, `test_e2e_report.py`에 `hibp_min_ok` 단언 추가 → `python -B -I .github/ci/run_tests.py` | 197건 중 실패 2·오류 3: 모듈 `oidc_stub_check`·`oidc_env_check` 없음, `Verdict.hibp_min_ok` 없음, GITHUB_OUTPUT에 `hibp_min_ok` 줄 없음(기대한 이유) |
| GREEN(CI 스크립트) | `oidc_stub_check.py`·`oidc_env_check.py` 작성, `e2e_report.py`에 `@google` 제외 `hibp_min_ok` | 217건 통과 |
| RED(OIDC 스텁) | `e2e/support/oidcStub.test.ts` 작성 → `npx vitest run e2e/support/oidcStub.test.ts` | 실패: `Cannot find module './oidcStub'`(기대한 이유) |
| GREEN(OIDC 스텁) | `e2e/support/oidcStub.ts` 작성 | 43건 통과 |
| lint·typecheck | `npm run lint` / `npm run typecheck` | 0 / 0 |
| Vitest 전체 | `npx vitest run` | 60파일 1009건 통과(실패 0). 영역별: e2e/support 60(+43), features/password 90 — test-spec 집계의 88은 FE-08 Phase 5(위 S5, 966건) 뒤 갱신되지 않은 값이라 이번에 함께 바로잡음 |
| build | `npm run build`(checkDist 포함) | 성공, `check-dist: 가안 표지 없음` |
| CI 스크립트 unittest | `python -B -I .github/ci/run_tests.py` | 217건 통과 |
| 로컬 E2E 1회차(Google만) | 3장 절차(HIBP·OIDC 스텁, 기동 전 `oidc_env_check.py` `passed=True`), `--grep @google` | 2 통과. E2E-12가 22.1초 — 이 PC의 메일 발송 역방향 DNS 지연(FE-08 위 1회차와 같은 원인) |
| 로컬 E2E 2회차(PR 범위) | 같은 환경 이어서 `--grep-invert @slow` | 7 실패(로그인 화면에서 OTP 화면 대기 10초 초과)·2 통과(@google). 원인은 위와 같은 환경 지연(FE-08 S4에서 확인한 것, 이번 변경과 무관) |
| 로컬 실행 조건 변경 | FE-08 위 표와 같은 로컬 실행 전용 `SPRING_APPLICATION_JSON`(`mail.smtp.localhost`·`mail.host`=localhost)을 Backend 기동 환경에만 더함. 저장소 코드·설정 변경 없음 | — |
| 로컬 E2E 3회차(PR 범위) | `down -v` 뒤 compose·두 스텁·Backend 재기동, `--grep-invert @slow` | **9 통과(49.1s)**. `oidc_stub_check --min-authorization 3 --min-denied 1 --min-token 2 --min-jwks 1` 통과(authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0), `hibp_stub_check --min-ok 7` ok 7·unexpected 0(기존 기준 `executed`=9였다면 실패) |
| 로컬 E2E 4회차(FULL) | `down -v` 뒤 compose·두 스텁·Backend 재기동, 인자 없이 | **13 통과(4.3m)**. OIDC 검사 통과(위와 같은 수치, jwks_ok 2), `hibp_stub_check --min-ok 11` ok 13·unexpected 0 |
| 관찰: JWKS 호출 | 두 실행 모두 token 2회에 JWKS 2회 | Backend가 ID Token마다 JWKS를 다시 받을 수 있음을 확인. FE-D072의 "JWKS ≥ 1, 상한 없음" 기준과 맞음 |
| Mutation(스텁 PKCE) | `oidcStub.ts`의 PKCE 비교를 항상 참으로 → Vitest | "PKCE verifier 불일치" 1건 실패로 잡힘 → 되돌림, 43건 통과 |
| Mutation(사전 검사 접두사) | `oidc_env_check.py`를 완전 일치 대신 접두사 비교로 → unittest | `test_near_miss_values_fail` 실패로 잡힘 → 되돌림, 217건 통과 |
| 음성 확인(설정 누락) | Backend를 `MEMBER_OAUTH_GOOGLE_*` 없이 기동(실제 Google 기본값) → `oidc_env_check.py`, 그다음 `--grep @google` | 사전 검사가 4개 변수 이름만 출력하고 실패. globalSetup이 "이동 대상이 가짜 OIDC 공급자가 아닙니다"로 테스트 시작 전에 중단, OIDC 통계는 health만 증가(authorization·token·jwks 변화 없음). globalSetup은 302를 따라가지 않아 실제 Google로 요청하지 않음 |
| 정리 | 서버 종료, `down -v` | 컨테이너 0·볼륨 0, 18080·18098·18099·5173 닫힘, 로컬 비밀 값 파일 삭제 |

| S5 | lint / typecheck / `npx vitest run` / build / `run_tests.py` / `git diff --check` | 0 / 0 / 60파일 1009건 / 성공·checkDist 통과 / 217건 / 0 |
| S6 리뷰 | Standards·Spec 하위 리뷰(기준 origin/main, 작업 트리) | 지적 처리는 아래 행. 유지: FE-D072 본문의 최소 기대치(사용자 승인 결정 원문, 정확한 기준 원본은 FE-T072로 명시), 거절의 이중 집계(FE-D072·FE-T071에 정의), Workflow의 OIDC 최소 기준 인자(④ 승인, 원본 FE-T072), test-spec 3장의 URL 나열(실행 절차) |
| S6 반영 RED | `test_oidc_env_check`에 포트 1024 미만·`SPRING_APPLICATION_JSON`·JVM 옵션의 oauth 덮어쓰기 단언, `oidcStub.test.ts`에 Spring 폼 인코딩 Basic(공백 → `+`)·빈 아이콘 단언 → 실행 | CI 2건·Vitest 2건 실패(기대한 이유: 검사 없음, `+`를 공백으로 풀지 않음, 아이콘 선언 없음) |
| S6 반영 GREEN | `oidc_env_check.py`(포트 범위를 스텁과 같게, 우선순위 높은 Spring 출처 검사, 쓰지 않는 `argv` 제거), `oidcStub.ts`(폼 디코딩, `<link rel="icon" href="data:,">`) | CI 219건 통과, 스텁 45건 통과 |
| S6 반영(동작 변화 없음) | `hibp_stub_check.py` 머리말을 `hibp_min_ok` 기준으로, `google.spec.ts`가 `ACCESS_COOKIE` 재사용·env를 한 번만 읽어 넘김 | lint 0 / typecheck 0 |
| S10 보안 리뷰(절차 미충족, 사용자 1회 예외) | `security-review` 호출 → 후보 탐색 하위 작업 | 하위 작업이 HTTP 429(사용량 한도)로 결과 없이 중단. 같은 범위를 세션에서 직접 검토: 후보 0건(스텁 HTML 주입·공개 CI 로그 비밀 노출·인증 검증 약화·운영 영향·fork PR 악용 확인). 독립 오탐 검증 하위 작업은 미실행. 정상 S10 절차 통과가 아니며, 사용자가 이번 1회 예외로 결과를 수용(2026-12-01) |
| S5(S6 반영 뒤, 2026-12-01) | lint / typecheck / `npx vitest run` / build / `run_tests.py` / `git diff --check` | 0 / 0 / 60파일 1011건 / 성공·checkDist 통과 / 219건 / 0 |
| 로컬 E2E 5회차(최종 FULL) | 3장 절차(HIBP·OIDC 스텁, 로컬 메일 조건 같음), 기동 전 `oidc_env_check.py` `passed=True`(mail 키만 든 `SPRING_APPLICATION_JSON`이 있는 상태), `down -v` 뒤 기동, 인자 없이 | **13 통과(4.4m)**. `oidc_stub_check` 통과(authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0), `hibp_stub_check --min-ok 11` ok 13·unexpected 0. 정리: 컨테이너 0·볼륨 0, 18080·18098·18099·5173 닫힘, 로컬 비밀 값 파일 삭제 |
- 미실행: GitHub CI(PR에서 확인), CI의 `/etc/hosts` 차단 단계(Linux 러너 전용, 로컬은 Windows라 실행 불가), 브라우저 route 차단 단언의
  Mutation(실제 Google로 이동시켜야 해서 하지 않음), Backend `:app:build`·Gradle clean build(Backend 변경 없음, ④ 승인 범위).
- 관찰: Windows 콘솔에서 Python 스크립트의 한글 출력이 깨져 보였다(코드 페이지 문제, Linux CI 해당 없음, 판정·종료 코드는 정상).
- 수동 검증 세션(FE-D073 (1): M-03·M-01·M-02·CR-1·BE-06 문구)과 정리 표는 수동 세션 뒤 이 절에 더한다. 그 전까지 해당 항목은 미실행이다.

#### 수동 검증 세션 진행 기록 (2026-12-01)

환경: compose `yhs-e2e`·Frontend 개발 서버(5173)는 Claude가, Backend(18080)는 사용자가 실제 Google OAuth Client로 기동했다. OIDC·HIBP 스텁 설정은 넣지 않았고
(사용자 창에서 관련 환경변수가 없음을 확인), Backend Google 시작 302의 이동 대상이 `https://accounts.google.com/o/oauth2/v2/auth`, `redirect_uri`가
`http://localhost:5173/api/v1/auth/oauth2/code/google`임을 Claude가 확인했다(state·nonce 값은 출력하지 않음). 로컬 메일 지연 회피 값은 E2E와 같다.

| 시점 | 내용 | 결과·근거 |
| --- | --- | --- |
| M-03 진행 중 | 재로그인 때 로그인 화면에 "요청이 많습니다. 잠시 뒤 다시 시도해 주세요."(Google `rate_limited`) 표시 | 원인 분석(S4) 진행 중. Redis 카운터(읽기 전용): IP 제한 `oauth-start` 2/30·`login` 3/30, 회원 OTP 발급 1h 2/5·24h 2/20, 실패 합산 키 없음, 콜백 3회 중 OTP 발급 2회. 유력 가설: 회원 단위 60초 OTP 발급 간격(MB-D017, `otp_issue.lua`). Backend 로그 확인 전이라 원인 미확정 |
| S4 결론(2026-12-01) | 코드 경로 2곳(`OAuthRateLimitFilter` IP 제한, `GoogleLoginSuccessHandler`←`OtpService.startForLogin`←`otp_issue.lua` 회원 OTP 제한)과 Redis 카운터로 판별 | **유력 원인: 회원 단위 60초 OTP 발급 간격(MB-D017) — 정책대로의 동작이며 결함 아님.** IP 제한·시간당 발급·실패 합산은 카운터로 배제, 콜백 3회 중 OTP 발급 2회. 확정 근거인 Backend WARN 로그 줄(`Google 로그인 처리 실패: reason=rate_limited, cause=TooManyRequestsException`)과 시각은 확인하지 못함(로그 미제공). 코드 수정 없음. 후속 후보(미결정): Google 경로는 302라 대기 시간을 안내하지 못함(FE-D038) |
| 진단 중 실수 | Redis `auth:otp:member:1:current`(현재 OTP Challenge ID) 값을 Claude 대화 출력에 한 번 노출 | 로컬 테스트 값, 최대 10분 유효, 저장소·문서에는 없음. 이후 스크립트에서 값 출력을 막음 |
| 로컬 제한 초기화(사용자 승인 1회) | 대상 Redis `yhs-e2e-redis-1`(127.0.0.1:16379, Backend 설정과 같음), 해당 회원 `members.id=1`(GOOGLE, 유일한 회원). 삭제: `ratelimit:oauth-start:<해시>`, `auth:otp:member:1:issue:1h`, `auth:otp:member:1:issue:24h`(각 1건). `ratelimit:login`·`fail:24h`·`last-issued`는 이미 없음. 유지: OTP Challenge·현재 포인터·인증 세션(`auth:refresh`)·Refresh 제한 키. `FLUSHALL`·`FLUSHDB` 미사용, 키 값 미출력, Backend 코드·제한 정책 변경 없음 | 초기화 뒤 health 200, Google 시작 302가 실제 Google로 이동(확인 요청 2회로 `oauth-start` 2/30). 이 초기화 이후의 수동 결과는 제한을 지운 상태에서 확인한 것이다 |
| 범위 재분류 | 사용자 결정(4라운드 Q1=a·Q2=a) → [FE-D074](decisions.md#1-확정-결정) | M-01·M-02·실제 HIBP·BE-06은 기존 증거로 해소, 추가 수동은 M-03 화면(320px·다크·대비)과 CR-1만 |

**이번 직접 검증 결과(사용자 Chrome, 실제 Google·실제 Backend)**

| 항목 | 확인 내용 | 결과 |
| --- | --- | --- |
| M-03 로그인 | 실제 Google 로그인 → OTP 화면 → Mailpit OTP → `/app` 진입 | PASS |
| M-03 쿠키 | Access·Refresh 인증 쿠키 존재, HttpOnly·Secure·SameSite=Strict, OAuth 임시 쿠키(`__Host-yhs_oauth`) 제거(값은 기록하지 않음) | PASS |
| M-03 실제 302 안내 | 재로그인 때 Backend 302 `/login?error=rate_limited` 실제 안내("요청이 많습니다. 잠시 뒤 다시 시도해 주세요.") 표시, 주소에서 `error` 제거 | PASS(안내·주소 처리). 제한이 걸린 원인은 위 표대로 미확정 |
| M-03 실제 취소 | 실제 Google에서 인증 취소 → "Google 로그인에 실패했습니다. 다시 시도해 주세요." 표시 | PASS |
| M-03 320px | 로그인 화면 정상 표시, `/app`은 눈에 띄는 가로 넘침 없음(눈으로 확인, `scrollWidth` 측정 아님) | PASS(관찰 기준) |
| M-01 | 로그인 뒤 `GET /api/v1/members/me`에서 `XSRF-TOKEN` 쿠키는 있고 요청에 `X-XSRF-TOKEN` 헤더 없음 | PASS. 운영 빌드에서는 확인할 수 없음(M-01 정의) |
| M-03 OTP 화면 320px | `/login/otp` 폭 320px | PASS |
| M-03 다크 모드·가독성 | DevTools `prefers-color-scheme: dark`로 로그인·OTP·`/app` 세 화면 | PASS(눈으로 확인, 대비 수치는 재지 않음) |
| CR-1 줄바꿈 | 가입 화면 320px, 대문자 20자 아이디의 "소문자로 바뀌어 가입됩니다" 안내 | PASS |
| CR-1 표시·숨기기 스타일 | 비밀번호 표시 토글의 눌림·해제 모양 | PASS |
| CR-1 확인 칸 토글 독립 | "비밀번호 확인" 칸 표시 토글이 따로 동작 | PASS |
| BE-06 안내 문구 화면(선택) | 비밀번호 칸 아래 길이 안내의 화면 표시 | 미확인(선택 항목, 자동 증거로 해소 — 아래 표) |

**FE-D073·FE-D074 정리 표(최종)**

| 항목 | 분류 | 결과·근거 |
| --- | --- | --- |
| M-03 실제 Google(로그인·OTP·`/app`·쿠키·실제 302 안내·실제 취소·320px·다크) | 이번 직접 검증 | 위 직접 검증 표 전부 PASS. 재로그인 제한 원인은 아래 S4 행 |
| M-01 | 이번 직접 검증 + 기존 증거 | 이번 PASS(`/me`), 이전 M-02 #3 PASS. 운영 빌드 미확인(정의상 불가) |
| CR-1 | 이번 직접 검증 | PASS 3건 |
| M-02 | 기존 증거로 해소 | 2026-11-27 PASS + 이후 변경 RED/GREEN. 한계는 위 표 |
| 실제 HIBP | 기존 증거로 해소 | 2026-11-27 M-02 #5. 이번에는 HIBP를 부르는 가입 제출을 하지 않음 |
| BE-06 가입 안내 문구 | 기존 증거로 해소 | FE-T024·FE-T028. 화면 모양은 미확인(선택) |
| 429 가입 버튼 비활성 | 사유 있는 미확인 | 자동 증거(FE-T026 429 처리) 참조. 제한 소진·Redis 조작·만료 대기로 재현하지 않음(FE-D073 (2)). 이번 세션에서 자연 발생 없음 |
| Safari·Firefox | 사유 있는 미확인 | Windows 환경에 Safari 없음, Firefox는 지원 브라우저 범위 밖(E2E는 Chromium) |
| 운영 빌드 XSRF | 사유 있는 미확인 | M-01 정의상 운영 빌드에서 확인 불가 |
| 개발 서버 실제 Backend proxy(FE-01 미실행) | 기존 증거로 해소 | FE-04 이후 로컬 E2E가 매번 개발 서버 proxy로 실제 Backend에 붙어 통과(이 절 로컬 E2E 포함) |
| vite preview(4173) | 기존 증거로 해소(CI) | PR·main CI `e2e-ci`가 preview로 실행(사용자 확인 기록). 로컬 직접 실행은 미실행 |
| E2E-07 간헐 실패 | 기존 증거로 해소 | FE-08 절 S4 원인 확인·수정, 23/23 통과 |
| 기존 PR GitHub CI | 기존 증거로 해소(기록 있는 것만) | 사용자 확인 기록이 있는 L3·L4·FE-07 main FULL. 그 밖은 [fe06 6.1](../testing/fe06-e2e-ci.md) FE-U12 점검표에서 "사용자 확인 필요" |
| FE-06 이월 원격 검증 | FE-U12 이월 | fe06 6.1 점검표 |

**기존 증거로 해소(이번에 다시 실행하지 않음, FE-D074 (1))**

| 항목 | 근거 | 한계 |
| --- | --- | --- |
| M-01(이전 확인) | 이 문서 FE-03 절 M-02 #3(2026-11-27) PASS, FE-T004 | 위 이번 직접 확인도 있음 |
| M-02 | 이 문서 FE-03 절 M-02 #1~7·#9(2026-11-27, Backend `d47736c`) PASS, #8은 FE-T026 자동만. 이후 CR-2~10·BE-06 변경은 FE-T024·FE-T026·FE-T028 RED/GREEN. 실제 가입 API 계약은 E2E 계정 생성(201)으로 실행마다 확인 | CR·BE-06 뒤 실제 Backend·브라우저 화면 조합은 다시 보지 않음 |
| 실제 HIBP | 같은 M-02 #5 유출 비밀번호 안내 PASS(로컬 기본 = 실제 HIBP) | 그날 실행 1회분 |
| BE-06 가입 안내 문구 | FE-T024(문구·9·10·30·31자 경계), FE-T028(길이 안내 상시 표시), FE-D033 (5) Backend 문구 대조 | 화면 모양은 CR-1 확인 때 같은 화면에서만 보임 |

#### Phase 5 CodeRabbit 리뷰 반영 — 커밋 7affe3a + 작업 트리(커밋 전, 2026-12-01)

| 단계 | 명령·내용 | 결과 |
| --- | --- | --- |
| S8 판정 | 인라인 4건·Architecture 2건을 코드와 대조 | 수용: CR-1(`_JAVA_OPTIONS` 누락, HotSpot이 읽는 JVM 옵션), CR-2(남는 위험 문구가 "E2E-12 실패로 드러난다"고만 적어 요청 이후에 드러난다는 점이 불명확), CR-3(`.github/ci/**`는 감지 규칙상 양쪽 분류라 이 PR로 E2E 전용 경로 조건을 볼 수 없음), CR-4(문서화만: 제한·globalSetup 유지). AR-1은 CR-1·CR-2로 처리(추가 네트워크 격리 없음). 보류: AR-2(통계 쓰기 실패 시 응답 없이 끝나 요청이 시간 초과로 실패하고, 처리되지 않은 Promise 거부로 스텁 프로세스가 종료돼 이후 요청도 실패한다. Playwright 실패 시 OIDC 검사 단계는 `if: success()`로 실행되지 않아 거짓 통과 경로가 없음) |
| CR-1 RED | `test_oidc_env_check`의 JVM 옵션 반복 대상에 `_JAVA_OPTIONS` 추가(`-Xmx512m` 허용·`-Dmember.oauth.google.token-uri` 거절) → `run_tests.py` | 1건 실패(`[] != ['_JAVA_OPTIONS']`, 기대한 이유) |
| CR-1 GREEN | `oidc_env_check.py` `JVM_OPTIONS`에 `_JAVA_OPTIONS` | 219건 통과 |
| CR-2·CR-4 문서 | test-spec FE-T072 JVM 옵션 목록, 3장 5번 반복 실행 조건(로그인 1차 인증 Full 기준 약 1회·Google 시작 7회/10분, `down -v`로 초기화), 9번 남는 위험(요청 뒤에야 드러남, 로컬 사전 차단 방법은 미결) | — |
| CR-3 문서 | fe06 6.1 "E2E 전용 경로 분류" 행: FE-09 PR CI로 확인 불가, Q15 (3)대로 FE-U12 이월 | — |
| S5 | `run_tests.py` / `git diff --check` / lint / typecheck / `npx vitest run` | 219건 / 0 / 0 / 0 / 60파일 1011건. E2E는 E2E 코드 변경이 없어 재실행하지 않음(미실행) |
| S6(Phase 5 반영분) | Standards·Spec 하위 리뷰(기준 HEAD 7affe3a, 작업 트리) | Spec 지적 0건. Standards 3건: 반영 2(test-spec 3장 5번의 제한 수치를 MB-D018·MB-D024 참조로, 9번의 본문 미결을 [FE-U14](decisions.md#2-미결)로 등록·참조), 유지 1(테스트의 JVM 옵션 목록은 기대값 명시용) |
| S10(Phase 5) | `security-review`, 범위 `git diff 005b1d1`(커밋 7affe3a + 작업 트리, main의 member 변경 제외) | 후보 0건(비밀 노출·스텁 HTML 주입·fork PR 악용·운영 인증 영향·난수·역직렬화 확인). 후보가 없어 오탐 검증 단계 해당 없음 |

### 2026-12-01 FE-10(Issue #55) 모든 기기 로그아웃 — 브랜치 `feature/55-frontend-logout-all`, 기준 커밋 fc0c25d + 작업 트리(커밋 전)

Windows, Node 24.19.0, Docker, Chromium. 결정 원본은 [FE-D075~FE-D078](decisions.md#1-확정-결정), 요구사항은 [test-spec.md](test-spec.md) FE-T073·FE-T074·E2E-14.
다른 기기 세션 폐기는 FE에서 실행하지 않았고 Backend MB-T096(`LogoutAllApiIntegrationTest`) 근거를 참조한다(FE-D078).

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | Worktree에서 `npm ci` | 296 패키지 설치(lockfile 그대로) |
| RED | 새 테스트(API·실패 분류·성공 전환·사유 문구·재시도 조건·화면)를 먼저 쓰고 6파일 `npx vitest run` | 7건 실패(`revokeAllSessions`·`completeSignOutAll` 없음, `signedOutAll` 문구 없음), 3파일 실패(모듈 없음). 같은 파일의 기존 48건 통과 |
| GREEN | `revokeAllSessions`, `logoutAllOutcome`·`logoutAllText`·`LogoutAllSection`, AuthProvider `finishSignOut`·`completeSignOutAll`, `signedOutAll`, 내 정보 화면 배치 | 6파일 88건 중 84 통과, 4건 실패 → 원인: 테스트 준비 오류(앱 시작 때 `/me`가 인증 복원·프로필 조회로 2회라 401 응답을 2번째에 둠, FE-D056). 3번째로 고친 뒤 12/12 통과. 제품 코드 결함 아님 |
| 잠금 경쟁 확인(④ 보완 2) | 잠금을 기다리는 다른 쿠키 잠금 요청이 있는 상태의 성공 테스트에, 204와 전환 사이 `setTimeout` 50ms를 임시로 넣어 실행 | 테스트 실패(대기 요청의 401로 세션 상실이 먼저 됨) → 임시 코드 제거 뒤 통과. 전환이 응답과 같은 마이크로태스크 흐름에 있어야 함을 테스트가 잡는다 |
| 테스트 대역 | 기존 테스트의 `AuthContext` 대역 8파일에 `completeSignOutAll` 추가 | typecheck 통과 |
| lint·typecheck | `npm run lint` / `npm run typecheck` | 0 / 0 |
| Vitest 전체 | `npm test` | 63파일 1051건 통과(실패 0) |
| 로컬 E2E 실행 조건 | 3장 절차 + HIBP·OIDC 스텁, FE-08·FE-09와 같은 로컬 전용 `SPRING_APPLICATION_JSON`(메일 `localhost`), 키·DB 비밀번호·Client Secret은 실행 프로세스 환경에서만 난수로 만들고 저장·출력하지 않음, 실행 스크립트는 저장소 밖. 기동 전 `oidc_env_check.py` `passed=True` | — |
| 로컬 E2E 사고 | 1회차 시작 때 기존 환경 확인 없이 `down -v` 실행 | 이미 있던 `yhs-e2e-mailpit-1` 컨테이너(출처 미확인)가 지워짐. 이후 스크립트는 `yhs-e2e` 컨테이너가 있으면 시작하지 않음. 1·2회차는 스크립트의 포트 확인 오류(PowerShell 오류 처리, Vite의 `::1` 전용)로 테스트 전에 멈춤 |
| 로컬 E2E 3회차 | FULL(인자 없이) → `down -v` 뒤 재기동 → PR 범위(`--grep-invert @slow`) | FULL 12 통과·2 실패, PR 9/9 통과. `oidc_stub_check` 통과(authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0), `hibp_stub_check --min-ok 12` ok 14·unexpected 0 |
| S4 원인 분석 | jsdom에서 실제 앱 라우터로 임시 진단 테스트(`[DEBUG-a4f2]`, 삭제함) 3회 | E2E-11: Playwright `name` 부분 일치로 Header `로그아웃`과 새 `모든 기기에서 로그아웃`이 함께 잡혀 strict mode 위반. E2E-14: 성공 뒤 주소가 `/login?from=%2Fapp%2Fme`(기존 Header 로그아웃도 3회 모두 같음, RequireAuth의 `from`)인데 새 단언이 `/\/login$/`. 둘 다 E2E 코드 문제, 제품 결함 아님 |
| E2E 수정 | E2E-11 Header 영역·`exact: true`로 Header 로그아웃만, E2E-14 주소 단언을 E2E-11과 같은 `/\/login(\?|$)/` | lint·typecheck 0 / 0 |
| 로컬 E2E 4회차(최종 FULL) | `down -v` 뒤 기동, FULL | **14 통과(4.6m)**. `oidc_stub_check` 통과(위와 같은 수치), `hibp_stub_check --min-ok 12` ok 14·unexpected 0. 정리: 컨테이너 0·볼륨 0, 18080·18098·18099·5173 닫힘, 로그·통계 파일 삭제. PR 범위는 3회차 9/9(그 뒤 바꾼 테스트는 둘 다 `@slow`라 PR 범위 밖) |
| S5 | lint / typecheck / `npm test` / `npm run build`(check-dist) / Playwright 목록 / `git diff --check` | 0 / 0 / 63파일 1051건 / 성공·가안 표지 없음 / 전체 14·PR 9 / 0 |
| S6 리뷰 | Standards·Spec 하위 리뷰(기준 origin/main fc0c25d, 작업 트리) | 지적 7건. 수용 3: FE-D077·FE-T074의 미인증 사유를 코드(④ 승인)대로 이 탭 `signedOutAll`로 정정, FE-D076·FE-T074에 ④ 분류표(전송 전 실패·429·계약 밖 4xx 재시도, 그 밖 503·5xx·예상 밖 2xx 결과 불명, 401 뒤 Refresh 결과별) 반영, `LogoutAllSection` 이름 정리(`resetToStart`·`cancelConfirm`·`pendingFocusRef`, 동작 변경 없음). 유지 4: 주체 타입 중복(profile→auth 의존 방향), key 문자열, 실패 분류 앞부분 중복(API별 의미), `signal` 매개변수(기존 API 모양) |
| S5(S6 반영 뒤) | lint / typecheck / 관련 2파일 / `npm test` / build / `git diff --check` / 문서 재검색 | 0 / 0 / 16건 / 63파일 1051건 / 성공 / 0 / FE-D076·077·FE-T074·module 일치. E2E는 재실행하지 않음(사용자 지시, 미실행) |
| S10 | `security-review`, 범위 `git diff origin/main`(fc0c25d) + 새 파일 | 후보 0건(요청 경로·세션 상태 전환·리팩터링 순서·탭 알림 내용·값 노출·이동 경로·XSS 확인). 후보가 없어 오탐 검증 단계 해당 없음 |

### 2026-12-01 FE-10(Issue #55) CodeRabbit 리뷰 반영 — 기준 커밋 f7d3858 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| CR-1 확인 | `apiClient.ts`의 CSRF 발급 실패 경로 확인 | 유효: `GET /csrf`의 HTTP 오류가 `beforeSend: true`로 던져지는데, 전송 전 500·코드 없는 503이 `unknown`으로 분류됨(revoke-all은 보내지 않음) |
| CR-1 RED | `logoutAllOutcome.test.ts`에 전송 전 500·코드 없는 503·전송 전 401·전송 전 취소 4건 추가 → `npx vitest run src/features/auth/logoutAllOutcome.test.ts` | 2건 실패(기대 `retry`, 실제 `unknown`), 나머지 19건 통과 |
| CR-1 GREEN | 취소는 `silent` 유지, 그 밖의 `beforeSend`는 상태 코드와 관계없이 `retry` | 관련 3파일 37건 통과, lint 0·typecheck 0 |
| S5 | lint / typecheck / `npm test` / build(check-dist) / `git diff --check` | 0 / 0 / 63파일 1055건 / 성공·가안 표지 없음 / 0. E2E는 분류 함수만 바뀌어 재실행하지 않음(미실행) |
| AR-1 확인 | 코드 대조(구현 없음) | 성립: 공통 잠금은 인증 여부·세대만 다시 확인하고(`AuthProvider.tsx:197`, `apiClient.ts:181·191`), memberId는 `/me` 확인 절차에서만 비교(`refreshCoordinator.ts:83`). 다른 탭 로그인을 이 탭이 알기 전에 보낸 요청은 새 회원 쿠키로 나간다. 정책 승인 전 구현하지 않음 |
| AR-1 결정 기록(사용자 결정, 코드 변경 없음) | 문서만 | FE-D079(현재 한계·Backend 검증 방향·FE-11 착수 전 해결), member MB-U11 등록, frontend·member PROGRESS 차단 요소·후속 안건, module As-Is 한계. passwordOutcome 같은 패턴은 후속 수정 후보로 기록 |
| S6(Phase 5 반영분) | Standards·Spec 하위 리뷰(기준 f7d3858, 작업 트리) | 지적 7건. 반영 2: 전송 전 `invalid-response` 회귀 테스트 추가(22/22), passwordOutcome 후속 후보를 PROGRESS 차단 요소에서 module 비밀번호 한계로 이동. 사용자 결정 Q1=a: member 문서 변경은 FE-D004 일회성 예외로 유지하고 표지 기록, MB-U11 회원 탈퇴는 적용 후보로 낮추고 반복 문장은 FE-D079 참조로 줄임. Q2=a: FE-11 선행 범위는 Backend 계약·구현과 FE-10 화면 적용. 유지: 원본 소속(사용자 결정이라 FE-D079가 원본), `/me` 방식 미채택 문장 |
| S5(⑤ 전) | lint / typecheck / `npm test` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 63파일 1056건 / 성공·가안 표지 없음 / 0 / 0건. E2E는 분류 함수·문서만 바뀌어 재실행하지 않음(미실행). S7은 사용자 결정으로 생략 |
| S10(Phase 5) | `security-review`, 범위 `git diff HEAD`(f7d3858 대비 작업 트리) | 후보 0건(`beforeSend`가 붙는 경로가 모두 본 요청 전송 전인지, 분류가 화면 문구만 바꾸는지, 취소 우선, CSRF 처리 불변, 값 노출 없음 확인). 후보가 없어 오탐 검증 단계 해당 없음 |

### 2026-12-01 FE-13(Issue #60) 예상 memberId 전송·409 처리 — 브랜치 `feature/60-frontend-expected-member-id`, 기준 커밋 db5cdf4 + 작업 트리(커밋 전)

Windows, Node 24.19.0, Docker, Chromium. 결정 원본은 [FE-D080](decisions.md#1-확정-결정), 계약은 member MB-D048(BE-14 #59 예정, 아직 main에 없음), 요구사항은 [test-spec.md](test-spec.md) FE-T074·E2E-14.
이 작업 시점의 main Backend는 revoke-all 본문을 읽지 않는다(MB-D048 ⑤). 409 불일치의 실제 Backend 검증은 미실행이고 BE-14 통합 테스트가 근거다(FE-D080 (4)).

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | Worktree에서 `npm ci` | 296 패키지 설치 |
| RED | 본문 `expectedMemberId`·`mismatch` 분류·화면 주체 비교·409 재인증 필요·페이지 통합 테스트를 먼저 쓰고 4파일 `npx vitest run` | 9건 실패(본문 없음, `mismatch` 없음, 화면 주체 비교 없음, 409 처리 없음, 두 번째 인자 자리), 기존 53건 통과 |
| GREEN | `revokeAllSessions(client, expectedMemberId)`, `logoutAllOutcome` `mismatch`, `LogoutAllSection` 화면 주체 `owner`(다르면 미전송)·409면 `reportSessionEnd(화면 세대, 'reauthRequired')`, 내 정보 화면이 `owner` 전달 | 4파일 62건 통과. lint 0(테스트 대역 매개변수 3건 정리 뒤)·typecheck 0 |
| Vitest 전체 1회차 | `npm test` | 2건 실패: `eslintBoundaries.test.ts`(shared → features), `SignupForm.test.tsx`(409 아이디 중복). 이번에 바꾸지 않은 파일, 두 파일만 다시 실행하면 83/83 통과 |
| Vitest 전체 2회차 | `npm test` | 63파일 1065건 통과. 1회차 2건은 원인 미확인(간헐) |
| E2E-14 본문 단언 | `e2e/session.spec.ts` E2E-14에 본문 `expectedMemberId` = 같은 BrowserContext의 `/me` memberId 단언 | lint·typecheck 0, Playwright 목록 14건 |
| 로컬 E2E 실행 조건 | 3장 절차 + HIBP·OIDC 스텁, FE-08·FE-09·FE-10과 같은 로컬 전용 `SPRING_APPLICATION_JSON`(메일 `localhost`), 비밀 값은 실행 프로세스 환경에서만 난수, 실행 스크립트는 저장소 밖, 기존 `yhs-e2e` 컨테이너가 있으면 시작하지 않음. 기동 전 `oidc_env_check.py` `passed=True` | — |
| 로컬 E2E 1회차(FULL) | `down -v` 뒤 기동, 인자 없이 | 13 통과·1 실패(E2E-04). **E2E-14 통과**: 현재 main Backend가 새 본문을 무시하고 204. `oidc_stub_check`·`hibp_stub_check --min-ok 12` 통과 |
| S4 원인 분석 | E2E-04만 `--grep "E2E-04" --repeat-each 10`, 출력 전체 보존 | 1/10 재현: `{ me: 3, refresh: 0 }`(기대 `me: 2`). 실패 회차 trace 시각: `/app` 제목 표시 뒤 카운터를 붙이고 새로고침한 순간 앱 레이아웃의 회원 프로필 조회 `GET /me`(FE-D056)가 나갔다가 취소(-1)되고, 새로고침 뒤 정상 `/me` 2회. 원인 = E2E-04에만 프로필 조회 완료 대기가 없어 생기는 테스트 경합(E2E-05·07은 FE-08 S4 때 같은 대기 추가). FE-13 변경(`/app/me`)과 무관 |
| E2E-04 수정(사용자 승인, ④ 범위 확대) | 카운터를 붙이기 전에 Header 닉네임 표시 대기 1줄 추가. 다른 테스트·제품 코드 변경 없음 | lint·typecheck 0 |
| E2E-04 반복 검증 | `down -v` 뒤 기동, `--grep "E2E-04" --repeat-each 10` | 10/10 통과 |
| 로컬 E2E 2회차(최종 FULL) | `down -v` 뒤 기동, 인자 없이 | **14 통과(4.9m)**. `oidc_stub_check` 통과(authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0), `hibp_stub_check --min-ok 12` ok 14·unexpected 0. 정리: 컨테이너 0·볼륨 0, 18080·18098·18099·5173 닫힘 |
| S6 리뷰 | Standards·Spec 하위 리뷰(기준 origin/main db5cdf4, 작업 트리) | 규칙 위반 0. 지적 6건: 반영 3(세대가 바뀐 뒤 409 무시를 직접 확인하는 통합 테스트 추가, `ScreenOwner` export 제거와 profile 타입을 따로 두는 이유 주석, 내 정보 화면이 `owner`를 그대로 전달), 유지 3(통합 테스트 헬퍼 모양은 FE-10 단언 여러 곳 수정이 필요해 유지, E2E Header 닉네임 대기 헬퍼화는 다른 E2E로 범위가 넓어져 유지(사용자 지시)) |
| S6 반영 뒤 관련 테스트 | lint / typecheck / `npx vitest run src/features/auth src/app/pages/MyInfoPage.logoutAll.test.tsx` | 0 / 0 / 20파일 중 1건 실패(`AuthProvider.test.tsx` "retry 연달아 두 번", 이번에 바꾸지 않은 파일). 그 파일만 3회 다시 실행하면 31/31씩 통과 → 원인 미확인(간헐, 병렬 부하 때만) |
| S10 | `security-review`, 범위 `git diff origin/main`(db5cdf4) | 후보 0건(expectedMemberId 출처와 화면·인증 주체 비교, 409 분류와 재인증 필요의 세대 확인, 인증 범위·잠금·CSRF 불변, memberId가 URL·storage·로그·탭 알림으로 새지 않음, 위험 렌더링 API 없음). 후보가 없어 오탐 검증 단계 해당 없음 |
| S5(⑤ 전) | lint / typecheck / `npm test` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 63파일 중 1건 실패(`AuthProvider.test.tsx` "retry 연달아 두 번", 전체 실행에서 두 번째) / 성공·가안 표지 없음 / 0 / 0건 |
| S4(간헐 실패) | 그 파일 단독 3회, `src/features/auth` 3회, 전체 2회 다시 실행 | 모두 통과(재현 안 됨, 실패 메시지 미확보). 전체 실행 기준 5회 중 2회 실패. 원인 추정: 이 테스트는 FE-13 변경 파일을 실행 코드로 import하지 않아 main과 같은 코드를 실행하고, 초기화 마감 `deadlineMs` 1초와 `waitFor` 기본 1초에 묶여 있어 병렬 부하로 이벤트 루프가 밀리면 실패하는 시간 의존 테스트로 보임(확인 안 됨). FE-13 범위 밖, 고치지 않음 |

### 2026-12-02 FE-11(Issue #63) 회원 탈퇴 화면 — 브랜치 `feature/63-frontend-withdrawal`, 기준 커밋 87525be + 작업 트리(커밋 전)

Windows, Node 24, Docker, Chromium. 결정 원본은 [FE-D081](decisions.md#1-확정-결정)~[FE-D085](decisions.md#1-확정-결정), 계약은 member MB-D045·MB-D046·MB-D048(BE-13 #51, BE-14 #61로 main에 있음), 요구사항은 [test-spec.md](test-spec.md) FE-T075~FE-T077·E2E-15.
AR-1([FE-D079](decisions.md#1-확정-결정)) 해결 근거: 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`의 실제 Backend 검증은 BE-14 통합 테스트(member MB-T129~MB-T132)와 BE-14 Merge 뒤 main FULL E2E 통과(사용자 확인, 2026-12-02, 실행 기록은 직접 확인하지 않음)다([FE-D080](decisions.md#1-확정-결정) (5)). FE E2E는 불일치 409를 만들지 않는다(FE-D085).

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 준비 | Worktree에서 `npm ci` | 설치 성공 |
| RED | 새 테스트 4파일(`withdrawalApi`·`withdrawalOutcome`·`WithdrawalForm`·`WithdrawalPage`)과 기존 3파일에 사례 추가(`RequireAuth` withdrawn 이동, `AuthProvider.lifecycle` withdrawn 전환, `LoginPage.reason` 문구) → 7파일 `npx vitest run` | 4파일 모듈 없음 + 3건 실패(`withdrawn` 사유·문구·가드 이동 없음). 기대한 이유 |
| GREEN | `features/withdrawal`(API·분류·문구·폼), `WithdrawalPage`·경로·내 정보 링크, `SessionEndReason` `withdrawn`·`completeSignOutAll(세대, 사유)`·`RequireAuth` withdrawn 이동 | 7파일 134/135. 1건(401 뒤 Refresh 401)은 테스트 준비 오류(복구가 Refresh 전에 `/me`를 먼저 확인하는데 `/me`를 계속 200으로 둠) → 모든 기기 로그아웃 테스트와 같은 `/me` 순서로 고쳐 135/135 |
| 변이 확인 | `WithdrawalForm`의 응답 반영 전 세대·주체 확인 2곳을 지운 상태로 `WithdrawalForm.test.tsx` 실행 뒤 원복 | 2건 실패(이전 세대 202·204 반영) → 원복 뒤 통과. 임시 백업이 스크래치패드가 아닌 사용자 Temp에 생겨 사용자 승인 뒤 그 파일 1개만 삭제(원본과 동일성 확인) |
| 정적 검사 | lint / typecheck / Playwright 목록 | 0 / 0 / 15건(PR 범위 `--grep-invert @slow` 9건) |
| Vitest 전체 1회차 | `npx vitest run` | 67파일 중 1건 실패(`AuthProvider.test.tsx` "retry 연달아 두 번", FE-13 S4에서 기록한 병렬 부하 간헐 실패와 같은 테스트) |
| Vitest 재확인 | 그 파일 단독 3회, 전체 2회차, 전체 JSON 실행 | 31/31 ×3, 67파일 1156건 통과, 67파일 1156건 통과. 이번 변경은 `completeSignOutAll`에 선택 매개변수를 더한 것뿐이고 retry 경로는 바꾸지 않음. 원인 미확인(간헐), S4 미호출 |
| 로컬 E2E 시도 1·2 | 저장소 밖 실행 스크립트(스크래치패드) | 테스트 실행 전 중단: PowerShell 5.1이 BOM 없는 UTF-8 스크립트를 잘못 읽음, `Stop` 설정에서 docker stderr를 오류로 처리. 정리 뒤 컨테이너·볼륨 0 |
| 로컬 E2E 1회차(FULL) | 3장 절차 + HIBP·OIDC 스텁, 비밀 값은 실행 프로세스 환경에서만 난수. **FE-08부터 쓰던 로컬 전용 메일 호스트 이름 조건을 빠뜨림** | 2 통과(E2E-12·13)·13 실패: LOCAL 로그인을 거치는 모든 테스트가 `인증 번호 확인` 제목 없음. trace: `POST /auth/login`이 10초 동안 응답 없음(status -1), 가입·`/me`·Refresh는 정상 |
| S4 원인 분석 | 환경을 띄운 채 가입 → 로그인 1차 인증 시간 측정 루프(Python, 값 미출력) + 로그인 중 `jcmd Thread.print` | 로그인 21.0초·20.9초. 요청 스레드가 OTP 메일 발송 중 `SMTPTransport.getLocalHost` → `InetAddress.getCanonicalHostName`(역방향 DNS)에서 대기. `mail.smtp.localhost=localhost`만 주면 11.8~12.0초, 다시 덤프하면 Message-ID 생성 `InternetAddress.getLocalHostName`의 같은 조회. `mail.host=localhost`를 더하면 2.7~3.0초(3회). 원인 = 이 PC의 로컬 호스트 이름 역방향 조회 지연(FE-08 S4와 같음, 위 FE-08 표). FE-11 코드와 무관 |
| 진단 환경 정리 | 진단용 기동 3회마다 프로세스 트리 종료 + `docker compose -p yhs-e2e … down -v` | 한 번은 compose 필수 변수 없이 `down`이 실패해 진단용 컨테이너 3개가 남음(생성 시각으로 이번 진단 것 확인) → 정리 전용 임시 값으로 다시 `down` → 0 |
| 로컬 E2E 2회차(최종 FULL) | 1회차 조건 + Backend 기동 환경에만 `SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST=localhost`·`SPRING_MAIL_PROPERTIES_MAIL_HOST=localhost`(FE-08의 `SPRING_APPLICATION_JSON`과 같은 값, 저장소 코드·설정 변경 없음) | **15 통과(4.7m)**, E2E-15 9.7s. `oidc_env_check` passed, `hibp_stub_check --min-ok 13` ok 15·unexpected 0, `oidc_stub_check`(실행 뒤 통계 파일로 확인) authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0. 정리: 컨테이너·볼륨 0 |
| S5(Phase 3 끝) | lint / typecheck / `npx vitest run` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 67파일 1156건 통과 / 성공·가안 표지 없음 / 0 / 3건(테스트 고정 비밀번호 값, 비밀 아님) |
| S6 리뷰 | Standards·Spec 하위 리뷰(기준 origin/main 87525be, 작업 트리) | 규칙 위반 0. 지적 13건: Spec 결정 필요 3(재발급 결과 불명 때 이전 발급 상태 유지, 화면 이탈 때 탈퇴 요청 중단으로 204 전환 누락, 발급 버튼 체크박스 조건), Spec 유지 2(만료 뒤 제출 비활성은 ④ 승인 세부, 주체 불일치 때 동의 체크 제거는 ④ 보완 2), Standards 반영 3(오류 코드 상수 재사용, `logoutAllOutcome.ts`·`memberAuthApi.ts`의 "BE-14 #59 예정" 주석 정정, `ProfileOwner` 타입 사용), Standards 유지 5(`useCountdown`·`clock`·`OTP_LENGTH` 중복과 `completeSignOutAll` 이름은 후속 후보, 문구 중복·`MessageKey` 타입 결합·페이지 CSS 공유는 기존 관례) |
| S6 결정(사용자) | Q1=a·Q2=a·Q3=a와 보완 → [FE-D086](decisions.md#1-확정-결정) | 재발급 결과 불명이면 기존 발급 상태도 버리고 남은 재발급 대기는 유지, 화면 상태 갱신과 인증 전환을 구분해 화면을 떠난 뒤 같은 세대의 204도 전환, 발급 버튼은 동의 체크 뒤에만 |
| S6 반영 RED | `WithdrawalPage.test.tsx`에 회귀 4건 추가(재발급 결과 불명, 화면 이탈 뒤 204 전환, 이탈 뒤 세대 변경이면 전환 없음, 체크 전 발급 버튼 비활성)와 발급 상태 폐기 4건에 재발급 대기 유지 단언 → 실행 | 6건 실패(대기 문구 없음 4, 재발급 결과 불명에 OTP 칸 남음 1, 이탈 뒤 `/app/me`에 머묾 1). 기대한 이유. 나머지 2건은 이미 맞는 동작을 고정 |
| S6 반영 GREEN | `WithdrawalForm`: 발급 요청만 언마운트 때 abort, 화면 상태는 `mountedRef`·주체가 같을 때만, 204는 화면이 없으면 Provider 세대 검사만 거쳐 전환, 재발급 결과 불명이면 `discardOtp`(재발급 대기 유지), 발급 버튼은 대기 중 남은 초 표시. 상수 import, 주석 정정 | withdrawal 4파일 91/91. lint 0·typecheck 0. Vitest 전체 67파일 1160건 통과 |
| S10 | `security-review`, 범위 `git diff origin/main`(87525be)과 새 파일 | 후보 0건(비밀번호·OTP가 storage·URL·history·로그에 없음, expectedMemberId 출처, 인증 범위·잠금·CSRF 불변, 위험 렌더링 API 없음, 인증 전환의 세대 조건, `/login` 고정 이동). 후보가 없어 오탐 검증 단계 해당 없음 |
| 로컬 E2E 3회차(S6 반영 뒤 FULL) | 2회차와 같은 조건(메일 호스트 이름 덮어쓰기 포함) | **15 통과(4.7m)**, E2E-15 10.3s. `hibp_stub_check --min-ok 13` ok 15·unexpected 0, `oidc_stub_check` authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0. 정리: 컨테이너·볼륨 0 |
| S5(S6·S10 뒤) | lint / typecheck / `npx vitest run` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 67파일 1160건 통과 / 성공·가안 표지 없음 / 0 / 3건(테스트 고정 비밀번호 값, 비밀 아님) |
| ⑤ 1차 | Commit 1a2bb9e(부모 87525be, 29파일) → `git push -u origin feature/63-frontend-withdrawal` | 원격 1a2bb9e 일치 |

#### CodeRabbit 리뷰 대응(2026-12-02, 기준 1a2bb9e + 작업 트리)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| S8 검증 | 지적을 코드와 Backend로 확인 | CR-1 유효: 칸 오류로 끝난 제출(현재 비밀번호 규칙 위반, 서버의 비밀번호·OTP 불일치)에 오류 요약이 없음([FE-D028](decisions.md#1-확정-결정) 위반). CR-2 유효: `withdrawal_otp_issue.lua`가 새 발급 전에 이전 탈퇴 OTP를 `DEL`하고, `WithdrawalService.issueOtp`는 메일 실패면 새 발급을 취소하고 503 → 유효 OTP 없음, 간격 카운터는 유지. Architecture 1(같은 503)은 CR-2와 같음. Architecture 2(메일 발송 동안 공통 쿠키 잠금 보유)는 [FE-D061](decisions.md#1-확정-결정)의 기존 trade-off로 유지(사용자 지시, 대기 상한으로 제한), 코드 변경 없음 |
| RED | `WithdrawalPage.test.tsx`에 오류 요약 단언 3곳(규칙 위반·비밀번호 불일치·OTP 불일치)과 메일 발송 실패 2건(재발급·첫 발급) 추가 → 실행 | 문구 추가 뒤 4건 실패(오류 요약 alert 없음 3, 재발급 503 뒤 OTP 칸 남음 1). 기대한 이유. 첫 발급 503은 이미 맞는 동작을 고정 |
| GREEN | `WithdrawalForm`: 칸 오류 때 `FormBanner` 오류 요약(`fieldSummary`) + 기존 칸 오류·포커스 유지, 칸을 고치면 요약도 지움. 발급 503 `MEMBER_OTP_DELIVERY_UNAVAILABLE`이면 `discardOtp`(재발급 대기 유지, [FE-D087](decisions.md#1-확정-결정)) | withdrawal 4파일 93/93 |
| S5 | lint / typecheck / `npx vitest run` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 67파일 1162건 통과 / 성공·가안 표지 없음 / 0 / 1건(테스트 고정 비밀번호 값) |
| E2E | 실행하지 않음 | 바뀐 경로(칸 오류 요약, GOOGLE 발급 503)는 E2E-15(LOCAL 성공 흐름)에 없다. 사용자 지시 범위(lint·typecheck·Vitest·build) |
| S10 | `security-review`, 범위 `git diff HEAD`(1a2bb9e)의 `WithdrawalForm.tsx`·`withdrawalText.ts` | 후보 0건(요약 문구는 고정 문자열·위험 렌더링 없음, 비밀번호·OTP 값 노출 없음, `discardOtp`는 화면 상태만, 요청·CSRF 불변) |
| S5(S10 뒤) | lint / typecheck / withdrawal 4파일 Vitest / `git diff --check`(S5 뒤 코드 변경 없음, 문서만) | 0 / 0 / 93건 통과 / 0 |
| ⑤ 2차 | Commit d809282(부모 1a2bb9e, 7파일) → `git push origin feature/63-frontend-withdrawal` | 원격 d809282 일치. S6·S7은 이 반영분에 한해 사용자 승인으로 생략(PASS 아님) |

#### CodeRabbit 2차 리뷰 대응(2026-12-02, 기준 d809282 + 작업 트리)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| S8 검증 | 지적을 코드와 Backend로 확인 | AR-1 유효: `WithdrawalService.issueOtp`는 발급 Lua(이전 OTP `DEL`, 새 OTP 미확인) → 메일 → `confirmDelivered` 순이고, 마지막 Redis 실패는 `LoginSessionStoreUnavailableException` → 503 `AUTH_SESSION_STORE_UNAVAILABLE`. 이때 유효 OTP가 없는데 폼은 발급 상태를 유지했음. AR-2(공통 쿠키 잠금)는 1차와 같은 지적이라 [FE-D061](decisions.md#1-확정-결정) 유지. AR-3(탈퇴 204 유실 뒤 인증 정리 없음)은 [FE-D082](decisions.md#1-확정-결정) (5) 결과 불명 정책 유지(자동 확인·재요청·로그아웃·탭 알림 추가 없음, 사용자 지시) |
| RED | `WithdrawalPage.test.tsx`에 재발급 503 `AUTH_SESSION_STORE_UNAVAILABLE`과 전송 전 실패(CSRF 확보 503) 2건 추가 → 실행 | 1건 실패(503 뒤 OTP 칸 남음). 기대한 이유. 전송 전 실패는 이미 맞는 동작을 고정 |
| GREEN | `WithdrawalForm` 발급 실패에서 `unavailable`도 `discardOtp`(재발급 대기 유지, 전송 전 실패는 `issueRetry`라 해당 없음, [FE-D088](decisions.md#1-확정-결정)) | withdrawal 4파일 95/95 |
| S5 | lint / typecheck / `npx vitest run` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 67파일 1164건 통과 / 성공·가안 표지 없음 / 0 / 1건(테스트 고정 비밀번호 값) |
| E2E | 실행하지 않음 | 사용자 지시(로컬 FULL E2E 재실행 안 함). 바뀐 경로는 E2E-15 밖 |
| S10 | `security-review`, 범위 `git diff HEAD`(d809282)의 `WithdrawalForm.tsx` | 후보 0건(클라이언트 OTP 상태를 지우는 조건 1개만 바뀜, 요청·쿠키·세션·렌더링 불변, 전송 전 실패는 이 분기에 오지 않음) |
| S5(S10 뒤) | lint / typecheck / withdrawal 4파일 Vitest / `git diff --check`(코드 변경 없음, 문서만) | 0 / 0 / 95건 통과 / 0 |

### 2026-12-04 BC-BE-05(Issue #71) 관리 화면 문서 이동 — 브랜치 `feature/71-broadcast-jsp-foundation`, 기준 커밋 97fac0d + 작업 트리(커밋 전)

환경: Windows 10, `node_modules`가 없어 `npm ci`(FE-D008, lockfile 그대로, 추적 파일 변경 없음).

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED(모듈 없음) | `npx vitest run src/features/auth/managePath.test.ts src/app/pages/OtpPage.manage.test.tsx src/app/pages/LoginPage.manage.test.tsx` | 3파일 import 실패(의도) |
| RED(빈 골격, `isManagePath` 항상 false) | 같은 명령 | 24건 중 9 실패(의도): 관리 경로 판정 7, 버튼 1, 문서 이동 1. 관리 경로가 아닌 경우 15건 통과 |
| GREEN | `npx vitest run` / `npm run lint` / `npm run typecheck` | 70파일 1188건 통과 / 0 / 0 |
| S5 | 같은 세 명령 | 1188건 통과 / 0 / 0 |
| Commit 직전 build | `npm run build` (2026-12-04 23:38) | 성공(exit 0). `check-dist: 가안 표지 없음` |
| E2E | 실행하지 않음 | 로컬 FULL E2E 미실행. 관리 화면 경로는 E2E 범위 밖 |

### 2026-12-04 BC-FE-01(Issue #73) 공개 방송 목록 — 브랜치 `feature/73-broadcast-public-list-fe`, 기준 커밋 623a375 + 작업 트리(커밋 전)

Windows, Node 24. 결정 원본은 [FE-D093](decisions.md#1-확정-결정)~[FE-D097](decisions.md#1-확정-결정), 계약은 broadcast BC-D031~BC-D033(BC-BE-04 #72로 main에 있음), 요구사항은 [test-spec.md](test-spec.md) FE-T080~FE-T085.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED 1 | 새 테스트 4파일(`keywordRule`·`listQuery`·`broadcastApi`·`BroadcastListPage`) → `npx vitest run src/features/broadcast src/app/pages/BroadcastListPage.test.tsx` | 4파일 모듈 없음(`Failed to resolve import`) |
| RED 2 | 동작 없는 골격(export·문구 키만, 경로 없음)으로 다시 실행 | 47건 중 44건 실패(기능·경로 없음). 기대한 이유. 통과 3건이 어느 사례인지는 기록하지 않음 |
| GREEN | `features/broadcast`(검색어 규칙·URL 쿼리·API·파서·문구·폼·목록), `BroadcastListPage`, `/broadcasts` 경로, 첫 화면·로그인 뒤 홈·Header 링크 | 47건 중 1건 실패: "인증 초기화가 끝나지 않아도" 테스트가 CSRF 발급 요청(`GET /api/v1/auth/csrf`) handler 없이 실제 어댑터로 Refresh를 기다림 → 테스트 준비 오류. 초기화를 끝내지 않는 테스트용 어댑터로 바꿔 47/47 |
| 변이 확인 1 | `BroadcastListPage`의 abort 확인과 요청 키 비교를 지운 상태로 페이지 테스트 실행 뒤 원복(백업은 스크래치패드, 해시 일치 확인) | 1건 실패(이전 요청 실패가 최신 요청의 로딩을 덮음) |
| 변이 확인 2 | abort(cleanup)와 요청 키 비교를 지운 상태로 실행 뒤 원복 | 2건 실패(늦은 성공·늦은 실패). 원복 뒤 해시 일치 |
| 정적 검사 | lint / typecheck | 0 / 0 |
| Vitest 전체 | `npx vitest run` | 71파일 1211건 통과 |
| build | `npm run build`(check-dist) | 성공, 가안 표지 없음. 로그를 스크래치패드가 아닌 `D:\scratch_build.log`에 잘못 남김 → 사용자 승인 뒤 경로·크기·생성 시각·내용을 확인하고 그 파일 1개만 삭제 |
| E2E 영향 | 기존 E2E의 Header·첫 화면 선택자 검색 | Header `내 정보` 링크(`exact`)·닉네임 `[title]`만 써서 링크 추가와 무관. E2E는 실행하지 않음(④ 검증 범위 [FE-D097](decisions.md#1-확정-결정)) |
| M-04 사전 확인 | 컨테이너·볼륨·포트 목록 | `yhs-e2e` 리소스 0, 15432·16379·11025·18025·18080·5173 리스닝 0. 실행 중이던 임의 포트 postgres·redis(Testcontainers)는 다른 작업 것이라 건드리지 않음 |
| M-04 기동 | 3장 2·4번(가짜 OIDC 공급자 대신 Google 주소만 로컬로 지정, 비밀 값은 실행 프로세스 환경의 난수), Backend는 이 브랜치 작업 트리(기준 main 623a375, Backend 변경 없음) `:app:bootRun`, Frontend dev 서버 | compose healthy, `oidc_env_check` passed, Backend·dev 서버 응답 200 |
| M-04 화면 확인 | 브라우저 자동화 | **실행하지 못함**: Chrome 확장이 연결되어 있지 않음. 실제 브라우저 화면·Network 탭 확인은 하지 않았다. 화면 동작의 근거는 Vitest(FE-T080~FE-T085)다 |
| M-04 계약 확인 | dev 서버 프록시(`http://localhost:5173/api/v1/broadcasts`)로 화면과 같은 요청을 직접 보냄(스크래치패드 Python, UTF-8 쿼리) | 비로그인 `page=0`(size 미지정): 200 JSON, 키 items·page·size·totalElements·totalPages 정확히 일치, size 20, 0건·totalPages 0. `page=1`: page 1 그대로. 검색어: 한글·150자·이모지 150자 200, 151자·U+200B 400 `COMMON_INVALID_INPUT`, 공백뿐(U+3000) 200(검색 없음), 앞 NBSP 200(Backend도 지우지 않음), 앞뒤 U+001C 200(strip 대상). `page=107374183` 400·`107374182` 200(`MAX_PAGE` 경계와 일치). 모든 응답 Set-Cookie 없음 |
| M-04 한계 | — | LIVE·INTERRUPTED를 만드는 API가 아직 없어(생성은 READY, 시작 API 없음) 빈 결과까지만 확인했다. 항목 필드(id·ownerNickname·status·시각)의 실제 직렬화는 확인하지 못함(근거는 BC-BE-04 계약 테스트와 FE 파서 테스트). DB 직접 입력은 하지 않음 |
| M-04 발견(Backend, FE 범위 밖) | Git Bash curl이 한글을 CP949로 퍼센트 인코딩해 보낸 요청 2건 | **500 `COMMON_INTERNAL_ERROR`**: Tomcat `InvalidParameterException`(UTF-8 디코딩 실패)을 `GlobalExceptionHandler`가 처리하지 않은 예외로 봄. 잘못된 인코딩은 400이 맞아 보임 → 후속 후보(global 오류 처리 담당 결정). 브라우저 화면은 `URLSearchParams`로 항상 UTF-8을 보내고 짝 없는 서로게이트는 FE가 막아 이 경로로 가지 않음 |
| M-04 정리 | 프로세스 트리 종료 + `docker compose -p yhs-e2e … down -v`(정리 전용 임시 값) | 컨테이너 0·볼륨 0·사용 포트 리스닝 0 |
| S5(Phase 3 끝) | lint / typecheck / `npx vitest run` / build(check-dist) / `git diff --check` / 비밀 값 grep | 0 / 0 / 71파일 1211건 통과 / 성공·가안 표지 없음 / 0 / 0 |
| S6 리뷰 | Standards·Spec 하위 리뷰(기준 origin/main 623a375, 작업 트리, 문서 개편 제외) + 지적 검증 | 지적 14건(직접 발견 1 포함): 반영 9(공용 시각 파서 미사용·FE-D043 위반, 검색 오류 `role="alert"`·포커스 없음(FE-D028), 로딩 status 영역 삽입, URL 정규화가 첫 값만 봄, timeout 사례 테스트 없음, 오류 코드 판정 위치, CSS 책임·중복, `keyword`·`page` 묶음, 쓰지 않는 export), 결정 2(페이지 이동 중 포커스, `page=02`), 유지 3(API 파서 공통 검사 중복은 기존 패턴·후속 후보, `ListQuery` 이름, M-04 일부 미완료는 기록대로) |
| S6 결정(사용자) | Q1=a·Q2=a와 추가 조건 → [FE-D098](decisions.md#1-확정-결정) | 조회 중 마지막 성공 응답 목록·`n / N`을 busy로 유지, 연속 이동은 URL 기준, 실패면 목록을 지우고 포커스를 다시 시도로, 끝 버튼 `aria-disabled`. `page=02` → `page=2`, `page=01` → 생략, 기존 범위 검증·replace 유지 |
| S6 반영 RED | `listQuery`·`broadcastApi`·`BroadcastListPage` 테스트에 사례 추가(앞자리 0·기본값·중복 쿼리, 오프셋·시간대 없음·없는 날짜, alert·포커스, aria-disabled, 조회 중 busy·연속 이동, 실패 뒤 포커스, `page=02` 화면, timeout) → 4파일 실행 | 53건 중 9건 실패(기능 없음). 기대한 이유. timeout 1건은 이미 맞는 동작을 고정(공통 Client 실패를 `apiClient.request` 대체로 재현) |
| S6 반영 GREEN | `listQuery`(10진 숫자·앞자리 0·표준 표기 비교, page·keyword만 고침), `broadcastApi`(`parseIsoInstant`, `isInvalidListInput`, export 정리), `BroadcastSearchForm`(alert·포커스), `BroadcastList`(`aria-busy`), `BroadcastListPage`(+새 CSS 모듈: `lastLoaded`, 항상 있는 status, 결과 영역 포커스 복원, `aria-disabled`) | 4파일 53/53 |
| 변이 확인 3 | 포커스 복원 제거 + 끝 버튼을 `disabled`로 바꾼 상태로 페이지 테스트 실행 뒤 원복(스크래치패드 백업, 해시 일치) | 3건 실패(끝 버튼 포커스, 조회 중 포커스, 실패 뒤 다시 시도 포커스) |
| 정적 검사(S6 뒤) | lint / typecheck | 0 / 0. 사용자 지시로 build·Vitest 전체는 다시 실행하지 않음. test-spec 집계 1217건은 1211건에 이번에 더한 6건을 더한 값(전체 재실행으로 확인한 수 아님) |
| S5(S6 반영 뒤) | 바뀐 테스트 4파일 / lint / typecheck / `git diff --check` / 비밀 값 grep | 53/53 / 0 / 0 / 0 / 0 |
| S7 | `quiz-me` 6문항 계획, 2문항 출제 | 사용자 지시로 전부 건너뜀(답 0, 3~6 미출제). `check_skills` 종료 코드 1(S7 미완료), 사용자 승인으로 생략 |
| build(Commit 직전) | `npm run build`(check-dist) | 성공, 가안 표지 없음(S6 반영 뒤 코드 기준). Vitest 전체는 사용자 지시로 다시 실행하지 않음. M-04는 부분 완료(브라우저 화면 미확인), E2E 미실행 |

### 2026-12-05 BC-BE-05(Issue #71) 사후 회귀 검증 — main 0a10421(PR #74 Squash Merge) push E2E CI

BC-BE-05 PR CodeRabbit 지적(이 문서 BC-BE-05 절의 "E2E 실행하지 않음" 행)에 대한 처리다. [FE-D044](decisions.md#1-확정-결정) (3)을 BC-BE-05에 적용한다는 사용자 결정(BC-FE-01 Q1=a, 2026-12-05)에 따라 기록한다. **Merge 뒤 main에서 실행된 결과이므로 Merge 전 검증을 충족했다고 보지 않는다.** BC-FE-01 자체의 E2E 미실행([FE-D097](broadcast/decisions.md#1-확정-결정))은 그대로다.

| 단계 | 근거 | 결과 |
| --- | --- | --- |
| E2E CI(main push) | GitHub Actions run 47361428709, head 0a10421, 2026-12-04 15:08~15:16 UTC. 공개 API(`/actions/runs?head_sha=…`, `/runs/47361428709/jobs`)로 확인 | 결론 success. Job `e2e-changes`·`e2e-run`·`e2e-ci`(Gate) 모두 success |
| FULL 실행 | `e2e-run` 단계 `Run Playwright (FULL)`·`Verify E2E result (count·scope)`·`Verify HIBP stub calls`·`Verify OIDC stub calls` | 모두 success. 실행 건수 숫자는 로그(열람에 인증 필요)를 보지 않아 직접 확인하지 않았고, 건수·범위 판정은 `Verify E2E result` 단계 성공으로만 확인 |
| 같은 커밋의 다른 CI | Backend CI·Frontend CI(같은 head) | success |
| 로컬 Full E2E | 실행하지 않음 | CI 결과로 갈음(사용자 지시: CI 성공 시 중복 실행 안 함) |
### 2026-12-05 BC-BE-06(Issue #75) 방송 관리 링크 — 브랜치 `feature/75-broadcast-jsp-create-list`, 기준 커밋 0a10421 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED | `npx vitest run src/app/layout/AppLayout.test.tsx` | 9건 중 1 실패(의도): FE-T086 "방송 관리" 링크 없음 |
| GREEN | 같은 명령 | 9건 통과 |
| 변이 확인 | 링크를 router `Link`로 바꿔 `-t "FE-T086"` 실행 뒤 원복 | 실패(`expected true to be false`, 클릭 기본 동작이 막힘) → 원복 확인 |
| S5 | `npx vitest run src/app` / `npm run lint` / `npm run typecheck` | 13파일 157건 통과 / exit 0 / exit 0 |
| build (2026-12-05 01:48~01:49) | `npm run build` (Commit 직전) | 성공(exit 0), `check-dist: 가안 표지 없음` |
| 전체 Vitest | 미실행 | 범위 밖(④: src/app 범위) |
| E2E | 실행하지 않음 | 관리 화면 브라우저 흐름은 BC-FE-03(BC-T035) |
| main 병합 뒤 (2026-12-05 02:06~02:07) | origin/main 11c5fe9(#76, BC-FE-01) 일반 merge 후 `npx vitest run src/app src/features/broadcast` / lint / typecheck / `npm run build` | 17파일 214건 통과(AppLayout 9건, "방송 보기"·"방송 관리" 링크 공존) / 0 / 0 / 성공·가안 표지 없음. 전체 Vitest·E2E 미실행 |

### 2026-12-17 CM-FE-04(Issue #193) AuthProvider 재시도 테스트 간헐 실패 수정 — 브랜치 `feature/193-frontend-auth-retry-test`, 기준 커밋 8ddfec3 + 작업 트리(커밋 전), 제품 코드 무변경

대상은 `AuthProvider.test.tsx`의 "오류 상태에서 retry를 연달아 두 번 불러도…"다. 범위와 기록 위치는 [CM-D022](../comment/decisions.md#1-확정-결정)다.

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| 원인(기존 기록) | [CM-FE-01 기록](comment/regression-log.md#1-실행-기록) "간헐 실패 원인 분석" 행 | 수정 전 12000회 중 115회 실패. 분석 기준 5bf2ee6과 8ddfec3에서 테스트·`AuthProvider.tsx`의 내용이 같고 의존성·테스트 설정도 바뀌지 않아, 사용자 결정으로 수정 전 반복은 다시 실행하지 않음 |
| 수정 | `Capture`의 `retry` 저장을 `useEffect`에서 `useLayoutEffect`로 변경 | 단언·대기 시간·`retry` 2회 호출은 그대로 |
| 수정 후 반복 | 수정한 테스트의 본문을 그대로 3000개로 펼친 임시 파일을 `npx vitest run`으로 4회 | 3000건 통과 ×4, 12000회 중 실패 0. 임시 파일은 삭제 |
| 단독 | `npx vitest run src/features/auth/AuthProvider.test.tsx` | 31건 통과 |
| 전체 | `npx vitest run` | 107파일 2214건 통과(1회 실행) |
| 정적 검사 | `npx eslint .`, `npx tsc -b --noEmit` | 0 / 0 |
| 자체 리뷰 반영 뒤(문서만 바뀜) | `npx vitest run`, `npx eslint .`, `npx tsc -b --noEmit` | 107파일 2214건 통과 / 0 / 0 |
| 빌드(Commit 직전) | `npm run build` | 성공(종료 코드 0), `check-dist: 가안 표지 없음`. 500kB 초과 청크 경고는 기존과 같음 |
| 미실행 | — | 로컬 E2E·Backend 빌드(테스트 파일만 바꿈), GitHub CI(PR 이후) |

같은 방식(`useEffect`에서 Context 값 저장)을 쓰는 테스트는 아래 4개다. **확인 후보로만 남기고** 고치지 않았다. 이 방식 때문에 실패한 기록은 없다.

- `features/auth/AuthProvider.lifecycle.test.tsx`, `features/auth/AuthProvider.reportSessionEnd.test.tsx`, `features/auth/AuthProvider.authCookieLock.test.tsx`: 코드로 보면 저장한 함수가 최신 값을 ref·세대 관리에서 읽어 위험이 낮다. `lifecycle`의 한 테스트는 저장한 값(`latest.state.epoch`)도 읽지만, 미인증 상태라 값과 관계없이 결과가 같다(모두 실행으로 확인하지 않음).
- `features/profile/MemberProfileProvider.test.tsx`: 확인하지 않음.

### 2026-12-22 RF-11(Issue #230) 개발 의존성 npm audit 10건 해소 — 브랜치 `feature/230-refactoring-fe-dev-audit`, 기준 커밋 1a6d093 + 작업 트리(커밋 전), 제품 코드 무변경

범위는 [RF-D024](../refactoring/decisions.md#1-확정-결정), 버전 선정 기준은 [FE-D203](decisions.md#1-확정-결정), 공통 정책은 [FE-D204](decisions.md#1-확정-결정)다. 변경 전후 모두 같은 PC(Windows 10)에서
Node v24.19.0, npm 11.17.0으로 실행했다. RF-07 측정 프로세스가 없는 때에만 설치·테스트·build를 했다.

**버전 선정** — npm 레지스트리의 버전별 공개 시각으로 확인(2026-12-22). lockfile을 만들 때의 `--before`는 2026-12-08T10:59:10Z(14일 전)다.

| 패키지 | 이전 → 이후 | 공개(UTC) | 바뀐 원인 |
| --- | --- | --- | --- |
| `eslint`(직접) | 10.14.0 → 10.16.0 | 2026-11-27 | `minimatch` 11을 쓰는 14일 경과 최신 버전. 10.17.0(12-11)은 14일 미만 |
| `typescript-eslint`(직접) | 8.72.2 → 8.75.0 | 2026-12-07 | `minimatch` 11을 쓰는 14일 경과 최신 버전. 8.76.0(12-14) 이후는 14일 미만 |
| `@typescript-eslint/*` 10개(eslint-plugin, parser, project-service, scope-manager, tsconfig-utils, type-utils, types, typescript-estree, utils, visitor-keys) | 8.72.2 → 8.75.0 | 2026-12-07 | `typescript-eslint`와 같은 버전을 요구 |
| `@eslint/config-array` | 0.23.5 → 0.23.7 | 2026-11-27 | `eslint` 10.16.0이 `^0.23.7`을 요구 |
| `minimatch` | 10.2.6 → 11.0.11 | 2026-12-07(18:05) | 위 세 패키지가 `^11.0.5`(typescript-estree는 `^11.0.1`)를 요구. moderate 9건의 원인이며 권고는 GHSA-g3hv-75wg-m249([FE-D015](decisions.md#1-확정-결정), `<11.0.1`)와 GHSA-c859-jr93-m5j4(`7.4.0`~`11.0.7`)라 11.0.8 이상이 필요하다 |
| `@isaacs/nonrecursive-glob-match`(신규) | 1.1.0 | 2026-11-05 | `minimatch` 11의 새 매처 |
| `cross-spawn` | 7.0.6 → 7.1.2 | 2026-11-29 | critical 1건의 수정. 권고 3건([refactoring regression-log](../refactoring/regression-log.md) RF-06 표)을 모두 벗어나려면 7.1.1 이상이 필요하다. `eslint`의 `^7.0.6` 범위 안이라 lockfile만 바뀜 |
| `brace-expansion` | 5.0.13 → 5.1.4 | 2026-12-07(07:39) | 기존 버전도 범위(`^5.0.12`)를 만족한다. 유일한 사용처인 `minimatch`가 교체되면서 npm이 범위 안 최신으로 다시 골랐다 |
| `ignore`(`@typescript-eslint/eslint-plugin` 아래) | 7.0.14 → 7.0.17 | 2026-11-25 | 기존 버전도 범위(`^7.0.5`)를 만족한다. 상위 패키지가 교체되면서 npm이 다시 골랐다 |

- 바뀐 항목은 18개(신규 1, 제거 0)이고 모두 개발 전용(`dev`)이다. 14일을 넘기지 않은 버전은 없다.
- 18개 모두 `preinstall`·`install`·`postinstall`이 없고, 배포 주소는 npm 레지스트리이며 `integrity`가 있다. `@isaacs/nonrecursive-glob-match`는 하위 의존성이 없고 `minimatch`와 관리자가 같다.
- 새 `overrides`·lockfile 수동 편집·`npm audit fix`·`--force`·`--legacy-peer-deps`·npm 설정 변경은 없다. `openapi-typescript`의 `overrides`([FE-D202](decisions.md#1-확정-결정))는 그대로다.
- `minimatch` 11 호환성: 변경 내역에서 `makeRe()`·`AST`·`debug`·`matchOne()` 등이 제거됐다. `eslint`·`@eslint/config-array`·`typescript-estree`의 설치된 코드에 제거된 기능을 쓰는 곳은 없다. `@redocly/openapi-core`는 자체 `minimatch` 5.1.9를 써서 바뀌지 않았다.

**로컬 검증**

| 명령 | 변경 전(19:45~19:47) | 변경 후(19:59~20:02) |
| --- | --- | --- |
| `npm ci`(날짜 옵션·우회 플래그 없음) | exit 0(18:38) | exit 0 |
| `npm ls --all` | exit 0 | exit 0 |
| `npm audit` | exit 1, 10건(critical 1, moderate 9) | exit 0, 0건 |
| `npm audit --omit=dev` | exit 0, 0건 | exit 0, 0건 |
| `npm run lint` | exit 0, 지적 0 | exit 0, 지적 0 |
| `npm run typecheck` | exit 0 | exit 0 |
| `npm test` | 124파일 2,494건 통과 | 124파일 2,494건 통과(`eslintBoundaries.test.ts` 포함) |
| `npm run build` | exit 0 | exit 0 |
| `npm run api:generate` | 실행 안 함 | exit 0, 커밋된 생성 타입과 Git 내용 해시가 같음 |
| `npm audit signatures` | 실행 안 함 | 325개 레지스트리 서명 확인, 123개 출처 증명(attestation) 확인 |

- lint 규칙(ESLint API로 파일마다 적용 규칙을 계산해 비교): 대상 335개 파일, 파일별 적용 규칙·심각도·옵션, 억제된 지적 2건(`no-control-regex`)이 모두 같다.
  켜진 규칙 88개 중 `eslint`·`typescript-eslint` 규칙 70개의 소스를 이전 버전과 비교하니 2개만 바뀌었고(나머지 18개는 버전이 그대로인 플러그인 규칙), 둘 다 검출 조건은 같고 자동 수정 제안만 다르다.
  `no-prototype-builtins`는 `super` 호출에 제안을 내지 않고, `@typescript-eslint/no-unused-vars`는 안 쓰는 타입 별칭·인터페이스를 지우는 제안을 더하고 쓰는 변수를 지우는 제안을 막았다.
  규칙이 함께 쓰는 공용 코드는 비교하지 않았고, lint 결과가 같은 것으로만 확인했다.
- 운영 번들: `dist`의 파일 3개(HTML·CSS·JS)가 변경 전후 바이트까지 같다. lockfile의 개발 전용이 아닌 항목도 모두 같다.
- 공급망 점검(`package.json`·lockfile과 바뀐 18개 패키지 한정): 배포 파일을 다시 받아 계산한 해시가 lockfile의 `integrity`와 모두 같고 주소의 패키지 이름·버전도 맞다. 이전 버전에 없던 하위 프로세스·네트워크·동적 실행·난독화·환경변수 접근 코드(문자열 패턴 검색)와 네이티브 바이너리는 없다. 의심 항목 0건.
- 자체 리뷰 반영(문서만 바뀜) 뒤 20:09~20:11에 `npm ci`·`api:generate`·`npm audit signatures`를 뺀 위 명령을 다시 실행해 같은 결과를 얻었다.
- 미실행: 로컬 E2E와 Backend 빌드(제품 코드·운영 의존성이 바뀌지 않음), `frontend-ci`(PR 이후).

**`frontend-ci` 결과** — 성공. PR #231의 Frontend CI(run 51043985569, `pull_request`, 대상 eb44b41)에서 `frontend-changes`·`frontend-build`·Gate `frontend-ci`가 모두 성공했다. 같은 커밋의 E2E CI(51043985507)와
Backend CI(51043985321)도 성공했다. 2026-12-22 20:24(KST)에 main 74a1bd8로 병합했고, 이 커밋의 main push CI도 Frontend(51045116544)·Backend(51045116502)·E2E(51045116618) 모두 성공했다.
결과는 RF-08(#232)에서 GitHub 공개 API로 확인했다(로그 본문은 보지 않음). [FE-D015](decisions.md#1-확정-결정) 후속은 완료다.
