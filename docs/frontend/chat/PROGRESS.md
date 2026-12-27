# frontend/chat — PROGRESS

FE chat 모듈 작업 상태(`FE-W##`)와 차단 요소만 적는다. 계획(별칭 CH-FE-01~06·CH-FE-08, 선행·완료 기준. CH-FE-07의 상태는 [FE streaming PROGRESS](../streaming/PROGRESS.md#1-작업-상태)의 FE-W25)은 [chat PROGRESS](../../chat/PROGRESS.md) "Frontend" 표이고(CM-FE-05인 FE-W32의 계획은 [comment PROGRESS](../../comment/PROGRESS.md)),
`FE-W##`는 착수 순서대로 받아([공통 PROGRESS](../PROGRESS.md) 1장) 1장에 행을 더한다([FE-D091](../decisions.md#1-확정-결정) (2)). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 작업 상태

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| FE-W23 | CH-FE-01 채팅 REST·WebSocket/STOMP 통신 기반(화면 없음, FE-D140~FE-D146) | #154 | 완료(#156) |
| FE-W24 | CH-FE-02 실시간 채팅 패널·이전 기록 조회(FE-D147~FE-D153) | #158 | 완료(#160) |
| FE-W26 | CH-FE-03 메시지 작성·삭제·오류 처리(FE-D155~FE-D161) | #168 | 완료(#170) |
| FE-W27 | CH-FE-04 방송 상태 연동·자동 재연결·누락 복구(FE-D162~FE-D169) | #172 | 완료(PR #174). 실제 heartbeat 협상·단절 감지 확인은 FE-W28이 맡는다([FE-D175](decisions.md#1-확정-결정)) |
| FE-W28 | CH-FE-08 채팅 접속자 수 표시, 연결 제한·heartbeat 대응(FE-D170~FE-D175) | #184 | 완료(PR #187) |
| FE-W32 | CM-FE-05 방송 상세 채팅 테스트 간헐 실패 수정(계획 [comment PROGRESS](../../comment/PROGRESS.md), [CM-D023](../../comment/decisions.md#1-확정-결정)) | #198 | 완료(#202) |
| FE-W34 | CH-FE-05 Chat 통합 E2E와 호스트 Caddy·실기기 채팅 연결 실측(FE-D192~FE-D194, [CH-D068](../../chat/decisions.md#1-확정-결정)) | #209 | 완료(PR #211) |
| FE-W39 | CH-FE-06 채팅 후원 메시지 표시와 삭제(FE-D231~FE-D234) | #263 | 완료(PR #265) |

## 2. 차단 요소

- 없음. 각 작업의 Backend 선행과 차단 요소는 [chat PROGRESS](../../chat/PROGRESS.md)를 따른다.
