# chat — stomp-protocol

WebSocket/STOMP 메시지 계약(연결·Destination·인증·인가·메시지 형식·오류)의 원본이다([CH-D001](decisions.md#1-확정-결정)). REST 계약은
[module.md](module.md) 1장과 Swagger Spec, 결정 이유는 [decisions.md](decisions.md), 실행 결과는 [regression-log.md](regression-log.md)에 둔다.
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

연결·인증·인가·형식 구분·경로는 CH-BE-03([CH-D015](decisions.md#1-확정-결정)~[CH-D019](decisions.md#1-확정-결정))에서 정했고 CH-W04(#149)에서 구현했다. 전송 처리·Topic 전파·개인 오류는 CH-BE-04([CH-D020](decisions.md#1-확정-결정)~[CH-D024](decisions.md#1-확정-결정))에서 정했고 CH-W05(#153)에서 구현했다. 전송 제한은 CH-BE-05([CH-D025](decisions.md#1-확정-결정)~[CH-D027](decisions.md#1-확정-결정))에서 정했고 CH-W06(#157)에서 구현했다. 방송 상태·삭제 알림은 CH-BE-06([CH-D028](decisions.md#1-확정-결정)~[CH-D032](decisions.md#1-확정-결정))에서 정했고 CH-W07(#161)에서 구현했다. 구독 등록 확인과 복구 계약은 CH-BE-08([CH-D040](decisions.md#1-확정-결정)~[CH-D043](decisions.md#1-확정-결정))에서 정했고 서버 몫은 CH-W09(#167)에서 구현했다(화면 복구는 [FE-D167](../frontend/chat/decisions.md#1-확정-결정), CH-FE-04). 구독·연결 제한은 CH-BE-13([CH-D054](decisions.md#1-확정-결정)·[CH-D055](decisions.md#1-확정-결정))에서 정했고 CH-W14(#180)에서 구현했다.
값이 "원안"인 항목은 확정 계약이 아니며 그 항목을 구현하는 Issue가 정한다([CH-D002](decisions.md#1-확정-결정)).

## 1. 구성

| 항목 | 값 | 상태 |
| --- | --- | --- |
| 연결 Endpoint | `/ws/chat`(순수 WebSocket, SockJS 없음) | 확정 ([CH-D015](decisions.md#1-확정-결정) (1)) |
| 발신 Destination | `/app/chat/{broadcastId}/send` | 확정 ([CH-D017](decisions.md#1-확정-결정) (2)). 처리는 3.2절 |
| 구독 Destination | `/topic/chat/{broadcastId}` | 확정 ([CH-D017](decisions.md#1-확정-결정) (1)) |
| 개인 오류 Destination | `/user/queue/errors`(업무 오류 전용, 보낸 연결 하나에만) | 확정 ([CH-D016](decisions.md#1-확정-결정) (4), [CH-D022](decisions.md#1-확정-결정)). 형식은 4장 |
| 브로커 | Spring Simple Broker(단일 인스턴스 전제, [G-D016](../policy.md#3-공통-결정-이력)) | 원안 |

`broadcastId`는 1 이상 정수다.

## 2. 인증·인가

### 2.1 전제 (기존 확정 사실)

- Access Token은 HttpOnly 쿠키 `__Host-yhs_at`(Path=/, SameSite=Strict, 15분)로만 전달되고 스크립트가 읽을 수 없다([MB-D012](../member/decisions.md#1-확정-결정)·[MB-D013](../member/decisions.md#1-확정-결정)).
- 로그인 세션 유효성은 global 포트 `LoginSessionVerifier`로 확인한다. 없으면 인증 실패, 저장소 오류는 통과시키지 않는다([G-D006](../policy.md#3-공통-결정-이력)·[G-D007](../policy.md#3-공통-결정-이력)).
  로그아웃·모든 기기 로그아웃·정지·역할 변경·탈퇴는 로그인 세션을 폐기한다([policy.md member 규칙](../policy.md#member)).
- CSRF는 `XSRF-TOKEN` 쿠키(스크립트에서 읽을 수 있음)와 헤더 이중 제출 방식이다([G-D014](../policy.md#3-공통-결정-이력)).
- 세션 유효성과 Access Token 유효기간은 별개 검증 대상이다([CH-D002](decisions.md#1-확정-결정) (1)).

### 2.2 연결·프레임 인증과 Destination 인가

**핸드셰이크(HTTP)** ([CH-D015](decisions.md#1-확정-결정))

| 조건 | 결과 |
| --- | --- |
| `Origin` 헤더가 허용 출처 목록에 정확히 있음 | 다음 단계로 진행 |
| `Origin` 없음, 값이 `null`, 목록에 없음(같은 출처 포함) | 핸드셰이크 거부(HTTP 403, Upgrade 안 함) |
| 같은 클라이언트 IP의 동시 연결이 상한(기본 100, 핸드셰이크 중인 자리 포함)에 이름 | 핸드셰이크 거부(HTTP 429, Upgrade 안 함). 서버 전체 연결 수의 상한이 아니다([CH-D055](decisions.md#1-확정-결정)) |
| Access 쿠키 인증 성공(global 인증 필터, 세션 ACTIVE) | 로그인 연결. Principal은 `AuthenticatedMember`, 토큰 만료 시각은 [G-D023](../policy.md#3-공통-결정-이력) details |
| 쿠키 없음·무효·세션 없음, 또는 세션 저장소 장애(공개 경로, [G-D018](../policy.md#3-공통-결정-이력)) | 비로그인 읽기 연결 |

허용 출처 목록은 Chat 설정이다. 각 값은 `http` 또는 `https` scheme + host + 선택적 port이고 path·query·fragment·userinfo는 허용하지 않는다.
목록이 비었거나 `*`·패턴·형식 오류가 있으면 애플리케이션이 시작되지 않는다. 기본값은 없다. 값은 필수 환경변수 `CHAT_WEBSOCKET_ALLOWED_ORIGINS`(쉼표 구분)로 받고 test 프로필만 프로필 설정 파일에 둔다([CH-D015](decisions.md#1-확정-결정) (3)).
설정 키(`chat.websocket.allowed-origins`)와 공급처는 [module.md](module.md) 2장 As-Is에 있다.

**STOMP 프레임** ([CH-D015](decisions.md#1-확정-결정) (4)·[CH-D016](decisions.md#1-확정-결정)·[CH-D017](decisions.md#1-확정-결정))

| 명령 | 허용 조건 | 비고 |
| --- | --- | --- |
| CONNECT | `X-XSRF-TOKEN` 헤더의 CSRF 토큰이 유효(비로그인 연결 포함) | `XSRF-TOKEN` 쿠키의 원값을 그대로 보낸다(XOR 마스킹 값 아님). 서버는 핸드셰이크 때 받은 토큰과 원값으로 비교한다. CONNECT가 성공하지 않은 연결의 다른 프레임은 거부(`AUTH_ACCESS_DENIED`) |
| SUBSCRIBE | Destination이 `/topic/chat/{broadcastId}`이고 그 방송이 있음(상태 무관), 또는 로그인 연결의 `/user/queue/errors` | 없는 방송·삭제된 방송은 같은 방식으로 거부. 비로그인 연결의 `/user/queue/errors`와 그 밖의 `/user/**`는 거부([CH-D022](decisions.md#1-확정-결정) (5)) |
| SEND | Destination이 `/app/chat/{broadcastId}/send`이고 로그인 연결이며, 그 SEND 시점에 로그인 세션이 유효하고 현재 시각이 토큰 만료 시각 전 | 세션·만료 확인은 핸드셰이크 때 서버가 검증한 sessionId·memberId·만료 시각만 쓴다. 인증된 연결에 만료 시각 details가 없거나 타입이 다르면 거부(fail-closed) |
| UNSUBSCRIBE·DISCONNECT, heartbeat | Destination 검사 없이 허용 | |
| Destination이 없는 SEND·SUBSCRIBE, `/topic/**`로의 SEND, 그 밖의 Destination, 지원하지 않는 명령(ACK·NACK·BEGIN·COMMIT·ABORT 등) | 거부 | |

거부는 4장의 ERROR 프레임과 연결 종료다. 한 연결의 SUBSCRIBE가 누적 상한(기본 20회)을 넘으면 Destination을 검사하기 전에 거부한다. 거부된 구독도 횟수에 들어가고 UNSUBSCRIBE로 줄지 않는다([CH-D054](decisions.md#1-확정-결정)). SEND하지 않는 연결은 연결 중에 다시 검증하지 않는다.

**heartbeat** ([CH-D046](decisions.md#1-확정-결정))

- 서버는 송신·수신 모두 10초(설정값)를 제시하고 STOMP 규칙대로 CONNECT의 `heart-beat`와 협상한다.
- 협상한 연결에서 클라이언트 신호가 끊기면 서버가 연결을 정리한다. 클라이언트가 `0,0`을 보내거나 헤더를 보내지 않으면 heartbeat 없이 동작한다.

**구독 등록 확인(RECEIPT)** ([CH-D041](decisions.md#1-확정-결정))

- `/topic/chat/{broadcastId}` SUBSCRIBE에 `receipt` 헤더를 실으면, 브로커가 그 구독을 등록한 뒤 요청한 세션에만 RECEIPT 프레임을 한 번 보낸다. `receipt-id`는 요청한 `receipt` 값과 같다.
- 구독이 거부되거나 브로커 등록이 실패하면 보내지 않는다. `receipt` 헤더가 없는 구독과 `/user/queue/errors` 구독에는 보내지 않는다.
- 구독 ID는 구독마다 새로 쓴다. 쓰고 있는 ID를 다시 쓴 구독은 브로커가 등록하지 않아 메시지 수신을 기대할 수 없고 채팅 접속자 수에도 세지 않는다([CH-D066](decisions.md#1-확정-결정)). 그 구독에 메시지가 잠깐 전달될 수 있는 예외는 [CH-D049](decisions.md#1-확정-결정) (3) ①이다. 한 연결에서 두 번 이상 쓴 ID에는 연결이 끝날 때까지 RECEIPT를 보내지 않는다(`receipt` 없이 쓴 적이 있거나, UNSUBSCRIBE했거나, 같은 방송이어도 같다).
- 한 연결에서 서로 다른 구독 ID를 100개 넘게 쓰거나 128자보다 긴 ID를 쓰면, 그 연결에는 이후 RECEIPT를 보내지 않는다([CH-D041](decisions.md#1-확정-결정) (6)). 구독과 메시지 수신은 그대로이고, 다시 연결하면 확인을 받을 수 있다. 누적 구독 상한(기본 20회, [CH-D054](decisions.md#1-확정-결정))이 먼저 걸리므로 기본 설정에서는 100개에 닿지 않는다.
- `SUBSCRIBE`를 보낸 것은 등록 완료가 아니다. RECEIPT를 받지 못한 클라이언트는 복구가 끝났다고 판단하지 않는다.
- 보장 범위([CH-D066](decisions.md#1-확정-결정) (4)): RECEIPT는 서버가 등록 여부를 판정한 시점에 그 구독이 등록돼 있었다는 뜻이다. 판정보다 먼저 처리된 UNSUBSCRIBE·연결 종료가 있으면 보내지 않는다. 판정 뒤 발행 전에 처리된 UNSUBSCRIBE·연결 종료는 막지 못하므로, 받은 RECEIPT의 구독이 이미 해제됐을 수 있다.

## 3. 메시지 형식

원안은 [source-plan.md](source-plan.md) 4.3(전송 요청)·4.4(수신)·4.5(삭제 이벤트)다. 이미 정한 것: 본문 입력 규칙 [CH-D006](decisions.md#1-확정-결정), clientMessageId 멱등 판정 [CH-D007](decisions.md#1-확정-결정), 닉네임은 표시할 때 조회 [CH-D009](decisions.md#1-확정-결정), messageId 순서는 DB 커밋 순서이며 전파 순서가 아님 [CH-D008](decisions.md#1-확정-결정). 후원 필드는 [CH-D072](decisions.md#1-확정-결정).
전송 요청은 3.2절, 오류는 4장이다.

### 3.1 확정 형식

`/topic/chat/{broadcastId}`의 모든 메시지는 봉투 형식이다([CH-D018](decisions.md#1-확정-결정)).

```json
{ "type": "<이벤트 종류>", "data": { } }
```

| type | data | 구현 Issue |
| --- | --- | --- |
| `CHAT_MESSAGE` | messageId·broadcastId·senderId·senderNickname·messageType(`TEXT`·`DONATION`)·content·donationAmount·createdAt(원문 4.4, 기록 조회 항목과 같음 [CH-D012](decisions.md#1-확정-결정) (4)). `donationAmount`는 TEXT면 null이고 `content`는 메시지 없는 후원이면 null이다([CH-D072](decisions.md#1-확정-결정)). DONATION의 `senderId`는 생략하지 않고 항상 null로 보낸다([CH-D077](decisions.md#1-확정-결정)) | CH-BE-04, 후원 CH-BE-12 |
| `MESSAGE_DELETED` | broadcastId·messageId(원문 4.5의 `type` 밖 필드) | CH-BE-07 |
| `BROADCAST_STATUS_CHANGED` | broadcastId·status(`LIVE`·`INTERRUPTED`·`ENDED`)·occurredAt([CH-D028](decisions.md#1-확정-결정)) | CH-BE-06 |
| `BROADCAST_DELETED` | broadcastId·occurredAt([CH-D030](decisions.md#1-확정-결정)) | CH-BE-06 |

- 그 밖의 type의 이름과 data는 그 기능의 Issue가 이 표에 더한다.
- 클라이언트는 모르는 type을 무시한다.

방송 상태·삭제 알림의 계약:

- 순서: 서버는 전파 순서를 보장하지 않는다. 클라이언트는 이미 반영한 것보다 `occurredAt`이 오래된 상태 알림을 무시한다. `occurredAt`은 순서 판정의 보조 정보이고 커밋 순서·단조 증가를 보장하지 않으며, 최종 상태 기준은 서버의 현재 상태다([CH-D029](decisions.md#1-확정-결정)). 이 저장소의 화면은 알림 값을 반영하지 않고 REST 재조회 신호로만 쓰므로 순서·동일 시각을 판정하지 않는다([FE-D162](../frontend/chat/decisions.md#1-확정-결정)).
- 삭제: `BROADCAST_DELETED`는 최종이다. 반영한 뒤 도착한 `BROADCAST_STATUS_CHANGED`는 `occurredAt`과 관계없이 무시한다. 서버는 연결·구독을 끊지 않는다([CH-D030](decisions.md#1-확정-결정)). 삭제 전에 처리를 시작한 `CHAT_MESSAGE`가 이 알림 뒤에 올 수 있고 그 시간의 한도는 없다([CH-D078](decisions.md#1-확정-결정)).
- 전달: 유실될 수 있고 재전송하지 않는다. 종료 뒤의 삭제 알림이 유실되면 새로고침이나 이후 상세 조회 전까지 화면에 반영되지 않을 수 있다([CH-D032](decisions.md#1-확정-결정)).

메시지 삭제 알림(`MESSAGE_DELETED`)의 계약:

- 발행: 실제로 삭제한 요청만 커밋 뒤 1회 발행한다. 반복 삭제와 롤백된 삭제는 발행하지 않는다([CH-D034](decisions.md#1-확정-결정)·[CH-D037](decisions.md#1-확정-결정)). 1회는 발행 시도 기준이며 Exactly-once 수신 보장이 아니다.
- 전달: 유실될 수 있고 재전송하지 않는다([CH-D037](decisions.md#1-확정-결정)). 놓친 화면의 보정은 3.3절이다.
- 순서: 서버는 `CHAT_MESSAGE`와의 전파 순서를 보장하지 않는다. 삭제 알림이 같은 메시지의 `CHAT_MESSAGE`보다 먼저 올 수 있다([CH-D038](decisions.md#1-확정-결정)).
- 화면 재표시 방지(클라이언트의 의무): 삭제 알림을 받은 messageId는 늦게 도착한 `CHAT_MESSAGE`로도, 지연된 REST 기록 응답으로도 다시 표시하지 않는다. 삭제 ID의 보관·초기화 세부는 [FE-D160](../frontend/chat/decisions.md#1-확정-결정)이다([CH-D038](decisions.md#1-확정-결정)).
- 네트워크 전송 차단은 보장하지 않는다: 위 의무와 다른 문제다. 전파 경쟁이나 삭제 전에 읽은 기록 응답으로 삭제된 본문이 클라이언트에 전송될 수 있다([CH-D038](decisions.md#1-확정-결정)).

### 3.2 전송 요청과 처리

`/app/chat/{broadcastId}/send`의 본문([CH-D023](decisions.md#1-확정-결정) (1)):

```json
{ "clientMessageId": "<UUID>", "content": "<본문>" }
```

- 모르는 필드는 무시한다. JSON 파싱 실패, clientMessageId 누락·UUID 아님, content 누락은 개인 오류 `COMMON_INVALID_INPUT`이고 연결은 유지된다.
- 작성자는 핸드셰이크에서 서버가 인증한 회원이다. 본문·헤더의 발신자 값은 쓰지 않는다([CH-D016](decisions.md#1-확정-결정) (1)).
- 처리 순서: SEND 재검증([CH-D016](decisions.md#1-확정-결정)) → 요청 형식·본문 규칙([CH-D006](decisions.md#1-확정-결정), 멱등 비교에 정규화한 본문을 쓴다) → 서버 과부하 판정([CH-D062](decisions.md#1-확정-결정)·[CH-D063](decisions.md#1-확정-결정)) → 회원 단위 전송 제한([CH-D025](decisions.md#1-확정-결정)·[CH-D026](decisions.md#1-확정-결정), 저장 트랜잭션·저장 잠금 밖) → 저장 트랜잭션에서 방송별 저장 잠금(대기 한도 [CH-D021](decisions.md#1-확정-결정)) → 멱등 조회([CH-D007](decisions.md#1-확정-결정)) → 방송 존재·LIVE 판정([CH-D020](decisions.md#1-확정-결정), 판정 시점에 커밋된 상태 기준) → 저장 → 커밋 뒤 `CHAT_MESSAGE` 전파.
- 전송 제한: 요청 형식 오류·본문 규칙 위반·서버 과부하 거부는 세지 않고, 제한을 통과한 요청은 이후 결과(조용한 성공·상태 거부·멱등 충돌·잠금 초과·롤백)와 무관하게 한 건으로 세며 되돌리지 않는다. 초과·확인 불가는 4장 개인 오류다([CH-D026](decisions.md#1-확정-결정)·[CH-D027](decisions.md#1-확정-결정)).
- 같은 회원·같은 clientMessageId·같은 방송·같은 본문의 재전송은 전송 제한을 통과한 뒤 저장·재전파·오류 없이 끝난다(조용한 성공, 제한을 넘으면 제한 초과 오류). 방송 상태가 바뀐 뒤나 원본이 논리 삭제된 뒤에도 같고, 삭제된 본문은 다시 내보내지 않는다([CH-D023](decisions.md#1-확정-결정) (2)·(3)). 서버가 과부하면 멱등 조회 전에 `CHAT_SEND_BUSY`로 거부될 수 있다([CH-D063](decisions.md#1-확정-결정)).
- 저장 성공을 보낸 사람에게 따로 알리지 않는다. 보낸 사람도 구독 중이면 Topic의 `CHAT_MESSAGE`로 받는다. 커밋 뒤 전파가 실패하면 저장 실패로 알리지 않고, 클라이언트는 기록 조회로 복구한다([CH-D024](decisions.md#1-확정-결정)).

### 3.3 재연결과 누락 복구

서버는 놓친 Topic 메시지를 다시 보내지 않는다. 클라이언트가 기록 조회 REST([module.md](module.md) 1.4절)로 맞춘다.

1. 다시 연결하고 `receipt` 헤더를 실어 구독한다. 연결 인증은 2.2절의 핸드셰이크 검증을 처음부터 다시 거친다.
2. RECEIPT를 받은 뒤 조회를 시작한다([CH-D041](decisions.md#1-확정-결정) (4)).
3. 화면의 가장 오래된 메시지부터 `after`로 조회해 새 메시지를 더하고, 확인한 구간에 없는 기존 메시지를 지운다. 구간 판정, 복구 중 받은 메시지, 실패·중단 처리는 [CH-D042](decisions.md#1-확정-결정)다.

복구 범위와 한계(연결 유지 중 전파 실패, 대량 누락, 복구 도중의 삭제)는 [CH-D042](decisions.md#1-확정-결정) (7)·[CH-D043](decisions.md#1-확정-결정)이다. 화면의 자동 재연결은 [FE-D164](../frontend/chat/decisions.md#1-확정-결정), RECEIPT 대기 실패 처리와 중단 기준은 [FE-D167](../frontend/chat/decisions.md#1-확정-결정)이다.

## 4. 오류

| 구분 | 전달 | 연결 | 내용 |
| --- | --- | --- | --- |
| 핸드셰이크 거부(Origin) | HTTP 403 | 성립 안 함 | — |
| 핸드셰이크 거부(IP별 연결 상한) | HTTP 429 | 성립 안 함 | 브라우저 스크립트는 상태 코드를 알 수 없어 일반 연결 실패로 본다([CH-D055](decisions.md#1-확정-결정)) |
| 인증·인가 실패와 예상하지 못한 처리 오류 | STOMP ERROR 프레임 | 서버가 끊는다 | `message` 헤더에 아래 code만 담고 본문은 비운다. 예외 메시지·Stack Trace·인증 정보 등 내부 데이터·구현 정보는 담지 않는다([CH-D016](decisions.md#1-확정-결정) (3)). 종료 코드는 아래 |
| 업무 오류(입력·방송 상태·멱등 충돌·잠금 대기 초과·서버 과부하·전송 제한) | 개인 오류 Destination `/user/queue/errors`, 보낸 연결 하나에만 | 유지 | 아래 개인 오류 형식([CH-D022](decisions.md#1-확정-결정)) |

ERROR 프레임 code(global 오류 코드와 같은 의미로 재사용, [G-D003](../policy.md#3-공통-결정-이력)):

| code | 경우 |
| --- | --- |
| `AUTH_UNAUTHENTICATED` | 비로그인 연결의 SEND, 로그인 세션 폐기·없음·회원 불일치, 토큰 만료, 인증된 연결의 만료 시각 details 없음·타입 불일치 |
| `AUTH_SESSION_STORE_UNAVAILABLE` | SEND 재검증 중 세션 저장소 장애 |
| `AUTH_CSRF_INVALID` | CONNECT의 CSRF 토큰 없음·불일치 |
| `AUTH_ACCESS_DENIED` | 허용 밖 Destination·명령, Destination 없는 SEND·SUBSCRIBE, CONNECT 전 프레임, 없는 방송·삭제된 방송 구독 |
| `COMMON_TOO_MANY_REQUESTS` | 한 연결의 누적 구독 상한 초과([CH-D054](decisions.md#1-확정-결정)). 아래 개인 오류의 같은 code(전송 제한)와 달리 연결이 끊긴다 |
| `COMMON_INTERNAL_ERROR` | 위에 해당하지 않는 예상하지 못한 내부 오류(전송 처리 중 포함, 커밋 뒤 전파 실패는 제외 [CH-D024](decisions.md#1-확정-결정)) |

ERROR 뒤의 종료([CH-D070](decisions.md#1-확정-결정)):

| 종료 코드 | 경우 | ERROR 프레임 |
| --- | --- | --- |
| 1002 | 마감 전에 ERROR를 소켓에 쓴 뒤 닫았다 | 서버가 보냈다. 네트워크 장애까지 포함한 수신은 보장하지 않는다 |
| 4500 | 앞 전송이 막혀 마감(10초, 종료를 요청하는 기준이며 종료 완료 시각의 보장이 아님)이 지났거나(ERROR를 마감 뒤에야 다 쓴 경우 포함), 연결 버퍼 한도를 넘었거나, 쓰기에 실패했다. ERROR와 관계없는 느린 연결 종료([CH-D064](decisions.md#1-확정-결정))도 같은 코드다 | 전달되지 않을 수 있다 |

- 클라이언트는 ERROR를 받지 못하고 닫히면 일반 연결 끊김으로 처리하고 재연결한다. 1006처럼 종료 프레임 없이 끊길 수도 있다.
- 거부된 뒤 같은 연결로 보낸 요청은 처리하지 않는다. 그때 이미 처리 중이던 요청은 저장·전파될 수 있으므로 결과는 재연결 뒤 기록 조회로 확인한다.

개인 오류 형식([CH-D022](decisions.md#1-확정-결정)):

```json
{ "code": "<code>", "clientMessageId": "<UUID 또는 null>" }
```

| code | 경우 |
| --- | --- |
| `COMMON_INVALID_INPUT` | 요청 형식 오류, 본문 규칙([CH-D006](decisions.md#1-확정-결정)) 위반 |
| `BROADCAST_NOT_FOUND` | 없는 방송·삭제된 방송(구분하지 않음) |
| `CHAT_BROADCAST_NOT_LIVE` | READY·INTERRUPTED·ENDED 방송 |
| `CHAT_MESSAGE_ID_CONFLICT` | 같은 clientMessageId에 다른 방송·본문, 다른 방송 동시 전송의 멱등 키 제약 위반 |
| `CHAT_SEND_BUSY` | 저장 잠금 대기 한도 초과(롤백 뒤) 또는 서버 과부하([CH-D062](decisions.md#1-확정-결정)). 이번 SEND 시도의 거부이며 그 clientMessageId가 전에 저장됐는지는 알려 주지 않는다. 같은 clientMessageId로 다시 보내도 된다([CH-D063](decisions.md#1-확정-결정) (3)) |
| `COMMON_TOO_MANY_REQUESTS` | 회원 단위 전송 제한 초과([CH-D027](decisions.md#1-확정-결정) (1), 재시도 시각 없음) |
| `COMMON_RATE_LIMIT_UNAVAILABLE` | SEND 재검증을 통과한 뒤 전송 제한을 확인할 수 없음(fail-closed, [CH-D027](decisions.md#1-확정-결정) (2)·(4)). 재검증의 세션 저장소 실패는 ERROR 프레임 `AUTH_SESSION_STORE_UNAVAILABLE` |

clientMessageId를 읽지 못했으면 null이다. 내부 예외 메시지·SQL·Stack Trace·인증 정보는 담지 않는다.

## 5. 경로 연결

- 실기기 HTTPS(호스트·컨테이너 Caddy 공통 `infrastructure/caddy/Caddyfile.device`): Spring 규칙(`@spring`)에 `/ws/chat` 경로 하나만 정확히 더했다. `/ws/*`·하위 경로는 열지 않는다([CH-D019](decisions.md#1-확정-결정) (1)). 판정 순서 설명은 streaming [media-protocol.md](../streaming/media-protocol.md) 5장, 자동 확인은 `smoke-device.sh` 3절(Upgrade와 STOMP CONNECT를 따로 판정)이다.
- Vite 개발·preview 프록시(`frontend/vite.config.ts`): 정규식 키 `'^/ws/chat$'`로 경로가 정확히 `/ws/chat`인 요청만 `ws: true`로 Backend에 넘기고 Origin은 바꾸지 않는다. 하위 경로·다른 `/ws/*`는 넘기지 않는다(CH-FE-01 #154, frontend [FE-D145](../frontend/chat/decisions.md#1-확정-결정)). 브라우저 확인은 frontend [chat test-spec](../frontend/chat/test-spec.md) E2E-20이다.

## 6. 검증

- 이 계약의 1장·2.2절·4장·5장은 [test-spec.md](test-spec.md) CH-T036과 3장 대응표의 테스트가 확인한다. 실행 결과는 [regression-log.md](regression-log.md)에만 적는다.
- 실제 연결은 HTTP Upgrade 성공과 STOMP CONNECT 성공을 구분해 기록한다([CH-D019](decisions.md#1-확정-결정) (2)). 실기기 경로는 `smoke-device.sh` 3절이 두 결과를 따로 판정한다.
