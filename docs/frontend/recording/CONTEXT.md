# frontend/recording — CONTEXT

FE recording 모듈 화면의 역할·유스케이스다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), 녹화 용어는 [recording CONTEXT.md](../../recording/CONTEXT.md)를 따른다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- recording Backend 계약으로 다시보기를 보이고, 타임라인과 chat의 시각 기준 조회를 조합해 Chat Replay를 만든다([RC-D002](../../recording/decisions.md#1-확정-결정), [RC-D016](../../recording/decisions.md#1-확정-결정)).
- 공개 여부·만료·삭제·권한의 최종 기준은 서버다. 화면은 공개 계약이 구분하는 범위에서만 상태를 표시한다([RC-D008](../../recording/decisions.md#1-확정-결정)).

## 2. 유스케이스

다시보기 화면 세부는 [FE-D247](decisions.md#1-확정-결정)~[FE-D250](decisions.md#1-확정-결정)이고, Chat Replay 세부는 [FE-D253](decisions.md#1-확정-결정)~[FE-D256](decisions.md#1-확정-결정)이다. 소유자 관리는 [FE-D258](decisions.md#1-확정-결정)~[FE-D262](decisions.md#1-확정-결정)이다. 통합 확인은 [FE-D264](decisions.md#1-확정-결정)~[FE-D268](decisions.md#1-확정-결정)이다.

| 유스케이스 | 원문 | 작업 |
| --- | --- | --- |
| 다시보기 목록·상세·재생, 방송 상세에서 다시보기로 이동 | R-08, R-09 | RC-FE-02 |
| 방송자의 처리 상태·이유·만료일 확인, 삭제 | R-10 | RC-FE-03 |
| 영상 위치에 맞춘 당시 채팅 보기 | — | RC-FE-04 |
| 방송부터 삭제까지 통합 확인 | 10장 | RC-FE-05 |

## 3. 모듈 용어

- 미정 (결정 전)
