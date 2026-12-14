# frontend/chat — test-spec

FE chat 모듈 화면의 요구사항·합격 기준(`FE-T###`) 원본이다. 공통 요구사항·E2E 실행 절차·FE 전체 집계는 [공통 test-spec.md](../test-spec.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. 요구사항과 합격 기준

CH-W00(Issue #136)에서 원문 요구 추적에 필요한 행만 먼저 만들었다([FE-D137](../decisions.md#1-확정-결정) (2)). 합격 기준은 원문 요구 수준이며, 각 CH-FE 작업이 화면 결정과 함께
구체화하고 "테스트" 칸(`frontend/src/` 기준 테스트 파일 또는 E2E 기록)을 더한다. 원문 추적은 [chat test-spec](../../chat/test-spec.md)의 CH-T가 링크한다.
FE-T104·E2E-20은 CH-FE-01(Issue #154)에서 구현했다. 나머지 행은 구현 전이라 미실행이다. 실행 결과는 [regression-log](regression-log.md).

| ID | 요구사항 | 합격 기준 | 원문 | 담당 | 테스트 |
| --- | --- | --- | --- | --- | --- |
| FE-T104 | 연결 기반 | 기존 공통 REST Client로 기록 조회를 호출하고 응답 형식 오류는 공통 오류(invalid-response)로 처리한다. STOMP 연결은 새 연결마다 공통 Client로 CSRF 토큰을 얻어 CONNECT에 싣고, 획득에 실패하면 연결을 시작하지 않는다([FE-D140](../decisions.md#1-확정-결정)). 연결 하나는 방송 하나를 구독하고 방송 전환·화면 이탈 때 UNSUBSCRIBE → DISCONNECT → close로 정리하며, 인증 세대가 바뀌면 닫는다. 정리는 멱등이고 종료 뒤 늦은 콜백·메시지는 무시하며, 연결 수립 도중의 이탈·인증 변경에도 정리된다([FE-D142](decisions.md#1-확정-결정)). 자동 재연결은 없고 끊김·ERROR code는 상태로 알린다([FE-D143](decisions.md#1-확정-결정)). 모르는 type은 무시하고, 아는 type의 data 형식 오류·JSON 파싱 실패는 그 메시지만 버리고 연결을 유지한다([FE-D144](decisions.md#1-확정-결정)). 개발·preview 서버에서 경로가 정확히 `/ws/chat`인 요청만 Backend로 WebSocket 연결된다([FE-D145](decisions.md#1-확정-결정)). 실제 브라우저에서 이번 클라이언트로 비로그인·로그인 연결의 HTTP Upgrade, STOMP CONNECT, SUBSCRIBE가 각각 성공한다([FE-D146](decisions.md#1-확정-결정)) | C-02, CH-FE-01 완료 기준 | CH-FE-01 | `features/chat/chatApi.test.ts`·`chatTopic.test.ts`·`chatConnection.test.ts`·`useChatConnection.test.tsx`, `shared/api/apiClient.csrf.test.ts`(토큰 획득), E2E-20 |
| FE-T105 | 채팅 읽기·기록 | 비로그인 사용자도 방송 화면에서 채팅을 읽는다. 실시간 메시지를 표시하고 이전 기록을 커서로 더 불러오며, 같은 메시지 ID는 한 번만 표시한다. 메시지 본문은 HTML로 해석하지 않고 안전하게 출력한다 | C-02, C-04, C-05, CHAT-19 | CH-FE-02 | — |
| FE-T106 | 작성·삭제·오류 | 로그인 회원이 메시지를 입력·전송하고 300자를 넘으면 보내지 않는다. 전송마다 clientMessageId를 만들고 재시도에 같은 값을 쓴다. 전송 제한·서버 오류를 안내하고, 작성자·방송 소유자는 메시지를 지우며 삭제 알림을 받으면 화면에 반영한다 | C-03, C-06, C-07 | CH-FE-03 | — |
| FE-T107 | 상태 연동·재연결·복구 | 방송 상태에 따라 입력을 켜고 끈다(LIVE만 입력 가능). 연결이 끊기면 자동으로 다시 연결하고 누락 기록을 조회해 실시간 메시지와 중복 없이 합친다. 로그아웃·인증 만료 뒤에는 쓰기를 막는다 | C-08, C-10, 10장 | CH-FE-04 | — |
| FE-T108 | 채팅 접속자 수 | 채팅 접속자 수를 표시하고 방송 시청자 수와 구분한다 | C-12 | CH-FE-05 | — |
| FE-T109 | Chat 통합 E2E | 여러 브라우저에서 비로그인 조회·로그인 작성·삭제·도배 방지·방송 중단·종료·재연결·누락 복구가 동작한다(PC·모바일 화면) | 10장, CH-FE-05 완료 기준 | CH-FE-05 | — |
| FE-T110 | 후원 메시지 | DONATION 메시지를 후원자·금액·후원 메시지와 함께 구분해 표시하고 실시간·기록 조회·재연결 뒤에도 한 번만 표시한다 | C-09 | CH-FE-06 | — |
| E2E-20 | 채팅 연결 기반 실제 브라우저 확인(`@slow` 아님, PR·FULL 실행) | 소유자가 로그인해 READY 방송을 만든다. 테스트 번들([FE-D146](decisions.md#1-확정-결정) (3))을 주입한 페이지에서 로그인(인증 쿠키 있음)·비로그인(새 context, 인증 쿠키 없음) 연결 각각: 브라우저 WebSocket이 `/ws/chat`으로 열려 CONNECT(`X-XSRF-TOKEN` 값 있음)를 보낸다(HTTP Upgrade), CONNECTED를 받는다(STOMP CONNECT), SUBSCRIBE `destination`이 `/topic/chat/{id}`이고 상태가 `connected`가 된다. 닫으면 보낸 프레임이 CONNECT·SUBSCRIBE·UNSUBSCRIBE·DISCONNECT 순서이고, DISCONNECT의 `receipt`와 같은 `receipt-id`의 RECEIPT를 받고 ERROR는 없으며 소켓이 닫힌다(SUBSCRIBE 판정: 구독 응답 프레임은 계약에 없으므로, 받은 순서대로 처리되는 인가 검사에서 SUBSCRIBE가 거부되면 ERROR와 종료가 먼저 오고 뒤의 DISCONNECT에 RECEIPT가 올 수 없다는 근거로 판정한다). 대조: 없는 방송 구독은 ERROR `message` `AUTH_ACCESS_DENIED`, 상태 `ended`·`server-error`·같은 code, 소켓 종료. `/ws/chat/extra`·`/ws/other`는 브라우저에서 3초 안에 WebSocket이 열리지 않고, 같은 경로로 Node에서 보낸 Upgrade 요청에 3초 안에 HTTP 답이 없다(Backend로 넘기지 않음. Vite 프록시는 키와 맞지 않는 Upgrade에 답하지 않는다. 키를 접두어 `'^/ws'`로 바꾼 변형에서는 Backend가 401로 답해 RED가 됨을 확인, [FE-D145](decisions.md#1-확정-결정)). **검증 한계**: Topic 메시지 도착은 보낼 경로(SEND 처리기, CH-BE-04)가 없어 확인하지 않는다. 연결이 서버에서 로그인으로 인증됐는지는 서버 내부 판정이라 보이지 않고, 인증 쿠키가 있는 페이지에서 연결했다는 것만 확인한다. RECEIPT 근거는 Spring의 채널 인가가 프레임을 받은 순서대로 동기 처리한다는 구현 동작에 기댄다 | [FE-D146](decisions.md#1-확정-결정), [CH-D015](../../chat/decisions.md#1-확정-결정)·[CH-D017](../../chat/decisions.md#1-확정-결정) | CH-FE-01 | `frontend/e2e/chat.spec.ts` |

## 2. 집계

| 구분 | 수 |
| --- | --- |
| FE-T(이 모듈) | 7 (FE-T104~FE-T110). FE-T104 구현(CH-FE-01 #154), 나머지 6건 미실행(구현 전). FE-T110은 후속 연동([CH-D004](../../chat/decisions.md#1-확정-결정)) |
| E2E(이 모듈) | 1 (E2E-20, CH-FE-01 #154). 실행 결과는 [regression-log](regression-log.md) |
