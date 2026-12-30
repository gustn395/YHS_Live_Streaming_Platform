# frontend — PROGRESS

작업 상태(`FE-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| FE-W01 | FE-01 React 공통 인증 기반(FE-01-1~8: 작업 환경, 공통 구조, API Client, 인증 상태, 공통 오류 처리, 라우팅, 테스트·검증, 문서·리뷰) | #11 | 완료(#14) |
| FE-W02 | FE-02 Frontend CI 구축 및 Backend·Frontend CI 독립성 보장([fe02-ci-split.md](../testing/fe02-ci-split.md)) | #16 | 완료(#18) |
| FE-W05 | FE-05 인증 생명주기: 실제 인증 어댑터, 인증 복원, Access 만료 대응, 탭 간 조정·동기화, 재인증 필요, 로그아웃, 인증된 사용자의 가입 화면(FE-D045~FE-D054, FE-U02·FE-U10) | #35 | 완료(#38). 검증 결과는 [regression-log.md](regression-log.md) |
| FE-W06 | FE-06 Playwright E2E GitHub Actions CI 연동([fe06-e2e-ci.md](../testing/fe06-e2e-ci.md), FE-D044) | #32 | 완료(#34). main push FULL(L4) 정상 동작은 사용자 확인. 필수 체크 전환·이월 검증은 FE-U12 |
| FE-W30 | CM-FE-04 AuthProvider 재시도 테스트 간헐 실패 수정(계획 [comment PROGRESS](../comment/PROGRESS.md), [CM-D022](../comment/decisions.md#1-확정-결정)) | #193 | 완료(#194). 검증 결과는 [regression-log.md](regression-log.md) |

- FE 모듈 PROGRESS([FE-D091](decisions.md#1-확정-결정) (2)): [member/PROGRESS.md](member/PROGRESS.md#1-작업-상태)(FE-W03·FE-W04·FE-W07~FE-W12), [broadcast/PROGRESS.md](broadcast/PROGRESS.md#1-작업-상태)(FE-W13~FE-W15), [streaming/PROGRESS.md](streaming/PROGRESS.md#1-작업-상태)(FE-W16~, 계획은 [streaming PROGRESS](../streaming/PROGRESS.md) ST-FE-01~07), [chat/PROGRESS.md](chat/PROGRESS.md#1-작업-상태)(FE-W23~, 계획은 [chat PROGRESS](../chat/PROGRESS.md) CH-FE-01~06·CH-FE-08. CH-FE-07은 Streaming FE 소유라 streaming/PROGRESS.md의 FE-W25), [comment/PROGRESS.md](comment/PROGRESS.md#1-작업-상태)(FE-W29~, 계획은 [comment PROGRESS](../comment/PROGRESS.md) CM-FE-01~03·CM-FE-06. CM-FE-04는 인증 공통 기반 작업이라 이 문서의 FE-W30, CM-FE-05는 채팅 테스트라 chat/PROGRESS.md의 FE-W32), [donation/PROGRESS.md](donation/PROGRESS.md#1-작업-상태)(FE-W36~, 계획은 [donation PROGRESS](../donation/PROGRESS.md) DN-FE-01~04), [recording/PROGRESS.md](recording/PROGRESS.md#1-작업-상태)(FE-W42~, 계획은 [recording PROGRESS](../recording/PROGRESS.md) RC-FE-02~05. RC-FE-01은 Streaming FE 소유라 streaming/PROGRESS.md). 이 문서에는 공통 작업, 모듈 PROGRESS 목록, 이동 표만 둔다.
- 후속 순서(2026-12-01 FE 후속 계획, FE-10·FE-13·FE-11 완료): FE-12 의존성 보안 갱신([FE-D015](decisions.md#1-확정-결정))은 RF-11(#230)에서 완료했다(PR #231, [refactoring PROGRESS](../refactoring/PROGRESS.md) RF-W11).
  Broadcast React 작업(BC-FE-01~03, [broadcast PROGRESS](../broadcast/PROGRESS.md))은 선행 BC-BE가 준비되면 시작한다(BC-FE-01 = FE-W13, BC-FE-02 = FE-W14). `FE-W##`는 착수 순서대로 받는다.

## 2. 차단 요소

FE-W02의 GitHub Settings 작업이다. 사용자가 하며, 순서·절차는 [fe02-ci-split.md](../testing/fe02-ci-split.md) 5장이 원본이다.

- Actions 허용 목록에 Frontend CI가 쓰는 Action 추가.
- main Ruleset 필수 체크 전환(`backend-build` → Gate 2개)과 복구 기간의 일반 PR Merge 보류.

FE-W06 뒤의 GitHub Settings 작업이다. 사용자가 하며, 전환 조건은 [fe06-e2e-ci.md](../testing/fe06-e2e-ci.md) 1장 Q14가 원본이다.
다른 FE 작업의 개발을 막지 않는다.

- Gate `e2e-ci`의 main Ruleset 필수 체크 전환과 FE-06에서 이월한 원격 검증 — [FE-U12](decisions.md#2-미결).

## 3. 이동 표

[FE-D090](decisions.md#1-확정-결정) (3)에 따라 옮긴 작업 행이다(ID 그대로).

| ID | 새 위치 |
| --- | --- |
| FE-W03~FE-W04, FE-W07~FE-W12 | [member/PROGRESS.md](member/PROGRESS.md) |
| FE-W13·FE-W14 | [broadcast/PROGRESS.md](broadcast/PROGRESS.md) |
