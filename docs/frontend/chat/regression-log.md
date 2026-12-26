# frontend/chat — regression-log

FE chat 모듈에서 실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

### 2026-12-14 CH-FE-01(Issue #154) 채팅 REST·WebSocket/STOMP 통신 기반 — 브랜치 `feature/154-frontend-chat-stomp`, 기준 커밋 2491c50 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 의존성 | `npm ci` 뒤 `npm install @stomp/stompjs@7.5.0 --save-exact` | 추가 1, 전이 의존성 0([FE-D141](decisions.md#1-확정-결정)) |
| npm audit | `npm audit`(이번 lockfile과 origin/main lockfile 각각) | 둘 다 10건(critical 1 `cross-spawn`, moderate 9). 같은 목록이라 기존 건이며 `@stomp/stompjs`와 무관. 고치지 않음(`audit fix`는 승인 범위 밖) |
| RED·GREEN `obtainCsrfToken` | `npx vitest run src/shared/api` | 새 5건 실패(메서드 없음) → 공통 API 161건 통과 |
| RED·GREEN chatApi·chatTopic | `npx vitest run src/features/chat/chatApi.test.ts` / `chatTopic.test.ts` | 모듈 없음으로 실패 → 11건·11건 통과 |
| RED·GREEN chatConnection | `npx vitest run src/features/chat/chatConnection.test.ts` | 모듈 없음으로 실패 → 14 통과·1 실패(가짜 소켓이 닫기 시작한 뒤에도 열림, 브라우저와 다른 가짜 동작) → 가짜를 브라우저처럼 고친 뒤 15건 통과 |
| RED·GREEN useChatConnection | `npx vitest run src/features/chat/useChatConnection.test.tsx` | 모듈 없음으로 실패 → 9건 통과 |
| 변이 확인 | 연결 Effect deps에 인증 세대를 더한 뒤 같은 명령, 원복 | 2건 실패(세대 변경 때 새 연결 생성) → 원복 뒤 9건 통과 |
| lint·typecheck | `npm run lint` / `npm run typecheck` | 처음 각 1건(미사용 인자, MSW 응답 타입) → 테스트 코드 수정 뒤 exit 0 |
| 전체 Vitest | `npm test` | 1회차 96파일 통과·1파일 1건 실패(`app/pages/StudioPage.test.tsx` "종료가 실패했지만 상태 확인이 ENDED면 모두 정리한다", Streaming, 이번에 바꾸지 않은 파일. 단독 3회 88건 통과, 기존 간헐 실패 후보와 같은 파일) → 2회차 **97파일 1831건 통과** |
| 테스트 번들 | Node에서 `buildChatClientBundle()` 호출 뒤 `dispose()` 2회 | 번들 생성(Node 전용 참조 0), 임시 폴더 삭제·두 번째 호출 오류 없음 |
| build | `npm run build` | 성공, `check-dist: 가안 표지 없음`. `dist`에 채팅·STOMP 코드 없음(문자열 검색 0건, [FE-D146](decisions.md#1-확정-결정) (4)). 500 kB 청크 경고는 기존 단일 번들 크기 |
| 로컬 E2E 실행 조건 | 공통 [test-spec](../test-spec.md) 3장 절차 + HIBP·OIDC 스텁, 메일 호스트 `localhost`(로컬 전용 환경변수), 비밀 값은 실행 프로세스 환경에서만 난수, 실행 스크립트는 저장소 밖. 기동 전 `oidc_env_check` `passed=True`. **이 PC는 Windows가 TCP 5087~5186을 예약해 개발 서버 5173이 `EACCES`로 뜨지 않아** CI와 같은 `vite preview` 4173을 썼다(Backend 출처·OAuth 출처·OIDC redirect도 4173, `FRONTEND_API_PROXY_TARGET` 18080) | — |
| E2E-20 단독 1회차 | `npm --prefix frontend run e2e -- --grep "E2E-20"` | 실패(시간 초과): 로그인·비로그인 연결·거부 대조는 통과, 마지막 `/ws/chat` 밖 경로 단계에서 브라우저 WebSocket이 open·error 없이 매달림 |
| S4 원인 | Node로 Upgrade 요청을 보내는 재현 스크립트(저장소 밖), Vite 프록시 코드 확인 | `/ws/chat` 101, `/ws/other`·`/ws/chat/extra`는 5초 응답 없음. Vite 프록시는 서버 `upgrade` 처리기에서 키와 맞지 않는 경로를 답 없이 둔다(Backend 로그에 흔적 0). 제품 결함이 아니라 "곧바로 error가 온다"는 테스트 가정 오류 → 판정을 "3초 안에 open 없음"으로 수정 |
| 변이 확인(프록시) | 키를 `'^/ws'`로 바꾼 임시 설정으로 preview 4174 → 같은 재현 스크립트, 임시 설정 삭제 | `/ws/other`·`/ws/chat/extra`가 Backend로 넘어가 HTTP 401. 실제 설정은 응답 없음 → E2E에 Node 수준 "HTTP 답 없음" 확인을 더함(넘기면 RED) |
| E2E-20 단독 2·3회차 | 같은 명령 | 통과(9.8s), Node 수준 확인을 더한 뒤 통과(15.9s). 테스트 번들 임시 폴더 잔존 0 |
| 로컬 E2E Full | `down -v` 초기화·재기동 뒤 `npm --prefix frontend run e2e` | **20건 통과(5.3m)**, E2E-20 15.5s. `hibp_stub_check --min-ok 18` passed(ok 21·unexpected 0), `oidc_stub_check` passed(authorization_ok 3·denied 1·token_ok 2·jwks_ok 2·unexpected 0) |
| 정리 | 직접 띄운 프로세스 PID 종료, `down -v`, 통계 파일 삭제 | `yhs-e2e` 컨테이너·볼륨 0, 4173·18080·18098·18099 대기 0 |
| S5(Phase 3 완료 전) | `npm run lint` / `npm run typecheck` / `npm test` | exit 0 / exit 0 / 97파일 1831건 통과 |
| S6 반영 RED·GREEN | `npx vitest run src/features/chat/useChatConnection.test.tsx` → `npx vitest run src/features/chat` | 새 2건 중 1건 실패(이미 ERROR로 끝난 연결의 code가 세대 변경 때 `auth-changed`로 덮임, 의도), 핸드셰이크 중 세대 변경 1건은 통과(테스트 보강) → Hook 수정 뒤 4파일 48건 통과 |
| S6 반영 lint·typecheck | `npm run lint` / `npm run typecheck` | exit 0 / exit 0(`isPositiveId` 재사용, E2E 진입 파일의 쓰지 않는 이벤트 기록 제거 포함) |
| S5(S6 반영 뒤) | `npm run lint` / `npm run typecheck` / `npm test` | exit 0 / exit 0 / 97파일 1833건 통과 |
| S10 보안 리뷰 | `security-review`(작업 트리 전체) | 지적 0건: CSRF 토큰은 같은 출처 `/ws/chat` CONNECT 헤더에만 실림, 프레임 로그 없음(`debug` 비움), 세대 변경 뒤 재사용 없음, 프록시 정확 경로·Origin 유지, 하드코딩 비밀 없음 |
| E2E-20(S6 반영 뒤) | 환경 초기화·재기동(같은 실행 조건) 뒤 `npm --prefix frontend run e2e -- --grep "E2E-20"` | 통과(17.9s). 정리: 컨테이너·볼륨 0, 대기 포트 0, 테스트 번들 임시 폴더 0 |
| 게이트 확인 | `check_skills.py --since 2026-12-14T22:21:58+09:00 --branch feature/154-frontend-chat-stomp --security yes --gates S3,S4,S5,S6,S7,E1,C1 --findings S6 --review-fixed S6` | 충족(종료 코드 0), S7 질문 5/5 완료 |
| build(Commit 직전) | `npm run build` | 성공(exit 0), `check-dist: 가안 표지 없음`, `dist`에 채팅·STOMP 코드 0건 |
| E2E 검증 한계 | — | Topic 메시지 도착(보낼 경로 CH-BE-04 없음), 서버가 연결을 로그인으로 인증했는지(내부 판정), SUBSCRIBE 판정은 RECEIPT 순서 근거(test-spec E2E-20). 개발 서버 5173 경로는 이 PC에서 실행 못 함(preview는 같은 `server.proxy`를 씀) |

### 2026-12-15 main CI 확인(CH-FE-01 이월) — main 4bad567(PR #156)

GitHub 공개 API로 조회한 push 실행 결과다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| Backend CI·E2E CI | GitHub Actions 49327194079·49327194346 | 둘 다 성공 |
| Frontend CI | GitHub Actions 49327194214 | **실패**: `frontend-build`의 Test 단계에서 `app/pages/StudioPage.test.tsx:1090` "종료가 실패했지만 상태 확인이 ENDED면 모두 정리한다" 1건. Gate `frontend-ci`도 실패. PR #156이 바꾸지 않은 Streaming 테스트이고 CH-FE-01 로컬 전체 실행에서도 1회 실패한 적이 있다(위 기록). **원인 미확정 간헐 실패 후보**이며 별도 Issue에서 처리한다. CH-FE-02(#158)에서는 고치지 않고 검증 대상에서도 빼지 않는다 |

### 2026-12-15 CH-FE-02(Issue #158) 채팅 패널·이전 기록 — 브랜치 `feature/158-frontend-chat-panel`, 기준 커밋 4bad567 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN chatLog·useChatLog·ChatPanel | `npx vitest run src/features/chat` | 각각 모듈 없음으로 실패 → 13건·13건·13건 통과(폴더 전체 87건) |
| RED·GREEN 방송 상세 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 새 7건만 실패(패널 없음), 기존 89건 통과 → 96건 통과 |
| RED·GREEN 채팅 기록 준비 함수 | `npx vitest run e2e/support/dbFixture.test.ts` | 새 5건 실패(함수 없음) → 23건 통과 |
| 검출력 확인(일부러 깨기, 원복) | 변형마다 `npx vitest run src/features/chat` | 6건 모두 실패로 잡음: 최신 응답 유효성 확인 제거, 연결 때 이전 조회 취소 안 함, 실시간 메시지 덮어쓰기, 이전 기록 커서 확인 제거, 제거 때 커서 미갱신, 스크롤 위치 보정 제거 |
| 전체 Vitest·lint·typecheck | `npx vitest run`, `npx eslint .`, `npx tsc -b --noEmit` | 100파일 1884건 통과, 오류 0 |
| 로컬 E2E(승인 범위: 채팅·방송 상세) | 위 CH-FE-01과 같은 실행 조건(`vite preview` 4173), `npx playwright test --grep "E2E-(17\|18\|20\|21)"` | 4건 통과(46.2s): E2E-17 14.8s, E2E-18 6.8s, E2E-20 14.0s, E2E-21 6.0s. 끝난 뒤 프로세스 종료·`down -v` |
| 화면 확인 | preview + 흉내 낸 응답, 1100px·320px | 페이지·목록 가로 넘침 0, 공백 없는 긴 본문 줄바꿈, 조회 실패 안내 표시 |
| S6 리뷰 반영 | `npx vitest run src/features/chat` | 새 4건 실패 확인(늦게 전파된 ID의 "새 메시지" 버튼, 포커스 유실, 가려진 이전 기록 조회 실패 안내, 맨 아래 500건에서 이전 채팅) → 수정 뒤 폴더 91건 통과 |
| S6 반영 뒤 전체 | `npx vitest run`, `npx eslint .`, `npx tsc -b --noEmit` | 1회차 **1건 실패**(1887건 통과): `app/pages/StudioPage.test.tsx` "종료가 실패했지만 상태 확인이 ENDED면 모두 정리한다". 2·3회차 100파일 1888건 통과. 이 파일만 단독 실행해도 3회 중 1회 같은 테스트가 실패했고, Studio·streaming 코드는 이번에 바꾸지 않았다. 위 main CI 기록과 같은 간헐 실패(원인 미확정, 별도 Issue)다. lint·typecheck 오류 0 |
| S6 반영 뒤 로컬 E2E | 환경 초기화·재기동(같은 실행 조건) 뒤 같은 4건 | 4건 통과(40.3s): E2E-17 13.0s, E2E-18 5.9s, E2E-20 13.4s, E2E-21 5.1s(맨 아래에서 이전 채팅 보기, 목록 상자가 움직이지 않는 확인 추가). 320px·1100px 가로 넘침 0 재확인 |
| build(Commit 직전) | `npm run build` | 성공(exit 0), `check-dist: 가안 표지 없음`. JS 556.25 kB로 500 kB 크기 경고 |
| main 병합(#157 전송 제한, 80682da) | 9d1a2c9에 `origin/main`을 merge commit으로 병합 | 충돌 0. `docs/chat/PROGRESS.md`는 CH-W06 행과 CH-FE-01·02·04 행이 모두 남음. FE 코드 변경이 없어 위 lint·typecheck·Vitest·build 결과를 그대로 쓴다 |
| 병합 뒤 로컬 E2E | 병합한 Backend로 새로 빌드, 환경 초기화 뒤 `npx playwright test --grep "E2E-(20\|21)"` | 2건 통과(26.2s): E2E-20 19.6s, E2E-21 5.1s. E2E-21의 전송은 2건뿐이라 기본 제한(1초 2건·10초 10건)을 넘지 않는다 |
| 미실행 | — | 로컬 Full 21건(사용자 승인으로 위 4건만 실행, CI 범위는 그대로), GitHub CI(PR 이후) |
| E2E-20 한계 | — | Topic 메시지 도착 미검증은 E2E-21로 해소. 보내는 쪽은 테스트 안의 STOMP 클라이언트이며 작성 화면은 CH-FE-03 |

### 2026-12-15 CH-FE-02 PR 리뷰 반영(CodeRabbit 1건) — 기준 커밋 438b16e + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 지연 실시간 메시지 보존 | `npx vitest run src/features/chat/chatLog.test.ts` | 새 5건 중 4건 실패(교체 때 늦게 전파된 작은 ID의 실시간 메시지 유실, REST·STOMP 양쪽 수신 2건, 제거 때 추적 정리), 1건은 기존 동작 회귀 확인이라 처음부터 통과 → 수정 뒤 모두 통과 |
| Chat 단위·lint·typecheck | `npx vitest run src/features/chat`, `npx eslint .`, `npx tsc -b --noEmit` | 96건 통과, 오류 0 |
| 로컬 E2E | 같은 실행 조건, `npx playwright test --grep "E2E-21"` | 1건 통과(11.5s). 기록 교체 상황은 만들지 않으므로 이번 결함은 단위 테스트가 근거다 |
| build(Commit 직전) | `npm run build` | 성공(exit 0). 500 kB 크기 경고는 그대로 |
| 미실행 | — | 전체 Vitest(Chat 단위만 실행), 다른 E2E |
| 남은 한계(이번 수정 전부터, 심각도 낮음) | 임시 확인 테스트(삭제함) | (1) 최신 조회가 실패한 채 실시간 메시지가 500건을 넘고 그 안에 늦게 전파된 작은 ID가 있으면 이전 기록 커서가 그 사이를 건너뛴다. 이때 보이는 "다시 시도"가 성공하면 커서가 새 페이지 값으로 바뀌어 회복된다. (2) 교체로 내린 기록과 같은 메시지가 뒤늦게 실시간으로 오면 "새 메시지" 버튼이 나올 수 있다 |

### 2026-12-15 CH-FE-03(Issue #168) 메시지 작성·삭제·오류 처리 — 브랜치 `feature/168-frontend-chat-compose`, 기준 커밋 33841d3 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 목록·전송 함수 | `npx vitest run src/features/chat/chatSend.test.ts src/features/chat/chatLog.test.ts` | 새 함수 없음으로 10건과 `chatSend.test.ts` 파일 실패 → 구현 뒤 통과 |
| RED·GREEN 연결·삭제 API | 같은 폴더의 `chatConnection`·`chatApi` 테스트 | 새 9건 실패(함수 없음) → 통과 |
| RED·GREEN 회원 확인 Hook | `npx vitest run src/features/chat/useChatConnection.test.tsx` | 12건 실패(반환 형태 변경과 확인 대기·읽기 전용 구분 없음) → 통과 |
| RED·GREEN 작성·삭제 화면 | `npx vitest run src/features/chat/ChatComposer.test.tsx` | 상수만 둔 상태에서 49건 모두 실패(입력창·삭제 버튼 없음) → 통과 |
| RED·GREEN 방송 상세 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | `MemberProfileProvider`가 없어 실패 → 화면을 감싼 뒤 새 3건만 실패 |
| S4 원인 | 위 3건 중 갱신 테스트를 `-t "만료됐으면"`으로 반복, 임시 로그(원복) | 테스트의 Refresh 응답이 계약과 달랐다(본문 없음, `accessTokenExpiresAt` 누락). 공통 절차가 결과 불명으로 처리해 읽기 전용으로 연결한 것은 정상 동작이다. 나머지 2건은 회원 불일치 테스트가 남긴 재인증 표시(브라우저 저장소)가 다음 테스트로 넘어간 것. 모두 테스트 코드 수정, 제품 코드 수정 없음 |
| 검출력 확인(일부러 깨기, 원복) | 변형마다 `npx vitest run src/features/chat` | 20건 모두 실패로 잡음(삭제 ID 검사, 최대 ID 기준, 확인 조회 병합, `trim()`·UTF-16 길이, 재시도 ID, null 오류, ID 충돌, 이전 요청의 오류, 고치던 내용 보호, 정리, 회원 전환, 한글 조합, LIVE·읽기 전용·확인 대기 조건, 삭제 버튼 권한 등) |
| 로컬 E2E(승인 범위: 채팅, 리뷰 반영 전 코드) | CH-FE-02와 같은 실행 조건(`vite preview` 4173), `npx playwright test --grep "E2E-(20\|21\|22)"` | 3건 통과(45.1s): E2E-20 21.4s, E2E-21 8.5s, E2E-22 11.3s. 끝난 뒤 프로세스 종료, 컨테이너는 중지(삭제하지 않음) |
| 비로그인 SEND 차단(Backend 기존 테스트) | `:app:test --tests '*ChatWebSocketIntegrationTest' --tests '*ChatMessageSendIntegrationTest'` | 34건·30건 통과. Backend 코드 변경 없음 |
| 화면 확인 | preview + 흉내 낸 응답, 320px·1100px | 페이지·목록 가로 넘침 0(삭제 확인, 다시 보내기, 긴 본문, 비로그인 안내) |
| S5(Phase 3 완료 전) | `npx eslint .`, `npx tsc -b --noEmit`, `npx vitest run` | 오류 0 / 0. 전체 Vitest 2001건은 3회 중 1회 통과, 2회는 1건씩 실패: `AuthProvider.test.tsx` "retry를 연달아 두 번"(이전에도 기록된 간헐 실패, 단독 6회는 모두 통과), `SignupForm.test.tsx` 5초 시간 초과. 둘 다 바꾸지 않은 파일이고 원인은 미확인 |
| 리뷰 반영 RED·GREEN | `npx vitest run src/features/chat` | 새 테스트 5건이 모두 실패한 뒤 수정으로 통과: 같은 ID의 늦은 오류 뒤 도착한 메시지, 결과를 모르는 동안의 null 오류 안내, 초기화 실패 때 읽기 전용 연결, 확인 조회로 넣은 메시지 보존, 회원 전환 때 삭제 확인·실패 안내 폐기 |
| 리뷰 반영 뒤 S5 | lint / typecheck / 채팅·방송 상세 / `npx vitest run --maxWorkers=4` | 0 / 0 / 305건 통과 / 1회차(마지막 수정 전)는 2005건 중 `eslintBoundaries.test.ts` 1건 5초 시간 초과, 2회차(수정 뒤)는 102파일 2006건 통과 |
| 이전 세대의 삭제 응답 | `npx vitest run src/features/chat/ChatComposer.test.tsx` | 취소된 이전 회원의 삭제 응답이 새 회원의 확인 상태·안내를 바꾸지 않는 테스트 추가, 54건 통과. 취소 처리를 빼면 이 테스트만 실패(원복). 응답을 `canceled`로 버리는 것은 기존 `apiClient.session.test.ts`가 검증한다 |
| 로컬 E2E 재실행(리뷰 반영 뒤) | 위와 같은 조건과 명령. 이전 `yhs-e2e` 컨테이너 3개는 승인 뒤 삭제 | 3건 통과(40.5s): E2E-20 22.3s, E2E-21 6.2s, E2E-22 8.8s. 끝난 뒤 컨테이너는 중지 |
| Commit 직전 build | `npm run build` | 종료 코드 0(`check-dist` 가안 표지 없음). 500kB 초과 청크 경고 있음 |
| main 병합본 검증(#167 1bb4bef 반영, 기능 커밋 8b79c8f) | lint / typecheck / 채팅·프로필·방송 상세 Vitest / `npm run build` / Backend 채팅 통합 테스트 2개 클래스 / E2E-20~22 | 0 / 0 / 356건 통과 / 0 / 34건·30건 통과 / 3건 통과(36.2s). 충돌은 `docs/chat/PROGRESS.md`의 이웃한 행 하나였고 양쪽 내용을 보존했다. 전체 Vitest는 병합본에서 다시 실행하지 않았다(#167은 frontend를 바꾸지 않음) |
| 범위 밖 간헐 실패 | — | `AuthProvider`·`SignupForm`·`eslintBoundaries` 테스트의 간헐 실패는 원인 미확정. 사용자 결정으로 추가 재현·수정을 하지 않았고 CI 작업자 수·시간 제한도 바꾸지 않았다 |
| 미실행 | — | 로컬 Full E2E 22건(④ 승인 범위는 위 3건), 실제 모바일 기기의 한글 입력기, GitHub CI(PR 이후) |

### 2026-12-15 CH-FE-03 PR 리뷰 반영(CodeRabbit 5건, 모두 수용) — 기준 커밋 229d932 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 삭제 ID·포커스·재시도 오류 | `npx vitest run src/features/chat` | 새 10건 중 6건 실패(삭제 알림만 받은 ID의 기준 반영 2건, 인증 복원 때 포커스 이동, 결과 미확정 재시도의 개인 오류 3건: 타이머 대기 중·조회 진행 중·끝내 찾지 못함) → 수정 뒤 모두 통과. 나머지 4건은 기존 동작을 지키는 확인이라 처음부터 통과 |
| 공백 제거 | 위와 같음 | 결과가 같아야 하는 변경이라 실패하는 기능 테스트는 없다. BMP 전체 문자의 결과가 수정 전후 같은 테스트로 통과. 일회성 확인: 가운데 공백 2만·4만 자에서 기존 445ms·2124ms, 수정 뒤 1ms 미만 |
| RED·GREEN 가입 제한 | 로컬 Backend에 가입 API 호출 | 기본 제한에서 22회 중 201 20건·429 2건 → `MEMBER_LIMITS_SIGNUP_MAX=100`으로 다시 기동하면 같은 창에서 201 |
| 로컬 Full E2E(1회, 마지막 수정 전 코드) | `vite preview` 4173, HIBP·OIDC 스텁, `npx playwright test` | **22건 통과(5.3분)**. HIBP `ok` 24·`unexpected` 0, OIDC authorization 3·denied 1·token 2·jwks 2·`unexpected` 0. 이전 실행의 컨테이너를 지우지 않고 다시 시작해 DB에 이전 테스트 데이터가 남은 상태였다(test-spec 3장의 `down -v`와 다른 점). 끝난 뒤 컨테이너는 중지 |
| lint·typecheck·전체 Vitest | `npx eslint .`, `npx tsc -b --noEmit`, `npx vitest run --maxWorkers=4` | 0 / 0 / 102파일 2017건 통과 |
| 자체 리뷰(S6) 반영 RED·GREEN | `npx vitest run src/features/chat/chatLog.test.ts` | 기록을 받기 전에 삭제 알림으로 안 ID가 처음 생기는 기준에 빠지는 결함 1건 실패 → 수정 뒤 통과 |
| 최종 코드 검증 | `npx eslint .`, `npx tsc -b --noEmit`, `npx vitest run --maxWorkers=4`, `npm run build` | 0 / 0 / 102파일 2018건 통과 / 0(500kB 초과 청크 경고). 마지막 수정(기준이 처음 생길 때 삭제 ID 포함)과 그 테스트가 이 실행에 들어 있다. 위 Full E2E는 이 수정 전 코드의 결과이고 다시 실행하지 않았다(사용자 결정) |
| 남은 한계 | — | 기록도 실시간 메시지도 받기 전에는 삭제 알림만으로 기준을 만들지 않는다(오래된 ID의 삭제로 조회 추정이 열리는 것을 막음). 이 상태에서 보낸 전송은 삭제된 같은 문구의 메시지가 늦게 오면 성공으로 볼 수 있다. Full E2E의 로그인 28회·OTP 27회 안팎은 기본 제한 30회에 가깝다 |
| 미실행 | — | 실제 모바일 기기의 한글 입력기, GitHub CI(Push 이후) |

### 2026-12-15 CH-FE-03 PR 리뷰 반영(CodeRabbit 2차 2건: 수용 1, 제외 1) — 기준 커밋 3c93173 + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 늦은 성공의 복원 데이터 | `npx vitest run src/features/chat` | 고치는 동안 늦게 성공하면 보낸 내용을 보관하지 않는 결함([FE-D156](decisions.md#1-확정-결정) (1)) 1건 실패 → 수정 뒤 통과. 작성 중인 내용은 그대로 둔다 |
| 제외: 삭제된 ID의 메시지를 전송 판정에 전달하지 않기 | 제안을 임시 적용하고 위 명령 실행(원복) | 화면에 다시 보이지 않는 것([FE-D160](decisions.md#1-확정-결정) (4))과 저장 성공 추정([FE-D155](decisions.md#1-확정-결정) (2))은 별개다. 내 메시지의 삭제 알림이 먼저 와도 저장된 것이므로 성공이고, 거르면 조회로도 찾을 수 없어 결과 불명이 된다. 이 동작을 지키는 테스트를 더했고 제안을 적용하면 실패한다. 전송 전에 안 삭제 ID는 `maxSeen` 기준으로 제외된다(기준이 없는 동안의 한계는 위 1차 반영 표의 "남은 한계") |
| 최종 검증 | `npx eslint .`, `npx tsc -b --noEmit`, 채팅·방송 상세 Vitest, `npx vitest run --maxWorkers=4`, `npm run build` | 0 / 0 / 319건 통과 / 102파일 2020건 통과 / 0(500kB 초과 청크 경고) |
| 미실행 | — | Full E2E(사용자 결정으로 다시 실행하지 않음. 위 22건은 이 수정 전 코드의 결과), 실제 모바일 기기의 한글 입력기, GitHub CI(Push 이후) |

### 2026-12-16 main CI 확인(CH-FE-03 이월) — main d7e469f(PR #170)

GitHub 공개 API로 조회한 push 실행 결과다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| Backend CI·Frontend CI·E2E CI | GitHub Actions 49568333417·49568333054·49568333046 | 셋 다 성공(1회차) |

### 2026-12-16 CH-FE-04(Issue #172) 방송 상태 연동·재연결·누락 복구 — 브랜치 `feature/172-frontend-chat-reconnect`, 기준 커밋 d7e469f + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| RED·GREEN 순수 로직·연결·Hook | `npx vitest run src/features/chat/<파일>` | 새 함수·동작이 없어 실패 → 구현 뒤 통과(재연결 순서, 복구 조회, 목록 병합, 연결, 연결 Hook, 기록 Hook) |
| RED·GREEN 작성 영역·패널 | `npx vitest run src/features/chat` | 패널과 작성 Hook이 새 연결 상태·끊김 알림을 처리하지 않아 실패 → 구현 뒤 통과 |
| RED·GREEN 방송 상세 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 상태·삭제 알림 2건 실패(화면이 알림을 받지 않음) → 107건 통과 |
| 검출력 확인(일부러 깨기, 원복) | 변형 26개마다 채팅·방송 상세 Vitest | 21개를 잡음. 못 잡은 5개 중 2개는 테스트 공백이라 테스트를 더해 잡음(재구성 때 이전 연결의 실시간 메시지, 끊긴 적 없는 전송의 판정), 1개는 필요 없는 비교 코드라 삭제, 2개는 다른 검사가 같은 일을 막아 결과가 같음 |
| 리뷰 전 검증 | `npm run lint`, `npm run typecheck`, `npx vitest run --maxWorkers=4` | 0 / 0 / 104파일 2110건 통과. 직전 실행에서 새 테스트의 인자 타입 오류로 typecheck가 한 번 실패해 고친 뒤의 결과다 |
| 자체 리뷰(S6) 반영 RED·GREEN | `npx vitest run src/features/chat/useChatLog.test.ts` | 2건 실패(실시간 메시지를 많이 받은 뒤 ENDED가 되면 보던 기록을 내림, 마지막 조회를 기다리며 "다시 시도"를 누르면 두 번 조회) → 수정 뒤 통과. 보안 리뷰(S10, 정적 분석)는 지적 0건 |
| 최종 검증 | 위와 같은 명령 | 0 / 0 / 104파일 2113건 통과 |
| Commit 직전 build | `npm run build` | 종료 코드 0(`check-dist` 가안 표지 없음). 500kB 초과 청크 경고 있음 |
| 로컬 E2E(④ 승인 범위) | CH-FE-03과 같은 실행 조건(`vite preview` 4173), `npx playwright test --grep "E2E-(20\|21\|22\|23)"` | 리뷰 반영 뒤 코드로 4건 통과(42.7s): E2E-20 20.0s, E2E-21 5.1s, E2E-22 7.7s, E2E-23 7.4s. 리뷰 전 코드에서도 2회 모두 통과했다. 이전 `yhs-e2e` 컨테이너를 지우지 않고 다시 시작해 이전 테스트 데이터가 남은 상태였다. 끝난 뒤 컨테이너는 중지 |
| 문서 검사 | 개인 도구 `docs_lint` | 종료 코드 1. main에도 있는 오류이고, 늘어난 것은 `docs/chat`의 `FE-` 결정 ID를 인식하지 못하는 도구 한계다. 링크 오류는 늘지 않았다. 도구는 고치지 않았다(④ 조건) |
| 미실행 | — | 로컬 Full E2E 23건(이번 작업 한정 예외, ④ 승인. PR 13건은 PR CI, Full은 병합 뒤 main CI), 실제 서버와의 heartbeat 협상·단절 감지(서버가 0,0을 준다. #171 병합 뒤 확인), GitHub CI(PR 이후) |

### 2026-12-16 CH-FE-04(Issue #172) CodeRabbit 리뷰 반영 — 기준 커밋 a6d3229 + 작업 트리(커밋 전)

지적 4건 중 2건을 고치고 2건은 확정 결정과 맞는 동작이라 제외했다.

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED·GREEN 삭제 ID | `npx vitest run src/features/chat/chatLog.test.ts` | 1건 실패(복구 중에 보관 제한으로 내려간 메시지의 삭제를 기억하지 않음) → 복구 시작 때 후보를 기준으로 고친 뒤 통과. 복구 시작 뒤 더해진 메시지가 삭제 ID에 들어가지 않는 확인을 기존 테스트에 더했고 수정 전후 모두 통과 |
| RED·GREEN 상태 후속 조회 | `npx vitest run src/app/pages/BroadcastDetailPage.test.tsx` | 2건 실패(진행 중이던 조회가 실패하면 후속 조회를 하지 않음) → 채팅 신호에 기존 `keepOnFailure`를 쓴 뒤 통과. 기다리는 동안 방송 삭제·화면 이탈이면 조회하지 않는 테스트 2건은 회귀 확인용이며 수정 전에도 통과 |
| 제외: 복구 한도 초과 뒤 최신 조회 실패 | [FE-D167](decisions.md#1-확정-결정) (4)·(5)·(6) | 확인한 구간까지만 반영하고 "다시 시도"를 보이며 전송을 허용하는 것이 결정된 동작이다(`useChatLog.test.ts`의 재구성 조회 실패 테스트) |
| 제외: 재구성 뒤 전송 결과 확인 | [FE-D166](decisions.md#1-확정-결정) (3) | 재구성 조회가 끊긴 뒤 새로 하는 최신 기록 조회 한 번이다. 결정 원문은 그 밖의 별도 조회를 필수로 정하지 않았다. 찾지 못하면 결과 미확정으로 두고 같은 `clientMessageId`로 다시 보낼 수 있다(`ChatComposer.test.tsx`의 재구성 테스트) |
| 관련 회귀 | `npx vitest run src/features/chat src/features/broadcast`와 `BroadcastDetailPage`·`StudioPage` 테스트 | 18파일 562건 통과 |
| 전체 검증 | `npm run lint`, `npm run typecheck`, `npx vitest run --maxWorkers=4` | 0 / 0 / 104파일 2118건 통과 |
| 자체 리뷰(S6) 반영 뒤 재검증 | 위와 같은 명령, `npm run build` | 요구사항 지적 0건, 문서·주석 문구 2건 수정(동작 변경 없음). 0 / 0 / 104파일 2118건 통과, build 종료 코드 0 |
| 미실행 | — | E2E(사용자 결정으로 추가 실행하지 않음), 실제 서버와의 heartbeat 협상·단절 감지(#171 병합 뒤 확인), GitHub CI(Push 이후) |

### 2026-12-16 main CI 확인(CH-FE-04 이월) — main 3e88d32(PR #174)

GitHub 공개 API로 조회한 push 실행 결과다. Full E2E 23건의 첫 main 실행을 포함한다.

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| Backend CI·Frontend CI·E2E CI | GitHub Actions 49721352350·49721352211·49721352347 | 셋 다 성공(1회차) |

### 2026-12-16 CH-FE-08(Issue #184) 채팅 접속자 수 표시, 연결 제한·heartbeat 대응 — 브랜치 `feature/184-frontend-chat-presence`, 기준 커밋 8c4e7af + 작업 트리(커밋 전)

| 단계 | 명령·대상 | 결과 |
| --- | --- | --- |
| RED·GREEN 연결 실패 원인 | `npx vitest run`으로 `chatConnection.test.ts`·`useChatConnection.test.tsx` | 58건 중 11건 실패(원인을 구분하지 않음) → 구현 뒤 58건 통과 |
| RED·GREEN 접속자 수·안내 | `npx vitest run src/features/chat src/app/pages/BroadcastDetailPage.test.tsx` | 동작 없는 Hook으로 470건 중 42건 실패(조회·표시·안내 없음) → 구현 뒤 4건이 남았고 모두 테스트 쪽 오류(도우미의 이중 포장 3, 다른 타이머까지 센 개수 확인 1)라 고쳐 470건 통과. 개인 오류와 STOMP ERROR의 처리 차이(FE-D174)는 기존 동작의 회귀 확인이라 처음부터 통과 |
| 변이 확인 | 코드를 잠시 바꾸고 채팅 테스트 실행 뒤 원래대로 되돌림 | 6개 모두 실패로 드러남: 숨은 탭에서도 예약, 복귀 때 진행 중 확인 없음, 마지막 값 유지 안 함, 정리 때 취소 안 함, ERROR 뒤 닫힘이 원인을 다시 알림, 마지막이 아닌 실패도 안내에 반영 |
| 정적 검사·전체 Vitest | `npx eslint .`, `npx tsc -b --noEmit`, `npx vitest run --maxWorkers=4` | 0 / 0 / 105파일 2171건 통과 |
| 빌드 | `npm run build` | 0(500kB 초과 청크 경고) |
| 로컬 E2E(④ 승인 범위) | CH-FE-04와 같은 실행 조건(`vite preview` 4173, HIBP·OIDC 스텁), `npx playwright test e2e/chat.spec.ts --grep "E2E-(20\|21\|22\|23)"` | 4건 통과(1.0분): E2E-20 19.4s, E2E-21 7.5s, E2E-22 13.1s, E2E-23 19.7s. 이전 `yhs-e2e` 컨테이너의 Volume을 유지해 이전 테스트 데이터가 남은 상태였다. 끝난 뒤 컨테이너는 중지 |
| 화면 확인 | 320px·1280px 너비의 채팅 패널 | 가로 넘침 없음. 320px에서 접속자 수는 제목 아래 줄로 내려간다. 멈춤 안내에 더한 문구는 실제 화면으로 보지 않았다(Vitest로만 확인) |
| heartbeat 실측 | 아래 표 | 2건 통과(2.6분) |
| 문서 검사 | `docs_lint.py`(개인 하네스) | 종료 코드 1, 오류 235건. 작업 전 229건에서 늘어난 6건은 `docs/chat`이 `FE-` ID를 참조할 때 나는 기존 검사기 한계다(검사기는 고치지 않음). 링크 오류 0 |
| 자체 리뷰(S6) 반영 | 위와 같은 정적 검사·전체 Vitest·빌드 | 동작 결함 0건, 낮은 지적 6건 반영: 패널의 방송 상태 전이·ENDED 때 접속자 수 테스트 1건 추가(`ENDED`를 전달하지 않는 변이를 넣어도 470건이 통과하던 공백. 추가 뒤 그 변이와 전이마다 새로 마운트하는 변이 모두 실패), 이름·안내 함수 정리, 주석 위치, 근거 ID, 기록 시각. 0 / 0 / 105파일 2172건 통과 / 0. 위 E2E와 heartbeat 실측은 이 정리 전 코드의 결과다 |
| main 반영(#182 0fd2062) 뒤 최종 코드 | fast-forward(겹치는 파일 없음) 뒤 정적 검사·전체 Vitest·빌드, 로컬 E2E-20~23 | 0 / 0 / 105파일 2172건 통과 / 0 / 4건 통과(1.0분): E2E-20 18.0s, E2E-21 7.9s, E2E-22 12.5s, E2E-23 21.6s. heartbeat 실측은 다시 하지 않았다(정리에서 연결·heartbeat 동작은 바뀌지 않음) |
| 미실행 | — | 로컬 Full E2E 23건(이번 작업 한정 예외, ④ 승인. PR 13건은 PR CI, Full은 병합 뒤 main CI), 실제 IP별 연결 제한 429를 만든 화면 확인, GitHub CI(PR 이후) |

실제 서버 heartbeat 단절 실측([FE-D175](decisions.md#1-확정-결정) (2), 방향별 1회). 커밋하지 않은 임시 Playwright 테스트가 브라우저와 서버 사이에서 첫 연결의 한 방향 프레임(heartbeat와 일반 STOMP 프레임)을 모두 버렸다.
다시 연결은 새 메시지와 삭제를 만든 뒤에 이어 주었으므로 재연결 시각에는 그 대기가 들어 있다.

| 차단 방향 | 예상 감지 주체 | 실제로 닫은 쪽 | 마지막 프레임 → 닫힘 | 차단 시작 → 닫힘 | 이후 재연결·복구 |
| --- | --- | --- | --- | --- | --- |
| 서버 → 클라이언트 | 브라우저(`@stomp/stompjs`, 10초마다 확인해 20초 초과면 닫음) | 브라우저 | 22.5초 | 21.7초 | 닫힌 뒤 0.7초에 CONNECTED·RECEIPT, 0.8초에 누락 복구. 끊긴 동안의 새 메시지 1건이 한 번만 보이고 삭제된 메시지가 사라짐. `after` 조회 1회 |
| 클라이언트 → 서버 | Backend(Simple Broker) | Backend(종료 코드 1002) | 32.8초 | 32.6초 | 닫힌 뒤 0.9초에 CONNECTED·RECEIPT, 1.2초에 누락 복구. 결과는 위와 같음 |

두 경우 모두 새 연결에서는 양방향 heartbeat가 2회 이상 오갔고 다시 끊기지 않았다(차단은 첫 연결에만 적용).

### 2026-12-18 CM-FE-05(Issue #198) 방송 상세 채팅 테스트 간헐 실패 수정 — 브랜치 `feature/198-frontend-chat-test-flaky`, 기준 커밋 959f2c5 + 작업 트리(커밋 전), 제품 코드 무변경

범위와 기록 위치는 [CM-D023](../../comment/decisions.md#1-확정-결정)이다. 대상은 `BroadcastDetailPage.test.tsx`의 두 건이다.
(A) "확인 중에 방송을 바꾸면 이전 확인 응답으로 연결하지 않는다", (B) "댓글 조회가 BROADCAST_NOT_FOUND면 화면 전체를 찾을 수 없음으로 바꾸고…".
반복과 결함 주입은 `frontend`의 소스와 설정을 복사한 임시 사본에서 실행하고 사본은 지웠다. 반복은 파일 10개를 worker 10개로 동시에 돌린 조건이라 실패율이 평소 실행과 다를 수 있다.
반복 명령은 `npx vitest run <반복 파일 10개> --maxWorkers=10`이고, 반복 파일은 테스트 파일을 복사해 대상 테스트만 `it.only.each`로 파일마다 나눠 되풀이하게 바꾼 것이다.

| 단계 | 대상·명령 | 결과 |
| --- | --- | --- |
| (A) 수정 전 재현 | 250회 반복 | 17회 실패(모두 연결 0개). 원인은 [CM-FE-02 기록](../comment/regression-log.md)과 같다: 방송 5의 `/me`가 닿기 전에 이동하면 방송 6의 요청이 끝나지 않는 첫 응답을 받는다 |
| (A) 수정 뒤 | 이동 전에 `/me` 도착을 기다림. 최종 파일로 1,000회 반복 | 1,000회 통과 |
| (B) 수정 전 재현 | 전체 Vitest에서 2회 실패해 발견. 기준 커밋의 파일로 500회씩 2회 반복 | 1,000회 중 120회 실패(26·94, 모두 `UNSUBSCRIBE` 없음). 화면이 바뀐 직후, 채팅 연결의 effect 정리가 실행되기 전에 검사한 것이 원인 |
| (B) 수정 뒤 | `UNSUBSCRIBE` 단언을 `waitFor`로 기다림. 최종 파일로 1,000회 반복 | 1,000회 통과 |
| 결함 주입 (A) | 회원 확인 결과를 구독으로 받게 바꾼 사본에서 `/me`의 인증 쿠키 잠금, 화면을 떠날 때의 구독 해제·요청 취소를 제거 | 의도한 단언(늦은 응답 뒤 연결 1개)에서 2개로 실패. 구독 해제·취소를 유지한 대조 사본은 통과. 잠금을 남기면 그보다 앞의 새 방송 연결 대기에서 실패 |
| 결함 주입 (B) | 화면을 떠날 때의 채팅 연결 정리를 제거한 사본 | 의도한 단언(`UNSUBSCRIBE`)에서 실패 |
| 전체 Vitest(B 수정 전) | `npx vitest run` 3회 | 1회차 2365건 중 53건 실패(다른 작업의 부하 측정으로 CPU 사용률이 100%에 가까웠음. 시간 초과가 많고 (B) 포함), 2회차 전부 통과, 3회차 (B) 1건 실패 |
| 전체 Vitest(최종) | `npx vitest run` 3회 | 111파일 2365건, 3회 모두 통과 |
| 정적 검사·빌드 | `npx eslint .`, `npx tsc -b --noEmit`, `npm run build` | 0 / 0 / 0(`check-dist: 가안 표지 없음`, 500 kB 초과 청크 경고) |
| 자체 리뷰의 확인 후보 | 같은 파일의 비슷한 즉시 단언 두 건을 최종 파일로 1,000회씩 반복 | 모두 1,000회 통과. 실패가 확인되지 않아 **확인 후보로만 남기고** 고치지 않았다: "상세 갱신과 LIVE·INTERRUPTED 전환에도 연결을 유지하고, 404면…", "방송을 바꾸면 이전 연결을 정리하고…" |
| 미실행 | — | 로컬 E2E(제품 코드 무변경), Backend 빌드(무변경), GitHub CI(PR 이후) |

### 2026-12-18 CH-FE-05(Issue #209) Chat 통합 E2E — 브랜치 `feature/209-frontend-chat-integration-e2e`, 기준 커밋 1641d17 + 작업 트리(커밋 전), 제품 코드 무변경

범위는 [FE-D192](decisions.md#1-확정-결정)~[FE-D194](decisions.md#1-확정-결정)다. 실제 기기 실측(CH-T012)은 [chat regression-log](../../chat/regression-log.md)에 적는다.

| 항목 | 명령·조건 | 결과 |
| --- | --- | --- |
| 로컬 E2E 실행 조건 | CH-FE-08과 같다(`vite preview` 4173, HIBP·OIDC 스텁, 메일 호스트 `localhost`, 비밀 값은 실행 프로세스 환경에서만 난수, 실행 스크립트는 저장소 밖, `oidc_env_check` `passed=True`). 이전 `yhs-e2e` 컨테이너의 Volume을 유지해 이전 테스트 데이터가 남은 상태였고, postgres 비밀번호는 이번 값으로 다시 맞췄다 | — |
| 첫 실행 | `npx playwright test e2e/chat.spec.ts` | E2E-20·21 통과, E2E-22·23 실패. 원인은 모두 새 테스트 코드였다(제품 결함 아님): 개인 오류 큐 구독에 RECEIPT를 기다림(계약상 없음), 같은 페이지의 테스트용 소켓이 기록기의 마지막 소켓을 바꿈, 빈 입력의 보내기 버튼 비활성을 사전 조건으로 잘못 씀, 기존 `applyBroadcastState`가 READY 출발만 허용 |
| 수정 뒤 | Topic RECEIPT만 기다림, 제품 소켓을 미리 잡음, 입력을 채운 뒤 확인, `advanceBroadcastState` 추가(사용자 승인으로 범위 확대) | E2E-22 단독 통과(30.2s), E2E-23 단독 통과(28.4s) |
| Fixture 단위 테스트 | `npx vitest run e2e/support/dbFixture.test.ts` | 구현 전 8건 실패(함수 없음, 기존 `applyBroadcastState` 계약 단언은 통과) → 구현 뒤 32건 통과 |
| Fixture 실제 DB 확인 | 이번 E2E가 만든 READY·ENDED 방송에 잘못된 출발 상태로 `advanceBroadcastState` 4회(READY→INTERRUPTED, READY→ENDED, ENDED→ENDED, ENDED→INTERRUPTED) | 4회 모두 psql 종료 코드 3(롤백), 상태·version·종료 시각 그대로. E2E-23이 만든 ENDED 방송: 시작 < 중단, 마감 − 중단 = 3분, 중단 ≤ 종료, 세션 이력 1건, 활성 세션 동일. 사후 확인 실패로 인한 롤백은 같은 한 트랜잭션 예외 경로라 따로 일으키지 않았다 |
| 결함 주입(각각 독립, 복원 뒤 `frontend/src` diff 0) | (1) 전송 제한 code의 안내를 일반 실패 문구로 바꿈 → E2E-22 (2) INTERRUPTED에서도 입력 허용 → E2E-23 (3) 채팅 줄의 `overflow-wrap` 제거 → E2E-22 | (1) 제한 안내 미표시에서 실패 (2) "방송 중일 때만…" 안내 미표시에서 실패 (3) 목록 가로 넘침 3967px에서 실패. 매번 복원·재빌드. (3)의 첫 시도는 CRLF 때문에 주입이 적용되지 않아(테스트 통과) RED로 세지 않았고, 복원 단계가 넣은 중복 줄을 바이트 단위로 되돌려 diff 0을 확인한 뒤 다시 했다 |
| 로컬 E2E(최종) | 2026-12-18 22:23~22:25, `npx playwright test e2e/chat.spec.ts` | 4건 통과(1.4분): E2E-20 15.8s, E2E-21 13.2s, E2E-22 29.2s, E2E-23 27.0s. 끝난 뒤 직접 띄운 프로세스 종료, 컨테이너 중지(Volume 유지) |
| 정적 검사·빌드·Vitest | `npm run lint`, `npm run typecheck`, `npm run build`, `npx vitest run` | 0 / 0 / 0(`check-dist: 가안 표지 없음`) / 112파일 2388건 통과 |
| Fixture 범위 축소(2026-12-19) | 사용하지 않는 LIVE→ENDED 출발을 빼고 ENDED는 INTERRUPTED에서만 허용(사용자 조건). 단위 테스트 단언을 먼저 바꿔 1건 실패 확인 → 수정 뒤 `npx vitest run e2e/support/dbFixture.test.ts` | 32건 통과, typecheck·eslint 0. E2E-23은 INTERRUPTED → ENDED만 쓰므로 다시 실행하지 않음 |
| 실제 기기 실측 | CH-T012 | [chat regression-log](../../chat/regression-log.md) 2026-12-19 행 |
| S6 반영(2026-12-19) | 새로고침 뒤 새 제품 소켓이 열린 뒤에 잡기, ENDED 새로고침 뒤 1초 지켜본 뒤 "새 연결 없음" 확인, 모바일 스크롤 넘침을 `expect.poll`로, Fixture 단위 테스트의 값 미포함 단언을 흔하지 않은 ID로 | Vitest `dbFixture.test.ts` 32건 통과, typecheck·eslint 0 |
| 로컬 E2E(S6 반영 뒤) | 2026-12-19 20:18~20:24, `npx playwright test e2e/chat.spec.ts --grep "E2E-22\|E2E-23"` | 1회차: E2E-23 통과(31.2s), E2E-22 **실패**(36.8s). 첫 오류는 `finally`의 `mobileContext.close()`에서 trace `.network` 파일 `copyfile` ENOENT(`trace: retain-on-failure`)였고 그 앞의 단언 실패는 출력에 없음. 산출물은 다음 실행이 결과 폴더를 비워 남지 않음. 이후 E2E-22 단독 1회(29.2s)와 두 건 함께 3회 모두 통과(재현 0/4). **원인 미확정**: 테스트 본문이 아니라 Playwright trace 파일 정리 단계의 실패로 보이며 제품·테스트 코드 결함 근거는 없음. CI(Linux)에서 다시 나타나면 별도로 분석 |
| Fixture 실제 DB 확인(최종) | 이번 E2E가 남긴 LIVE 방송에 `advanceBroadcastState` LIVE → ENDED 1회 | psql 종료 코드 3(롤백), 상태·version·종료 시각 그대로. 실행 뒤 직접 띄운 프로세스 종료, 컨테이너 중지(Volume 유지) |
| 미실행 | — | 로컬 Full E2E(사용자 지시로 생략, GitHub CI에서 확인) |

### 2026-12-25 CH-BE-12(Issue #257) 후원 메시지 표시 전 호환 — 브랜치 `feature/257-chat-donation-messages`, 기준 커밋 47bf56d + 작업 트리(커밋 전)

| 단계 | 명령 | 결과 |
| --- | --- | --- |
| 구현 전 | `npx vitest run src/features/chat src/test/restContract.test.ts` | 의도한 실패 15건(새 테스트와 `donationAmount`를 더한 기존 테스트) |
| 구현 뒤 | `npx eslint .`, `npx tsc -b --noEmit`, `npm run build` | 모두 종료 코드 0 |
| 전체 Vitest(1회차, 22:38~22:41) | `npx vitest run`(Backend 테스트와 동시 실행) | 2898건 통과, **1건 실패**: `src/test/eslintBoundaries.test.ts`의 `shared → features`(5,889ms, 기본 시간 제한 5초). 이번에 바꾸지 않은 파일이다. 단독 실행은 38건 통과 |
| 전체 Vitest(2회차, 22:51~22:53) | 같은 명령을 단독으로 실행 | 136파일 2899건 통과. FE-T127 |
| 자체 리뷰 반영 뒤(23:03~23:05) | `npx eslint .`, `npx tsc -b --noEmit`, `npm run build`, `npx vitest run` | 0 / 0 / 0 / 136파일 2900건 통과. `endLiveSession` 수정은 새 테스트의 실패(1건)를 먼저 확인 |
| 미실행 | — | 로컬 E2E, GitHub CI(PR 이후) |
| CodeRabbit 리뷰 대응, 구현 전(2026-12-26 00:46) | `npx vitest run src/features/chat/chatLog.test.ts src/features/chat/useChatLog.test.ts` | 의도한 실패 8건(커서가 옛 값이나 null에 머묾), 90건 통과. FE-T128 |
| CodeRabbit 리뷰 대응, 구현 뒤(00:50~00:51) | `npx vitest run`, `npx tsc -b --noEmit`, `npx eslint .`, `npm run build` | Vitest 2907건 통과, **1건 실패**: `src/test/eslintBoundaries.test.ts`의 `shared → features`(6,320ms, 기본 시간 제한 5초). 바꾸지 않은 파일이고 단독 38건은 통과. 나머지 명령은 모두 종료 코드 0 |
| 전체 Vitest 재실행(00:56~00:57) | `npx vitest run` | 136파일 2908건 통과 |
| [CH-D077](../../chat/decisions.md#1-확정-결정) 반영, 구현 전(01:02) | `npx vitest run src/features/chat` | 의도한 실패 2건(회원 ID가 null인 DONATION을 거부, 회원 ID가 있는 DONATION을 받음), 385건 통과 |
| CH-D077 반영 뒤(01:13~01:15) | `npx vitest run`, `npm run build` | 136파일 2911건 통과, build 종료 코드 0 |
| 자체 리뷰 뒤 재연결 테스트 1건 추가(01:18) | `npx vitest run src/features/chat`, `npx tsc -b --noEmit`, `npx eslint src/features/chat` | 388건 통과, 0 / 0. FE-T128 |
| 최종 코드(01:53~01:56) | `npx vitest run`, `npx tsc -b --noEmit`, `npx eslint .`, `npm run build` | 136파일 2912건 통과, 나머지는 모두 종료 코드 0. 로컬 E2E는 미실행 |

### 2026-12-26 CH-FE-06(Issue #263) 후원 메시지 표시·삭제 — 브랜치 `feature/263-frontend-chat-donation-messages`, 기준 커밋 ef4afd6 + 작업 트리(커밋 전), Backend 무변경

| 단계 | 명령·조건 | 결과 |
| --- | --- | --- |
| 구현 전 | `npx vitest run src/features/chat`(새 테스트와 [FE-D231](decisions.md#1-확정-결정)에 맞춰 바꾼 기대값) | 의도한 실패 25건(후원 메시지가 목록에 없음), 통과 380건 |
| 구현 뒤 | 같은 명령 | 404건 통과, 1건 실패. 기대값 하나를 새 규칙으로 바꾸지 않은 테스트 누락이라 고쳤다(제품 결함 아님) |
| Fixture 구현 전 | `npx vitest run e2e/support src/features/chat` | 의도한 실패 10건(`insertDonationMessage` 없음), 통과 507건 → 구현 뒤 517건 통과 |
| 로컬 E2E | CH-FE-05와 같은 실행 조건(이 브랜치의 `:app:bootWar`, `oidc_env_check` `passed=True`, 이전 `yhs-e2e` Volume 유지). `npx playwright test e2e/chat.spec.ts` | 4건 통과(1.5분): E2E-20 19.5s, E2E-21 10.2s, E2E-22 27.5s, E2E-23 27.9s |
| Fixture 실제 DB 확인 | E2E-22가 남긴 행 조회와 잘못된 대상 3회(소유자 본인, 없는 방송, 없는 회원) | 후원 ID 9×10^18과 그 다음 값, 작성자는 소유자가 아닌 회원, `donations`·`donation_outbox` 0건. 잘못된 대상은 3회 모두 psql 종료 코드 3(롤백), 행 수 그대로 |
| 320px 화면 | 실제 화면에 기록 조회 응답만 바꿔 넣음(50자 닉네임, 공백 없는 120자 메시지, 역방향 문자), 밝은·어두운 화면 | 페이지·패널·목록 가로 넘침 0. 글자 대비 최솟값은 밝은 화면 6.81:1, 어두운 화면 5.68:1. 역방향 문자는 금액의 방향을 바꾸지 않음 |
| 정적 검사·전체 Vitest·빌드 | `npm run lint`, `npm run typecheck`, `npx vitest run`, `npm run build` | 0 / 0 / 136파일 2939건 통과 / 0 |
| 자체 리뷰 반영(16:12~16:16) | [FE-D223](decisions.md#1-확정-결정) (3)의 기존 테스트에 회원까지 같은 DONATION 단언을 더함(후원의 `senderId`가 null이라 회원 비교만으로 통과했음). E2E-22의 후원 넘침 확인에 "패널이 화면 밖으로 나가지 않음"을 더함. 이어서 위 E2E·정적 검사·전체 Vitest·빌드를 다시 실행 | TEXT 조건을 지우면 새 단언만 실패(1건), 복원 뒤 통과. E2E 4건 통과(1.5분), 0 / 0 / 136파일 2939건 통과 / 0 |
| 미실행 | — | 로컬 Full E2E(GitHub CI에서 확인), Backend 테스트(무변경), 실제 후원부터의 실시간 전파(DN-FE-04) |

E2E가 끝난 뒤 직접 띄운 프로세스를 종료하고 컨테이너를 중지했다(Volume 유지).
