# frontend/chat — module

FE chat 모듈(chat Backend 계약을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

### 1.1 통신 기반 (CH-FE-01)

화면은 CH-FE-02부터다. CH-FE-01은 화면이 쓸 통신 계층만 둔다. 계약 원본은 [chat module](../../chat/module.md) 1.4(REST)·[chat stomp-protocol](../../chat/stomp-protocol.md)(STOMP)이다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 기록 조회 REST | 공통 API Client로 호출하는 요청·응답 타입과 파서(`features/chat`) | [FE-D007](../decisions.md#1-확정-결정), [CH-D012](../../chat/decisions.md#1-확정-결정) |
| CSRF 토큰 | 공통 Client가 공개하는 토큰 획득 함수를 새 연결마다 호출 | [FE-D140](../decisions.md#1-확정-결정) |
| STOMP 클라이언트 | `@stomp/stompjs`로 `/ws/chat` 연결 하나에 방송 하나 구독, 정리 순서·멱등·늦은 콜백 무시 | [FE-D141](decisions.md#1-확정-결정)·[FE-D142](decisions.md#1-확정-결정) |
| 재연결·heartbeat | 자동 재연결 없음, heartbeat 0/0, 끊김·ERROR code는 상태로 알림 | [FE-D143](decisions.md#1-확정-결정) |
| Topic 메시지 | 봉투 형식 파서, 모르는 type 무시, 형식 오류 메시지 버림 | [CH-D018](../../chat/decisions.md#1-확정-결정), [FE-D144](decisions.md#1-확정-결정) |
| 개발 프록시 | `/ws/chat` 정확한 경로만 WebSocket 프록시 | [FE-D145](decisions.md#1-확정-결정) |
| 검증 | Vitest 단위 + 테스트 번들 주입 Playwright E2E 1건 | [FE-D146](decisions.md#1-확정-결정) |

## 2. As-Is

CH-FE-01(Issue #154) 구현. 화면은 아직 없고, 아래 통신 계층은 아직 어떤 화면도 쓰지 않는다(CH-FE-02부터).

- 기록 조회(`src/features/chat/chatApi.ts`): `fetchChatHistory(client, broadcastId, query?, signal?)`가 `GET /api/v1/broadcasts/{id}/chats`를
  인증 범위 `none`으로 부른다(쿼리 `before`·`size`는 준 것만). 응답 파서는 `items` 배열, 항목마다 `messageId`·`senderId` 양의 정수, `broadcastId`가 요청 방송과 같음,
  `messageType` `TEXT`, `content`·`senderNickname` 문자열, `createdAt` ISO-8601 UTC, `hasNext` boolean, `nextCursor`는 `hasNext`면 양의 정수·아니면 `null`인지 확인하고,
  어긋나면 공통 오류 `invalid-response`로 던진다. 항목 파서 `parseChatMessage`는 Topic 메시지와 같이 쓴다.
- CSRF 토큰(`src/shared/api/apiClient.ts`, [FE-D140](../decisions.md#1-확정-결정)): `ApiClient.obtainCsrfToken(signal?)`가 상태 변경 요청과 같은 토큰 획득기(쿠키를 매번 다시 읽고,
  없으면 `/csrf` 단일 요청)를 쓴다. 토큰을 따로 저장하지 않는다.
- Topic 봉투(`chatTopic.ts`): `parseTopicEvent(body, broadcastId)`는 `CHAT_MESSAGE`(항목 파서)·`MESSAGE_DELETED`(`broadcastId`·`messageId`)만 돌려준다.
  JSON 파싱 실패, 객체가 아닌 본문, 모르는 `type`, 형식 오류, 다른 방송의 이벤트는 `null`로 버린다([FE-D144](decisions.md#1-확정-결정)).
- 연결(`chatConnection.ts`): `openChatConnection({ client, broadcastId, onEvent, onStateChange })`가 연결 하나를 만든다. 순서는 `connecting` 알림 →
  `obtainCsrfToken`(실패하면 소켓을 만들지 않고 `ended`·`csrf-unavailable`) → `@stomp/stompjs` `Client`(현재 출처의 `ws:`/`wss:` + `/ws/chat`,
  CONNECT 헤더 `X-XSRF-TOKEN`, `reconnectDelay` 0, heartbeat 0/0) → CONNECTED 뒤 `/topic/chat/{broadcastId}` 구독 → `connected`.
  ERROR 프레임은 `ended`·`server-error`와 `message` 헤더의 code(없으면 `null`), 그 밖의 소켓 종료는 `ended`·`connection-lost`이며 다시 연결하지 않는다([FE-D143](decisions.md#1-확정-결정)).
  `close()`는 멱등이다. 토큰 대기 중이면 요청을 중단하고 소켓을 만들지 않으며, 구독 중이면 UNSUBSCRIBE → DISCONNECT(receipt) → RECEIPT 뒤 소켓 종료 순서로 닫는다.
  RECEIPT가 `CHAT_CLOSE_TIMEOUT_MS`(3초) 안에 오지 않으면 라이브러리의 `deactivate({ force: true })`로 소켓을 버린다. 닫은 뒤의 콜백·메시지·상태는 알리지 않는다
  ([FE-D142](decisions.md#1-확정-결정)).
- Hook(`useChatConnection.ts`): `useChatConnection(client, broadcastId, onEvent)`가 연결 상태를 돌려준다. 인증 초기화(`initializing`)가 끝난 뒤에 연결을 연다
  (초기화가 로그인으로 끝나면 세대가 바뀌므로, 그 전에 연 연결이 바로 닫히지 않게 한다. ④ 설계 세부). 방송 ID가 바뀌거나 화면을 떠나면 닫고, 방송이 바뀌면 새로 연다.
  인증 세대([FE-D011](../decisions.md#1-확정-결정))가 바뀌면 닫고 상태를 `ended`·`auth-changed`로 두며 **새 연결을 열지 않는다**. 이미 끝난 연결(ERROR·끊김·토큰 실패)은 세대가 바뀌어도 그 사유를 유지한다. 같은 세대의 회원 정보 갱신은 연결을 유지한다.
  `onEvent`는 최신 함수를 부른다(바뀌어도 다시 연결하지 않는다).
- 개발 프록시(`frontend/vite.config.ts`, [FE-D145](decisions.md#1-확정-결정)): `'^/ws/chat$'` 키(정규식)로 정확한 경로만 `ws: true`, 대상은 `FRONTEND_API_PROXY_TARGET`
  (없으면 `http://localhost:8080`), Origin은 바꾸지 않는다. preview 서버는 `server.proxy`를 그대로 쓴다.
- 검증([FE-D146](decisions.md#1-확정-결정)): Vitest는 `src/test/fakeStompSocket.ts`(브라우저처럼 동작하는 가짜 WebSocket, 닫기 시작한 소켓은 열리지 않음)를 전역 `WebSocket`으로 바꿔
  프레임을 확인한다. E2E-20(`frontend/e2e/chat.spec.ts`)은 `e2e/support/chatClientBundle.ts`가 Vite build API로 `e2e/support/chatClientEntry.ts`를 IIFE로 묶어
  OS 임시 폴더에 두고(실행당 1회, 끝나면 삭제) 페이지에 주입한다. 진입 파일은 `createApiClient`·`openChatConnection`만 쓰며, e2e에서 앱 소스를 import하는
  유일한 파일이다(ESLint 한 파일 예외, CH-FE-01 Phase 3 Q1=a). 판정 근거와 한계는 [test-spec](test-spec.md) FE-T104·E2E-20. Vite 프록시는 키와 맞지 않는 경로의 WebSocket Upgrade에 답하지 않고 연결을 그대로 둔다(Backend로 넘기지 않음, Vite 동작. 개발·preview 서버에만 해당하고 실기기·운영 경로는 Caddy).

## 3. 공개 API

화면(CH-FE-02~)이 쓸 이름. 모두 `src/features/chat`.

| 이름 | 파일 | 요지 |
| --- | --- | --- |
| `fetchChatHistory`, `ChatMessage`, `ChatHistoryPage`, `ChatHistoryQuery` | `chatApi.ts` | 기록 조회와 응답 타입 |
| `ChatTopicEvent` | `chatTopic.ts` | Topic 이벤트(`CHAT_MESSAGE`·`MESSAGE_DELETED`) |
| `openChatConnection`, `ChatConnectionState`, `CHAT_CLOSE_TIMEOUT_MS` | `chatConnection.ts` | 연결 하나의 수명. 화면은 보통 Hook을 쓴다 |
| `useChatConnection`, `ChatConnectionView` | `useChatConnection.ts` | 방송 ID·인증 세대에 맞춘 연결과 상태 |

## 4. 다른 모듈 의존

- 공통: API Client(`shared/api`, `obtainCsrfToken` 포함), 인증 상태(`features/auth`의 `useAuth`, 상태·세대만 읽음), 시각 검사(`shared/time`).
- Backend 계약: [chat module](../../chat/module.md) 1.4(REST), [chat stomp-protocol](../../chat/stomp-protocol.md)(STOMP).
- 외부 라이브러리: `@stomp/stompjs` 7.5.0([FE-D141](decisions.md#1-확정-결정)).

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 응답·이벤트 타입과 연결 상태(`ChatConnectionState`·`ChatConnectionView`)는 2장 As-Is·3장 공개 API이고, 저장하는 클라이언트 상태는 없다.
