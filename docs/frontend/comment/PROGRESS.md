# frontend/comment — PROGRESS

FE comment 모듈 작업 상태(`FE-W##`)와 차단 요소만 적는다. 계획(별칭 CM-FE-01~03·CM-FE-06, 선행·완료 기준. CM-FE-04의 상태는 [공통 PROGRESS](../PROGRESS.md#1-작업-상태)의 FE-W30, CM-FE-05의 상태는 [FE chat PROGRESS](../chat/PROGRESS.md#1-작업-상태)의 FE-W32)은 [comment PROGRESS](../../comment/PROGRESS.md) "Frontend" 표이고,
`FE-W##`는 착수 순서대로 받아([공통 PROGRESS](../PROGRESS.md) 1장) 1장에 행을 더한다([FE-D091](../decisions.md#1-확정-결정) (2)). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 작업 상태

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| FE-W29 | CM-FE-01 공개 댓글 목록, 댓글·채팅 공존 확인(FE-D176~FE-D181) | #191 | 완료(#192) |
| FE-W31 | CM-FE-02 댓글 작성·수정·삭제(FE-D182~FE-D188) | #195 | 완료(#196) |
| FE-W33 | CM-FE-06 댓글 작성의 예상 회원 전송과 불일치 처리(FE-D189~FE-D191). 계약은 CM-D024(Issue #200) | #201 | 완료(#204) |
| FE-W35 | CM-FE-03 Comment 독립 E2E·방송 상세 통합 검증(FE-D195·FE-D196) | #210 | 완료(PR #212, 검증 예외 [FE-D199](decisions.md#1-확정-결정)) |

## 2. 차단 요소

- 없음. 각 작업의 Backend 선행과 차단 요소는 [comment PROGRESS](../../comment/PROGRESS.md)를 따른다.
