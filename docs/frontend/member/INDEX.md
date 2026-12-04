# frontend/member — 문서 INDEX

FE member 모듈(member Backend 계약(인증 API의 가입·로그인·OTP·Google, 내 정보·비밀번호·모든 기기 로그아웃·회원 탈퇴)을 쓰는 화면) 문서의 시작점이다. 공통 FE 문서는 [공통 INDEX.md](../INDEX.md), 분류 기준은 [FE-D090](../decisions.md#1-확정-결정)·[FE-D091](../decisions.md#1-확정-결정). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 문서 목록

| 문서 | 내용 |
| --- | --- |
| [CONTEXT.md](CONTEXT.md) | 역할·유스케이스·용어 |
| [decisions.md](decisions.md) | 결정 이력(`FE-D###`)·미결(`FE-U##`) |
| [module.md](module.md) | 설계(To-Be)·현재 상태(As-Is)·의존 |
| [test-spec.md](test-spec.md) | 요구사항·합격 기준(`FE-T###`)·E2E·수동 항목 |
| [regression-log.md](regression-log.md) | 실제 실행한 테스트 결과 |
| [PROGRESS.md](PROGRESS.md) | 작업 상태(`FE-W##`)·차단 요소 |

## 2. 읽는 순서

1. [frontend/AGENTS.md](../../../frontend/AGENTS.md) → [공통 INDEX.md](../INDEX.md) 3장에서 작업 행을 고른다.
2. 공통 결정(인증 기반·API Client·CSRF·라우팅·E2E 인프라)은 공통 문서에서, 이 모듈 화면의 결정·합격 기준은 이 폴더에서 ID로 찾아 읽는다.
3. 새 ID 번호는 공통·모듈 FE 문서 전체를 검색해 정한다([FE-D091](../decisions.md#1-확정-결정) (1)).
