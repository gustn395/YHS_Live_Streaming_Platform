# donation — PROGRESS

작업 상태(`DN-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

broadcast 계획에서 넘어온 작업이다([broadcast PROGRESS](../broadcast/PROGRESS.md)). Issue 단위는 이 모듈 계획 때 정한다.

| ID | 작업 | 완료 기준 | Issue | 상태 |
| --- | --- | --- | --- | --- |
| DN-W01 | 방송 연계: 중단 중 신규 후원 주문 차단, 방송 상세의 후원 영역 | 신규 주문 생성 때 broadcast 공개 상태 조회로 판정하고 이벤트 지연·유실과 관계없는 경쟁 정책을 둠([BC-D015](../broadcast/decisions.md#1-확정-결정)), 방송 삭제와 관계없이 후원 거래 데이터 보존([broadcast 원문](../broadcast/source-plan.md) B-05), 상세 후원 영역 연결([BC-D013](../broadcast/decisions.md#1-확정-결정)) | — | 대기 |

## 2. 차단 요소

- 미정 (결정 전)
