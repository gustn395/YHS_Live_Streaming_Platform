# frontend/streaming — PROGRESS

FE streaming 모듈 작업 상태(`FE-W##`)와 차단 요소만 적는다. 계획(별칭 ST-FE-01~07, 선행·완료 기준)은 [streaming PROGRESS](../../streaming/PROGRESS.md) "Frontend" 표이고(CH-FE-07의 계획은 [chat PROGRESS](../../chat/PROGRESS.md) "Frontend" 표, [CH-D033](../../chat/decisions.md#1-확정-결정), RC-FE-01의 계획은 [recording PROGRESS](../../recording/PROGRESS.md) "Frontend" 표, [FE-D235](decisions.md#1-확정-결정)),
`FE-W##`는 착수 순서대로 받아([공통 PROGRESS](../PROGRESS.md) 1장) 1장에 행을 더한다([FE-D091](../decisions.md#1-확정-결정) (2)). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 작업 상태

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| FE-W16 | ST-FE-01 Streaming API·WebRTC 공통 기반(확정 API 3개와 WHIP/WHEP 연결 기반, FE-D110~FE-D112) | #112 | 완료(#113) |
| FE-W17 | ST-FE-02 PC 방송 스튜디오·화면 오디오 믹싱(FE-D113~FE-D118, JSP 링크 BC-D074) | #115 | 완료(#117) |
| FE-W18 | ST-FE-03 모바일 방송 스튜디오(FE-D119~FE-D123) | #119 | 완료(#121) |
| FE-W19 | ST-FE-04 실시간 시청 플레이어(FE-D124~FE-D128) | #122 | 완료(#124) |
| FE-W20 | ST-FE-05 재연결·종료 UI(FE-D129~FE-D132, JSP 링크 BC-D076) | #126 | 완료(#128) |
| FE-W21 | ST-FE-06 시청자 수 표시(FE-D133~FE-D136) | #130 | 완료(#133) |
| FE-W22 | ST-FE-07 통합·실기기 E2E와 외부망 WebRTC 실측(FE-D138, 구성·순서 ST-D057) | #144 | 진행 중(병합: PR #147. 자동화 E2E·LAN 실기기·외부망 FE-T103 실측 끝, TURN 불필요. 남은 조건: 미검증 2건(LAN C4 송출 측 실제 Wi-Fi 단절 FE-T100, 기기 쪽 ICE 후보 쌍 FE-T103), 아래 2장. [regression-log](regression-log.md)) |
| FE-W25 | CH-FE-07 StudioPage 종료 테스트 간헐 실패의 원인 확정·안정화(FE-D154, 계획 [CH-D033](../../chat/decisions.md#1-확정-결정)) | #162 | 완료(#166. 원인 미확정, 예방적 수정. [regression-log](regression-log.md)) |
| FE-W41 | RC-FE-01 H264 우선 송출·녹화 불가 안내(FE-D243~FE-D246, 계획 [recording PROGRESS](../../recording/PROGRESS.md) "Frontend" 표) | #282 | 완료(#283) |

## 2. 차단 요소

- FE-W22: 병합(PR #147)됐지만 미검증 2건(FE-T100 LAN 송출 측 실제 Wi-Fi 단절, FE-T103 기기 쪽 ICE 후보 쌍)이 남았다. 미검증을 받아들여 완료로 볼지, 다시 실측할지 정하기 전에는 완료로 바꾸지 않는다([RF-D013](../../refactoring/decisions.md#1-확정-결정)).
- ~~ST-FE-07 외부망 실측(FE-T103): [MB-U06](../../member/decisions.md#2-미결) 결정과 적용 전까지 진행하지 않는다~~ — 해소([ST-D055](../../streaming/decisions.md#1-확정-결정) 후속). 외부 공개는 [ST-D053](../../streaming/decisions.md#1-확정-결정) (4)의 별도 승인 뒤에만 한다([ST-D057](../../streaming/decisions.md#1-확정-결정)).
- 각 작업의 Backend 선행은 [streaming PROGRESS](../../streaming/PROGRESS.md)를 따른다.
