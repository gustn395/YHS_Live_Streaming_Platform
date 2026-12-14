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
