# frontend/streaming — CONTEXT

FE streaming 모듈 화면의 역할·유스케이스다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), 송출·시청 용어는 [streaming CONTEXT.md](../../streaming/CONTEXT.md)와 [GLOSSARY.md](../../GLOSSARY.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- streaming Backend 계약(송출 준비·재연결·종료, 재생 정보·상태, 시청자 수)과 MediaMTX WHIP·WHEP를 쓰는 화면이다([FE-D109](../decisions.md#1-확정-결정)).
- 미디어 송출·시청은 브라우저와 MediaMTX 사이에서 일어나고, 방송 비즈니스 상태의 최종 기준은 서버다([streaming module.md](../../streaming/module.md) 1.1).
- 구현된 화면은 [module.md](module.md) 2장(As-Is), 작업 상태는 [PROGRESS.md](PROGRESS.md)를 본다.

## 2. 유스케이스

| 유스케이스 | 요지 | 작업 |
| --- | --- | --- |
| PC 방송 | 화면(모니터·창·탭)·마이크와 지원되는 화면 오디오를 하나의 오디오 트랙으로 합쳐 송출한다 | ST-FE-02 |
| 모바일 방송 | 전면·후면 카메라와 마이크로 송출한다 | ST-FE-03 |
| 시청 | 비로그인 사용자도 방송 상세에서 실시간 영상·음성을 본다 | ST-FE-04 |
| 재연결·종료 | 비정상 단절 뒤 서버 마감 전 재연결하고, 명시적으로 종료한다 | ST-FE-05 |
| 시청자 수 | 서버 집계 기준 시청자 수를 본다 | ST-FE-06 |

## 3. 모듈 용어

- 해당 없음 (구현 전)
