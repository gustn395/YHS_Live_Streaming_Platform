# frontend/donation — 문서 INDEX

FE donation 모듈(donation Backend 계약과 Toss 결제위젯을 쓰는 화면: 후원 폼·결제 요청, 승인 결과, 방송 상세 후원 영역 등) 문서의 시작점이다. 공통 FE 문서는 [공통 INDEX.md](../INDEX.md), 문서 위치는 [FE-D197](../decisions.md#1-확정-결정). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 문서 목록

| 문서 | 내용 |
| --- | --- |
| [CONTEXT.md](CONTEXT.md) | 역할·유스케이스 |
| [decisions.md](decisions.md) | 결정 이력(`FE-D###`)·미결(`FE-U##`) |
| [module.md](module.md) | 설계(To-Be)·현재 상태(As-Is)·의존 |
| [test-spec.md](test-spec.md) | 요구사항·합격 기준(`FE-T###`) |
| [regression-log.md](regression-log.md) | 실제 실행한 테스트 결과 |
| [PROGRESS.md](PROGRESS.md) | 작업 상태(`FE-W##`)·차단 요소 |

## 2. 읽는 순서

1. [frontend/AGENTS.md](../../../frontend/AGENTS.md) → [공통 INDEX.md](../INDEX.md) 3장에서 작업 행을 고른다.
2. 공통 결정(인증 기반·API Client·CSRF·라우팅·E2E 인프라)은 공통 문서에서, 이 모듈 화면의 결정·합격 기준은 이 폴더에서 ID로 찾아 읽는다.
3. 작업 계획(선행·완료 기준)과 Backend 계약·미결은 [donation PROGRESS](../../donation/PROGRESS.md)·[donation decisions](../../donation/decisions.md)·[donation module](../../donation/module.md)에서 확인한다.
4. 새 ID 번호는 공통·모듈 FE 문서 전체를 검색해 정한다([FE-D091](../decisions.md#1-확정-결정) (1)).
