# streaming — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 라이브 미디어 송출·시청·연결 제어. 송출 세션, Publish 자격증명, MediaMTX 연결 제어, 실제 송출 상태 감지를 맡는다([source-plan.md](source-plan.md) 1장·6장).
- 방송 메타데이터와 방송 비즈니스 상태의 최종 결정은 broadcast가 하고, streaming은 broadcast 공개 계약으로 전이를 요청한다([module.md](module.md) 1.2).
- 역할 원문: [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 `streaming/` 항목과 [build.gradle.kts](../../backend/modules/streaming/build.gradle.kts) 주석.

## 2. 액터

| 액터 | 설명 |
| --- | --- |
| 방송자 | 방송 소유자인 로그인 회원. PC·모바일 브라우저에서 송출 준비·송출·재연결·종료를 한다 |
| 시청자 | 로그인 여부와 관계없는 사용자. 다른 기기에서 실시간 시청한다(원문 S-06) |
| MediaMTX | 미디어 서버. WHIP 송출·WHEP 시청을 받고, 인증 요청과 송출 상태 신호를 streaming에 보낸다 |
| broadcast 모듈 | 송출 허용 판정·방송 상태 전이·자동 종료·기동 LIVE 대사를 하고, streaming이 구현한 대사 포트를 호출한다 |

## 3. 유스케이스

| 유스케이스 | 요지 | 작업 |
| --- | --- | --- |
| 송출 준비 | 소유자가 송출 세션과 단기 자격증명을 받는다. LIVE는 되지 않는다 | ST-W09 |
| 송출 시작 | 실제 송출이 확인되면 방송이 LIVE가 된다 | ST-W09, ST-W10 |
| 비정상 중단 | 실제 송출이 끊기면 방송이 INTERRUPTED가 된다 | ST-W10 |
| 시청 | 비로그인 사용자도 재생 정보를 받아 WHEP로 시청한다 | ST-W11, ST-FE-04 |
| 재연결 | 마감 전 소유자가 새 세션으로 복구한다 | ST-W12, ST-FE-05 |
| 명시적 종료 | 소유자가 끝내면 ENDED 커밋 뒤 실제 송출이 끊긴다 | ST-W13, ST-FE-05 |
| 대사·복구 | 재시작·신호 누락·장애 뒤 세션과 실제 미디어 상태를 맞추고, 연결이 남은 정지·탈퇴 회원의 송출을 끊는다 | ST-W08, ST-W14, ST-W17 |
| 시청자 수 | 연결이 성립한 시청 연결 수를 제공한다(사람·브라우저 수 아님, [ST-D045](decisions.md#1-확정-결정)) | ST-W15, ST-FE-06 |

## 4. 모듈 용어

두 모듈 이상이 쓰는 용어(송출 세션, 송출 경로 식별자, 송출 자격증명, 방송 상태, 재연결 마감)는 [GLOSSARY.md](../GLOSSARY.md)에 있다.

| 용어 | 뜻 | 쓰는 곳 |
| --- | --- | --- |
| MediaMTX | WebRTC 송출·시청을 중계하는 미디어 서버. POC 기준 버전은 v1.21.4 | [POC](../testing/poc-mediamtx-webrtc.md), [module.md](module.md) 1.4 |
| WHIP | 브라우저가 WebRTC로 송출(Publish)하는 HTTP 협상 방식 | 원문 1장 |
| WHEP | 브라우저가 WebRTC로 시청(Read)하는 HTTP 협상 방식 | 원문 1장 |
| Publish / Read | MediaMTX의 송출 권한과 시청 권한. 서로 분리한다(원문 5.1) | [module.md](module.md) 1.4 |
| 송출 세션 상태 | streaming이 관리하는 송출 세션의 단계. 방송 상태와 다른 값이다. 값과 전이는 [ST-D011](decisions.md#1-확정-결정) | [module.md](module.md) 1.6 |
| 유효 세션 | 끝나지 않은 송출 세션(PREPARING·CONNECTING·ACTIVE·STOPPING). 방송당 하나만 있을 수 있다. 상태 이름 ACTIVE(실제 송출이 확인된 상태)와 다른 말이다. 원문의 "활성 세션"은 이 뜻이다 | [ST-D012](decisions.md#1-확정-결정), [module.md](module.md) 1.6 |
| 실제 활성 송출 | 대사 포트(`ActiveStreamLookup`)의 ACTIVE. MediaMTX에서 그 송출 세션의 연결이 성립해 지금 송출 중인 것이다. 송출 세션 상태 ACTIVE(DB에 송출 확인을 기록한 상태)·유효 세션과 다른 말이며, DB 상태만으로 정하지 않는다. 판정 기준은 [ST-D015](decisions.md#1-확정-결정) | [module.md](module.md) 1.4 |
| 송출 확인 | 실제 송출 시작을 확인해 broadcast에 LIVE 전이(최초 시작·재연결)를 요청하는 것. 송출 준비 API 성공과 다르다 | [module.md](module.md) 1.2 |
| 송출 확인 여부(`publishConfirmed`) | 송출 상태 조회가 돌려주는 값. 유효 세션이 송출 세션 상태 ACTIVE인지만 뜻한다. 실제 활성 송출·방송 상태와 다른 말이다. 의미와 한계는 [ST-D032](decisions.md#1-확정-결정) | [module.md](module.md) 1.5 |
| 송출 준비 | 송출 세션·자격증명을 받는 단계(원문 `/start`). 방송 시작(LIVE)이 아니다 | 원문 S-05 |
