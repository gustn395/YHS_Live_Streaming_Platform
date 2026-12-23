# frontend/member — regression-log

FE member 모듈에서 실제 실행한 테스트 결과다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 실행 기록

2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3)) 이전 실행 기록은 공통 [regression-log.md](../regression-log.md)에 원문 그대로 있다. 이 모듈 관련 절(제목 그대로):

- 2026-11-27 FE-03(Issue #20) 회원가입 화면·CSRF 연동 — 브랜치 `feature/20-frontend-signup`, 기준 커밋 d47736c + 작업 트리(커밋 전)
- 2026-11-27 FE-03(Issue #20) CodeRabbit 리뷰 반영 — 기준 커밋 acf2c7e + 작업 트리(커밋 전)
- 2026-11-27 FE-03(Issue #20) member BE-06 가입 정책 반영 — 기준 커밋 23fc681 + 작업 트리(커밋 전)
- 2026-11-27 FE-04(Issue #26) 로그인·이메일 OTP 화면·로컬 E2E — 브랜치 `feature/26-frontend-login-otp`, 기준 커밋 8953906 + 작업 트리(커밋 전)
- 2026-11-27 FE-04(Issue #26) CodeRabbit 리뷰 반영 — 기준 커밋 2f98e52 + 작업 트리(커밋 전)
- 2026-11-27 FE-04(Issue #26) CodeRabbit 2차 리뷰 반영 — 기준 커밋 faf88f4 + 작업 트리(커밋 전)
- 2026-11-29 FE-07(Issue #40) 내 정보 화면·앱 레이아웃 — 브랜치 `feature/40-frontend-my-info-layout`, 기준 커밋 9735eab + 작업 트리(커밋 전)
- 2026-11-29 FE-08(Issue #45) 비밀번호 변경·재설정 화면 — 브랜치 `feature/45-frontend-password`, 기준 커밋 0efb8a4 + 작업 트리(커밋 전)
- 2026-11-30 FE-09(Issue #50) 인증 연동 검증 마무리 — 브랜치 `feature/50-frontend-auth-verification`, 기준 커밋 005b1d1 + 작업 트리(커밋 전)
- 2026-12-01 FE-10(Issue #55) 모든 기기 로그아웃 — 브랜치 `feature/55-frontend-logout-all`, 기준 커밋 fc0c25d + 작업 트리(커밋 전)
- 2026-12-01 FE-10(Issue #55) CodeRabbit 리뷰 반영 — 기준 커밋 f7d3858 + 작업 트리(커밋 전)
- 2026-12-01 FE-13(Issue #60) 예상 memberId 전송·409 처리 — 브랜치 `feature/60-frontend-expected-member-id`, 기준 커밋 db5cdf4 + 작업 트리(커밋 전)
- 2026-12-02 FE-11(Issue #63) 회원 탈퇴 화면 — 브랜치 `feature/63-frontend-withdrawal`, 기준 커밋 87525be + 작업 트리(커밋 전)

이후 이 모듈의 실행 기록은 이 파일에 적는다.

### 2026-12-20 Refactoring RF-10(Issue #220) 닉네임 변경 예상 memberId 전송 — 브랜치 `feature/220-frontend-expected-member-id`, 기준 커밋 cccaf46 + 작업 트리(커밋 전)

[FE-D200](decisions.md#1-확정-결정), FE-T119·FE-T056·FE-T057·E2E-09. 명령은 `frontend/`에서 실행했다.

| 단계 | 명령·범위 | 결과 |
| --- | --- | --- |
| RED | 본문 단언 3건(FE-T056·FE-T057·API) 수정, FE-T119 새 테스트 작성 뒤 `npx vitest run src/features/profile/NicknameEditor.test.tsx src/features/profile/memberProfileApi.test.ts` | 7건 실패(본문에 `expectedMemberId` 없음 3건+API 1건, 보내기 전 주체 비교 없음 2건, 409 회원 불일치 처리 없음 1건), 37건 통과. 새 테스트 중 다른 409·코드 없는 409·같은 코드의 400·403 4건과 저장 중 세대 변경 뒤 늦은 409 1건은 기존 코드에서도 통과(넓게 판정하는 구현을 막는 회귀 방지) |
| GREEN | `npx vitest run src/features/profile` | 3파일 58건 통과 |
| 회귀 | `npx vitest run src/features/profile src/app/pages/MyInfoPage src/app/layout/AppLayout.test.tsx` | 5파일 81건 통과 |
| 정적 검사·빌드 | `npm run lint`, `npm run typecheck`, `npm run build` | 모두 종료 코드 0(build는 기존 500 kB chunk 경고만, `check-dist` 통과) |
| S6 리뷰 반영 뒤 재검증(22:40) | E2E-09 리스너 해제·예외 처리, `/me` 단언을 저장 클릭~PATCH 순서로 좁힘, 테스트 도우미 정리 뒤 위 회귀 명령·`lint`·`typecheck` | 5파일 81건 통과, 정적 검사 종료 코드 0 |
| E2E-09 | `npx playwright test --list e2e/profile.spec.ts` | 목록 1건. 실행은 **미실행**: 이 브랜치의 `e2e-ci` workflow_dispatch FULL로 확인한다(FE-D200 (4)). Merge 뒤 확인은 아래 |
| 새 FE → 기존 BE 호환성 | 현재 main Backend가 여분 필드 `expectedMemberId`를 무시하고 닉네임을 저장하는지 | **검증 예정**: 위 FULL(E2E-09) 통과 전까지 확인되지 않음 |
| 실제 Backend 409 | 예상 memberId 불일치 409 | **미실행**: RF-03(#219)이 맡는다. 이 작업은 대역 응답(FE-T119 (3)·(4))으로만 확인 |

FULL 실행 이력(RF-09에서 보완, 2026-12-23): 이 브랜치에서 workflow_dispatch FULL은 실행하지 않았다. Merge 뒤 50fc38f의 `main` push E2E CI(FULL, 실행 50636672468)가 성공해 위 E2E-09와 호환성 두 행을 확인했다. 예외로 인정한 근거와 한계는 [refactoring PROGRESS](../../refactoring/PROGRESS.md) RF-W10이다.

기존 테스트가 보장해 새로 만들지 않은 항목: 응답 memberId 불일치의 재인증 보고(`NicknameEditor.test.tsx` FE-T057, 안내 없음 단언만 더함), 저장 중 로그아웃 뒤 늦은 성공 응답 무시(`AppLayout.test.tsx` FE-T059).

### 2026-12-20 Refactoring RF-10(Issue #220) CodeRabbit 대응 — 브랜치 `feature/220-frontend-expected-member-id`, 기준 커밋 af15dbb + 작업 트리(커밋 전)

PR #222 지적 1건: FE-T119 (3)의 `저장 중 세대가 바뀌면 늦게 온 409로 재인증 보고·안내를 하지 않는다`(`NicknameEditor.test.tsx`)가 고정 대기 뒤 부재만 단언했다. 응답 처리 경로의 완료 신호를 기다린 뒤 단언하도록 테스트만 고쳤다(방법은 테스트 주석). 운영 코드는 바꾸지 않았다. 대조군(같은 409의 정상 처리 테스트)은 재사용하지 않았다: 늦은 응답 경로 자체의 완료를 같은 테스트에서 확인하므로 처리 시간 비교가 필요 없다.

분석(실행 결과 아님): 기존 테스트는 처리 완료를 기다리지 않아 처리가 대기 시간보다 늦는 환경에서는 변이를 놓칠 수 있다. FE-T119 (2)의 주체 검사는 첫 `await` 전 동기 경로라 정상 코드의 통과는 대기 시간과 무관하다.

| 단계 | 명령·범위 | 결과 |
| --- | --- | --- |
| 지적 확인 | 운영 코드 `catch`의 `stillCurrent()` 검사를 잠시 지우고 기존 테스트 3회 | 3회 모두 실패(`reportSessionEnd` 1회 호출) |
| 변이(수정한 테스트) | 같은 검사 제거 뒤 `npx vitest run src/features/profile/NicknameEditor.test.tsx -t "늦게 온 409"` 3회 | 3회 모두 실패(`expected "vi.fn()" to not be called at all, but actually been called 1 times`) |
| 원복 | 검사 복구(운영 코드 diff 0줄) 뒤 같은 테스트 20회, 파일 전체 5회 | 20/20 통과, 파일 23건 5/5 통과 |
| 다른 `settle()` 사용처 | FE-T119 (2) 보내기 전 검사 테스트. `isScreenOwner` 검사를 잠시 지우고 3회(테스트는 바꾸지 않음) | 3회 모두 실패(요청 1건). 복구 뒤 운영 코드 diff 0줄 |
| 재검증(23:09, S6 재리뷰 반영 뒤) | 같은 테스트 10회, `npx vitest run src/features/profile src/app/pages/MyInfoPage src/app/layout/AppLayout.test.tsx`, `npm run lint`, `npm run typecheck`, `npm run build` | 10/10 통과, 5파일 81건 통과, 나머지 종료 코드 0(build는 기존 chunk 경고만, `check-dist` 통과) |
