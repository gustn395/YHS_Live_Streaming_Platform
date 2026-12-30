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
| 재연결·heartbeat | 끊김·ERROR code는 상태로 알림([FE-D143](decisions.md#1-확정-결정)). 자동 재연결·heartbeat는 1.4 | [FE-D143](decisions.md#1-확정-결정), [FE-D164](decisions.md#1-확정-결정), [FE-D168](decisions.md#1-확정-결정) |
| Topic 메시지 | 봉투 형식 파서, 모르는 type 무시, 형식 오류 메시지 버림 | [CH-D018](../../chat/decisions.md#1-확정-결정), [FE-D144](decisions.md#1-확정-결정) |
| 개발 프록시 | `/ws/chat` 정확한 경로만 WebSocket 프록시 | [FE-D145](decisions.md#1-확정-결정) |
| 검증 | Vitest 단위 + 테스트 번들 주입 Playwright E2E 1건 | [FE-D146](decisions.md#1-확정-결정) |

### 1.2 채팅 패널 (CH-FE-02)

공개 방송 상세(`/broadcasts/:id`)에 두는 읽기 전용 화면이다. 1.1의 통신 계층을 쓰고 Backend 계약은 바꾸지 않는다. 작성·삭제는 1.3(CH-FE-03), 재연결·누락 복구는 1.4(CH-FE-04)다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 위치·구독 | 시청자 수 아래·방송 정보 위, READY·LIVE·INTERRUPTED에서 구독(ENDED는 1.4) | [FE-D147](decisions.md#1-확정-결정), [FE-D163](decisions.md#1-확정-결정) |
| 첫 조회·병합 | 구독 먼저, 연결 뒤 최신 30건. 3초 초과·실패면 기록 먼저. `messageId` 순서·중복 제거 | [FE-D148](decisions.md#1-확정-결정) |
| 이전 기록·스크롤 | 버튼 조회, 보던 위치 유지, 맨 아래일 때만 따라가기 | [FE-D149](decisions.md#1-확정-결정) |
| 보관 | 최신 500건, 과거 열람 중 초과 허용, 제거 때 커서 갱신 | [FE-D150](decisions.md#1-확정-결정) |
| 안내 | 연결 종료와 조회 실패(다시 시도) 구분. 연결 종료 뒤의 재연결 안내는 1.4 | [FE-D151](decisions.md#1-확정-결정), [FE-D164](decisions.md#1-확정-결정) |
| 표시·접근성 | 닉네임·본문·시각, 새 메시지 자동 낭독 끔 | [FE-D152](decisions.md#1-확정-결정) |
| 검증 | Vitest + 실제 Backend E2E-21 | [FE-D153](decisions.md#1-확정-결정) |

### 1.3 메시지 작성·삭제 (CH-FE-03)

1.2의 패널에 입력 영역과 삭제를 더한다. Backend 계약은 바꾸지 않는다. 실시간 방송 상태 반영·자동 재연결·RECEIPT 연동은 1.4(CH-FE-04)다.

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 전송·결과 | 한 번에 하나, 전송 전 최대 `messageId` 기준의 성공 추정, 5초 뒤 기록 1회 조회, 재시도는 같은 `clientMessageId` | [FE-D155](decisions.md#1-확정-결정) |
| 복구·폐기 | 추정 성공 뒤 1건 복원, 방송·화면·회원이 바뀌면 폐기 | [FE-D156](decisions.md#1-확정-결정) |
| 입력·오류 | 공백 제거 뒤 코드 포인트 300자, 조합 중 Enter 제외, code별 안내 | [FE-D157](decisions.md#1-확정-결정) |
| 입력 영역 | 비로그인은 로그인 안내, 로그인·LIVE·로그인 연결 활성일 때만 전송 | [FE-D158](decisions.md#1-확정-결정) |
| 로그인 연결 | 연결 전 인증 확인, 개인 오류 큐 먼저 구독, 확인 못 하면 읽기 전용 | [FE-D159](decisions.md#1-확정-결정) |
| 삭제 | 작성자·방송 소유자 버튼과 확인, 삭제 ID로 모든 유입 경로 검사, 커서는 거르기 전 응답 기준 | [FE-D160](decisions.md#1-확정-결정) |
| 검증 | Vitest + 실제 Backend E2E-22 | [FE-D161](decisions.md#1-확정-결정) |

### 1.4 방송 상태 연동·재연결·누락 복구 (CH-FE-04)

Backend 계약([chat stomp-protocol](../../chat/stomp-protocol.md) 2.2·3.1·3.3절)은 바꾸지 않는다. 구현은 2.4(Issue #172).

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 방송 상태 알림 | 값은 쓰지 않고 `useBroadcastDetail`의 `checkStatus()` 호출 신호로만 사용, 연속 알림 합침 | [FE-D162](decisions.md#1-확정-결정) |
| 종료·삭제 | ENDED면 연결하지 않고 최신 30건 1회 조회, 삭제 알림은 즉시 확정 | [FE-D163](decisions.md#1-확정-결정) |
| 채팅 재연결 | 1~30초 간격, 연속 10회 실패·권한 거부면 멈추고 "다시 연결", 숨은 탭·오프라인은 보류 | [FE-D164](decisions.md#1-확정-결정) |
| 인증 | 시도마다 회원 확인, 인증 세대가 바뀌면 새 신분으로 연결 | [FE-D165](decisions.md#1-확정-결정) |
| 보내던 메시지 | 자동 재전송 없음, 복구 뒤 결과 확인, 같은 `clientMessageId`로 재시도 | [FE-D166](decisions.md#1-확정-결정) |
| 구독 확인·복구 | RECEIPT 뒤 `after` 조회, 확인한 구간만 삭제 판정, 한도를 넘으면 최신 30건으로 재구성 | [FE-D167](decisions.md#1-확정-결정) |
| heartbeat | 송수신 10초, Web Worker | [FE-D168](decisions.md#1-확정-결정) |
| 검증 | Vitest + 실제 Backend E2E-23 | [FE-D169](decisions.md#1-확정-결정) |

### 1.5 채팅 접속자 수·연결 제한 대응 (CH-FE-08)

Backend 계약([chat module](../../chat/module.md) 1.4절, [chat stomp-protocol](../../chat/stomp-protocol.md) 2.2·4장)은 바꾸지 않는다. 구현은 2.5(Issue #184).

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 접속자 수 표시 | 채팅 패널 제목 옆, live region 밖 | [FE-D170](decisions.md#1-확정-결정) |
| 접속자 수 조회 | Chat 전용 Hook, 응답이 끝난 뒤 10초, STOMP 연결과 무관, 숨은 탭에서는 예약하지 않음 | [FE-D171](decisions.md#1-확정-결정) |
| 값을 모를 때 | 마지막 정상 값 유지, 이력이 없으면 확인 불가, 404·ENDED는 숨김 | [FE-D172](decisions.md#1-확정-결정) |
| IP 연결 제한 안내 | 재연결 정책 유지, CONNECTED 전의 원인 불명 끊김으로 멈췄을 때만 안내 추가 | [FE-D173](decisions.md#1-확정-결정) |
| 구독 제한 ERROR | 일반 실패로 재연결, 같은 code의 개인 전송 오류는 연결 유지 | [FE-D174](decisions.md#1-확정-결정) |
| 검증 | Vitest + E2E-23 확장 + heartbeat 단절 실측 | [FE-D175](decisions.md#1-확정-결정) |

### 1.6 Chat 통합 E2E (CH-FE-05)

제품 코드와 Backend 계약은 바꾸지 않는다. 기존 E2E-22·23을 확장한다(구현은 2.6, Issue #209). 실제 기기 연결은 [CH-D068](../../chat/decisions.md#1-확정-결정).

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| E2E 구성 | 새 E2E·새 로그인 없음, 기존 검증 유지, 모바일은 비로그인 context의 기기 에뮬레이션 | [FE-D192](decisions.md#1-확정-결정) |
| 방송 중단·종료 | 이미 시작한 방송을 도메인 전이와 같은 열 규칙의 SQL Fixture로 INTERRUPTED → ENDED, 화면은 상태 polling으로 반영 | [FE-D193](decisions.md#1-확정-결정) |
| 도배 방지 | 같은 회원의 테스트용 STOMP 연결로 긴 창 소진 뒤 제품 화면 전송 거부 | [FE-D194](decisions.md#1-확정-결정) |

도배 방지의 시간 경계([FE-D194](decisions.md#1-확정-결정) (3), 기본값 짧은 창 1초 2회·긴 창 10초 10회 기준):

1. 같은 회원의 직전 전송 뒤 10.5초가 지난 뒤 시작해, 긴 창에 이번 소진 전송만 남게 한다.
2. 테스트용 연결은 개인 오류 큐와 Topic을 구독하고 Topic 구독의 RECEIPT를 받은 뒤 보낸다. 한 건씩 결과(Topic의 자기 메시지 = 저장·차감, 개인 오류 = 거부, 5초 무응답)를 확인한 뒤 다음을 보내고, 2건마다 1.1초를 쉬어 짧은 창에 닿지 않게 한다. 성공·실패와 관계없이 DISCONNECT 뒤 소켓을 닫는다.
3. 결과가 저장 10건 뒤 `COMMON_TOO_MANY_REQUESTS` 거부 1건이 아니면 긴 창 차감과 다르므로 판정 불가로 실패한다([CH-D026](../../chat/decisions.md#1-확정-결정) (2): 모든 전송이 유효·LIVE·서로 다른 `clientMessageId`라 통과한 요청은 모두 저장·차감된다). 저장은 기록 조회로 대조한다.
4. 첫 소진 전송부터 제품 화면이 제한 오류를 받기까지 9초를 넘으면 첫 기록이 창에서 빠질 수 있으므로 판정 불가로 실패한다.

### 1.7 후원 메시지 표시 (CH-FE-06)

Backend 계약([chat module](../../chat/module.md) 1.6)은 바꾸지 않는다. 구현은 2.7(Issue #263).

| 구성 | 설계 | 근거 |
| --- | --- | --- |
| 표시 | 채팅 목록 안의 강조된 줄. 메시지 처리는 TEXT와 같고 줄의 표시만 나눔 | [FE-D231](decisions.md#1-확정-결정) |
| 삭제 버튼 | 방송 소유자에게만. 후원자 본인은 화면에서 지울 수 없음(한계) | [FE-D232](decisions.md#1-확정-결정) |
| 삭제 확인 | 후원 전용 문구 | [FE-D233](decisions.md#1-확정-결정) |
| 검증 | Vitest + E2E-22 확장 | [FE-D234](decisions.md#1-확정-결정) |

## 2. As-Is

### 2.1 통신 기반 (CH-FE-01 #154)

아래 통신 계층은 2.2의 채팅 패널이 쓴다.

- 기록 조회(`src/features/chat/chatApi.ts`): `fetchChatHistory(client, broadcastId, query?, signal?)`가 `GET /api/v1/broadcasts/{id}/chats`를
  인증 범위 `none`으로 부른다(쿼리 `before`·`after`·`from`·`size`는 준 것만). 응답 파서는 `items` 배열, 항목마다 `messageId` 양의 정수, `senderId`는 TEXT면 양의 정수·DONATION이면 `null`([CH-D077](../../chat/decisions.md#1-확정-결정), 필드가 없으면 형식 오류), `broadcastId`가 요청 방송과 같음,
  `messageType` `TEXT`·`DONATION`, `senderNickname` 문자열, `content` 문자열(DONATION은 `null`도 가능), `donationAmount`는 DONATION이면 양의 정수·TEXT면 `null`(필드가 없어도 `null`로 읽음, [chat module](../../chat/module.md) 1.6), `createdAt` ISO-8601 UTC, `hasNext` boolean, `nextCursor`는 `hasNext`면 양의 정수·아니면 `null`인지 확인하고,
  어긋나면 공통 오류 `invalid-response`로 던진다. 항목 파서 `parseChatMessage`는 Topic 메시지와 같이 쓴다.
- CSRF 토큰(`src/shared/api/apiClient.ts`, [FE-D140](../decisions.md#1-확정-결정)): `ApiClient.obtainCsrfToken(signal?)`가 상태 변경 요청과 같은 토큰 획득기(쿠키를 매번 다시 읽고,
  없으면 `/csrf` 단일 요청)를 쓴다. 토큰을 따로 저장하지 않는다.
- Topic 봉투(`chatTopic.ts`): `parseTopicEvent(body, broadcastId)`는 `CHAT_MESSAGE`(항목 파서)·`MESSAGE_DELETED`(`broadcastId`·`messageId`)와, 값 없이 종류만 있는 `BROADCAST_STATUS_CHANGED`·`BROADCAST_DELETED`만 돌려준다.
  JSON 파싱 실패, 객체가 아닌 본문, 모르는 `type`, 형식 오류, 다른 방송의 이벤트는 `null`로 버린다([FE-D144](decisions.md#1-확정-결정)).
- 연결(`chatConnection.ts`): `openChatConnection({ client, broadcastId, onEvent, onStateChange, onSendError? })`가 연결 하나를 만든다. 순서는 `connecting` 알림 →
  `obtainCsrfToken`(실패하면 소켓을 만들지 않고 `ended`·`csrf-unavailable`) → `@stomp/stompjs` `Client`(현재 출처의 `ws:`/`wss:` + `/ws/chat`,
  CONNECT 헤더 `X-XSRF-TOKEN`, `reconnectDelay` 0, 연결 제한 10초, heartbeat 송수신 10초·Web Worker) → CONNECTED 뒤 (`onSendError`를 준 로그인 연결이면 `/user/queue/errors`를 먼저) `/topic/chat/{broadcastId}` 구독(연결마다 새 구독 ID와 `receipt`) → 그 RECEIPT를 받으면 `connected`(5초 안에 없으면 `ended`).
  ERROR 프레임은 `ended`·`server-error`와 `message` 헤더의 code(없으면 `null`), 그 밖의 소켓 종료는 CONNECTED를 받기 전이면 `ended`·`connect-failed`, 받은 뒤면 `ended`·`connection-lost`이며 다시 연결하지 않는다. 연결마다 처음 알린 종료 원인만 남으므로 ERROR 뒤의 소켓 종료가 원인을 바꾸지 않는다([FE-D143](decisions.md#1-확정-결정), [FE-D173](decisions.md#1-확정-결정)).
  `close()`는 멱등이다. 토큰 대기 중이면 요청을 중단하고 소켓을 만들지 않으며, 구독 중이면 UNSUBSCRIBE → DISCONNECT(receipt) → RECEIPT 뒤 소켓 종료 순서로 닫는다.
  RECEIPT가 `CHAT_CLOSE_TIMEOUT_MS`(3초) 안에 오지 않으면 라이브러리의 `deactivate({ force: true })`로 소켓을 버린다. 닫은 뒤의 콜백·메시지·상태는 알리지 않는다
  ([FE-D142](decisions.md#1-확정-결정)).
- Hook(`useChatConnection.ts`): 방송 화면 하나의 연결과 재연결을 맡는다(2.4).
- 개발 프록시(`frontend/vite.config.ts`, [FE-D145](decisions.md#1-확정-결정)): `'^/ws/chat$'` 키(정규식)로 정확한 경로만 `ws: true`, 대상은 `FRONTEND_API_PROXY_TARGET`
  (없으면 `http://localhost:8080`), Origin은 바꾸지 않는다. preview 서버는 `server.proxy`를 그대로 쓴다.
- 검증([FE-D146](decisions.md#1-확정-결정)): Vitest는 `src/test/fakeStompSocket.ts`(브라우저처럼 동작하는 가짜 WebSocket, 닫기 시작한 소켓은 열리지 않음)를 전역 `WebSocket`으로 바꿔
  프레임을 확인한다. E2E-20(`frontend/e2e/chat.spec.ts`)은 `e2e/support/chatClientBundle.ts`가 Vite build API로 `e2e/support/chatClientEntry.ts`를 IIFE로 묶어
  OS 임시 폴더에 두고(실행당 1회, 끝나면 삭제) 페이지에 주입한다. 진입 파일은 `createApiClient`·`openChatConnection`만 쓰며, e2e에서 앱 소스를 import하는
  유일한 파일이다(ESLint 한 파일 예외, CH-FE-01 Phase 3 Q1=a). 판정 근거와 한계는 [test-spec](test-spec.md) FE-T104·E2E-20. Vite 프록시는 키와 맞지 않는 경로의 WebSocket Upgrade에 답하지 않고 연결을 그대로 둔다(Backend로 넘기지 않음, Vite 동작. 개발·preview 서버에만 해당하고 실기기·운영 경로는 Caddy).

### 2.2 채팅 패널 (CH-FE-02 #158)

- 화면 연결(`src/app/pages/BroadcastDetailPage.tsx`): 시청자 수와 방송 정보 사이에 `ChatPanel`을 둔다. 방송 ID가 바뀌면 상세 영역과 함께 새로 마운트되고, 상세 갱신·상태 변화에는
  연결을 유지하며(ENDED는 2.4), 404면 사라지면서 연결을 정리한다([FE-D147](decisions.md#1-확정-결정)).
- 메시지 묶음(`chatLog.ts`, 순수 함수): `messages`(`messageId` 오름차순), `cursor`(다음 이전 기록 조회의 `before`, `null`이면 더 없음), `historyNewest`(최신 조회로 받은 가장 새로운 ID), `receivedUpTo`(복구를 마친 연결이 끝날 때까지 본 가장 큰 ID)를 둔다.
  커서는 화면의 가장 오래된 메시지가 아니라 REST 응답에서 온다. 늦게 전파된 작은 ID가 맨 앞에 있어도 그 사이 기록을 건너뛰지 않는다.
  - 병합은 이미 있는 메시지를 우선한다. 최신 페이지의 `nextCursor`가 `historyNewest`보다 크면 이어짐을 보장할 수 없으므로 먼저 받은 기록을 내리고 커서를 새 페이지 값으로 바꾼다
    ([FE-D148](decisions.md#1-확정-결정) (6)). 다만 `receivedUpTo`에는 닿으면 기록은 두고 커서만 바꾼다([FE-D224](decisions.md#1-확정-결정)). 새 페이지보다 새로운 메시지(2.3의 확인 조회로 넣은 것)와 실시간으로 받은 메시지는 남긴다(실시간은 ID 크기와 관계없이, `liveIds`로 구분, 기록과 실시간 양쪽에서 받은 것 포함). 보관 제한으로 지운 메시지는 `liveIds`에서도 지운다.
  - 이전 기록 응답은 요청 때의 커서가 지금 커서와 같을 때만 합친다(조회 중 보관 제한·교체로 커서가 바뀌면 버린다).
  - 보관 제한(`trimChatLog`, 500건)은 오래된 것부터 지우고 커서를 남은 가장 오래된 ID로 바꾼다([FE-D150](decisions.md#1-확정-결정)).
    단, 커서보다 오래된 실시간 메시지(늦은 전파)가 남았으면 기존 커서를 지킨다([FE-D150](decisions.md#1-확정-결정) (4)).
- 후원 메시지는 TEXT와 같은 함수로 합친다. 표시와 삭제는 2.7이다([FE-D231](decisions.md#1-확정-결정) (4)).
- 조회 순서(`useChatLog.ts`): 연결 중이면 3초(`HISTORY_WAIT_MS`) 타이머만 둔다. `connected`가 되면 타이머와 진행 중이던 최신 조회를 취소하고 새로 조회한다(2.4). 조회를 시작하기 전에 연결이 실패하면 바로 조회한다.
  요청은 최신(복구 포함)·이전 기록마다 하나이고, 응답 때 그 요청의 `AbortController`가 아직 현재 요청인지 확인해 취소·교체된 요청의 늦은 응답과 실패를 버린다([FE-D148](decisions.md#1-확정-결정) (7)).
  `MESSAGE_DELETED`는 2.3의 삭제 처리로 넘긴다.
- 패널(`ChatPanel.tsx`): 높이 320px 상자 안에서만 스크롤한다. 맨 아래(여유 24px)를 볼 때는 새 메시지를 따라가고 보관 제한을 적용한다. 위를 볼 때는 화면에 보이는 첫 메시지를 기준으로 위치를 맞추며
  (`overflow-anchor: none`), 그 뒤 새 메시지가 오면 "새 메시지" 버튼을 보인다([FE-D149](decisions.md#1-확정-결정), ID가 뒤바뀌어 도착해도 실시간 수신 수 `liveCount`로 안다).
  맨 아래에서 "이전 채팅 보기"를 누르면 목록 맨 위로 이동해 과거 보기로 바꾼 뒤 조회한다([FE-D149](decisions.md#1-확정-결정) (4)). 이 버튼은 제목 줄에 있어 사라져도 목록 상자가 움직이지 않는다. 포커스가 있던 버튼이 사라지면 포커스를 목록으로 옮긴다.
- 안내·접근성: 목록은 `role="log"`·`aria-live="off"`·`tabIndex=0`이다. 연결 상태와 조회 실패는 미리 둔 `role="status"` 두 곳에 따로 알린다([FE-D151](decisions.md#1-확정-결정)·[FE-D152](decisions.md#1-확정-결정)).
  닉네임·본문은 React 텍스트로만 넣는다(CHAT-19).
- 검증([FE-D153](decisions.md#1-확정-결정)): Vitest는 `src/test/chatHarness.ts`(실제 연결 코드 + 가짜 WebSocket + 응답 시점을 정하는 조회)를 쓴다. E2E-21의 이전 기록은 `e2e/support/dbFixture.ts`의
  `insertChatHistory`(상수 SQL, `yhs-e2e` DB 전용)로 넣고, 실시간 메시지는 `e2e/chat.spec.ts` 안의 지역 함수가 STOMP SEND로 보낸다.

### 2.3 메시지 작성·삭제 (CH-FE-03 #168)

- 회원 확인([FE-D159](decisions.md#1-확정-결정)): `BroadcastDetailPage`가 `ChatPanel`을 기존 `MemberProfileProvider`로 감싼다. 로그인 상태면 이 Provider의 프로필 조회(session 범위)가 끝난 뒤 연결하고, 성공하면 로그인 연결,
  실패하면 읽기 전용 연결이다. 401 갱신은 공통 Client, 회원 불일치·정지 계정의 인증 종료는 Provider가 그대로 처리하며 chat에는 인증 처리 코드가 없다. 인증 초기화가 일시 오류로 끝났을 때도 읽기 전용으로 연결한다. 재연결 때의 재확인은 2.4다.
- 전송 함수(`chatSend.ts`): `stripContent`는 서버의 Java `String.strip()`과 같은 문자만 지운다(U+00A0·U+2007·U+202F·U+FEFF는 남는다). `contentLength`는 코드 포인트 수다. 성공 추정은 `isSentMessage`(실시간)·`findSentMessage`(조회, 기준이 없으면 찾지 않음)이고 TEXT만 본다([FE-D223](decisions.md#1-확정-결정) (3)).
- 작성(`useChatComposer.ts`, `ChatComposer.tsx`): 전송 한 번이 `Flight` 객체 하나이고 타이머·조회 응답은 그 객체가 현재 요청일 때만 반영한다([FE-D155](decisions.md#1-확정-결정) (6)). 기준은 `ChatLog.maxSeen`이며 삭제·보관 제한으로 작아지지 않고, 삭제 알림으로 안 더 큰 ID도 넣는다(아직 null이면 그대로 두고, 기준이 처음 생길 때 넣는다). `Flight.unsure`는 앞선 전송의 저장 여부를 모르는 재시도이며, 그동안의 개인 오류는 안내만 하고 타이머·조회를 유지한다(ID 충돌 제외).
  5초(`SEND_RESULT_WAIT_MS`) 뒤 조회에서 찾으면 그 메시지 한 건만 `addConfirmedMessage`로 넣고 커서·`historyNewest`·`liveIds`는 바꾸지 않는다. 결과를 기다리는 동안 입력창은 `readOnly`다.
  같은 ID로 다시 보내면 첫 요청의 늦은 오류와 재시도의 오류를 구분할 수 없다. 그래서 거부 안내 뒤에도 기준에 맞는 메시지가 도착하면 성공으로 본다.
  입력 영역은 인증 세대와 회원 ID를 `key`로 써서, 바뀌면 입력 내용·복구 데이터·타이머가 함께 사라진다([FE-D156](decisions.md#1-확정-결정) (3)).
- 삭제(`useChatDelete.ts`, `chatLog.ts`): REST 성공과 `MESSAGE_DELETED`가 같은 `removeMessage`를 부른다. 메시지를 넣는 모든 함수가 `deletedIds`로 거르고, 커서와 `historyNewest`는 거르기 전 응답으로 정한다([FE-D160](decisions.md#1-확정-결정)).
  실패 안내는 그 메시지가 삭제 알림으로 이미 사라졌으면 보이지 않는다.
- 로그인 링크: 화면이 `loginPath`(`app/pages/loginFlowState.ts`)로 만든 주소를 넘긴다. 돌아갈 주소의 검증은 로그인 화면의 `safeRedirect`가 한다(FE-D012).
- 한계: 성공 판정은 추정이다([FE-D155](decisions.md#1-확정-결정) (3)). 5초 안에 새 메시지가 30건을 넘으면 확인 조회(최신 30건)에서 내 메시지를 찾지 못할 수 있고, 다시 보내도 중복 저장은 없지만 결과를 모르는 상태가 이어질 수 있다.
  확인 직후 만료되면 개인 오류 큐 구독이 거부돼 읽기까지 끊긴다([FE-D159](decisions.md#1-확정-결정) (5)).

### 2.4 방송 상태 연동·재연결·누락 복구 (CH-FE-04 #172)

- 시도 순서(`chatReconnect.ts`, React 없음): `createReconnector`가 시도·대기·보류·중단과 실패 횟수만 정한다. 타이머는 하나이고(재시도 대기 또는 30초 유지 확인), 끝난 시도가 늦게 부른 결과는 버린다([FE-D164](decisions.md#1-확정-결정)).
- 연결 Hook(`useChatConnection.ts`): 방송·인증 세대·ENDED 여부가 바뀌거나 화면을 떠나면 시도·타이머·연결을 함께 정리하고, 남아 있어야 하면 새 신분으로 처음부터 연결한다. 시도마다 `MemberProfileProvider`의 `retry()`로 회원을 확인한 뒤 연다.
  첫 시도는 그 Provider가 이번 진입에서 한 확인을 그대로 쓴다(Provider는 방송마다 새로 마운트되고 다른 세대의 결과를 주지 않는다). 회원 확인이 실패한 읽기 전용 연결에서도 "채팅 다시 연결"로 다시 확인한다([FE-D165](decisions.md#1-확정-결정)).
- 연결 제한: CONNECTED 10초와 heartbeat 단절은 `@stomp/stompjs`(`connectionTimeout`, `discardWebsocketOnCommFailure`)가, RECEIPT 5초는 `chatConnection.ts`가 잰다. 라이브러리가 소켓을 버리면 그 소켓의 늦은 프레임은 오지 않는다.
- 복구(`chatRecovery.ts`, `useChatLog.ts`, [FE-D167](decisions.md#1-확정-결정)): RECEIPT를 받은 연결마다 화면의 가장 오래된 메시지를 포함하도록 `after`를 잡아 100건씩 조회한다. 기록을 받은 적이 없거나 화면이 비었으면 최신 30건이다.
  삭제 판정(`applyRecoveredPage`)은 복구를 시작할 때 있던 메시지 중 응답이 확인한 구간에 있는 것만 본다. 복구 중에 보관 제한으로 목록에서 내려간 메시지도 이 판정으로 삭제된 것이면 삭제 ID에 넣는다. 10페이지나 전체 15초를 넘으면 최신 30건으로 다시 구성한다(`rebuildFromLatest`).
  복구는 이전 기록 커서를 바꾸지 않고(재구성은 새 페이지 값), 이전 기록 조회는 커서와 맨 앞만 바꾼다. 구독 확인 전에 시작한 이전 기록 조회는 그 사이의 삭제를 모를 수 있어 같은 커서로 다시 시작한다.
- `connected`(구독 확인)와 `synced`(그 연결의 복구가 끝나거나 멈춤)는 다르다. 입력 영역은 둘 다일 때만 보낸다.
- 보내던 메시지(`useChatComposer.ts`, [FE-D166](decisions.md#1-확정-결정)): 끊기면 타이머와 확인 조회를 멈추고(`Flight.interrupted`), 복구·재구성·ENDED의 마지막 조회가 받은 페이지에서 찾는다. 복구가 실패하거나 재연결이 멈췄을 때만 따로 한 번 조회한다. 인증·방송 변경, 방송 삭제, 화면 이탈이면 입력 영역이 사라져 결과를 반영하지 않는다.
- 방송 상태: 상태 알림과 권한 거부는 0~1초 안에 한 번의 `checkStatus()`로 합친다. 진행 중이던 상세 조회가 실패해도 후속 조회를 한 번 한다(`keepOnFailure`, [FE-D162](decisions.md#1-확정-결정)). `BROADCAST_DELETED`는 바로 `useBroadcastDetail`의 `confirmDeleted()`를 부른다. ENDED로 바뀌면 연결을 닫고 0~1초 뒤 최신 30건을 한 번 합치며, 처음부터 ENDED면 연결하지 않고 기록만 조회한다. 복구를 마친 연결이 끝나면 `endLiveSession`이 그때까지 본 위치(`receivedUpTo`)를 남긴다. 마지막 페이지가 거기에 닿으면 보던 기록을 내리지 않지만, 조회로 확인한 위치에 닿지 않으면 커서는 새 페이지부터 다시 시작한다([FE-D163](decisions.md#1-확정-결정), [FE-D224](decisions.md#1-확정-결정)).
- 안내: 재연결 중·중단만 알리고 대기 시간과 횟수는 보이지 않는다([FE-D164](decisions.md#1-확정-결정) (5)).
- 한계: CONNECTED 전에 실패한 시도의 라이브러리 내부 타이머는 최대 10초 남지만 이미 버린 연결에만 작용한다.

### 2.5 채팅 접속자 수·연결 제한 대응 (CH-FE-08 #184)

- 조회(`chatApi.ts`): `fetchChatConnectionCount(client, broadcastId, signal?)`가 `GET /api/v1/broadcasts/{id}/chats/connections`를 인증 범위 `none`으로 부른다. `broadcastId`가 요청과 다르거나 `connectionCount`가 `null`도 0 이상의 정수도 아니면 `invalid-response`다.
- Hook(`useChatConnectionCount.ts`, [FE-D171](decisions.md#1-확정-결정)·[FE-D172](decisions.md#1-확정-결정)): 다음 조회 타이머는 하나이고 앞 요청이 끝난 뒤에만 예약한다. 채팅 연결 상태를 받지 않으며 결과를 다른 상태에 알리지 않는다. 마지막 정상 값을 방송 ID와 함께 두어 방송이 바뀌면 쓰지 않는다.
  방송 없음 404는 `features/broadcast`의 `isBroadcastNotFound`로 판정하고, code 없는 404는 일반 실패다.
- 표시(`ChatConnectionCount.tsx`, [FE-D170](decisions.md#1-확정-결정)): Hook을 이 컴포넌트가 직접 써서 값이 바뀌어도 `ChatPanel`과 메시지 목록을 다시 그리지 않는다. 시청자 수(`useViewerCount`)와 다르게 실패해도 마지막 값을 유지한다.
- 멈춤 안내([FE-D173](decisions.md#1-확정-결정)): `ChatConnectionView`의 `stopped`에 `connectFailed`이 있다. 마지막 시도가 `connect-failed`로 끝났을 때만 `true`이고, 패널이 같은 안내 영역의 멈춤 문구 뒤에 가능한 원인을 더한다. 값이 `stopped` 상태에만 있어 새 시도나 연결 성공 뒤에 남지 않는다.
- 구독 제한([FE-D174](decisions.md#1-확정-결정)): STOMP ERROR `COMMON_TOO_MANY_REQUESTS`는 별도 처리 없이 일반 실패로 세고, 개인 오류 큐의 같은 code는 전송 안내로만 쓴다.
- heartbeat: 실제 서버와 양방향 10초로 협상한다(E2E-23). 한 방향이 멈췄을 때의 감지는 방향별 1회 실측했고 CI가 계속 확인하지는 않는다([FE-D175](decisions.md#1-확정-결정), [regression-log](regression-log.md)).

### 2.6 Chat 통합 E2E (CH-FE-05 #209)

- `e2e/chat.spec.ts`: `exhaustSendLimit`(1.6절 시간 경계의 2~3)와 `historyContents`(기록 조회 최대 100건)를 더했다. E2E-22는 비로그인 모바일 context(`devices['Pixel 7']`)로 작성·삭제 수신, 공백 없는 300자 본문의 패널·목록 가로 넘침 0, 전송 제한, 모바일 스크롤과 새 메시지 버튼을 본다. E2E-23은 끝에서 INTERRUPTED(입력 막힘, 연결·기록 유지)와 ENDED(연결 정리, 접속자 수 숨김, 새로고침 뒤 REST 기록만)를 본다.
- 같은 페이지에서 따로 연 STOMP 소켓(`sendChat`·`exhaustSendLimit`)이 프레임 기록기의 마지막 소켓을 바꾸므로, 연결 유지 판정은 제품 화면의 소켓을 미리 잡아 둔다.
- `e2e/support/dbFixture.ts`: `advanceBroadcastState`를 더했다. LIVE → INTERRUPTED(중단 시각, 마감 = 중단 + 180초)와 INTERRUPTED → ENDED(종료 시각, 중단·마감 유지)만 허용하고, 활성 세션·시작 시각·세션 이력은 그대로 둔다(Broadcast `interrupt`·`end`). 출발 상태·행 수·사후 확인이 틀리면 예외로 한 트랜잭션 전체를 롤백한다. 기존 `applyBroadcastState`의 동작·계약은 그대로다.
- 한계: 실제 상태 알림 수신, 타이머 취소·늦은 콜백 무효화는 E2E로 확인하지 않는다(Vitest가 근거, [FE-D193](decisions.md#1-확정-결정)). 모바일은 Chromium 에뮬레이션이다.

### 2.7 후원 메시지 표시 (CH-FE-06 #263)

- 메시지 묶음(`chatLog.ts`): 유형으로 거르는 코드가 없다. 병합·중복 제거·보관 건수·`liveCount`("새 메시지" 버튼)·복구·삭제 ID가 TEXT와 같다. 그래서 후원 메시지만 있는 화면도 재연결하면 가장 오래된 후원 메시지부터 `after`로 복구한다([FE-D231](decisions.md#1-확정-결정) (4)).
- 한 줄 표시(`ChatMessageBody.tsx`): 라이브 채팅과 [Chat Replay](../recording/module.md#2-as-is)가 함께 쓰고, DONATION이면 `DonationBody`를 그린다. "후원"·닉네임·금액·메시지 순서이고 메시지가 null이면 요소를 만들지 않는다. 닉네임과 메시지는 `<bdi>`로 격리한다. TEXT 줄의 요소와 스타일은 그대로다([FE-D231](decisions.md#1-확정-결정) (2)·(5)).
  금액 형식은 `CHAT_TEXT.donationAmount`(`toLocaleString('ko-KR')` + "원")다. 배경과 왼쪽 테두리는 기존 색상 토큰을 쓴다.
- 삭제 버튼: 조건식은 TEXT와 하나다. DONATION은 `senderId`가 null이라 방송 소유자만 조건을 만족한다. 후원자 본인은 서버 권한이 있어도 화면에서 지울 수 없다([FE-D232](decisions.md#1-확정-결정) (2)). 버튼 이름(`○○의 후원 메시지 삭제`)과 확인 문구만 유형으로 나눈다([FE-D233](decisions.md#1-확정-결정)).
- 검증([FE-D234](decisions.md#1-확정-결정)): E2E-22가 화면을 열기 전에 `insertDonationMessage`(`e2e/support/dbFixture.ts`)로 시청자의 후원 메시지 2건(공백 없는 300자, 메시지 없음)을 넣는다. 이 함수는 `chat_messages`에만 INSERT하고, 후원 ID는 Donation 발급 값과 겹치지 않게 9×10^18부터 이미 있는 값의 다음을 쓴다.
- 한계: Fixture는 실시간 전파를 만들지 않는다. 실시간 표시는 Vitest가, 실제 후원부터의 전파는 DN-FE-04가 확인한다.

## 3. 공개 API

화면(CH-FE-02~)이 쓸 이름. 모두 `src/features/chat`.

| 이름 | 파일 | 요지 |
| --- | --- | --- |
| `fetchChatHistory`, `ChatMessage`, `ChatHistoryPage`, `ChatHistoryQuery` | `chatApi.ts` | 기록 조회와 응답 타입 |
| `fetchChatConnectionCount` | `chatApi.ts` | 채팅 접속자 수 조회(`null`은 집계 불가) |
| `ChatTopicEvent` | `chatTopic.ts` | Topic 이벤트(메시지·삭제·방송 상태·방송 삭제) |
| `openChatConnection`, `ChatConnectionState`, `CHAT_CLOSE_TIMEOUT_MS` | `chatConnection.ts` | 연결 하나의 수명. 화면은 보통 Hook을 쓴다 |
| `useChatConnection`, `ChatConnectionView` | `useChatConnection.ts` | 방송 ID·인증 세대에 맞춘 연결·재연결과 상태 |
| `ChatPanel` | `ChatPanel.tsx` | 방송 상세의 채팅 패널(조회·작성·삭제·재연결). `onStatusSignal`·`onBroadcastDeleted`로 화면에 알린다. `MemberProfileProvider` 안에서 쓴다. 방송이 바뀌면 `key`로 새로 마운트해 쓴다 |
| `ChatReplayPanel`, `ChatReplayHandle` | `ChatReplayPanel.tsx` | 다시보기의 채팅. 화면이 위치 변환(`axis`)을 넘기고 `follow`로 재생 위치를 알린다. 설계와 규칙은 [recording module 2.2절](../recording/module.md#2-as-is) |
| `useChatLog`, `ChatLogView`, `HISTORY_WAIT_MS` | `useChatLog.ts` | 연결·기록 조회·보관을 묶은 패널 상태 |
| `ChatLog`, `CHAT_LOG_LIMIT` | `chatLog.ts` | 메시지 묶음과 병합·보관 순수 함수 |

## 4. 다른 모듈 의존

- 공통: API Client(`shared/api`, `obtainCsrfToken` 포함), 인증 상태(`features/auth`의 `useAuth`, 상태·세대만 읽음), 시각 검사(`shared/time`).
- FE broadcast: 시각 표시 형식 `BROADCAST_TIME_FORMAT`(`features/broadcast/broadcastDisplay.ts`), 방송 상태 타입 `BroadcastStatus`와 방송 없음 판정 `isBroadcastNotFound`(`broadcastApi.ts`).
- FE member: 회원 확인 상태 `useMemberProfile`(`features/profile`, 화면이 `MemberProfileProvider`로 감싼다).
- Backend 계약: [chat module](../../chat/module.md) 1.4(REST), [chat stomp-protocol](../../chat/stomp-protocol.md)(STOMP).
- 외부 라이브러리: `@stomp/stompjs` 7.5.0([FE-D141](decisions.md#1-확정-결정)).

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 응답·이벤트 타입과 연결 상태(`ChatConnectionState`·`ChatConnectionView`)는 2장 As-Is·3장 공개 API이고, 채팅 메시지는 패널이 떠 있는 동안 메모리(`ChatLog`)에만 두고 저장하지 않는다.
