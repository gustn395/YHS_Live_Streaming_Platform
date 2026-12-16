# frontend/chat — CONTEXT

FE chat 모듈 화면의 역할·유스케이스다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), 채팅 용어는 [chat CONTEXT.md](../../chat/CONTEXT.md)를 따른다. 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- chat Backend 계약(기록 조회·삭제 REST, WebSocket/STOMP)을 쓰는 화면이다([FE-D137](../decisions.md#1-확정-결정)).
- 메시지 저장·전송 허용·삭제 권한의 최종 기준은 서버다([chat module.md](../../chat/module.md) 1.1).

## 2. 유스케이스

화면 세부는 각 CH-FE 작업에서 정한다([CH-D002](../../chat/decisions.md#1-확정-결정)).

| 유스케이스 | 원문 | 작업 |
| --- | --- | --- |
| 채팅 읽기(비로그인 포함)·이전 기록 | C-02, C-04, C-05 | CH-FE-02 |
| 메시지 작성·삭제 | C-03, C-06, C-07 | CH-FE-03 |
| 방송 상태 연동·자동 재연결·누락 복구 | C-08, C-10 | CH-FE-04 |
| 채팅 접속자 수([chat CONTEXT](../../chat/CONTEXT.md)) 표시 | C-12 | CH-FE-08 |
| 후원 메시지 표시 | C-09 | CH-FE-06 |

## 3. 모듈 용어

| 용어 | 뜻 |
| --- | --- |
| 채팅 재연결 | 끊긴 채팅 연결([chat CONTEXT](../../chat/CONTEXT.md))을 화면이 다시 여는 것([FE-D164](decisions.md#1-확정-결정)). 방송자가 끊긴 송출을 다시 잇는 재연결과 그 재연결 마감([GLOSSARY](../../GLOSSARY.md))과 다르다 |
