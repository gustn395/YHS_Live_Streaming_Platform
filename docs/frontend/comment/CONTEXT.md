# frontend/comment — CONTEXT

FE comment 모듈 화면의 역할·유스케이스다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), 댓글 용어는 [comment CONTEXT.md](../../comment/CONTEXT.md)를 따른다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- comment Backend 계약(댓글 작성·목록·수정·삭제 REST)을 쓰는 화면이다([FE-D139](../decisions.md#1-확정-결정)).
- 작성 권한·작성자 판정·입력 검증의 최종 기준은 서버다([comment module.md](../../comment/module.md) 1.1).

## 2. 유스케이스

화면 세부는 각 CM-FE 작업에서 정한다([CM-D002](../../comment/decisions.md#1-확정-결정)).

| 유스케이스 | 원문 | 작업 |
| --- | --- | --- |
| 댓글 목록 읽기(비로그인 포함) | CM-02 | CM-FE-01 |
| 댓글 작성·수정·삭제 | CM-01, CM-03, CM-04 | CM-FE-02 |
| 방송 상태별 댓글 이용·삭제된 방송 처리 확인 | CM-05, CM-06 | CM-FE-03 |

## 3. 모듈 용어

- 미정 (결정 전)
