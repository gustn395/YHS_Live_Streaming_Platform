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
| FE-W07 | FE-07 내 정보 화면 및 앱 기본 레이아웃(FE-D055~FE-D061, FE-U06 미도입) | #40 | 완료(#42). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W08 | FE-08 비밀번호 변경·재설정 화면(member BE-09 계약, FE-D063~FE-D070, FE-U13 확정) | #45 | 완료(#48). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W09 | FE-09 인증 연동 검증 마무리: Google OIDC 스텁 E2E(FE-D071·FE-D072), 수동 검증 정리(FE-D073·FE-D074, M-03 포함), [FE-U12](decisions.md#2-미결) 조건 점검 | #50 | 완료(#53). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W10 | FE-10 모든 기기 로그아웃 화면(member MB-D039 계약, FE-D075~FE-D078) | #55 | 완료(#58). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W11 | FE-13 모든 기기 로그아웃 예상 memberId 전송·409 처리(member MB-D048 계약, FE-D080) | #60 | 완료(#62). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W12 | FE-11 회원 탈퇴 화면(member MB-D045·MB-D046·MB-D048 계약, FE-D081~FE-D085) | #63 | 완료(#67). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W13 | BC-FE-01 Broadcast 공개 방송 목록(broadcast BC-D031~BC-D033 계약, FE-D092~FE-D097)과 FE 문서 구조 개편(FE-D090·FE-D091) | #73 | 진행 중 |

- 연결: member [MB-W12](../member/PROGRESS.md#1-작업-상태)(React 인증 화면), broadcast [BC-FE-01](../broadcast/PROGRESS.md#1-작업-상태)(FE-W13).
- 후속 순서(2026-12-01 FE 후속 계획, FE-10·FE-13·FE-11 완료): FE-12 의존성 보안 갱신([FE-D015](decisions.md#1-확정-결정), 2026-12-07 이후).
  Broadcast React 작업(BC-FE-01~03, [broadcast PROGRESS](../broadcast/PROGRESS.md))은 선행 BC-BE가 준비되면 시작한다(BC-FE-01 = FE-W13). `FE-W##`는 착수 순서대로 받는다.

## 2. 차단 요소

- ~~FE-11(회원 탈퇴 화면) 착수 전 선행([FE-D079](decisions.md#1-확정-결정) (3))~~ — 해소: BE-14(#59) PR #61 Merge, FE-13 PR #62 Merge, main FULL E2E 통과(사용자 확인, 2026-12-02). AR-1 해결 완료(FE-D080 (5)).

FE-W08의 Backend 의존(비밀번호 변경·재설정 API)은 member BE-09(MB-D033·MB-D034)로 제공돼 차단 요소가 없다(계약 원본:
[member module.md](../member/module.md) API 표).

FE-W02의 GitHub Settings 작업이다. 사용자가 하며, 순서·절차는 [fe02-ci-split.md](../testing/fe02-ci-split.md) 5장이 원본이다.

- Actions 허용 목록에 Frontend CI가 쓰는 Action 추가.
- main Ruleset 필수 체크 전환(`backend-build` → Gate 2개)과 복구 기간의 일반 PR Merge 보류.

FE-W06 뒤의 GitHub Settings 작업이다. 사용자가 하며, 전환 조건은 [fe06-e2e-ci.md](../testing/fe06-e2e-ci.md) 1장 Q14가 원본이다.
다른 FE 작업의 개발을 막지 않는다.

- Gate `e2e-ci`의 main Ruleset 필수 체크 전환과 FE-06에서 이월한 원격 검증 — [FE-U12](decisions.md#2-미결).
