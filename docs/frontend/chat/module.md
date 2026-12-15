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

### 1.2 채팅 패널 (CH-FE-02)

공개 방송 상세(`/broadcasts/:id`)에 두는 읽기 전용 화면이다. 1.1의 통신 계층을 쓰고 Backend 계약은 바꾸지 않는다. 작성·삭제는 1.3(CH-FE-03), 재연결·누락 복구는 CH-FE-04다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 위치·구독 | 시청자 수 아래·방송 정보 위, 네 방송 상태 모두 구독 | [FE-D147](decisions.md#1-확정-결정) |
| 첫 조회·병합 | 구독 먼저, 연결 뒤 최신 30건. 3초 초과·실패면 기록 먼저. `messageId` 순서·중복 제거 | [FE-D148](decisions.md#1-확정-결정) |
| 이전 기록·스크롤 | 버튼 조회, 보던 위치 유지, 맨 아래일 때만 따라가기 | [FE-D149](decisions.md#1-확정-결정) |
| 보관 | 최신 500건, 과거 열람 중 초과 허용, 제거 때 커서 갱신 | [FE-D150](decisions.md#1-확정-결정) |
| 안내 | 연결 종료(새로고침 안내)와 조회 실패(다시 시도) 구분 | [FE-D151](decisions.md#1-확정-결정) |
| 표시·접근성 | 닉네임·본문·시각, 새 메시지 자동 낭독 끔 | [FE-D152](decisions.md#1-확정-결정) |
| 검증 | Vitest + 실제 Backend E2E-21 | [FE-D153](decisions.md#1-확정-결정) |

### 1.3 메시지 작성·삭제 (CH-FE-03)

1.2의 패널에 입력 영역과 삭제를 더한다. Backend 계약은 바꾸지 않는다. 실시간 방송 상태 반영·자동 재연결·RECEIPT 연동은 CH-FE-04다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 전송·결과 | 한 번에 하나, 전송 전 최대 `messageId` 기준의 성공 추정, 5초 뒤 기록 1회 조회, 재시도는 같은 `clientMessageId` | [FE-D155](decisions.md#1-확정-결정) |
| 복구·폐기 | 추정 성공 뒤 1건 복원, 방송·화면·회원이 바뀌면 폐기 | [FE-D156](decisions.md#1-확정-결정) |
| 입력·오류 | 공백 제거 뒤 코드 포인트 300자, 조합 중 Enter 제외, code별 안내 | [FE-D157](decisions.md#1-확정-결정) |
| 입력 영역 | 비로그인은 로그인 안내, 로그인·LIVE·로그인 연결 활성일 때만 전송 | [FE-D158](decisions.md#1-확정-결정) |
| 로그인 연결 | 연결 전 인증 확인, 개인 오류 큐 먼저 구독, 확인 못 하면 읽기 전용 | [FE-D159](decisions.md#1-확정-결정) |
| 삭제 | 작성자·방송 소유자 버튼과 확인, 삭제 ID로 모든 유입 경로 검사, 커서는 거르기 전 응답 기준 | [FE-D160](decisions.md#1-확정-결정) |
| 검증 | Vitest + 실제 Backend E2E-22 | [FE-D161](decisions.md#1-확정-결정) |

## 2. As-Is

### 2.1 통신 기반 (CH-FE-01 #154)

아래 통신 계층은 2.2의 채팅 패널이 쓴다.

- 기록 조회(`src/features/chat/chatApi.ts`): `fetchChatHistory(client, broadcastId, query?, signal?)`가 `GET /api/v1/broadcasts/{id}/chats`를
  인증 범위 `none`으로 부른다(쿼리 `before`·`size`는 준 것만). 응답 파서는 `items` 배열, 항목마다 `messageId`·`senderId` 양의 정수, `broadcastId`가 요청 방송과 같음,
  `messageType` `TEXT`, `content`·`senderNickname` 문자열, `createdAt` ISO-8601 UTC, `hasNext` boolean, `nextCursor`는 `hasNext`면 양의 정수·아니면 `null`인지 확인하고,
  어긋나면 공통 오류 `invalid-response`로 던진다. 항목 파서 `parseChatMessage`는 Topic 메시지와 같이 쓴다.
- CSRF 토큰(`src/shared/api/apiClient.ts`, [FE-D140](../decisions.md#1-확정-결정)): `ApiClient.obtainCsrfToken(signal?)`가 상태 변경 요청과 같은 토큰 획득기(쿠키를 매번 다시 읽고,
  없으면 `/csrf` 단일 요청)를 쓴다. 토큰을 따로 저장하지 않는다.
- Topic 봉투(`chatTopic.ts`): `parseTopicEvent(body, broadcastId)`는 `CHAT_MESSAGE`(항목 파서)·`MESSAGE_DELETED`(`broadcastId`·`messageId`)만 돌려준다.
  JSON 파싱 실패, 객체가 아닌 본문, 모르는 `type`, 형식 오류, 다른 방송의 이벤트는 `null`로 버린다([FE-D144](decisions.md#1-확정-결정)).
- 연결(`chatConnection.ts`): `openChatConnection({ client, broadcastId, onEvent, onStateChange, onSendError? })`가 연결 하나를 만든다. 순서는 `connecting` 알림 →
  `obtainCsrfToken`(실패하면 소켓을 만들지 않고 `ended`·`csrf-unavailable`) → `@stomp/stompjs` `Client`(현재 출처의 `ws:`/`wss:` + `/ws/chat`,
  CONNECT 헤더 `X-XSRF-TOKEN`, `reconnectDelay` 0, heartbeat 0/0) → CONNECTED 뒤 (`onSendError`를 준 로그인 연결이면 `/user/queue/errors`를 먼저) `/topic/chat/{broadcastId}` 구독 → `connected`.
  ERROR 프레임은 `ended`·`server-error`와 `message` 헤더의 code(없으면 `null`), 그 밖의 소켓 종료는 `ended`·`connection-lost`이며 다시 연결하지 않는다([FE-D143](decisions.md#1-확정-결정)).
  `close()`는 멱등이다. 토큰 대기 중이면 요청을 중단하고 소켓을 만들지 않으며, 구독 중이면 UNSUBSCRIBE → DISCONNECT(receipt) → RECEIPT 뒤 소켓 종료 순서로 닫는다.
  RECEIPT가 `CHAT_CLOSE_TIMEOUT_MS`(3초) 안에 오지 않으면 라이브러리의 `deactivate({ force: true })`로 소켓을 버린다. 닫은 뒤의 콜백·메시지·상태는 알리지 않는다
  ([FE-D142](decisions.md#1-확정-결정)).
- Hook(`useChatConnection.ts`): `useChatConnection(client, broadcastId, { onEvent, onSendError })`가 연결 상태(`view`)·로그인 연결 여부(`member`)·`send`를 돌려준다. 인증 초기화(`initializing`)가 끝난 뒤에 연결을 연다
  (초기화가 로그인으로 끝나면 세대가 바뀌므로, 그 전에 연 연결이 바로 닫히지 않게 한다. ④ 설계 세부). 방송 ID가 바뀌거나 화면을 떠나면 닫고, 방송이 바뀌면 새로 연다.
  인증 세대([FE-D011](../decisions.md#1-확정-결정))가 바뀌면 닫고 상태를 `ended`·`auth-changed`로 두며 **새 연결을 열지 않는다**. 이미 끝난 연결(ERROR·끊김·토큰 실패)은 세대가 바뀌어도 그 사유를 유지한다. 같은 세대의 회원 정보 갱신은 연결을 유지한다.
  `onEvent`·`onSendError`는 최신 함수를 부른다(바뀌어도 다시 연결하지 않는다).
- 개발 프록시(`frontend/vite.config.ts`, [FE-D145](decisions.md#1-확정-결정)): `'^/ws/chat$'` 키(정규식)로 정확한 경로만 `ws: true`, 대상은 `FRONTEND_API_PROXY_TARGET`
  (없으면 `http://localhost:8080`), Origin은 바꾸지 않는다. preview 서버는 `server.proxy`를 그대로 쓴다.
- 검증([FE-D146](decisions.md#1-확정-결정)): Vitest는 `src/test/fakeStompSocket.ts`(브라우저처럼 동작하는 가짜 WebSocket, 닫기 시작한 소켓은 열리지 않음)를 전역 `WebSocket`으로 바꿔
  프레임을 확인한다. E2E-20(`frontend/e2e/chat.spec.ts`)은 `e2e/support/chatClientBundle.ts`가 Vite build API로 `e2e/support/chatClientEntry.ts`를 IIFE로 묶어
  OS 임시 폴더에 두고(실행당 1회, 끝나면 삭제) 페이지에 주입한다. 진입 파일은 `createApiClient`·`openChatConnection`만 쓰며, e2e에서 앱 소스를 import하는
  유일한 파일이다(ESLint 한 파일 예외, CH-FE-01 Phase 3 Q1=a). 판정 근거와 한계는 [test-spec](test-spec.md) FE-T104·E2E-20. Vite 프록시는 키와 맞지 않는 경로의 WebSocket Upgrade에 답하지 않고 연결을 그대로 둔다(Backend로 넘기지 않음, Vite 동작. 개발·preview 서버에만 해당하고 실기기·운영 경로는 Caddy).

### 2.2 채팅 패널 (CH-FE-02 #158)

- 화면 연결(`src/app/pages/BroadcastDetailPage.tsx`): 시청자 수와 방송 정보 사이에 `ChatPanel`을 둔다. 방송 ID가 바뀌면 상세 영역과 함께 새로 마운트되고, 상세 갱신·상태 변화에는
  연결을 유지하며, 404면 사라지면서 연결을 정리한다([FE-D147](decisions.md#1-확정-결정)).
- 메시지 묶음(`chatLog.ts`, 순수 함수): `messages`(`messageId` 오름차순), `cursor`(다음 이전 기록 조회의 `before`, `null`이면 더 없음), `historyNewest`(최신 조회로 받은 가장 새로운 ID)를 둔다.
  커서는 화면의 가장 오래된 메시지가 아니라 REST 응답에서 온다. 늦게 전파된 작은 ID가 맨 앞에 있어도 그 사이 기록을 건너뛰지 않는다.
  - 병합은 이미 있는 메시지를 우선한다. 최신 페이지의 `nextCursor`가 `historyNewest`보다 크면 이어짐을 보장할 수 없으므로 먼저 받은 기록을 내리고 커서를 새 페이지 값으로 바꾼다
    ([FE-D148](decisions.md#1-확정-결정) (6)). 새 페이지보다 새로운 메시지(2.3의 확인 조회로 넣은 것)와 실시간으로 받은 메시지는 남긴다(실시간은 ID 크기와 관계없이, `liveIds`로 구분, 기록과 실시간 양쪽에서 받은 것 포함). 보관 제한으로 지운 메시지는 `liveIds`에서도 지운다.
  - 이전 기록 응답은 요청 때의 커서가 지금 커서와 같을 때만 합친다(조회 중 보관 제한·교체로 커서가 바뀌면 버린다).
  - 보관 제한(`trimChatLog`, 500건)은 오래된 것부터 지우고 커서를 남은 가장 오래된 ID로 바꾼다([FE-D150](decisions.md#1-확정-결정)).
    단, 커서보다 오래된 실시간 메시지(늦은 전파)가 남았으면 기존 커서를 지킨다([FE-D150](decisions.md#1-확정-결정) (4)).
- 조회 순서(`useChatLog.ts`): 연결 중이면 3초(`HISTORY_WAIT_MS`) 타이머만 둔다. `connected`가 되면 타이머와 진행 중이던 최신 조회를 취소하고 새로 조회한다. 조회를 시작하기 전에 연결이 끝나면 바로 조회한다.
  요청은 최신·이전 기록마다 하나이고, 응답 때 그 요청의 `AbortController`가 아직 현재 요청인지 확인해 취소·교체된 요청의 늦은 응답과 실패를 버린다([FE-D148](decisions.md#1-확정-결정) (7)).
  `MESSAGE_DELETED`는 2.3의 삭제 처리로 넘긴다.
- 패널(`ChatPanel.tsx`): 높이 320px 상자 안에서만 스크롤한다. 맨 아래(여유 24px)를 볼 때는 새 메시지를 따라가고 보관 제한을 적용한다. 위를 볼 때는 화면에 보이는 첫 메시지를 기준으로 위치를 맞추며
  (`overflow-anchor: none`), 그 뒤 새 메시지가 오면 "새 메시지" 버튼을 보인다([FE-D149](decisions.md#1-확정-결정), ID가 뒤바뀌어 도착해도 실시간 수신 수 `liveCount`로 안다).
  맨 아래에서 "이전 채팅 보기"를 누르면 목록 맨 위로 이동해 과거 보기로 바꾼 뒤 조회한다([FE-D149](decisions.md#1-확정-결정) (4)). 이 버튼은 제목 줄에 있어 사라져도 목록 상자가 움직이지 않는다. 포커스가 있던 버튼이 사라지면 포커스를 목록으로 옮긴다.
- 안내·접근성: 목록은 `role="log"`·`aria-live="off"`·`tabIndex=0`이다. 연결 종료와 조회 실패는 미리 둔 `role="status"` 두 곳에 따로 알린다([FE-D151](decisions.md#1-확정-결정)·[FE-D152](decisions.md#1-확정-결정)).
  닉네임·본문은 React 텍스트로만 넣는다(CHAT-19).
- 검증([FE-D153](decisions.md#1-확정-결정)): Vitest는 `src/test/chatHarness.ts`(실제 연결 코드 + 가짜 WebSocket + 응답 시점을 정하는 조회)를 쓴다. E2E-21의 이전 기록은 `e2e/support/dbFixture.ts`의
  `insertChatHistory`(상수 SQL, `yhs-e2e` DB 전용)로 넣고, 실시간 메시지는 `e2e/chat.spec.ts` 안의 지역 함수가 STOMP SEND로 보낸다.

### 2.3 메시지 작성·삭제 (CH-FE-03 #168)

- 회원 확인([FE-D159](decisions.md#1-확정-결정)): `BroadcastDetailPage`가 `ChatPanel`을 기존 `MemberProfileProvider`로 감싼다. 로그인 상태면 이 Provider의 프로필 조회(session 범위)가 끝난 뒤 연결하고, 성공하면 로그인 연결,
  실패하면 읽기 전용 연결이다. 401 갱신은 공통 Client, 회원 불일치·정지 계정의 인증 종료는 Provider가 그대로 처리하며 chat에는 인증 처리 코드가 없다. 인증 초기화가 일시 오류로 끝났을 때도 읽기 전용으로 연결한다. 연결 방식은 방송마다 한 번만 정하고 그 뒤의 인증 변화로 다시 열지 않는다.
- 전송 함수(`chatSend.ts`): `stripContent`는 서버의 Java `String.strip()`과 같은 문자만 지운다(U+00A0·U+2007·U+202F·U+FEFF는 남는다). `contentLength`는 코드 포인트 수다. 성공 추정은 `isSentMessage`(실시간)·`findSentMessage`(조회, 기준이 없으면 찾지 않음)다.
- 작성(`useChatComposer.ts`, `ChatComposer.tsx`): 전송 한 번이 `Flight` 객체 하나이고 타이머·조회 응답은 그 객체가 현재 요청일 때만 반영한다([FE-D155](decisions.md#1-확정-결정) (6)). 기준은 `ChatLog.maxSeen`이며 삭제·보관 제한으로 작아지지 않고, 삭제 알림으로 안 더 큰 ID도 넣는다(아직 null이면 그대로 두고, 기준이 처음 생길 때 넣는다). `Flight.unsure`는 앞선 전송의 저장 여부를 모르는 재시도이며, 그동안의 개인 오류는 안내만 하고 타이머·조회를 유지한다(ID 충돌 제외).
  5초(`SEND_RESULT_WAIT_MS`) 뒤 조회에서 찾으면 그 메시지 한 건만 `addConfirmedMessage`로 넣고 커서·`historyNewest`·`liveIds`는 바꾸지 않는다. 결과를 기다리는 동안 입력창은 `readOnly`다.
  같은 ID로 다시 보내면 첫 요청의 늦은 오류와 재시도의 오류를 구분할 수 없다. 그래서 거부 안내 뒤에도 기준에 맞는 메시지가 도착하면 성공으로 본다.
  입력 영역은 인증 세대와 회원 ID를 `key`로 써서, 바뀌면 입력 내용·복구 데이터·타이머가 함께 사라진다([FE-D156](decisions.md#1-확정-결정) (3)).
- 삭제(`useChatDelete.ts`, `chatLog.ts`): REST 성공과 `MESSAGE_DELETED`가 같은 `removeMessage`를 부른다. 메시지를 넣는 모든 함수가 `deletedIds`로 거르고, 커서와 `historyNewest`는 거르기 전 응답으로 정한다([FE-D160](decisions.md#1-확정-결정)).
  실패 안내는 그 메시지가 삭제 알림으로 이미 사라졌으면 보이지 않는다.
- 로그인 링크: 화면이 `loginPath`(`app/pages/loginFlowState.ts`)로 만든 주소를 넘긴다. 돌아갈 주소의 검증은 로그인 화면의 `safeRedirect`가 한다(FE-D012).
- 한계: 성공 판정은 추정이다([FE-D155](decisions.md#1-확정-결정) (3)). 5초 안에 새 메시지가 30건을 넘으면 확인 조회(최신 30건)에서 내 메시지를 찾지 못할 수 있고, 다시 보내도 중복 저장은 없지만 결과를 모르는 상태가 이어질 수 있다.
  확인 직후 만료되면 개인 오류 큐 구독이 거부돼 읽기까지 끊긴다([FE-D159](decisions.md#1-확정-결정) (5)).

## 3. 공개 API

화면(CH-FE-02~)이 쓸 이름. 모두 `src/features/chat`.

| 이름 | 파일 | 요지 |
| --- | --- | --- |
| `fetchChatHistory`, `ChatMessage`, `ChatHistoryPage`, `ChatHistoryQuery` | `chatApi.ts` | 기록 조회와 응답 타입 |
| `ChatTopicEvent` | `chatTopic.ts` | Topic 이벤트(`CHAT_MESSAGE`·`MESSAGE_DELETED`) |
| `openChatConnection`, `ChatConnectionState`, `CHAT_CLOSE_TIMEOUT_MS` | `chatConnection.ts` | 연결 하나의 수명. 화면은 보통 Hook을 쓴다 |
| `useChatConnection`, `ChatConnectionView` | `useChatConnection.ts` | 방송 ID·인증 세대에 맞춘 연결과 상태 |
| `ChatPanel` | `ChatPanel.tsx` | 방송 상세의 채팅 패널(조회·작성·삭제). `MemberProfileProvider` 안에서 쓴다. 방송이 바뀌면 `key`로 새로 마운트해 쓴다 |
| `useChatLog`, `ChatLogView`, `HISTORY_WAIT_MS` | `useChatLog.ts` | 연결·기록 조회·보관을 묶은 패널 상태 |
| `ChatLog`, `CHAT_LOG_LIMIT` | `chatLog.ts` | 메시지 묶음과 병합·보관 순수 함수 |

## 4. 다른 모듈 의존

- 공통: API Client(`shared/api`, `obtainCsrfToken` 포함), 인증 상태(`features/auth`의 `useAuth`, 상태·세대만 읽음), 시각 검사(`shared/time`).
- FE broadcast: 시각 표시 형식 `BROADCAST_TIME_FORMAT`(`features/broadcast/broadcastDisplay.ts`), 방송 상태 타입 `BroadcastStatus`(`broadcastApi.ts`).
- FE member: 회원 확인 상태 `useMemberProfile`(`features/profile`, 화면이 `MemberProfileProvider`로 감싼다).
- Backend 계약: [chat module](../../chat/module.md) 1.4(REST), [chat stomp-protocol](../../chat/stomp-protocol.md)(STOMP).
- 외부 라이브러리: `@stomp/stompjs` 7.5.0([FE-D141](decisions.md#1-확정-결정)).

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 응답·이벤트 타입과 연결 상태(`ChatConnectionState`·`ChatConnectionView`)는 2장 As-Is·3장 공개 API이고, 채팅 메시지는 패널이 떠 있는 동안 메모리(`ChatLog`)에만 두고 저장하지 않는다.
