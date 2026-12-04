# frontend/member — PROGRESS

FE member 모듈 작업 상태(`FE-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 작업 상태

2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3))으로 공통 문서에서 ID·본문·날짜를 바꾸지 않고 옮겼다(파일 위치가 바뀌어 상대 링크 경로만 조정).

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| FE-W03 | FE-03 회원가입 화면 및 CSRF 토큰 연동(member MB-W12의 가입 부분) | #20 | 완료(#23) |
| FE-W04 | FE-04 로그인·이메일 OTP 화면, Google 로그인 시작·오류 안내, 로컬 E2E(Playwright)(member MB-W12의 로그인 부분) | #26 | 완료(#29). M-03 미실행([regression-log.md](../regression-log.md)) |
| FE-W07 | FE-07 내 정보 화면 및 앱 기본 레이아웃(FE-D055~FE-D061, FE-U06 미도입) | #40 | 완료(#42). 검증 결과는 [regression-log.md](../regression-log.md) |
| FE-W08 | FE-08 비밀번호 변경·재설정 화면(member BE-09 계약, FE-D063~FE-D070, FE-U13 확정) | #45 | 완료(#48). 검증 결과는 [regression-log.md](../regression-log.md) |
| FE-W09 | FE-09 인증 연동 검증 마무리: Google OIDC 스텁 E2E(FE-D071·FE-D072), 수동 검증 정리(FE-D073·FE-D074, M-03 포함), [FE-U12](../decisions.md#2-미결) 조건 점검 | #50 | 완료(#53). 검증 결과는 [regression-log.md](../regression-log.md) |
| FE-W10 | FE-10 모든 기기 로그아웃 화면(member MB-D039 계약, FE-D075~FE-D078) | #55 | 완료(#58). 검증 결과는 [regression-log.md](../regression-log.md) |
| FE-W11 | FE-13 모든 기기 로그아웃 예상 memberId 전송·409 처리(member MB-D048 계약, FE-D080) | #60 | 완료(#62). 검증 결과는 [regression-log.md](../regression-log.md) |
| FE-W12 | FE-11 회원 탈퇴 화면(member MB-D045·MB-D046·MB-D048 계약, FE-D081~FE-D085) | #63 | 완료(#67). 검증 결과는 [regression-log.md](../regression-log.md) |

- 연결: member [MB-W12](../../member/PROGRESS.md#1-작업-상태)(React 인증 화면). FE 공통 작업과 후속 순서는 [공통 PROGRESS.md](../PROGRESS.md).

## 2. 차단 요소

- ~~FE-11(회원 탈퇴 화면) 착수 전 선행([FE-D079](decisions.md#1-확정-결정) (3))~~ — 해소: BE-14(#59) PR #61 Merge, FE-13 PR #62 Merge, main FULL E2E 통과(사용자 확인, 2026-12-02). AR-1 해결 완료(FE-D080 (5)).

FE-W08의 Backend 의존(비밀번호 변경·재설정 API)은 member BE-09(MB-D033·MB-D034)로 제공돼 차단 요소가 없다(계약 원본:
[member module.md](../../member/module.md) API 표).
