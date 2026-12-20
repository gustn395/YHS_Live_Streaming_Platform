# refactoring — 문서 INDEX

기존 5개 모듈(Member·Broadcast·Streaming·Chat·Comment)과 Frontend의 통합 Refactoring(RF) 문서의 시작점이다. 코드 모듈이 아니라
여러 모듈에 걸친 작업 영역이다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 문서 목록

| 문서 | 내용 |
| --- | --- |
| [decisions.md](decisions.md) | Refactoring 결정 이력(`RF-D###`)·미결(`RF-U##`) |
| [audit.md](audit.md) | 코드·문서 실사 발견 항목(`RF-F##`)과 담당 Issue·분류 |
| [PROGRESS.md](PROGRESS.md) | 작업 상태(`RF-W##`, Issue 코드 RF-01~RF-09)·완료 기준·차단 요소 |
| [regression-log.md](regression-log.md) | 기준선·전후 측정과 실제 실행한 테스트 결과 |

문서 구성은 [RF-D004](decisions.md#1-확정-결정)다. test-spec·module·CONTEXT는 두지 않는다. 각 모듈의 설계·합격 기준·용어는 그 모듈 문서가 원본이다.

## 2. 읽는 순서

1. 이 문서 3장에서 작업 행을 고른다.
2. [PROGRESS.md](PROGRESS.md)에서 그 Issue의 선행·완료 기준을 확인한다.
3. 관련 결정은 [decisions.md](decisions.md)에서 ID로 찾고, 고칠 모듈의 `AGENTS.md`와 `docs/<module>/INDEX.md`를 연다.

## 3. 작업 유형별 문서

| 작업 | 먼저 읽을 문서 |
| --- | --- |
| 정책 결정·미결 확인 | [decisions.md](decisions.md), [policy.md](../policy.md) 3·4장, 대상 모듈 `decisions.md` |
| 개선 대상 확인 | [audit.md](audit.md), [PROGRESS.md](PROGRESS.md) |
| 구현 계획·구현 | 대상 모듈 `module.md`·`test-spec.md`·`AGENTS.md`, [backend/README.md](../../backend/README.md) 5·6장, [frontend/INDEX.md](../frontend/INDEX.md) |
| 측정·테스트 결과 기록 | [regression-log.md](regression-log.md)(모듈 테스트 결과는 그 모듈 regression-log) |
| 진행 상태 확인 | [PROGRESS.md](PROGRESS.md) |

## 4. 원본 관계

원본 관계는 [docs/INDEX.md 2장](../INDEX.md#2-원본-관계)을 따른다. 이 영역의 결정은 Refactoring 공통 결정만 두고, 모듈 정책·설계·합격
기준이 바뀌면 그 모듈 문서에 새 ID로 적은 뒤 여기서는 ID만 링크한다([RF-D001](decisions.md#1-확정-결정) (7)).

## 5. 수정 기준

- Refactoring 공통 결정이 생기면 [decisions.md](decisions.md)에 새 `RF-D###`을 쓴다.
- 실사 발견 항목은 [audit.md](audit.md)에 `RF-F##`로 쓰고, 처리되면 담당 Issue와 결과를 갱신한다.
- 측정·테스트를 실행하면 [regression-log.md](regression-log.md)에, 상태가 바뀌면 [PROGRESS.md](PROGRESS.md)에 적는다.
- 역할·구조가 바뀔 때만 이 문서를 고친다.
