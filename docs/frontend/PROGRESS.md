# frontend — PROGRESS

작업 상태(`FE-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| FE-W01 | FE-01 React 공통 인증 기반(FE-01-1~8: 작업 환경, 공통 구조, API Client, 인증 상태, 공통 오류 처리, 라우팅, 테스트·검증, 문서·리뷰) | #11 | 완료(#14) |
| FE-W02 | FE-02 Frontend CI 구축 및 Backend·Frontend CI 독립성 보장([fe02-ci-split.md](../testing/fe02-ci-split.md)) | #16 | 완료(#18) |
| FE-W03 | FE-03 회원가입 화면 및 CSRF 토큰 연동(member MB-W12의 가입 부분) | #20 | 완료(#23) |
| FE-W04 | FE-04 로그인·이메일 OTP 화면, Google 로그인 시작·오류 안내, 로컬 E2E(Playwright)(member MB-W12의 로그인 부분) | #26 | 완료(#29). M-03 미실행([regression-log.md](regression-log.md)) |
| FE-W05 | FE-05 인증 생명주기: 실제 인증 어댑터, 인증 복원, Access 만료 대응, 탭 간 조정·동기화, 재인증 필요, 로그아웃, 인증된 사용자의 가입 화면(FE-D045~FE-D054, FE-U02·FE-U10) | #35 | 완료(#38). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W06 | FE-06 Playwright E2E GitHub Actions CI 연동([fe06-e2e-ci.md](../testing/fe06-e2e-ci.md), FE-D044) | #32 | 완료(#34). main push FULL(L4) 정상 동작은 사용자 확인. 필수 체크 전환·이월 검증은 FE-U12 |
| FE-W07 | FE-07 내 정보 화면 및 앱 기본 레이아웃(FE-D055~FE-D060, FE-U06 미도입) | #40 | 진행 중(구현·로컬 검증 완료, 자체 리뷰 중. 검증 결과는 [regression-log.md](regression-log.md)) |
| FE-W08 | FE-08 비밀번호 변경·재설정 화면(member BE-09 계약, [FE-U13](decisions.md#2-미결)). FE-W07 뒤에 진행 | — | 대기(Issue 없음) |
| FE-W09 | FE-09 인증 연동 검증 마무리: 실제 Google OAuth/OIDC 수동 확인(M-03), Google 흐름 E2E 자동화 검토, FE-06 이월 원격 검증·[FE-U12](decisions.md#2-미결) 확인. FE-W07·FE-W08과 독립 | — | 대기(Issue 없음) |

- 연결: member [MB-W12](../member/PROGRESS.md#1-작업-상태)(React 인증 화면).

## 2. 차단 요소

FE-W07의 Backend 의존(내 정보 조회·닉네임 수정 API)은 member BE-07(MB-D028)로 제공돼 차단 요소가 없다. FE-W08의 Backend 의존(비밀번호 변경·재설정 API)은
member BE-09(MB-D033·MB-D034)로 제공됐다(계약 원본: [member module.md](../member/module.md) API 표).

FE-W02의 GitHub Settings 작업이다. 사용자가 하며, 순서·절차는 [fe02-ci-split.md](../testing/fe02-ci-split.md) 5장이 원본이다.

- Actions 허용 목록에 Frontend CI가 쓰는 Action 추가.
- main Ruleset 필수 체크 전환(`backend-build` → Gate 2개)과 복구 기간의 일반 PR Merge 보류.

FE-W06 뒤의 GitHub Settings 작업이다. 사용자가 하며, 전환 조건은 [fe06-e2e-ci.md](../testing/fe06-e2e-ci.md) 1장 Q14가 원본이다.
다른 FE 작업의 개발을 막지 않는다.

- Gate `e2e-ci`의 main Ruleset 필수 체크 전환과 FE-06에서 이월한 원격 검증 — [FE-U12](decisions.md#2-미결).
