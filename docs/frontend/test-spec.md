# frontend — test-spec

요구사항·합격 기준(`FE-T###`)의 원본이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

"테스트" 칸은 테스트 파일 경로다. `app/`·`features/`·`shared/`는 `frontend/src/`, `e2e/`·`scripts/`는 `frontend/`, `.github/`는 저장소 루트 기준이다.

| ID | 요구사항 | 합격 기준 | 근거 | 테스트 |
| --- | --- | --- | --- | --- |
| FE-T001 | 재현 가능한 설치와 정적 검사·빌드 | `npm ci` 뒤 lint, typecheck(`tsc -b --noEmit`, 앱·테스트·설정 tsconfig 전체), test, build가 모두 exit 0 | FE-D003, FE-D008 | `npm ci`·`npm run lint`·`npm run typecheck`·`npm test`·`npm run build` (명령 검증) |
| FE-T002 | 오류 응답 정규화 | ProblemDetail의 `code`·`errors[]`를 정규화한다. ProblemDetail이 아니거나 JSON이 아닌 응답도 status를 보존하고 없는 `code`를 만들지 않는다. 2xx 형식 오류를 구분한다 | FE-D007, G-D003 | `apiClient.test.ts`(HTTP 오류 정규화, parse 실패·비동기 parse), `problemDetail.test.ts`(Content-Type 판별) |
| FE-T003 | 전송 오류 분류와 Timeout | network, timeout, canceled를 구분한다. 기본 Timeout 10초, 요청별 재정의, 잘못된 값(0·음수·NaN·Infinity 등)은 거부 | FE-D007 | `apiClient.test.ts`(전송 오류 분류), `requestOptions.test.ts`(resolveTimeoutMs) |
| FE-T004 | XSRF 자동 처리 비활성 | jsdom에서 XSRF 쿠키가 있어도 GET 요청에 `X-XSRF-TOKEN` 헤더가 붙지 않는다(XHR 어댑터) + 설정값 단언. 기본 Axios는 헤더를 붙인다는 대조군을 둔다. 상태 변경 요청의 직접 부착은 FE-T019 | FE-D014, FE-D020 | `apiClient.test.ts`(XSRF 자동 처리 비활성: 대조군·헤더 없음·보안 기본값) |
| FE-T005 | 요청 URL 검증 | 절대 URL, `//` URL, 다른 출처, `..`·퍼센트 인코딩·역슬래시로 `/api/` 밖을 가리키는 경로는 요청 전에 거부한다. 요청별 baseURL·보안 옵션을 바꿀 수 없다 | FE-D013 | `urlGuard.test.ts`, `apiClient.test.ts`(요청 전 거부) |
| FE-T006 | 인증 영향 범위 필수 지정 | 범위를 빠뜨리면 타입 오류다(`@ts-expect-error`로 확인) | FE-D010 | `requestOptions.test.ts`(ApiRequest 타입, `tsc -b`가 검사) |
| FE-T007 | 401 판정 | 범위 × `code` × 현재 상태 × 세대 조합의 판정이 기대와 같다. 알 수 없는 `code`는 인증 상태를 바꾸지 않는다 | FE-D010 | `apiClient.session.test.ts`(401 판정), `sessionScope.test.ts`, `classifyInitFailure.test.ts` |
| FE-T008 | 동시 401 중복 방지 | 동시에 401이 N건 와도 상태 전이·알림·이동이 각각 1회 | FE-D010, FE-D011 | `AuthProvider.test.tsx`(동시 401 5건), `sessionScope.test.ts`, `authState.test.ts`(세션 상실), `RequireAuth.test.tsx`(이동 1회) |
| FE-T009 | 오래된 응답 무시 | 오래된 세대의 응답은 반영하지 않는다. 초기화 재시도 때 최신 요청의 응답만 반영한다 | FE-D011 | `apiClient.session.test.ts`(오래된 세대 응답), `authState.test.ts`(오래된 초기화 결과), `AuthProvider.test.tsx`(StrictMode, 재시도·재초기화), `apiClient.session.test.ts`(비동기 parse 중 세대 전환) |
| FE-T010 | 초기화 결과 분류 | 초기화 401 → 미인증. 503·5xx·network·timeout → initError(이동 없음). 재시도하면 initError를 정리한다. 초기화 전체에 상한이 있어 무한 로딩이 없다 | FE-D009 | `AuthProvider.test.tsx`(초기화·Deadline, 재시도·재초기화), `classifyInitFailure.test.ts`, `authState.test.ts`(초기화 전이) |
| FE-T011 | 선택적 취소 | 세대·범위에 따라 이전 인증 의존 요청만 취소한다. 호출자 signal과 결합한다. 취소는 화면 오류로 표시하지 않는다 | FE-D011 | `apiClient.session.test.ts`(선택적 취소), `signals.test.ts`, `AuthProvider.test.tsx`(세션 상실 시 취소) |
| FE-T012 | Auth Guard | 4가지 분기(로딩, initError 재시도, 미인증 → 로그인 이동, 인증 → 화면). 안전한 내부 경로만 `from`으로 보존하고 그 밖은 `/` | FE-D012 | `RequireAuth.test.tsx`, `safeRedirect.test.ts`, `router.test.tsx`(앱 라우팅) |
| FE-T013 | errorElement 역할 | errorElement는 라우팅 오류만 처리한다. API 오류는 그쪽으로 가지 않는다 | FE-D012 | `router.test.tsx`(RouteError 역할) |
| FE-T014 | 등록 1회 | StrictMode에서도 Interceptor와 인증 상태 연결이 한 번만 등록된다 | FE-D010 | `apiClient.session.test.ts`(브리지 1개), `sessionScope.test.ts`(리스너 1개), `AuthProvider.test.tsx`(StrictMode 동시 401·언마운트 해제) |
| FE-T015 | 운영 어댑터 안전성 | 운영 진입점은 실제 어댑터(`createMemberAuthAdapter`)를 조립하고 정상 인증 복원을 허용한다(동작은 FE-T052). 미연결 어댑터(`unavailableAuthAdapter`, 테스트에서만 사용)는 네트워크 호출 없이 항상 미인증이다. 빌드 결과에 가안 표지 문자열과 `src/test` 모듈이 없다(Mock 차단) | FE-D005, FE-D045 | `AuthProvider.test.tsx`(미연결 어댑터), `app/authAdapter.test.ts`, `forbidTestModules.test.ts`, `checkDist.test.ts`, `npm run build`의 checkDist |
| FE-T016 | 의존 방향 lint | 의존 방향 규칙(`axios` import 위치, `src/test` import 금지 등)이 위반 예시에서 실패한다 | FE-D005, FE-D013 | `eslintBoundaries.test.ts` |
| FE-T017 | Reducer 순수성 | 같은 입력에 같은 출력. 부수 효과 Mock이 호출되지 않는다 | FE-D009 | `authState.test.ts`(순수성) |
| FE-T018 | Frontend CI | Frontend 변경이 있으면 `frontend-ci` Workflow가 `npm ci`·lint·typecheck·test·build와 FE-D017 audit을 실행하고, 하나라도 실패하면 Gate `frontend-ci`가 실패한다. audit 실행 오류는 `AUDIT_ERROR`로 실패한다. Backend 서버 없이 통과한다. Artifact를 올리지 않는다. 공통 감지·Gate 시나리오는 [fe02-ci-split.md](../testing/fe02-ci-split.md)가 원본이다 | FE-D017, FE-D018, FE-D019, FE-T001 | `.github/workflows/frontend-ci.yml`, `.github/ci/tests/test_npm_audit_report.py`(저장소 루트 기준), GitHub Actions 실행(fe02-ci-split.md 4장 L3·L4) |
| FE-T019 | CSRF 부착 범위 | POST·PUT·PATCH·DELETE에만 `XSRF-TOKEN` 쿠키 값을 `X-XSRF-TOKEN`으로 붙이고 GET·HEAD·OPTIONS에는 붙이지 않는다(`/csrf`도 부르지 않음). 최종 URL이 같은 출처의 `/api/` 아래가 아니면 부착 대상이 아니다(다른 출처·`//`·포트 다름·`/apix`·`/api` 자체 거부). 요청 옵션으로 헤더를 넣을 수 없다(FE-T005·FE-T006 유지) | FE-D020, FE-D031 | `apiClient.csrf.test.ts`(CSRF 헤더 부착 범위) |
| FE-T020 | CSRF 토큰 확보 | 쿠키가 있으면 `/csrf`를 부르지 않는다. 없으면 동시 3건에 `/csrf` 1회. 발급 실패 시 기다리던 요청이 모두 실패하고 전송 0건, 다음 시도에서 다시 부른다. 204인데 쿠키가 없으면 `csrf-unavailable`이고 원래 요청을 보내지 않는다 | FE-D020, FE-D031 | `apiClient.csrf.test.ts`(CSRF 토큰 확보) |
| FE-T021 | CSRF 대기 중 취소·세대 | 기다리던 요청 하나를 취소하면 그 요청만 `canceled`·미전송이고 나머지는 보낸다(`/csrf`는 1회, 중단되지 않음). 기다리는 동안 세대가 바뀌면 session 요청을 보내지 않는다. 기존 세대·취소 테스트(FE-T009·FE-T011)가 그대로 통과한다 | FE-D011, FE-D031 | `apiClient.csrf.test.ts`(CSRF 대기 중 취소), `apiClient.session.test.ts` |
| FE-T022 | CSRF 403 | 403 `AUTH_CSRF_INVALID`는 `csrf-retry`로 분류하고 그 밖의 403은 `forbidden`이다. 원래 요청을 다시 보내지 않고(1회), 다음 상태 변경 요청 전에 쿠키가 있어도 `/csrf`를 부르고 새 값을 붙이며, 성공한 뒤에는 다시 강제하지 않는다. 경쟁: 일반 발급 중 403 뒤의 요청은 그 발급 뒤 새 발급을 한 번 더 거치고, 강제 발급 중 동시 요청은 합류하며, 강제 발급 중 새 403 뒤의 요청은 한 번 더 발급하고, 강제 발급이 실패하면 복구 요구가 남는다. 403을 받은 토큰이 이미 바뀌었으면 강제하지 않고, 세대가 바뀐 응답이어도 보낸 토큰이 그대로면 복구 요구를 남긴다(응답은 `canceled`). 대기 중 취소는 그 요청만 빠진다. `csrf-unavailable`은 공통 오류, 초기화에서는 미인증이 아닌 initError | FE-D021, FE-D031 | `apiClient.csrf.test.ts`(CSRF 403 이후), `csrfToken.test.ts`, `errorPresentation.test.ts`, `classifyInitFailure.test.ts` |
| FE-T023 | Retry-After 파싱 | 1 이상의 안전한 정수 초만 `retryAfterSeconds`로 둔다. 누락·0·음수·소수·문자·HTTP-date·안전 정수 초과는 없음 | FE-D025, FE-D031 | `apiClient.csrf.test.ts`(Retry-After) |
| FE-T032 | 로그인 성공 전환 | Reducer `LOGIN_SUCCEEDED`: `unauthenticated`(최초·세션 상실 뒤)·`authenticated`에서 세대 +1·주체 교체, `initializing`·다른 세대는 같은 참조. Provider `completeLogin`: 초기화 결과 전이면 false·반영 없음, 성공하면 세대 관리(sessionScope)와 같은 세대로 전이, 로그인 전 세대 session 요청 취소, 로그인 뒤 401은 같은 세대로 세션 상실 반영 | FE-D034, FE-D011, FE-D016 | `authState.test.ts`(LOGIN_SUCCEEDED), `AuthProvider.test.tsx`(로그인 성공 전환) |
| FE-T040 | HIBP 스텁 계약(CI E2E) | Backend HibpPwnedPasswordsClient와 같은 `GET /range/{대문자 16진수 5자}` + `Add-Padding: true` + `User-Agent: yhs-live-streaming-backend`에만 200과 건수 0인 패딩 줄(Backend 정규식 `[0-9A-Fa-f]{35}:\d+`에 맞음, "유출 없음")을 준다. 소문자·길이·16진수 아님·쿼리·헤더 누락·다른 값·GET 아님은 400, 다른 경로는 404이고 unexpected로 센다. `/healthz`는 200이고 정상 호출로 세지 않는다. 통계(`ok`·`unexpected`·`health`)는 기동 때 0으로 초기화하고 요청마다 원자적으로 다시 써서 서버가 떠 있는 동안에도 최신이다. 127.0.0.1에만 바인드하고 포트가 쓰이고 있으면 실패한다. 실제 HIBP로 대신 요청하지 않는다 | FE-D044 (4), fe06 Q5 | `e2e/support/hibpStub.test.ts` |
| FE-T041 | E2E CI | E2E 대상 변경(fe06 3장)이 있으면 `e2e-ci` Workflow가 서버를 띄워 PR은 `@slow`(E2E-03·09·10·11·14~19)를 뺀 E2E 13건(01·02·04~08·12·13·20~23), main push·수동 실행은 전체 23건(01~23, FE-D059·FE-D070·FE-D071·FE-D078·FE-D085·FE-D107·[FE-D146](chat/decisions.md#1-확정-결정)·[FE-D153](chat/decisions.md#1-확정-결정)·[FE-D161](chat/decisions.md#1-확정-결정). E2E-16~19는 BC-FE-03 #87, 로컬 Full 통과 2026-12-06. E2E-20은 chat CH-FE-01 #154([chat test-spec](chat/test-spec.md)), GitHub 실행은 PR 이후. E2E-21은 CH-FE-02 #158, 로컬 통과 2026-12-15, GitHub 실행은 PR 이후. E2E-22는 CH-FE-03 #168, 로컬 통과 2026-12-15, GitHub 실행은 PR 이후. E2E-23은 CH-FE-04 #172([FE-D169](chat/decisions.md#1-확정-결정)), 로컬 통과 2026-12-16, GitHub 실행은 PR 이후)을 실행한다. 건수는 실행 전 목록으로 만든 필수 집합에서 동적으로 정하고 Workflow에 적지 않는다. 0건·skipped·flaky·unexpected·필수 누락·범위 밖 실행이면 실패, HIBP 스텁 정상 호출이 `@google`이 아닌 실행 수(`hibp_min_ok`)보다 적거나 예상 밖 요청이 있으면 실패, OIDC 스텁 설정 사전 검사·차단 확인·호출 검사(FE-T072)가 실패하면 실패, 하나라도 실패하면 Gate `e2e-ci`가 FAILED다. 공개 로그에는 결과·집계 줄과 거른 제한 로그만 남고 Artifact가 없다. 실패하면 Step Summary에 첫 실패 단계(고정 이름)를 남긴다. GitHub 실행 검증은 fe06 Q15 범위(L3 구현 PR, L4 main push)이고 나머지는 FE-U12 | FE-D044, FE-D071, FE-D078, FE-D085, FE-D107, FE-D146, FE-D153, FE-D161, fe06 Q1~Q13·Q15 | `.github/ci/tests/`(감지·Gate·결과 검증·로그 필터·스텁 검증·실패 단계), `.github/workflows/e2e-ci.yml` |
| FE-T042 | 공통 인증 잠금 | 같은 이름의 Exclusive 잠금으로 직렬화한다. 잠금을 쥔 절차 안의 호출은 다시 얻지 않는다(중첩 없음). 대기 30초를 넘으면 `lock-timeout` 실패로 끝나고 fn을 실행하지 않는다. 보유 25초를 넘으면 fn에 넘긴 signal이 abort된다. `steal` 옵션을 쓰지 않는다. Web Locks가 없으면 미지원으로 알린다 | FE-D046 | `authLock.test.ts` |
| FE-T043 | 인증 확인 절차(정상) | 잠금 안에서 `/me` 200이면 Refresh 없음. 401이면 Refresh → `/me` 다시 → principal(`memberId`·`role`). 같은 탭·같은 세대의 동시 확인은 Promise 하나를 공유하고, 세대가 다르면 공유하지 않는다. 잠금 뒤 `/me` 재확인으로 다른 탭이 갱신한 뒤에는 Refresh하지 않는다. 미지원 환경은 잠금 없이 `/me`만 하고 Refresh하지 않는다 | FE-D045, FE-D046, FE-D050 | `refreshCoordinator.test.ts` |
| FE-T044 | 인증 확인 절차(실패·결과 불명) | Refresh 401 → 미인증(세션 종료), 403 DISABLED → 계정 사용 중지, 429·503 `COMMON_RATE_LIMIT_UNAVAILABLE` → 일시 장애, 403 CSRF → 일시 장애(FE-D021), timeout·network·보유 상한 abort·500·503 `AUTH_SESSION_STORE_UNAVAILABLE`·그 밖 5xx·2xx 형식 오류 → 결과 불명(공유 표시). 잠금 대기 실패·Refresh 전 `/me` 실패·Refresh 전송 전 실패(CSRF 토큰 확보 실패)·Refresh 성공 뒤 `/me` 실패는 결과 불명이 아니다. Refresh가 필요한 확인은 진행 중인 `/me` 전용 확인 결과를 재사용하지 않는다. 진행 중·결과 불명 표시가 있으면(다른 탭이 남긴 것 포함) Refresh를 보내지 않고 `/me` 401이면 재인증 필요. `/me` 200은 표시를 지우지 않는다. `/me`나 Refresh 응답의 `memberId`가 다르면 재인증 필요. 로그인 알림 확인(`allowRefresh: false`)은 `/me` 401에서 Refresh하지 않는다. 잠금 획득 뒤·Refresh 직전·반영 직전에 세대가 바뀌면 중단 | FE-D046, FE-D048, FE-D049, FE-D050 | `refreshCoordinator.test.ts` |
| FE-T045 | API Client 자동 복구 | session 범위 401 `AUTH_UNAUTHENTICATED`이면 복구를 한 번 요청한다. 사용 가능하고 세대가 같으면 GET만 1회 다시 보낸다. 재요청이 다시 401이면 더 복구하지 않는다. POST·PUT·PATCH·DELETE는 다시 보내지 않고, 복구된 경우 `session-renewed` 실패로 끝난다. `none`·`initialization` 범위 요청은 복구를 요청하지 않는다. 복구를 기다리는 동안 세대가 바뀌거나 호출자 signal이 취소되면 복구가 끝나기 전이라도 바로 canceled | FE-D047, FE-D050 | `apiClient.session.test.ts`(자동 복구) |
| FE-T046 | 인증 상태 Reducer·세대 | 새 미인증 사유(`signedOut`·`reauthRequired`·`accountDisabled`·`sessionLost`). `SESSION_LOST`는 사유를 받아(생략하면 sessionLost) 세대 +1, `PRINCIPAL_UPDATED`는 같은 세대의 인증 상태에서 principal만 바꾸고 세대 유지(같은 memberId인지는 Provider가 확인, FE-T048), 다른 세대 이벤트는 같은 참조. `sessionScope.endSession`은 인증 상태·같은 세대에서만 세대 +1과 사유 알림. 같은 탭 로그인은 세대 +1(FE-T032 유지) | FE-D049, FE-D050 | `authState.test.ts`, `sessionScope.test.ts` |
| FE-T047 | 인증 표시 저장 | 재인증 필요 표시는 sessionStorage, 결과 불명·진행 중 표시는 localStorage의 고정 값이다(값에 Token·memberId·이메일 없음). 읽기·쓰기 예외는 던지지 않고 "표시 있음"으로 본다. 결과 불명 표시는 명시적 로그인·로그아웃 성공·세션 종료 확정에서만 지운다 | FE-D048, FE-D049 | `authMarkers.test.ts` |
| FE-T048 | 탭 동기화·재확인 | 로그아웃·로그인·세션 상실 알림 송수신, 자기 메시지 무시, 같은 id 중복 처리 없음, 받은 알림을 다시 보내지 않음, 언마운트 때 채널·리스너 정리. 세션 상실 알림은 확정 응답에서만 보내고, 재인증 필요 탭의 표시는 지우지 않는다. 로그인 알림은 인증 탭이면 재인증 필요 표시와 관계없이 `/me`로 확인하고(role만 다르면 세대 유지·갱신, memberId 다르면 재인증 필요), 미인증 탭이면 표시가 있을 때 무시·없을 때 `/me`만 확인한다(`/me` 403이면 세션 상실 알림, 확인 도중 로그아웃·세션 상실 알림을 받았으면 결과를 버림). 앱 시작 확인 도중 그 알림을 받았으면 늦은 `/me` 200으로 복원하지 않고 미인증(`initial`)으로 끝낸다. 앱 시작 확인 도중 마지막 종료 알림 뒤에 받은 로그인 알림은 초기 결과(인증·미인증)와 관계없이 초기화 뒤 한 번 처리하고(인증이면 주체 확인, 미인증이면 `/me`만 확인), 종료 알림만 받았으면 다시 확인하지 않는다. 정상 Refresh만으로는 로그인 알림 없음. `visible` 재확인은 60초 간격, BFCache 복원(`pageshow` persisted)과 알림은 간격과 무관 | FE-D051 | `authChannel.test.ts`, `AuthProvider.lifecycle.test.tsx` |
| FE-T049 | 로그아웃 | 앱 레이아웃 Header의 버튼(FE-07부터, FE-D055 (2)). 204면 미인증(`signedOut`)·`/login` replace·안내·알림·결과 불명 표시 해제. 503·network·timeout·CSRF 실패면 인증 유지와 재시도 안내. 진행 중에는 다시 실행하지 않음. 잠금 안에서 보내고 자동 Refresh 없음 | FE-D052 | `LogoutButton.test.tsx`, `AuthProvider.lifecycle.test.tsx`, `memberAuthAdapter.test.ts` |
| FE-T051 | OTP 확인과 인증 표시 | OTP 확인은 공통 잠금 안에서 보낸다. 성공하면 재인증 필요·결과 불명 표시를 지우고 로그인 알림을 보낸다. principal은 `memberId`·`role`이고 `accessTokenExpiresAt` 형식 검사(FE-T031)는 유지한다. 로그인 화면은 사유별 안내(로그아웃, 재인증 필요, 계정 사용 중지, 세션 상실)를 보인다 | FE-D034, FE-D049, FE-D050 | `otpApi.test.ts`, `OtpForm.test.tsx`(확인 함수 주입), `memberAuthAdapter.test.ts`(잠금 안 확인), `AuthProvider.lifecycle.test.tsx`(표시 해제·로그인 알림), `LoginPage.reason.test.tsx` |
| FE-T052 | 실제 어댑터와 앱 시작 | 운영 진입점이 실제 어댑터를 조립한다. 재인증 필요 표시가 있으면 `/me`·Refresh 없이 `unauthenticated(reauthRequired)`. 초기화 Deadline 60초, Deadline 뒤 늦은 결과는 반영하지 않는다. 운영 번들에 가안 Mock이 없다(checkDist) | FE-D045, FE-D046, FE-D049 | `memberAuthAdapter.test.ts`, `app/authAdapter.test.ts`, `AuthProvider.lifecycle.test.tsx`, `AuthProvider.test.tsx`(Deadline), `scripts/checkDist.ts` |
| FE-T053 | 앱 레이아웃·화면 경로 | 인증 필요 영역에만 Header(서비스 이름 `/app` 링크·`내 정보` `/app/me` 링크·닉네임·로그아웃 버튼 1개). `/app`은 제목 `내 화면`·환영 문구·`내 정보 보기` 링크. `/app/me`는 미인증이면 `/login?from=%2Fapp%2Fme`. 공개 화면(로그인 등)에는 Header가 없다 | FE-D055 | `app/layout/AppLayout.test.tsx` |
| FE-T061 | 화면 요청의 인증 쿠키 잠금 | 공통 Client: `authCookieLock`은 session 범위에서만(그 밖은 전송 전 오류), 브리지에 `runWithAuthLock`이 없으면 보내지 않음, 옵션 없는 요청은 잠금을 쓰지 않음. CSRF 읽기~응답 수신만 잠금 안이고 잠금을 얻은 뒤의 최신 CSRF 토큰을 쓴다. 401 복구는 잠금이 풀린 뒤, GET 재요청은 잠금을 다시 얻어 보내고 복구 사이 세대가 바뀌면 보내지 않는다. PATCH는 다시 보내지 않는다. 대기 중 세대 변경·호출자 취소면 전송 0건, 전송 전·후 실패의 분류는 FE-D061 (4)대로(보유 signal이 상한 아닌 이유로 끊기면 취소), 성공·실패·취소·Timeout 뒤 잠금이 풀린다. 인증: 다른 탭이 공통 잠금을 쥐면 프로필 GET·PATCH는 놓을 때까지 보내지 않는다(Web Locks 대기 확인, PATCH는 놓은 뒤 최신 CSRF), 같은 탭 로그아웃이 잠금을 쥔 동안 기다렸다가 세대 변경으로 보내지 않는다, 대기 중 다른 탭 로그아웃이면 보내지 않는다, Web Locks 미지원은 잠금 없이 보낸다, 생명주기 없는 어댑터는 보내지 않는다, `runExclusive`의 대기 초과·대기 중 취소 분류와 잠금 해제. 프로필: GET·PATCH가 잠금 안에서 나가고, 수정의 전송 전 실패는 저장 못 함·전송 뒤 보유 상한은 결과 불명 안내 | FE-D061, FE-D046 | `shared/api/apiClient.cookieLock.test.ts`, `features/auth/AuthProvider.authCookieLock.test.tsx`, `features/profile/memberProfileApi.test.ts`, `NicknameEditor.test.tsx` |
| FE-T071 | OIDC 스텁 계약(E2E) | Backend Google 로그인(MB-D023·MB-D024)과 같은 authorization code + PKCE(S256) + nonce 흐름을 흉내 낸다. `GET /authorize`는 `response_type=code`·client_id·redirect_uri 완전 일치·scope의 openid·state·nonce·`code_challenge_method=S256`·43자 challenge를 확인하고 이메일·"이메일 확인됨" 입력과 허용·거절 버튼 화면을 보인다(아이콘 요청이 생기지 않게 빈 아이콘을 선언한다. state·nonce·challenge는 화면에 싣지 않고 서버 메모리의 1회용 요청 ID에 묶는다). 결정 제출은 허용이면 1회용 code(60초)·state, 거절이면 `error=access_denied`·state를 붙여 redirect_uri로 302한다. `POST /token`은 client_secret_basic(Spring과 같은 폼 인코딩, 공백은 `+`)·`grant_type=authorization_code`·code 1회 소비·redirect_uri·PKCE verifier를 확인하고 RS256 ID Token(`iss`=스텁 출처, `aud`=client_id, sub=이메일에서 결정적, email, email_verified, nonce, 유효 300초)을 준다. `GET /jwks`는 공개키만 준다. 키는 기동 때 메모리에서만 만든다. 그 밖의 요청·검증 실패는 400·404이고 unexpected로 센다. 통계(`authorization_ok`·`authorization_denied`·`token_ok`·`jwks_ok`·`health`·`unexpected`, 거절도 `authorization_ok`에 포함)는 기동 때 0이고 요청마다 원자적으로 다시 쓰며 횟수만 담는다. 127.0.0.1에만 바인드하고, 기동 설정(`OIDC_STUB_*`)이 없으면 기동하지 않는다. 실제 Google로 대신 요청하지 않는다 | FE-D071 (1)·(2), FE-D072 (2) | `e2e/support/oidcStub.test.ts` |
| FE-T072 | Google 엔드포인트 사전 검사·실제 Google 차단·OIDC 호출 검사(CI·로컬) | (1) Backend 기동 전 `.github/ci/oidc_env_check.py`가 아래 기대값과 **문자열 완전 일치**를 비교한다(접두사·대소문자·공백·끝 `/` 보정 없음). 기준은 `OIDC_STUB_PORT`(1024~65535 숫자, 스텁과 같은 범위)와 `MEMBER_OAUTH_PUBLIC_BASE_URL`(끝 `/` 없음)이고 STUB=`http://127.0.0.1:{OIDC_STUB_PORT}`다: `MEMBER_OAUTH_GOOGLE_AUTHORIZATIONURI`=STUB`/authorize`, `MEMBER_OAUTH_GOOGLE_TOKENURI`=STUB`/token`, `MEMBER_OAUTH_GOOGLE_JWKSETURI`=STUB`/jwks`, `MEMBER_OAUTH_GOOGLE_ISSUERURI`=STUB, `E2E_OIDC_STUB_URL`=STUB, `OIDC_STUB_REDIRECT_URI`=`MEMBER_OAUTH_PUBLIC_BASE_URL`+`/api/v1/auth/oauth2/code/google`. OS 환경변수보다 우선하는 출처도 본다: `SPRING_APPLICATION_JSON`은 있으면 JSON 객체여야 하고 이름에 oauth가 들어간 키가 없어야 하며, `JAVA_TOOL_OPTIONS`·`JDK_JAVA_OPTIONS`·`JAVA_OPTS`·`_JAVA_OPTIONS`에 `member.oauth`가 없어야 한다. 다르면 변수 이름만 출력하고 실패한다. (2) CI는 Backend 기동 전에 `accounts.google.com`·`www.googleapis.com`·`oauth2.googleapis.com`·`openidconnect.googleapis.com`을 `/etc/hosts`에서 127.0.0.1·::1로 묶고 `getent ahosts`로 loopback만 풀리는지 확인한다. (3) globalSetup은 스텁 `/healthz`와, Backend Google 시작의 302 Location이 STUB`/authorize?`로 시작하는지 확인하고 아니면 테스트를 시작하지 않는다. Google E2E는 브라우저의 Google 호스트 요청을 중단하고 기록 0건을 단언한다. (4) 실행 뒤 `.github/ci/oidc_stub_check.py`가 OIDC 프로토콜 호출 기준 Authorization 정상 처리 ≥ 3(허용 2 + 거절 1), 사용자 거절 ≥ 1, Token 정상 교환 ≥ 2(이메일 미확인 포함), JWKS 정상 응답 ≥ 1(Backend 캐시가 만료·새 kid로 다시 받을 수 있어 상한 없음), unexpected = 0을 확인하고 횟수만 출력한다(기준은 E2E-12·13 기준, PR·FULL 같음) | FE-D071 (5), FE-D072 | `.github/ci/tests/test_oidc_env_check.py`·`test_oidc_stub_check.py`, `.github/workflows/e2e-ci.yml`, `e2e/globalSetup.ts`, `e2e/google.spec.ts` |
| FE-T078 | 관리 화면 문서 이동 | 로그인·OTP 성공 뒤 `from`이 `/manage`·`/manage/…`(쿼리 포함)이면 `window.location.replace(<from>)` 1회이고 router 이동 없음. `/management`·`/manage-other`·`/managex/…`는 관리 경로가 아니라 기존 router 이동, `//manage`·인코딩 점 세그먼트 등 안전하지 않은 값은 FE-D012대로 `/`. `safeRedirect` 기존 검사 회귀 없음 | FE-D089, FE-D012, FE-D036 | `features/auth/managePath.test.ts`, `app/pages/OtpPage.manage.test.tsx` |
| FE-T079 | 관리 화면으로 계속 버튼 | `/login?from=<관리 경로>`에서 인증 초기화 중에는 버튼 없음, 인증됨이면 "관리 화면으로 계속" 버튼(자동 이동 없음)이고 누르면 `location.replace(from)`, 미인증이면 기존 로그인 폼만, `from`이 관리 경로가 아니면 버튼 없음 | FE-D089 | `app/pages/LoginPage.manage.test.tsx` |
| FE-T086 | 방송 관리 링크 | 로그인 앱 레이아웃 Header에 "방송 관리" 링크가 있고 `href="/manage/broadcasts"`인 일반 `<a>`(router 이동 아님, 문서 이동). 기존 Header 링크 유지 | FE-D099 | `app/layout/AppLayout.test.tsx` |
| FE-T120 | 서버 상태 캐시 기본값 | `createQueryClient()`는 observer 조회 실패를 다시 시도하지 않고(60초 경과에도 요청 1건) Mutation도 다시 보내지 않는다. 창 포커스·네트워크 복구 이벤트로 다시 조회하지 않는다(받은 직후부터 재조회 대상이어도). 오프라인에서도 조회·쓰기를 보류하지 않고 바로 실행한다. `staleTime` 0, `gcTime` 5분, 받아 둔 결과가 있으면 구독을 시작해도 다시 조회하지 않는다(`refetchOnMount` 끔). 부를 때마다 새 인스턴스. `AppProviders`는 받은 QueryClient를 제공하고, 받지 않으면 마운트할 때 한 번 만들어 다시 그려도 같은 인스턴스를 쓴다(마운트마다 새 인스턴스) | [RF-D023](../refactoring/decisions.md#1-확정-결정) (3), FE-D007 | `shared/query/queryClient.test.ts`, `app/AppProviders.test.tsx` |
| M-01 | XSRF 실제 브라우저 수동 확인 | 개발 서버에서 `XSRF-TOKEN` 쿠키를 둔 채 Client GET 요청을 보내 Network 탭에 `X-XSRF-TOKEN` 헤더가 없음을 확인한다(상태 변경 요청의 부착은 M-02). 자동 결과와 구분해 기록하고, 하지 않았으면 PASS로 적지 않는다. 운영 빌드에서는 확인할 수 없다는 한계를 함께 적는다 | FE-D014 | 수동 |
| E2E-04 | 새로고침 인증 복원 | 로그인 뒤 `/app`에서 새로고침 → `/app` 유지, `/me` 200, Refresh 0건. `/me`는 인증 복원 1회 + 회원 프로필 조회 1회(FE-D056)로 2회 | FE-D045, FE-D054 | `e2e/session.spec.ts` (E2E, CI는 PR·main push·수동) |
| E2E-05 | Access 쿠키 삭제 뒤 Refresh 복원 | 회원 프로필 조회가 끝난 뒤(Header 닉네임 표시) `__Host-yhs_at`만 지우고 새로고침 → `/me` 401 → Refresh 200 → `/me` 200 → `/app` 유지. 뒤이어 회원 프로필 조회 `/me` 1회(FE-D056, 합계 `/me` 3회). 실제 15분 만료가 아니라 같은 401 응답으로 FE 복구 경로를 확인하는 것이다 | FE-D045, FE-D046, FE-D054 | `e2e/session.spec.ts` (E2E, CI는 PR·main push·수동) |
| E2E-06 | 로그아웃 뒤 보호 화면 차단 | `/app`에서 로그아웃 → `/login`과 안내 → 인증 쿠키 2개 없음(이름만 확인) → `/app` 접근은 `/login?from=` | FE-D052, FE-D054 | `e2e/session.spec.ts` (E2E, CI는 PR·main push·수동) |
| E2E-07 | 두 Page의 Refresh 경합 방지 | 같은 context의 두 Page, 두 Page 모두 회원 프로필 조회가 끝난 뒤(Header 닉네임 표시) Access 쿠키 삭제(제목만 보고 지우면 늦은 조회의 401로 다른 Page가 먼저 Refresh한다) → Page A의 Refresh 응답을 붙잡아 잠금 유지 → Page B 복원 시작 → `navigator.locks.query()`로 같은 잠금의 대기 확인 → 놓아줌 → 두 Page 모두 `/app`, context 전체 Refresh 1건. 임의 대기 없이 관찰 조건으로 동기화하고 실패해도 붙잡은 요청을 놓는다 | FE-D046, FE-D054 | `e2e/session.spec.ts` (E2E, CI는 PR·main push·수동) |
| E2E-08 | 다른 탭 로그아웃 동기화 | 같은 context의 두 Page가 `/app` → Page A에서 로그아웃 → Page B가 새로고침 없이 `/login`으로 이동 | FE-D051, FE-D052, FE-D054 | `e2e/session.spec.ts` (E2E, CI는 PR·main push·수동) |
| E2E-ENV | E2E 환경 격리·반복 | 3장 절차를 `down -v`를 사이에 두고 2회 실행해 2회 모두 통과하고, 끝난 뒤 `yhs-e2e` 프로젝트 컨테이너·볼륨이 0개. 환경변수가 없거나 서버가 없으면 globalSetup이 이유를 밝히고 멈춘다 | FE-D039 | 절차 확인(E2E) |

## 2. 집계

- 요구사항 92건(FE-T001~FE-T092(FE-T086은 BC-BE-06 #75 브랜치에서 구현·통과, Merge 전. FE-T087~FE-T092는 BC-FE-02 #83 Vitest 구현·통과, 커밋 전), FE-T018·FE-T041·FE-T072의 GitHub 실행 검증은 PR 이후) + E2E 24건(E2E-01~23, E2E-ENV. E2E-16~19는 BC-FE-03 #87, 커밋 전. E2E-20은 chat CH-FE-01 #154, E2E-21은 CH-FE-02 #158, E2E-22는 CH-FE-03 #168, E2E-23은 CH-FE-04 #172) + 수동 5건(M-01~M-05).
  Vitest 최신 전체 실행은 104파일 2113건(2026-12-16 CH-FE-04 #172)이다. 이전 기록: 102파일 2020건(2026-12-15 CH-FE-03 #168), 78파일 1340건(2026-12-06 BC-FE-03 #87 Commit 전 전체 실행, 이번 추가는 `e2e/support/dbFixture.test.ts` 12건. 그 전 기록 77파일 1317건은 2026-12-05 BC-FE-02 #83 Commit 직전 수치이고, PR #85 Merge까지 늘어 main ea03952 기준 77파일 1328건(이번 1340건 − 12건)이다. 아래 영역별 수는 직전 74파일 1246건 기준이고 이번에 features/broadcast·app이 늘었다: shared/api 156, shared/time 8, features/auth 325, features/login 44, features/otp 65, features/signup 133, features/profile 50,
  features/password 90, features/withdrawal 60, features/broadcast 25, app 189, src/test 25, scripts 14, e2e/support 62). E2E는 Playwright 23건(E2E-20~23은 [chat](chat/test-spec.md#2-집계), Issue #154·#158·#168·#172)이고 CI 실행 범위는 [FE-D044](decisions.md#1-확정-결정) (2)와
  [FE-D059](member/decisions.md#1-확정-결정)·[FE-D070](member/decisions.md#1-확정-결정)·[FE-D071](member/decisions.md#1-확정-결정)·[FE-D078](member/decisions.md#1-확정-결정)·[FE-D085](member/decisions.md#1-확정-결정)·[FE-D107](decisions.md#1-확정-결정)·[FE-D146](chat/decisions.md#1-확정-결정)·[FE-D153](chat/decisions.md#1-확정-결정)·[FE-D161](chat/decisions.md#1-확정-결정)이다(PR 13건, FULL 23건, [FE-D169](chat/decisions.md#1-확정-결정)).
  CI 스크립트 unittest(`.github/ci/tests/`)는 [fe06-e2e-ci.md](../testing/fe06-e2e-ci.md) 4장 L1·L2다.
  FE-T001은 명령 실행으로 검증한다. 실행 결과는 [regression-log.md](regression-log.md).

- 파일별([FE-D090](decisions.md#1-확정-결정)): 공통 요구사항 43건·E2E 6건(E2E-04~E2E-08, E2E-ENV)·수동 1건(M-01), [member](member/test-spec.md#2-집계) 요구사항 37건·E2E 10건·수동 2건, [broadcast](broadcast/test-spec.md#2-집계) 요구사항 6건·E2E 0건·수동 1건. 합은 위 FE 전체 집계와 같다(아래 streaming 구현 전 행 제외).
  Vitest 수는 FE 전체로만 센다(모듈 화면의 테스트 파일이 공통 `app/`에도 있다).
- [streaming](streaming/test-spec.md#2-집계) 요구사항 11건(FE-T093~FE-T103)은 원문 추적용으로 먼저 만든 행이라 위 92건에 넣지 않았다(Issue #97, [FE-D109](decisions.md#1-확정-결정)). 이 중 FE-T099(#112)와 FE-T093~FE-T095(#115)를 구현했다.
- [chat](chat/test-spec.md#2-집계) 요구사항 7건(FE-T104~FE-T110)도 원문 추적용으로 먼저 만든 행이라 위 92건에 넣지 않았다(Issue #136, [FE-D137](decisions.md#1-확정-결정)). 이 중 FE-T104를 CH-FE-01(#154)에서 구현했고, 그 E2E-20은 위 E2E 수에 넣었다. FE-T105는 CH-FE-02(#158)에서 구현했고 E2E-21도 위 E2E 수에 넣었다.
- [comment](comment/test-spec.md#2-집계) 요구사항 4건(FE-T111~FE-T114)도 위 92건에 넣지 않았다. FE-T111~FE-T113은 원문 추적용으로 먼저 만든 행이고(Issue #150, [FE-D139](decisions.md#1-확정-결정)), FE-T114는 CM-FE-06(#201)에서 더했다. 이 중 FE-T111을 CM-FE-01(#191)에서, FE-T112를 CM-FE-02(#195)에서, FE-T114를 CM-FE-06(#201)에서 구현했다(E2E-21에 단계를 더하거나 바꿨고 E2E 수는 그대로다).
- [member](member/test-spec.md#2-집계) FE-T119는 Refactoring RF-10(#220)에서 더한 행이라 위 92건과 파일별 member 37건에 넣지 않았다([FE-D200](member/decisions.md#1-확정-결정)). E2E-09에 단계를 더했고 E2E 수는 그대로다.
- [donation](donation/test-spec.md#2-집계) 요구사항 4건(FE-T115~FE-T118)도 원문 추적용으로 먼저 만든 행이라 위 92건에 넣지 않았다(Issue #213, [FE-D197](decisions.md#1-확정-결정)).
- [streaming](streaming/test-spec.md#2-집계) FE-T126은 Refactoring RF-09(#235)에서 더한 행이라 위 92건에 넣지 않았다. 실미디어 E2E(`npm run e2e:media`)라 위 E2E 수에도 넣지 않는다.
- Refactoring RF-06(#226)에서 더한 FE-T120(이 문서)·FE-T121~FE-T123([broadcast](broadcast/test-spec.md#2-집계))·FE-T124·FE-T125([comment](comment/test-spec.md#2-집계))도 위 92건과 파일별 수에 넣지 않았다. Vitest 전체 실행 수는 [refactoring regression-log](../refactoring/regression-log.md)에 적는다.
  #115 작업 트리의 Vitest 전체는 87파일 1541건이고, 이번 추가는 91건이다(2026-12-11).

## 3. E2E 실행 절차 (FE-D039, FE-D040)

로컬 절차다(CI 절차는 [fe06-e2e-ci.md](../testing/fe06-e2e-ci.md) 2장). Windows PowerShell 기준이며, 저장소 루트에서 실행한다. 비밀 값은
어디에도 적지 않는다(이 문서·regression-log 포함). OTP·재발송 관련 코드를 바꾼 작업은 Merge 전에 Full을 한 번 실행하고 결과를
regression-log에 적는다(CI 수동 실행 결과도 인정, [FE-D044](decisions.md#1-확정-결정) (3)).

1. 준비: Docker(E2E-18 Fixture가 `docker` CLI로 `yhs-e2e` 프로젝트 postgres에 접속한다, [FE-D105](broadcast/decisions.md#1-확정-결정)), Java 17(Backend toolchain), Node 24, Python 3, 인터넷(가입 때 Backend가 HIBP를 호출한다. 기본은 실제 HIBP이고, 선택으로 8번의 스텁을 쓸 수 있다).
   Google 로그인은 4번의 가짜 OIDC 공급자로만 한다(필수, 실제 Google은 쓰지 않는다, [FE-D071](member/decisions.md#1-확정-결정)). 브라우저는 한 번만
   `npm --prefix frontend exec playwright install chromium`(저장소 밖 사용자 캐시).
2. 환경변수(새 PowerShell 창, 실행할 때마다 새로 만든다): `E2E_POSTGRES_PASSWORD`와 Backend 키 3종(`AUTH_JWT_KEY`, `MEMBER_OTP_HMAC_KEY`,
   `MEMBER_PASSWORD_PEPPER_KEY`, 서로 다른 값)은 아래처럼 256bit 난수를 Base64로 만든다. 키 ID(`*_KEY_ID`)는 아무 식별자(예: `e2e`).
   `$b=[byte[]]::new(32); [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)`
   MediaMTX 인증 비밀 2종(`STREAMING_MEDIAMTX_AUTH_SECRET`, `STREAMING_MEDIAMTX_API_SECRET`, 서로 다른 값, 없으면 Backend 기동 실패)은 Base64가 아닌 hex로 만든다(E2E는 MediaMTX를 띄우지 않지만 Backend가 요구한다).
   `STREAMING_RECONCILIATION_ENABLED=false`도 넣는다. 켜 두면 송출 세션 없이 LIVE를 만드는 E2E-18 Fixture를 Streaming 대사([ST-D040](../streaming/decisions.md#1-확정-결정))가 INTERRUPTED로 바꾼다.
   `$b=[byte[]]::new(32); [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); -join ($b | ForEach-Object { $_.ToString('x2') })`
   Backend 변수 이름과 형식의 원본은 [backend/README.md 4장](../../backend/README.md#4-설정과-환경변수)이다. E2E 값: DB
   `SPRING_DATASOURCE_URL=jdbc:postgresql://127.0.0.1:15432/yhs`, 사용자 `yhs`, 비밀번호 `E2E_POSTGRES_PASSWORD`와 같은 값, Redis `127.0.0.1:16379`,
   메일 `127.0.0.1:11025`(`MEMBER_SMTP_AUTH=false`, `MEMBER_SMTP_STARTTLS=false`), OTP 메일 보내는 주소 `MEMBER_OTP_MAIL_FROM=no-reply@e2e.test`(기본값 없는 필수 값, 없으면 Backend 기동 실패, MB-D016), `BACKEND_PORT=18080`, `GOOGLE_CLIENT_ID`·`GOOGLE_CLIENT_SECRET`은 더미 값(Secret도 위 방식의 난수),
   `MEMBER_OAUTH_PUBLIC_BASE_URL=http://localhost:5173`, `MEMBER_PASSWORD_RESET_LINK_BASE_URL=http://localhost:5173`(비밀번호 재설정 링크 출처, 기본값 없는 필수 값, MB-D034),
   `CHAT_WEBSOCKET_ALLOWED_ORIGINS=http://localhost:5173`(채팅 WebSocket 허용 출처, 기본값 없는 필수 값, CH-D015),
   `MEMBER_LIMITS_SIGNUP_MAX=100`(E2E 전용. Full의 가입 24회가 운영 기본값(수치 원본 [MB-D027](../member/decisions.md#1-확정-결정))을 넘어 429가 되는 것을 막는다. 운영 기본값과 그 검증은 바꾸지 않는다).
   가짜 OIDC 공급자 값(기대값 원본 [FE-T072](#1-요구사항과-합격-기준) (1)): `OIDC_STUB_PORT=18098`, `OIDC_STUB_REDIRECT_URI=http://localhost:5173/api/v1/auth/oauth2/code/google`,
   `MEMBER_OAUTH_GOOGLE_AUTHORIZATIONURI=http://127.0.0.1:18098/authorize`, `MEMBER_OAUTH_GOOGLE_TOKENURI=http://127.0.0.1:18098/token`,
   `MEMBER_OAUTH_GOOGLE_JWKSETURI=http://127.0.0.1:18098/jwks`, `MEMBER_OAUTH_GOOGLE_ISSUERURI=http://127.0.0.1:18098`, `E2E_OIDC_STUB_URL=http://127.0.0.1:18098`.
   이 값이 빠지면 Backend는 실제 Google 기본값을 써서 서버 간 token·JWKS 요청이 실제 Google로 나갈 수 있으므로, 4번 Backend 기동 전 검사를 건너뛰지 않는다.
3. 시작 전 정리: `docker compose -p yhs-e2e -f infrastructure/docker/e2e/compose.yml down -v`. 이전 실행의 DB·Redis 익명 볼륨과 Mailpit 메일을
   지운다. 다른 Docker 프로젝트·볼륨은 건드리지 않으며 `docker system prune`은 쓰지 않는다.
4. 기동: `docker compose -p yhs-e2e -f infrastructure/docker/e2e/compose.yml up -d --wait`(세 서비스 healthy) → 가짜 OIDC 공급자(새 창,
   2번 값에 `$env:OIDC_STUB_STATS_FILE="$env:TEMP\yhs-e2e-oidc-stats.json"`, `$env:OIDC_STUB_CLIENT_ID=$env:GOOGLE_CLIENT_ID`,
   `$env:OIDC_STUB_CLIENT_SECRET=$env:GOOGLE_CLIENT_SECRET`를 더해 `node frontend/e2e/support/oidcStub.ts`) → Backend 창에서 기동 전 검사
   `python -I .github/ci/oidc_env_check.py`(`passed=True`가 아니면 Backend를 띄우지 않는다) → Backend
   `.\backend\gradlew.bat -p backend :app:bootRun --no-daemon`(빈 DB에 Flyway 적용) → Frontend
   `$env:FRONTEND_API_PROXY_TARGET='http://127.0.0.1:18080'; npm --prefix frontend run dev`. DB를 다시 초기화하면 Backend도 다시 기동한다.
5. 실행: `$env:E2E_BASE_URL='http://localhost:5173'; $env:E2E_MAILPIT_URL='http://127.0.0.1:18025'; $env:E2E_OIDC_STUB_URL='http://127.0.0.1:18098'`, 그다음 범위별로
   - Smoke: `npm --prefix frontend run e2e:smoke`(E2E-01)
   - 기본: `npm --prefix frontend run e2e -- --grep "E2E-0[12]"`(E2E-01·02. 빠른 확인용이며 CI의 PR 범위와 다르다. CI PR 범위 13건은 `npm --prefix frontend run e2e -- --grep-invert @slow`)
   - Full: `npm --prefix frontend run e2e`(E2E-01~23. 재발송·OTP 발급 간격 대기로 약 6분, 2026-12-06 로컬 5.3~5.9분). **Commit 전 필수 범위는 Full 1회**다.
   globalSetup은 가짜 OIDC 공급자와, Backend가 Google 로그인을 그 공급자로 시작하는지 확인하고 아니면 테스트를 시작하지 않는다.
   workers 1·재시도 없음이고, 테스트마다 새 계정·새 Google 테스트 사용자를 만들어 회원별 OTP 제한과 Mailpit 수신함이 섞이지 않는다. 한 실행에서 쓰는 요청은 가입 24·로그인 30(Google 콜백 3, E2E-15의 탈퇴 뒤 로그인 실패 1 포함)·
   Google 시작 4(globalSetup 1 포함)·OTP 확인·재발송 29회·재설정 요청·확정 각 1회 안팎이다. 가입은 2번의 E2E 전용 설정으로, 나머지는 기본값으로 IP 제한(수치 원본: member [MB-D018](../member/decisions.md#1-확정-결정)·[MB-D027](../member/decisions.md#1-확정-결정)) 안이다. 같은 환경에서 다시 돌릴 때는 3번부터 한다. 제한은 IP당 고정 창(수치 원본: 로그인 1차 인증 [MB-D018](../member/decisions.md#1-확정-결정), Google 시작
   [MB-D024](../member/decisions.md#1-확정-결정))이라 초기화 없이 반복하면 걸린다: 위 사용 횟수(Google 콜백은 로그인 1차 인증에 포함, Google 시작은 globalSetup 확인 포함
   실행당 4회) 기준으로 같은 창 안에서 Full은 로그인 1차 인증 때문에 약 1회, Google 시작만 보면 7회까지 들어간다. 3번의 `down -v`가 Redis 제한을
   비우므로 반복 실행은 3번부터 하거나 10분 창이 지난 뒤에 한다. globalSetup의 Google 시작 확인과 가입을 뺀 Backend 제한 설정은 그대로 둔다. CI는 실행마다 새 환경이다.
6. 실패 조사: 환경을 끄기 **전에** 확인한다. 실패한 테스트의 trace·스크린샷은 OS 임시 폴더 `yhs-e2e/test-results`에만 남는다
   (`npm --prefix frontend exec playwright show-trace <trace.zip>`). trace에는 테스트 비밀번호·OTP가 들어가므로 저장소·Issue·PR에 올리지 않는다.
   HTML 리포트는 만들지 않는다.
7. 종료: Frontend·Backend·가짜 OIDC 공급자를 끄고 3번과 같은 `down -v`. OIDC 통계는 끄기 전에
   `python -I .github/ci/oidc_stub_check.py --stats-file <파일> --min-authorization 3 --min-denied 1 --min-token 2 --min-jwks 1`로 확인할 수 있다(Google E2E를 실행한 경우, 기준 FE-T072 (4)). 통계 파일은 지운다. `docker ps -a --filter label=com.docker.compose.project=yhs-e2e`와
   `docker volume ls --filter label=com.docker.compose.project=yhs-e2e`가 비었는지 확인한다(E2E-ENV).
8. 선택: HIBP 스텁(FE-T040). 실제 HIBP 대신 CI와 같은 스텁으로 돌릴 때만 쓴다. 이 실행은 실제 HIBP 연동 확인을 대신하지 않는다.
   4번 Backend 기동 **전에** 새 창에서 `$env:HIBP_STUB_PORT='18099'; $env:HIBP_STUB_STATS_FILE="$env:TEMP\yhs-e2e-hibp-stats.json";
   node frontend/e2e/support/hibpStub.ts`를 띄우고, Backend 창에 `$env:MEMBER_PASSWORD_HIBP_BASE_URL='http://127.0.0.1:18099'`를 더한다.
   실행 뒤 통계 파일의 `ok`가 실행한 `@google`이 아닌 테스트 수 이상이고 `unexpected`가 0인지 확인하고(`python -I .github/ci/hibp_stub_check.py
   --stats-file <파일> --min-ok <@google이 아닌 테스트 수>`, Google E2E는 비밀번호 가입이 없다), 스텁 창을 닫고 통계 파일을 지운다.
9. 남는 위험(로컬): 로컬은 Google 호스트로 가는 요청을 네트워크에서 막지 않는다(차단은 CI의 `/etc/hosts`뿐이다). 4번 기동 전 검사는
   환경변수·`SPRING_APPLICATION_JSON`·JVM 옵션 환경변수만 보고, globalSetup은 authorization 이동 대상만 확인한다. 그래서 기동 전 검사를 건너뛰었거나
   Gradle·Java 명령줄 인자(`--member.oauth…`, `-D…`)·로컬 설정 파일로 token·JWKS 설정을 덮어썼다면, Google 로그인 E2E나 수동 조작 때 Backend가 실제
   Google token·JWKS 엔드포인트로 서버 간 요청(더미 Client 값·스텁 code)을 **보낸 뒤에야** E2E-12 실패로 드러난다. E2E-12 실패는 그 요청을 막지 않는다
   (결과가 잘못 통과하지는 않는다: 실제 Google이 스텁 code를 거부하고, 스텁 서명은 실제 JWKS로 검증되지 않는다). 로컬에서 이 요청을 미리 막는 방법은
   정하지 않았다([FE-U14](decisions.md#2-미결)). FE-09는 Backend 제품 코드를 바꾸지 않는다.

## 4. 이동 표

[FE-D090](decisions.md#1-확정-결정) (3)에 따라 옮긴 행이다(ID 그대로). FE-T032(로그인 성공 전환)는 근거 결정(FE-D011·FE-D016·FE-D034)과 테스트(`features/auth`)가 공통 인증 상태·세대 전이라 공통에 둔다(2026-12-05, 처음에 member로 옮겼다가 되돌림).

| ID | 새 위치 |
| --- | --- |
| E2E-01~E2E-03, E2E-09~E2E-15, FE-T024~FE-T031, FE-T033~FE-T039, FE-T050, FE-T054~FE-T060, FE-T062~FE-T070, FE-T073~FE-T077, M-02~M-03 | [member/test-spec.md](member/test-spec.md) |
| FE-T080~FE-T085, M-04 | [broadcast/test-spec.md](broadcast/test-spec.md) |
| (이동 아님, 처음부터 모듈 문서에 둠) FE-T087~FE-T092, M-05 | [broadcast/test-spec.md](broadcast/test-spec.md) |
