# comment — PROGRESS

작업 상태(`CM-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

broadcast 계획에서 넘어온 작업이다([broadcast PROGRESS](../broadcast/PROGRESS.md)). Issue 단위는 이 모듈 계획 때 정한다.

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| CM-W01 | 방송 연계: 삭제 방송의 공개 접근 처리, 방송 상세의 댓글 영역 | BroadcastDeletedEvent·공개 상태 조회로 처리하고 댓글 데이터 보존은 comment 정책으로 정함([broadcast 원문](../broadcast/source-plan.md) B-05), 상세 댓글 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대기 |

## 2. 차단 요소

- 미정 (결정 전)
