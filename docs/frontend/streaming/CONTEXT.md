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
| 재연결·종료 | 비정상 단절 뒤 방송자가 서버 마감 전 재연결하고, 시청자 화면은 송출 재개 때 재생을 복구한다. 방송자는 송출 중단과 방송 종료를 구분해 쓴다 | ST-FE-05 |
| 시청자 수 | 방송 상세에서 서버가 집계한 시청 연결 수([ST-D045](../../streaming/decisions.md#1-확정-결정))를 본다 | ST-FE-06 |

## 3. 모듈 용어

| 용어 | 뜻 | 근거 |
| --- | --- | --- |
| 재연결 | 방송자가 INTERRUPTED 방송을 마감 전 새 송출 세션(`/reconnect` → 새 WHIP)으로 LIVE로 되돌리는 것. 시청자 쪽에는 쓰지 않는다([streaming CONTEXT.md](../../streaming/CONTEXT.md)의 "재연결"과 같은 뜻) | [FE-D130](decisions.md#1-확정-결정) |
| 재생 복구 | 시청자 화면이 INTERRUPTED→LIVE 전이에서 새 WHEP 연결로 재생을 다시 시작하는 것. 화면의 수동 `다시 연결` 버튼과 구분한다 | [FE-D131](decisions.md#1-확정-결정) |
| 송출 중단 | 방송자가 송출 연결만 닫는 것. 서버는 비정상 중단(INTERRUPTED)으로 처리하고 마감 전이면 재연결할 수 있다 | [FE-D132](decisions.md#1-확정-결정) |
| 방송 종료 | 방송자가 종료 API(`/stop`)로 방송을 ENDED로 끝내는 것. 종료 뒤에는 재연결할 수 없다 | [FE-D132](decisions.md#1-확정-결정) |
| 스튜디오 세션 | 방송자 화면 하나가 송출에 쓰는 브라우저 자원을 묶어 관리하는 객체. 방송 방식마다 따로 있고 관리하는 자원이 다르다: PC(`createStudioSession`)는 화면 캡처·마이크·오디오 믹서·WHIP 연결, 카메라(`createCameraStudioSession`)는 카메라 캡처·마이크·오디오 믹서·WHIP 연결·화면 꺼짐 방지(Wake Lock). 서버의 송출 세션([GLOSSARY.md](../../GLOSSARY.md))과 다르며, 재연결로 송출 세션이 바뀌어도 같은 스튜디오 세션을 쓴다 | [RF-D026](../../refactoring/decisions.md#1-확정-결정) (3) |
