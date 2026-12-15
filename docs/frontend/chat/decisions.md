# frontend/chat — decisions

FE chat 모듈 화면의 결정 이력·이유·미결 원본이다. FE 공통 결정·ID 규칙은 [공통 decisions.md](../decisions.md), 문서 위치는 [FE-D137](../decisions.md#1-확정-결정).
작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 확정 결정

| ID | 결정 | 이유 | 출처·날짜 |
| --- | --- | --- | --- |
| FE-D141 | STOMP 클라이언트 라이브러리: `@stomp/stompjs` 7.5.0을 정확한 버전으로 쓴다([FE-D008](../decisions.md#1-확정-결정)). 설치 직전에 공개 14일·보안 권고·engines·peer·전이 의존성·audit을 다시 확인하고 공개일·선정 근거를 [공통 regression-log](../regression-log.md)에 기록한다. React 래퍼 라이브러리는 쓰지 않는다. | STOMP 프레임 직렬화·escape·분할 수신·heartbeat 협상을 직접 구현하지 않는다. 7.5.0은 2026-10-15 공개로 14일 규칙을 충족하고 런타임 의존성이 없다. 래퍼는 연결 수명 제어를 래퍼 방식에 묶는다. | CH-FE-01 1라운드 Q1=a, Issue #154, 2026-12-14 |
| FE-D142 | 채팅 연결의 소유와 수명: (1) 채팅 연결([chat CONTEXT](../../chat/CONTEXT.md) "채팅 연결") 하나는 방송 하나의 Topic(`/topic/chat/{broadcastId}`)만 구독하고, 그 방송 화면이 연결을 소유한다. 앱 전역 공유 연결을 두지 않는다. (2) 방송 전환·화면 이탈 때 UNSUBSCRIBE → DISCONNECT → WebSocket close 순서로 정리한다. (3) 인증 세대([FE-D011](../decisions.md#1-확정-결정))가 바뀌면 연결을 닫는다. 다시 여는 것은 CH-FE-04다. (4) 정리는 멱등이고, 정리 뒤 늦게 도착한 콜백·메시지는 무시한다. 연결 수립 도중(토큰 획득·핸드셰이크·CONNECT 응답 대기)에 이탈하거나 인증이 바뀌어도 정리된다. (4)는 단위 테스트로 검증한다. (5) Streaming 연결 관리와 공통 추상화를 만들지 않는다. | 연결의 로그인 여부는 핸드셰이크 때 정해지므로([CH-D015](../../chat/decisions.md#1-확정-결정) (1)) 인증이 바뀐 뒤 연결을 유지하면 옛 신분의 연결이 남는다. 전역 공유 연결은 참조 계수와 세대 처리가 복잡하다. 늦게 도착한 콜백이 이미 떠난 화면이나 새 방송의 상태를 바꾸면 안 된다. | CH-FE-01 1라운드 Q4=a와 사용자 조건, Issue #154, 2026-12-14 |
| FE-D143 | CH-FE-01 연결의 재연결·heartbeat: 자동 재연결을 하지 않는다(라이브러리 기본 재연결을 명시적으로 끈다). heartbeat는 송수신 모두 0이다. 연결 끊김과 ERROR 프레임 code([chat stomp-protocol](../../chat/stomp-protocol.md) 4장)는 연결 상태로 알리기만 하고 복구하지 않는다. 자동 재연결·heartbeat·누락 복구는 CH-FE-04가 정한다. | 서버 Simple Broker의 heartbeat가 꺼져 있어 클라이언트만 켜도 협상 결과가 0이다. 누락 복구 없이 다시 연결하면 메시지 구멍이 생기므로 재연결은 복구와 함께 정해야 한다(CH-FE-04 경계). | CH-FE-01 1라운드 Q5=a, Issue #154, 2026-12-14 |
| FE-D144 | Topic 메시지 처리: 모르는 type은 무시한다([CH-D018](../../chat/decisions.md#1-확정-결정)). 아는 type인데 data 형식이 틀리거나 본문 JSON 파싱이 실패하면 그 메시지만 버리고 연결을 유지한다. 형식 검사는 직접 작성한 검사 함수로 하고 별도 검증 라이브러리를 들이지 않는다. | 메시지 한 건 때문에 채팅 전체가 멈추지 않게 하고, 잘못된 값이 화면까지 흘러가지 않게 한다. 모르는 type 무시와 같은 방향이다. | CH-FE-01 1라운드 Q8=a와 사용자 조건, Issue #154, 2026-12-14 |
| FE-D145 | Vite 개발 프록시의 WebSocket 경로([chat CH-U17](../../chat/decisions.md#2-미결) 남은 몫, [CH-D005](../../chat/decisions.md#1-확정-결정) (3)): (1) `vite.config.ts` 프록시는 정규식 매칭으로 경로가 정확히 `/ws/chat`인 요청만 `ws: true`로 Backend에 넘긴다. `/ws/chat` 밖의 `/ws/*`는 넘기지 않는다. (2) 대상은 기존 `FRONTEND_API_PROXY_TARGET`(없으면 `http://localhost:8080`)이고 새 환경변수를 만들지 않는다. (3) `Origin`은 바꾸지 않고 브라우저 값을 넘긴다. Backend 허용 출처(`CHAT_WEBSOCKET_ALLOWED_ORIGINS`, [CH-D015](../../chat/decisions.md#1-확정-결정) (3))는 화면 출처(개발 서버 5173, E2E preview 4173)다. preview 서버도 같은 프록시를 쓴다. | 실기기 Caddy가 `/ws/chat` 하나만 Spring으로 보내는 허용 목록 원칙([CH-D019](../../chat/decisions.md#1-확정-결정) (1))과 노출 범위를 같게 한다. Backend가 같으므로 대상 변수를 늘리지 않는다. | CH-FE-01 1라운드 Q3=a와 사용자 조건, Issue #154, 2026-12-14 |
| FE-D146 | CH-FE-01 검증 방식: (1) Vitest 단위 테스트(가짜 WebSocket)로 프레임 순서, 구독 해제·정리, CSRF 토큰 획득과 실패 때 미연결, ERROR code 전달, [FE-D142](#1-확정-결정) (4), [FE-D144](#1-확정-결정)를 확인한다. (2) Playwright E2E 1건(e2e-ci 포함)은 실제 브라우저에서 이번 클라이언트로 비로그인·로그인 연결의 HTTP Upgrade, STOMP CONNECT, SUBSCRIBE를 따로 판정한다. (3) E2E는 테스트 안에서 Vite build API로 클라이언트 진입 파일을 IIFE 번들로 묶어 OS 임시 폴더에 두고 preview 페이지에 주입한다. 번들은 실행 한 번에 한 번만 만들고, 성공·실패와 관계없이 임시 파일을 지운다. 진입 파일은 실제 구현의 공개 인터페이스만 쓰고 통신 로직을 다시 구현하지 않는다. (4) 제품 UI와 `dist`에 아무것도 더하지 않고, 범용 테스트 번들 프레임워크를 만들지 않는다. | 화면이 없어 빌드 번들에 클라이언트가 들어가지 않는다. 테스트 번들을 주입하면 실제 브라우저의 Origin·쿠키, 공통 Client의 CSRF 획득, Vite 프록시, Backend 인증·인가를 이번 클라이언트로 함께 확인할 수 있다([CH-D019](../../chat/decisions.md#1-확정-결정) (2)의 브라우저 확인). | CH-FE-01 1라운드 Q7=a·2라운드 Q9=a와 사용자 조건, Issue #154, 2026-12-14 |

## 2. 미결

없음. FE 공통 미결은 [공통 decisions.md 2장](../decisions.md#2-미결).

## 3. 변경 이력

| 날짜 | 변경 |
| --- | --- |
| 2026-12-14 | FE-D141~FE-D146 기록(Issue #154, CH-FE-01 1라운드 Q1·Q3·Q4·Q5·Q7·Q8, 2라운드 Q9와 사용자 조건). 공통 결정 FE-D140은 [공통 decisions.md](../decisions.md) |
