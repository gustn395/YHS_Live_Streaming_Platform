# chat — source-plan (기획안 원문)

Chat 모듈 기획안 원문을 **수정하지 않고** 보관하는 입력 기록이다([CH-D001](decisions.md#1-확정-결정)).
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 머리말

- **현재 규칙이 아니다.** 이 문서와 확정 정책이 다르면 [decisions.md](decisions.md)(`CH-D###`·`CH-U##`),
  [policy.md](../policy.md)(`G-D###`)와 다른 모듈 decisions(`MB-D`·`BC-D`·`ST-D`·`FE-D`)가 우선한다. 원문 본문은 고치지 않고,
  바뀐 내용은 아래 정정표와 대조표에 결정 ID로만 적는다.
- **버전**: 2026-12-13 채팅으로 받은 Chat 모듈 기획 문서 수신본(1~11장, 구현 우선순위 및 순서)이다. 본문 표기(오탈자·강조 표시 포함)는
  수신본 그대로다. 함께 받은 프로젝트 Overview 문서는 보관하지 않고, 필요한 부분만 대조표에서 확정 결정으로 적는다.
- **추적**: 기능 요구사항 C-01~C-12, 테스트 명세 CHAT-01~CHAT-22, 10장 완료 기준은 [test-spec.md](test-spec.md)의 `CH-T###`(FE 화면은
  [FE chat test-spec](../frontend/chat/test-spec.md)의 `FE-T###`)로, 구현 순서는 [PROGRESS.md](PROGRESS.md)로 추적한다.
- **Issue 안**: "구현 우선순위 및 순서"의 BE·FE 표는 기획 당시 초안이다. 확정 구성은 [CH-D003](decisions.md#1-확정-결정)~[CH-D005](decisions.md#1-확정-결정)와
  [PROGRESS.md](PROGRESS.md)다. 별칭 번호(CH-BE-01~12·CH-FE-01~06)는 원안과 같고, 작업 ID(`CH-W##`)가 따로 붙는다. CH-FE-07([CH-D033](decisions.md#1-확정-결정))과 CH-BE-13·CH-FE-08([CH-D056](decisions.md#1-확정-결정)), CH-BE-14·CH-BE-15([CH-D061](decisions.md#1-확정-결정))는 원안에 없는 추가 작업이고, 원안 CH-FE-05의 접속자 수 표시 구현은 CH-FE-08로 옮겼다.
- **11장 "상태" 열과 CH-U 번호**: 11장 표의 "확정"·"미확정"·"권장"·"계획" 표시는 기획 당시 표시다. 저장소의 결정 상태는 decisions.md가 원본이다.
  11장의 CH-U01~CH-U15는 [decisions.md](decisions.md) 2장의 같은 번호 행이다(CH-U16~CH-U19는 CH-W00 탐색에서 더했다).
- **공개 저장소 검토**: 비밀 값·실제 개인정보·내부 주소가 없다(예시 UUID·예시 닉네임·예시 시각만 있음).

### 정정표 ([CH-D001](decisions.md#1-확정-결정))

정정은 원문의 사실·표기 오류를 바로잡는 것이다. 기술 사실 정정은 사실만 적을 뿐 구현 방식의 채택이 아니다. 구현 방식은 해당 미결에서 정한다.

| # | 원문 위치 | 원문 | 정정 | 근거 |
| --- | --- | --- | --- | --- |
| 1 | 5.1 "STOMP CONNECT 단계 인증", 11장 "WebSocket 인증" 행 | 인증을 STOMP CONNECT 프레임에서 한다 | 이 저장소의 Access Token은 HttpOnly 쿠키(`__Host-yhs_at`, Path=/, SameSite=Strict)로만 전달되고 인증 필터는 이 쿠키만 읽는다(`Authorization` 헤더 미사용). 브라우저 스크립트는 토큰을 읽어 CONNECT 헤더에 넣을 수 없다. 쿠키가 실리는 시점은 WebSocket 핸드셰이크(HTTP)다. 인증 방식은 [CH-U03](decisions.md#2-미결)에서 핸드셰이크 쿠키 인증으로 정했다([CH-D015](decisions.md#1-확정-결정)) | [MB-D012](../member/decisions.md#1-확정-결정)~[MB-D014](../member/decisions.md#1-확정-결정), global `AuthCookieNames`·`AccessTokenAuthenticationFilter` |
| 2 | 4.7 Architecture `DonationEventListener`, 6장 `DonationCompletedEventListener` | 같은 구성 요소의 이름이 두 가지다 | 같은 구성 요소(후원 완료 이벤트 소비)의 표기 불일치다. 클래스 이름은 CH-BE-12 구현 때 정한다 | 원문 4.7·6장 |
| 3 | 4.4 메시지 수신 응답, 4.5 삭제 이벤트 | 4.4에는 형식 구분 필드가 없고 4.5에만 `type`이 있다 | 같은 구독 Destination(`/topic/chat/{broadcastId}`)으로 두 형식이 오지만 구분 방법이 정의돼 있지 않다. 형식은 [CH-U16](decisions.md#2-미결)에서 봉투 `{type, data}`로 정했다([CH-D018](decisions.md#1-확정-결정)) | 원문 4.2·4.4·4.5 |
| 4 | "구현 우선순위 및 순서" 표의 "Issue" 열 | CH-W00과 CH-BE-xx·CH-FE-xx가 같은 열에 있다 | CH-W00은 작업 ID이고 CH-BE-xx·CH-FE-xx는 별칭이다. 작업 ID는 [CH-D003](decisions.md#1-확정-결정) | [docs/INDEX.md](../INDEX.md) 3장 |
| 5 | "구현 우선순위 및 순서" CH-BE-04·CH-BE-06 완료 기준 | "Broadcast LIVE 상태 검증"(CH-BE-04)과 "상태별 채팅 작성 제어"(CH-BE-06)가 같은 판정을 나눠 가진다 | 상태별 일반 메시지 전송 차단은 CH-BE-04, CH-BE-06은 이벤트 소비·상태 알림·경쟁 검증이다 | [CH-D005](decisions.md#1-확정-결정) (1) |
| 6 | "구현 우선순위 및 순서" CH-BE-03 완료 기준 "Caddy 연결 호환" | 연결 경로·선행이 없다 | 저장소에 STOMP 연결 POC 기록이 없어 실제 연결 확인을 CH-BE-03에 넣는다. 실기기 Caddy 설정(streaming Issue #134, PR #137로 main 병합)에 WebSocket 경로가 없어 기존 접속 경로에 라우팅을 추가하는 작업이 필요하다 | [CH-D005](decisions.md#1-확정-결정) (2)·(3), [CH-U17](decisions.md#2-미결), 경로·검증 [CH-D019](decisions.md#1-확정-결정) |

### 기존 확정 정책과 다른 원문 서술

원문을 고치지 않고, 아래 확정 결정을 따른다. 적용 요지는 [module.md](module.md) 1장이다.

| 원문 | 확정 정책 |
| --- | --- |
| 5.4·11장 "다중 서버 구성 시 Redis Pub/Sub 또는 STOMP Broker Relay 검토" | 단일 인스턴스 배포를 전제로 하고 다중 인스턴스 전용 설계·테스트를 두지 않는다. 스케일아웃이 실제로 필요할 때 다시 검토한다([G-D016](../policy.md#3-공통-결정-이력)). Simple Broker는 이 전제와 맞는다 |
| 7장 "방송 상태 이벤트는 클라이언트 상태 전파에 사용" | 업무 이벤트는 AFTER_COMMIT으로 소비하고 Outbox·자동 재시도가 없으며 유실될 수 있다([G-D019](../policy.md#3-공통-결정-이력)). Chat 몫의 유실 허용 범위는 [CH-D032](decisions.md#1-확정-결정)다. 방송 상세 화면은 5초 REST polling으로 상태를 갱신하고 WebSocket을 쓰지 않는다([FE-D102](../frontend/broadcast/decisions.md#1-확정-결정)). 상태 알림은 보조 수단이다([CH-D028](decisions.md#1-확정-결정)·[CH-D029](decisions.md#1-확정-결정)). 화면 반영은 CH-FE-04가 정한다([CH-U18](decisions.md#2-미결)) |
| 4.7 송신 흐름 `C->>B: Assert LIVE`, 11장 "Broadcast 연계" | Broadcast는 상태·소유 조회 계약(`BroadcastQueryApi.findStatus`, 삭제된 방송은 빈 결과)을 제공하고 판정은 호출 모듈이 한다([BC-D015](../broadcast/decisions.md#1-확정-결정)·[BC-D056](../broadcast/decisions.md#1-확정-결정)). 상태 전환과의 경쟁은 [CH-U04](decisions.md#2-미결) |
| 4.4 `senderNickname`, 11장 "발신자 닉네임" | 탈퇴 회원은 개인정보를 즉시 익명화하고 공개 조회 닉네임은 고정값이다([MB-D045](../member/decisions.md#1-확정-결정)). 다른 모듈은 member 공개 인터페이스로만 회원을 조회한다([MB-D029](../member/decisions.md#1-확정-결정)). 닉네임은 저장하지 않고 표시할 때 조회한다([CH-D009](decisions.md#1-확정-결정)) |
| 4.6 "400/401/403/404/409" | 오류 응답은 ProblemDetail + `code` + `errors[]` 형식이다([G-D003](../policy.md#3-공통-결정-이력)) |
| 4.1 `DELETE /api/v1/broadcasts/{id}/chats/{messageId}` | 상태 변경 API는 Access 쿠키 인증과 CSRF 토큰(SPA 이중 제출)이 필요하다([G-D004](../policy.md#3-공통-결정-이력)·[G-D014](../policy.md#3-공통-결정-이력)) |
| C-10 "JWT 상태 재검증", 5.1 "JWT 만료 및 로그인 세션 폐기 정책 적용" | 로그인 세션은 허용 목록으로 검증한다(없으면 401, 저장소 오류면 503, [G-D007](../policy.md#3-공통-결정-이력)). 공개 경로는 저장소 장애 때 익명으로 계속한다([G-D018](../policy.md#3-공통-결정-이력)). 세션 유효성과 Access Token 유효기간은 별개 검증 대상이다([CH-D002](decisions.md#1-확정-결정) (1)). WebSocket은 전송마다 둘을 따로 다시 확인하고 실패하면 연결을 끊는다([CH-D016](decisions.md#1-확정-결정)) |
| C-11·5.3 정기 Scheduler | 스케줄링 활성화는 global에 있고 각 작업의 자동 실행은 모듈 설정값으로 끈다. 분산 잠금은 두지 않고 작업을 조건부·멱등으로 만든다([G-D016](../policy.md#3-공통-결정-이력)). 실행 시각·처리 단위·재시도·삭제 경쟁은 [CH-D050](decisions.md#1-확정-결정)~[CH-D053](decisions.md#1-확정-결정)다 |
| "구현 우선순위 및 순서" CH-BE-12·CH-FE-06 | 후속 연동이며 선행은 Donation의 `DonationCompletedEvent` 계약이다. Chat 독립 완료는 CH-BE-11·CH-BE-14·CH-BE-15·CH-FE-05다([CH-D061](decisions.md#1-확정-결정)). 후원 전용 스키마는 Donation 계약 뒤 추가가 기본 방향이다([CH-D002](decisions.md#1-확정-결정) (4)) |
| 3장 `chat_messages`의 `source_donation_id`·UNIQUE(source_donation_id), `message_type` TEXT/SYSTEM/DONATION, "시스템 메시지는 sender_id NULL 가능" | 초기 스키마에는 후원 전용 컬럼이 없고 유형은 TEXT만이며 `sender_id`·`client_message_id`는 NOT NULL이다. 다른 유형은 그 기능의 Issue가 Flyway로 추가한다([CH-D010](decisions.md#1-확정-결정)) |
| 3장 "메시지 ID 및 방송 ID 인덱스", 11장 메시지 순서 | 같은 방송 저장은 ID 발급 전 방송별 잠금으로 직렬화해 messageId 순서와 커밋 순서를 같게 하고, messageId는 직접 삽입하지 않는다([CH-D008](decisions.md#1-확정-결정)) |
| C-03 "메시지 최대 300자"·"빈 메시지 거부", 3장 멱등 UNIQUE | 입력 규칙은 [CH-D006](decisions.md#1-확정-결정), 같은 키 재전송 판정은 [CH-D007](decisions.md#1-확정-결정)이다 |
| C-08·11장 READY "조회 차단 또는 빈 기록 반환", 11장 "방송 삭제" | READY 방송은 200 빈 목록, 없는 방송·삭제된 방송은 404다. 삭제된 방송은 새 구독을 거부하고([CH-D017](decisions.md#1-확정-결정)) 메시지는 만료 삭제에 맡긴다([CH-D031](decisions.md#1-확정-결정)). 조회 응답은 [CH-D011](decisions.md#1-확정-결정) |
| C-05 "기본 30건"·"커서 기반 페이지네이션"·"만료·논리 삭제 메시지 제외", 5.3 "물리 삭제 전 조회에서 만료 메시지 제외", 4.4 `senderNickname` | 커서·크기·응답 형식은 [CH-D012](decisions.md#1-확정-결정), 만료 판정 기준과 보관기간 설정은 [CH-D013](decisions.md#1-확정-결정), 기록 조회의 닉네임 일괄 조회와 실패 처리는 [CH-D014](decisions.md#1-확정-결정)다 |
| C-06 메시지 삭제, 4.5 삭제 이벤트, 11장 반복 삭제·SYSTEM·DONATION 삭제 권한 | 반복·동시 삭제는 [CH-D034](decisions.md#1-확정-결정), 대상·판정 순서는 [CH-D035](decisions.md#1-확정-결정), 유형별 권한은 [CH-D036](decisions.md#1-확정-결정), 알림 발행·실패는 [CH-D037](decisions.md#1-확정-결정), 순서 역전과 재표시 방지는 [CH-D038](decisions.md#1-확정-결정), 삭제한 사람은 [CH-D039](decisions.md#1-확정-결정)다. 이벤트 형식은 봉투로 바꿔 읽는다([CH-D018](decisions.md#1-확정-결정)) |
| C-10 "재접속 후 누락 기록 REST 조회", 11장 "마지막 수신 메시지 ID 이후"·"재연결 세부 정책" | 이후 방향 조회는 [CH-D040](decisions.md#1-확정-결정), 구독 등록 확인은 [CH-D041](decisions.md#1-확정-결정)이다. 마지막 수신 ID가 아니라 화면의 가장 오래된 메시지부터 대조하고([CH-D042](decisions.md#1-확정-결정)), 자동 복구 범위와 한계는 [CH-D043](decisions.md#1-확정-결정)이다 |
| C-12 채팅 접속자 수, 11장 "접속 상태 관리"·"비정상 연결 종료"·"접속자 집계 기준" | 구독이 등록된 채팅 연결 수를 세며 탭마다 1이다([CH-D044](decisions.md#1-확정-결정)). 접속 기록과 만료는 [CH-D045](decisions.md#1-확정-결정), 갱신과 heartbeat는 [CH-D046](decisions.md#1-확정-결정), 조회와 방송 삭제는 [CH-D047](decisions.md#1-확정-결정), 장애 격리는 [CH-D048](decisions.md#1-확정-결정) |

---

# 원문

## 1. 모듈 개요

| 항목 | 내용 |
| --- | --- |
| 모듈명 | Chat |
| 책임 | 방송별 실시간 채팅 |
| 아키텍처 | in / app / domain / out |
| 실시간 프로토콜 | WebSocket / STOMP |
| 초기 브로커 | Spring Simple Broker |
| 데이터 접근 | JPA 기본 |
| 선택적 MyBatis | 대량 기록 조회·만료 삭제 |
| 메시지 영속성 | PostgreSQL |
| 임시 상태 | Redis |
| 보관기간 | 30일 |
| API 문서화 | REST: Swagger, STOMP: 별도 메시지 계약 |
| 화면 | React |

### 1.1 목표

- 방송별 채팅방 제공
- 비로그인 사용자 읽기
- 로그인 사용자 메시지 작성
- 메시지 저장·조회
- 실시간 송수신
- 메시지 삭제 및 관리
- Rate Limit
- 중단·복구·종료 상태 처리
- 도네이션 시스템 메시지
- 30일 보관 및 자동 정리

---

## 2. 기능 요구사항

### C-01. 방송별 채팅방

- 방송 하나에 논리적인 채팅방 하나
- broadcastId로 채팅방 식별
- 별도 chat_rooms 테이블은 초기에는 만들지 않음
- 방송 상태에 따라 쓰기 허용 여부 판단

### C-02. 채팅 구독

- 공개 방송의 채팅 읽기 허용
- 비로그인 사용자도 구독 가능
- 실시간 Topic 구독
- 연결 해제 시 구독 정리
- 재접속 시 기록 조회

### C-03. 메시지 작성

- 로그인 필수
- 인증된 memberId 사용
- LIVE 상태 확인
- 메시지 최대 300자
- 빈 메시지 거부
- Redis 전송 제한
- PostgreSQL 저장
- 커밋 후 실시간 전파
- clientMessageId 기준 중복 저장 방지

### C-04. 실시간 수신

- 방송별 Topic으로 전파
- messageId, 방송 ID, 발신자, 닉네임, 본문, 생성 시각 포함
- 다른 방송 Topic으로 전달하지 않음
- 동일 메시지 중복 표시 방지

### C-05. 이전 기록 조회

- 비로그인 조회 가능
- 기본 30건
- 커서 기반 페이지네이션
- 만료·논리 삭제 메시지 제외
- 재접속 시 마지막 수신 메시지 이후 기록 복구

### C-06. 메시지 삭제

- 작성자 자신의 메시지 삭제
- 방송 소유자의 해당 방송 메시지 관리 삭제
- 논리 삭제
- 삭제 사실 실시간 전파
- 삭제된 본문 일반 API 노출 금지
- 보관기간 만료 시 물리 삭제

### C-07. 채팅 도배 방지

초기 설정:

- 메시지 최대 300자
- 초당 최대 2건
- 10초당 최대 10건
- Redis 원자적 제한
- 제한 초과 시 저장·발송 금지
- 운영 설정으로 값 변경 가능

### C-08. 방송 상태 반영

| 방송 상태 | 조회 | 일반 메시지 전송 |
| --- | --- | --- |
| READY | 비공개 또는 빈 기록 | 차단 |
| LIVE | 허용 | 허용 |
| INTERRUPTED | 허용 | 차단 |
| ENDED | 허용 | 차단 |

방송 재연결이 성공해 LIVE로 복구되면 메시지 작성을 다시 허용한다.

### C-09. 도네이션 알림

- DonationCompletedEvent 소비
- DONATION 시스템 메시지 생성
- 후원자·금액·메시지 제공
- donationId로 중복 생성 방지
- 실시간 Topic 전파
- 채팅 데이터에는 30일 보관정책 적용
- 원본 후원 거래는 Donation이 계속 보관

### C-10. 재연결 및 메시지 복구

- 자동 WebSocket 재연결
- JWT 상태 재검증
- 로그아웃 시 쓰기 권한 폐기
- 재접속 후 누락 기록 REST 조회
- 메시지 ID 기준 중복 제거
- 전달 실패 후에도 저장된 메시지를 조회할 수 있도록 구성

### C-11. 채팅 보관기간

- 메시지 생성 시각부터 30일
- 매일 1회 만료 메시지 삭제
- 1회 처리 건수 초기값 1,000건
- 배치 반복 실행
- 대량 삭제로 인한 트랜잭션 부담 제한
- 삭제 실패 시 재시도
- 채팅 메시지 삭제와 댓글·결제·녹화 데이터 삭제는 분리

### C-12. 채팅 접속자 수

- WebSocket 접속 상태 관리
- 중복 탭·비정상 종료 처리
- Redis에 접속 상태 TTL 적용
- 방송 시청자 수와 별도로 표시
- 접속자 수는 보조 지표이며 실제 MediaMTX 시청자 수와 구분

---

## 3. 데이터 모델

### chat_messages

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | BIGINT | PK |
| broadcast_id | BIGINT | 방송 ID |
| sender_id | BIGINT | 일반 메시지 작성자 |
| client_message_id | UUID | 요청 중복 방지 |
| source_donation_id | BIGINT | 후원 이벤트 중복 방지 |
| message_type | VARCHAR(20) | TEXT/SYSTEM/DONATION |
| content | VARCHAR(300) | 본문 |
| created_at | TIMESTAMPTZ | 생성 |
| deleted_at | TIMESTAMPTZ | 논리 삭제 |

제약:

- 일반 메시지는 sender_id 필수
- 시스템 메시지는 sender_id NULL 가능
- UNIQUE(sender_id, client_message_id)
- UNIQUE(source_donation_id)
- 메시지 ID 및 방송 ID 인덱스
- created_at 만료 처리 인덱스

### Redis 데이터

- chat:rate:{memberId}
- chat:connection:{connectionId}
- chat:presence:{broadcastId}

Redis에 메시지 영구 원본을 저장하지 않는다.

### **예상 ERD**

Chat은 방송별 채팅 메시지를 영속화하며, 접속 상태와 Rate Limit은 Redis에서 관리한다.

```mermaid
erDiagram
    direction LR

    chat_messages {
        BIGINT id PK
        BIGINT broadcast_id
        BIGINT sender_id
        UUID client_message_id
        BIGINT source_donation_id UK
        VARCHAR message_type
        VARCHAR content
        TIMESTAMPTZ created_at
        TIMESTAMPTZ deleted_at
    }
```

### 참조 관계

| 컬럼 | 관련 도메인 | 정책 |
| --- | --- | --- |
| broadcast_id | Broadcast | 채팅이 속한 방송 |
| sender_id | Member | 일반 메시지 작성자 |
| source_donation_id | Donation | 시스템 후원 메시지의 원본 |

---

## 4. REST, STOMP, Swagger 설계, 아키텍처

### 4.1 REST API

| Method | Endpoint | 기능 | 권한 |
| --- | --- | --- | --- |
| GET | /api/v1/broadcasts/{id}/chats | 기록 조회 | 공개 |
| DELETE | /api/v1/broadcasts/{id}/chats/{messageId} | 삭제 | 작성자·방송자 |

### 4.2 STOMP

- 연결 Endpoint: `/ws/chat`
- 발신 Destination: `/app/chat/{broadcastId}/send`
- 구독 Destination: `/topic/chat/{broadcastId}`
- 개인 오류 Destination: `/user/queue/errors`

### 4.3 메시지 전송 요청

```
{
  "clientMessageId": "f0c1bdb4-5e22-45b1-a82d-05a11e976e63",
  "content": "안녕하세요!"
}
```

### 4.4 메시지 수신 응답

```
{
  "messageId": 1001,
  "broadcastId": 10,
  "senderId": 3,
  "senderNickname": "시청자01",
  "messageType": "TEXT",
  "content": "안녕하세요!",
  "createdAt": "2026-11-17T01:00:00Z"
}
```

### 4.5 삭제 이벤트

```
{
  "type": "MESSAGE_DELETED",
  "broadcastId": 10,
  "messageId": 1001
}
```

### 4.6 Swagger

- ApiV1ChatController
- ApiV1ChatSpec
- Tag: Chat

Swagger 대상:

- 기록 조회
- 페이징
- 메시지 삭제
- 인증·권한
- 400/401/403/404/409

STOMP 송신·구독 계약은 Swagger로 대체하지 않고 별도의 WebSocket 메시지 명세에 작성한다.

### 4.7 **Architecture**

```mermaid
flowchart TD
    VIEW["React Live Chat"]
    DB[("PostgreSQL")]
    REDIS[("Redis")]
    B["Broadcast 공개 계약"]
    DON["DonationCompletedEvent"]

    subgraph IN["Chat / in"]
        REST["ApiV1ChatController"]
        SPEC["ApiV1ChatSpec"]
        WS["ChatStompController"]
        LISTENER["DonationEventListener"]
    end

    subgraph APP["Chat / app"]
        FACADE["ChatFacade"]
        SEND["SendChatMessageUseCase"]
        QUERY["ChatQueryService"]
        DELETE["DeleteChatMessageUseCase"]
        PURGE["PurgeExpiredChatUseCase"]
    end

    subgraph DOMAIN["Chat / domain"]
        MESSAGE["ChatMessage"]
    end

    subgraph OUT["Chat / out"]
        REPO["ChatMessageRepository"]
        RATE["ChatRateLimitAdapter"]
        PUB["StompMessagePublisher"]
    end

    VIEW --> REST
    VIEW <-->|"STOMP"| WS
    REST -.->|"implements"| SPEC
    REST --> FACADE
    WS --> FACADE

    FACADE --> SEND
    FACADE --> QUERY
    FACADE --> DELETE

    SEND --> B
    SEND --> RATE
    RATE --> REDIS
    SEND --> MESSAGE
    MESSAGE --> REPO
    QUERY --> REPO
    DELETE --> REPO
    REPO --> DB

    SEND --> PUB
    PUB --> VIEW

    DON --> LISTENER
    LISTENER --> FACADE
    PURGE --> REPO
```

**채팅 송신 흐름**

```mermaid
sequenceDiagram
    participant U as React
    participant WS as STOMP Controller
    participant C as Chat Service
    participant B as Broadcast
    participant R as Redis
    participant DB as PostgreSQL
    participant P as STOMP Broker

    U->>WS: SEND chat message
    WS->>C: Authenticated memberId
    C->>B: Assert LIVE
    C->>R: Check rate limit
    C->>DB: Save message
    DB-->>C: Commit success
    C->>P: Publish message
    P-->>U: Broadcast to subscribers

```

Broadcast가 INTERRUPTED 또는 ENDED이면 메시지 저장과 전송을 거부한다.

---

## 5. 인증·보안·보관 정책

### 5.1 WebSocket 인증

- STOMP CONNECT 단계 인증
- 서버 Principal 사용
- 비로그인 읽기 연결과 로그인 쓰기 연결 구분
- SEND는 로그인 사용자만
- 발신자 ID 위조 차단
- JWT 만료 및 로그인 세션 폐기 정책 적용
- Destination별 인가
- `/topic/**`로의 직접 SEND 차단
- Origin·CSRF 정책 적용

### 5.2 메시지 보안

- 빈 메시지 거부
- 길이 제한
- XSS 안전 렌더링
- Rate Limit
- 삭제 권한 검증
- 오류 메시지에 내부 데이터 비노출

### 5.3 30일 삭제

- PostgreSQL created_at 기준
- 정기 Scheduler 실행
- 물리 삭제 전 조회에서 만료 메시지 제외
- 작은 단위로 반복 삭제
- 삭제 실패 시 다음 실행에서 재시도
- MyBatis는 삭제 성능 최적화가 필요한 경우에만 도입

### 5.4 다중 인스턴스 확장

초기 단일 JVM에서는 Spring Simple Broker를 사용한다.

다중 서버 구성 시 Redis Pub/Sub 기반 서버 간 중계 또는 별도 STOMP Broker Relay를 검토한다.

Redis Pub/Sub는 영구 메시지 저장을 보장하지 않는다.

---

## 6. 패키지 구조 및 모듈 경계

```
chat/
├── in/
│   ├── ApiV1ChatController.java
│   ├── ApiV1ChatSpec.java
│   ├── ChatStompController.java
│   ├── BroadcastEventListener.java
│   ├── DonationCompletedEventListener.java
│   └── dto/
│       ├── ChatSendRequest.java
│       ├── ChatMessageResponse.java
│       └── ChatHistoryResponse.java
├── app/
│   ├── ChatFacade.java
│   ├── SendChatMessageUseCase.java
│   ├── DeleteChatMessageUseCase.java
│   ├── CreateDonationChatUseCase.java
│   ├── ChatQueryService.java
│   └── PurgeExpiredChatUseCase.java
├── domain/
│   ├── ChatMessage.java
│   ├── ChatMessageType.java
│   └── ChatException.java
└── out/
    ├── ChatMessageRepository.java
    ├── ChatRateLimitAdapter.java
    ├── StompMessagePublisher.java
    └── mybatis/  (필요 시)
```

### Chat 소유

- 채팅 메시지 및 삭제
- WebSocket/STOMP 처리
- Rate Limit
- 채팅 기록 및 보관

### Chat 비소유

- 방송 상태의 최종 판단
- 회원 토큰 발급
- 실제 결제
- 영상 송출

---

## 7. 이벤트 정책

### 소비

- BroadcastStartedEvent
- BroadcastInterruptedEvent
- BroadcastResumedEvent
- BroadcastEndedEvent
- BroadcastDeletedEvent
- DonationCompletedEvent

### 발행 후보

- ChatMessageCreatedEvent
- ChatMessageDeletedEvent

일반 채팅 메시지 전달은 STOMP로 처리한다.

방송 상태 이벤트는 클라이언트 상태 전파에 사용하지만, 실제 SEND 허용 여부는 Broadcast의 현재 상태를 확인한다.

Donation 알림은 sourceDonationId UNIQUE로 중복을 방지한다.

---

## 8. 테스트 명세

| ID | 테스트 | 기대 결과 |
| --- | --- | --- |
| CHAT-01 | LIVE 메시지 | 저장·전파 |
| CHAT-02 | 비로그인 구독 | 허용 |
| CHAT-03 | 비로그인 SEND | 거부 |
| CHAT-04 | 다른 방송 메시지 | 혼입 없음 |
| CHAT-05 | 기록 조회 | 성공 |
| CHAT-06 | 작성자 삭제 | 성공 |
| CHAT-07 | 타인 삭제 | 403 |
| CHAT-08 | 방송 소유자 삭제 | 성공 |
| CHAT-09 | INTERRUPTED SEND | 차단 |
| CHAT-10 | LIVE 복구 SEND | 허용 |
| CHAT-11 | ENDED SEND | 차단 |
| CHAT-12 | Rate Limit | 차단 |
| CHAT-13 | JWT 만료·폐기 | 쓰기 차단 |
| CHAT-14 | clientMessageId 중복 | 1건 |
| CHAT-15 | 도네이션 중복 이벤트 | 1건 |
| CHAT-16 | 연결 복구 | 누락 조회 |
| CHAT-17 | 30일 만료 | 삭제 |
| CHAT-18 | 삭제 배치 반복 | 안전 |
| CHAT-19 | XSS | 안전 출력 |
| CHAT-20 | 동시 다수 사용자 | 정합성 |
| CHAT-21 | REST Swagger | 명세 일치 |
| CHAT-22 | STOMP 계약 | 별도 테스트 통과 |

---

## 9. 개발 체크리스트

- [ ]  ChatMessage Entit
- [ ]  JPA Repository
- [ ]  STOMP 설정
- [ ]  WebSocket 인증
- [ ]  Destination 인가
- [ ]  메시지 저장·전파
- [ ]  기록 조회 API
- [ ]  메시지 삭제
- [ ]  Redis Rate Limit
- [ ]  접속 상태
- [ ]  재연결·누락 복구
- [ ]  INTERRUPTED 처리
- [ ]  Donation 알림
- [ ]  30일 만료 Scheduler
- [ ]  React 채팅 UI
- [ ]  ApiV1ChatSpec
- [ ]  Swagger REST 문서
- [ ]  STOMP 메시지 명세
- [ ]  동시성·부하 테스트

---

## 10. 완료 기준

방송 상태에 따라 실시간 채팅이 정확하게 활성화·차단되어야 한다.

비로그인 사용자는 읽고, 로그인 사용자는 LIVE 중 작성할 수 있어야 한다.

메시지는 저장·재조회·재연결 복구가 가능해야 한다.

30일 만료 메시지 자동 삭제와 후원 알림 중복 방지가 정상 동작해야 한다.

REST API는 Swagger Spec과 일치하고 STOMP 계약은 별도로 문서화되어야 한다.

---

## 11. **Chat module 공통 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 모듈 책임 | 방송별 실시간 채팅, 메시지 저장·조회·삭제, Rate Limit, 접속 상태 및 보관 관리 | Chat §1, §6 | 확정 |
| 아키텍처 | in / app / domain / out 구조 | Overview §4.3, Chat §6 | 확정 |
| 실시간 통신 | Spring WebSocket / STOMP | Chat §1 | 확정 |
| 메시지 브로커 | 초기 단일 JVM 환경에서 Spring Simple Broker 사용 | Chat §5.4 | 확정 |
| 데이터베이스 | PostgreSQL | Chat §1 | 확정 |
| 데이터 접근 | Spring Data JPA 기본, 대량 조회·삭제의 성능상 필요성이 확인되는 경우 MyBatis 검토 | Chat §1, §5.3 | 확정 |
| DB 마이그레이션 | Flyway 사용 | Overview §5.4 | 확정 |
| Redis 활용 | Rate Limit 및 채팅 접속 상태 관리 | Chat §3 | 확정 |
| 메시지 원본 저장 | PostgreSQL에 영속 저장하며 Redis에는 영구 원본을 저장하지 않음 | Chat §3 | 확정 |
| 채팅방 식별 | broadcastId 기반으로 방송 하나당 논리적 채팅방 하나 제공 | C-01 | 확정 |
| 채팅방 테이블 | 별도의 chat_rooms 테이블을 생성하지 않음 | C-01 | 확정 |
| 채팅 읽기 | 비로그인 사용자도 공개 방송의 채팅 구독 및 기록 조회 가능 | C-02, C-05 | 확정 |
| 채팅 작성 | 로그인 사용자만 작성 가능하며 서버에서 인증된 memberId 사용 | C-03 | 확정 |
| READY 상태 | 일반 메시지 작성 차단, 조회 차단 또는 빈 기록 반환 | C-08, CH-U01 | 일부 미확정 |
| LIVE 상태 | 채팅 조회 및 일반 메시지 작성 허용 | C-08 | 확정 |
| INTERRUPTED 상태 | 채팅 조회 허용, 일반 메시지 작성 차단 | C-08 | 확정 |
| ENDED 상태 | 채팅 조회 허용, 일반 메시지 작성 차단 | C-08 | 확정 |
| 방송 재연결 | Broadcast가 LIVE로 복구되면 일반 메시지 작성 재허용 | C-08 | 확정 |
| 방송 삭제 | 삭제된 방송의 채팅 기록 접근 및 보관·삭제 정책 결정 필요 | CH-U02 | 미확정 |
| 방송 상태 판단 | Broadcast 공개 계약을 통해 현재 상태를 검증하며 Chat이 방송 상태를 직접 변경하지 않음 | Chat §6, §7 | 확정 |
| 방송 상태 이벤트 | BroadcastStartedEvent, BroadcastInterruptedEvent, BroadcastResumedEvent, BroadcastEndedEvent, BroadcastDeletedEvent 소비 | Chat §7 | 확정 |
| 방송 상태 경쟁 조건 | 방송 상태 전환과 메시지 저장이 동시에 발생하는 경우의 허용 기준 및 트랜잭션 경계 결정 필요 | CH-U04 | 미확정 |
| 메시지 유형 | TEXT / SYSTEM / DONATION | Chat §3 | 확정 |
| 메시지 길이 | 최대 300자 | C-03, C-07 | 확정 |
| 메시지 입력 검증 | 빈 메시지 거부, Unicode 문자 수·공백·개행 처리 세부 기준 결정 필요 | C-03, CH-U05 | 일부 미확정 |
| 메시지 멱등성 | UNIQUE(sender_id, client_message_id)를 통한 중복 저장 방지 | C-03, Chat §3 | 확정 |
| 멱등성 충돌 | 동일 clientMessageId에 다른 본문 또는 broadcastId가 전달되는 경우의 처리 정책 결정 필요 | CH-U06 | 미확정 |
| 메시지 저장·전파 | PostgreSQL 트랜잭션 커밋 성공 이후 STOMP Topic으로 실시간 전파 | C-03, C-04 | 확정 |
| 메시지 전파 실패 | DB에 저장된 메시지를 기록 조회 API를 통해 복구 | C-10 | 확정 |
| 메시지 전파 순서 | 동시 저장·커밋·전파 과정에서 순서가 역전되는 경우의 처리 기준 결정 필요 | CH-U07 | 미확정 |
| 방송별 메시지 격리 | 해당 broadcastId의 Topic으로만 메시지를 전파 | C-04 | 확정 |
| 메시지 수신 정보 | messageId, broadcastId, senderId, senderNickname, messageType, content, createdAt | Chat §4.4 | 확정 |
| 발신자 닉네임 | 작성 시점 스냅샷 저장 또는 현재 닉네임 조회 방식 결정 필요 | CH-U12 | 미확정 |
| 기록 조회 | 기본 30건, 커서 기반 페이지네이션 | C-05 | 확정 |
| 기록 조회 필터링 | 논리 삭제 및 30일 만료 메시지 제외 | C-05, Chat §5.3 | 확정 |
| 작성자 삭제 권한 | 작성자는 자신의 메시지 삭제 가능 | C-06 | 확정 |
| 방송 소유자 삭제 권한 | 방송 소유자는 자신의 방송에 속한 메시지 관리 삭제 가능 | C-06 | 확정 |
| 메시지 삭제 방식 | 논리 삭제 후 보관기간 만료 시 물리 삭제 | C-06 | 확정 |
| 삭제 이벤트 | MESSAGE_DELETED 이벤트를 해당 방송 Topic으로 실시간 전파 | C-06, Chat §4.5 | 확정 |
| 삭제된 메시지 보호 | 일반 API에서 삭제된 메시지 본문 노출 금지 | C-06 | 확정 |
| 삭제 세부 정책 | 반복 삭제 및 SYSTEM·DONATION 메시지 삭제 권한 결정 필요 | CH-U10 | 미확정 |
| Rate Limit 기준 | 회원별 초당 최대 2건, 10초당 최대 10건 | C-07, Chat §3 | 확정 |
| Rate Limit 원자성 | Redis 원자적 연산을 통해 동시 요청 및 다중 연결에 의한 제한 우회 방지 | C-07 | 확정 |
| Rate Limit 초과 | 메시지 저장 및 실시간 전파 차단 | C-07 | 확정 |
| Rate Limit 설정 | 운영 설정을 통해 제한값 변경 가능 | C-07 | 확정 |
| Rate Limit 세부 정책 | 제한 알고리즘, Redis 장애 대응, 멱등 요청의 제한 차감 여부 결정 필요 | CH-U08 | 미확정 |
| WebSocket 연결 Endpoint | `/ws/chat` | Chat §4.2 | 확정 |
| STOMP 발신 Destination | `/app/chat/{broadcastId}/send` | Chat §4.2 | 확정 |
| STOMP 구독 Destination | `/topic/chat/{broadcastId}` | Chat §4.2 | 확정 |
| STOMP 개인 오류 Destination | `/user/queue/errors` | Chat §4.2 | 확정 |
| WebSocket 인증 | STOMP CONNECT 단계 인증 및 기존 Member 인증 체계 재사용 | Chat §5.1 | 확정 |
| WebSocket Principal | 서버 Principal을 사용하고 클라이언트의 발신자 ID 위조 차단 | Chat §5.1 | 확정 |
| Destination 인가 | CONNECT·SUBSCRIBE·SEND 권한 검증 및 `/topic/**` 직접 SEND 차단 | Chat §5.1 | 확정 |
| WebSocket 보안 | Origin·CSRF 정책 적용 | Chat §5.1 | 확정 |
| JWT 만료 및 세션 폐기 | JWT 만료 및 로그아웃에 따른 쓰기 권한 차단 | C-10, Chat §5.1 | 확정 |
| WebSocket 인증 세부 정책 | JWT 쿠키, CONNECT 인증 방식, 토큰 갱신 및 세션 폐기의 기존 Member 구현 연계 방식 결정 필요 | CH-U03 | 미확정 |
| 자동 재연결 | FE에서 WebSocket 자동 재연결 구현 | C-10 | 확정 |
| 재연결 인증 | 재연결 시 JWT 및 로그인 세션 재검증 | C-10 | 확정 |
| 누락 메시지 복구 | 마지막 수신 메시지 ID 이후의 기록을 REST API로 조회 | C-05, C-10 | 확정 |
| 메시지 중복 표시 방지 | FE에서 messageId 기준으로 중복 제거 | C-04, C-10 | 확정 |
| 재연결 세부 정책 | REST 조회와 STOMP 구독 사이의 경쟁 조건, 동시 메시지 발생, 단절 중 삭제 상태 복구 방식 결정 필요 | CH-U09 | 미확정 |
| 접속 상태 관리 | Redis에 WebSocket 접속 상태 저장 및 TTL 적용 | C-12 | 확정 |
| 비정상 연결 종료 | 비정상 종료 및 중복 탭에 대한 접속 상태 정리 | C-12 | 확정 |
| 채팅 접속자 수 | 채팅 접속자 수와 MediaMTX 방송 시청자 수를 별도 지표로 관리 | C-12 | 확정 |
| 접속자 집계 기준 | 연결 수 또는 사용자 수 기준, 익명 사용자 및 중복 탭 처리 방식 결정 필요 | CH-U11 | 미확정 |
| 메시지 보관기간 | createdAt 기준 30일 | C-11 | 확정 |
| 만료 메시지 삭제 | 매일 1회 Scheduler를 통해 물리 삭제 | C-11 | 확정 |
| 삭제 배치 크기 | 초기 1,000건 단위로 반복 삭제 | C-11 | 확정 |
| 삭제 배치 장애 복구 | 삭제 실패 시 재시도하고 대량 삭제에 따른 트랜잭션 부담 제한 | C-11 | 확정 |
| 삭제 배치 세부 정책 | 실행 시각, 트랜잭션 처리 단위, 실패 재시도 방식 결정 필요 | CH-U13 | 미확정 |
| 데이터 삭제 범위 | 채팅 메시지 삭제 정책과 댓글·후원·녹화 데이터 삭제 정책 분리 | C-11 | 확정 |
| 후원 알림 | DonationCompletedEvent 소비 후 DONATION 메시지 생성 및 실시간 전파 | C-09 | 확정 |
| 후원 알림 멱등성 | UNIQUE(source_donation_id)를 통한 중복 생성 방지 | C-09, Chat §3 | 확정 |
| 후원 알림 정보 | 후원자·금액·후원 메시지 제공 | C-09 | 확정 |
| 후원 알림 보관기간 | 일반 채팅과 동일하게 30일 보관하며 원본 후원 거래는 유지 | C-09 | 확정 |
| 후원 알림 세부 정책 | 금액 데이터 모델, 방송 종료 후 승인 처리, 만료 삭제 이후 오래된 이벤트 재처리 정책 결정 필요 | CH-U14 | 미확정 |
| REST API 문서화 | ApiV1ChatController와 ApiV1ChatSpec 분리 및 Swagger Chat 그룹 적용 | Overview §4.3, Chat §4.6 | 확정 |
| STOMP 계약 문서화 | OpenAPI와 분리하여 WebSocket/STOMP 메시지 계약 관리 | Chat §4.6 | 확정 |
| XSS 방어 | 사용자 메시지의 안전한 렌더링 및 스크립트 실행 방지 | Chat §5.2 | 확정 |
| 오류 응답 보안 | 내부 데이터 및 구현 정보 노출 방지 | Chat §5.2 | 확정 |
| 모듈 데이터 소유권 | Chat은 채팅 메시지, 삭제, 접속 상태, Rate Limit 및 보관 정책을 소유 | Chat §6 | 확정 |
| 모듈 간 참조 | 다른 모듈의 Entity·Repository 직접 참조 금지, ID 및 공개 계약 사용 | Overview §4.4, §5.4 | 확정 |
| Member 연계 | 기존 인증 기반 및 회원 관련 공개 계약 재사용 | Overview §4.4, Chat §5.1 | 확정 |
| Broadcast 연계 | 방송 상태·존재 여부·소유권을 공개 계약 및 상태 이벤트로 확인 | Chat §6, §7 | 확정 |
| Streaming 연계 | Streaming 및 MediaMTX에 직접 의존하지 않고 Broadcast 상태를 기준으로 동작 | 모듈 경계 설계안 | 권장 |
| Donation 연계 | 결제 처리에 직접 관여하지 않고 DonationCompletedEvent 소비 | C-09, Chat §6 | 확정 |
| 일반 채팅 Outbox | 초기에는 도입하지 않고 DB 커밋 후 전파 및 기록 조회를 통한 복구 적용 | 구현 설계안 | 권장 |
| 다중 인스턴스 확장 | 초기 단일 JVM 사용, 다중 서버 확장 시 Redis Pub/Sub 또는 STOMP Broker Relay 검토 | Chat §5.4 | 확정 |
| Frontend | React 기반 채팅 UI, PC·모바일 채팅 로직 재사용 | Chat §1, 구현 설계안 | 일부 미확정 |
| 초기 문서 | 기존 모듈의 기획·정책·테스트 명세·진행 기록 관리 방식 재사용 | CH-W00 | 계획 |
| 단위·통합 테스트 | 도메인 규칙, PostgreSQL, Redis, WebSocket/STOMP, 인증·인가 및 계약 검증 | Chat §8 | 확정 |
| 동시성 검증 | 메시지 멱등성, Rate Limit, 방송 상태 전환 경쟁, 삭제 및 접속 상태 정합성 검증 | Chat §8, CH-BE-11 | 계획 |
| 부하 테스트 | 동시 접속·구독·메시지 송수신, 처리량·지연시간·오류율·리소스 사용량 측정 | Chat §9, CH-BE-11 | 계획 |
| 부하 테스트 세부 기준 | 목표 동시 접속자 수, 메시지 처리량, 측정 환경 및 도구 결정 필요 | CH-U15 | 미확정 |
| 개발 원칙 | 사이드 프로젝트 완성도와 개발 속도의 균형 유지, 백엔드 핵심 설계 및 검증 집중 | 사용자 정의 정책 | 확정 |
| 모듈 설계 원칙 | 낮은 결합도와 높은 응집도, 책임·데이터 소유권·공개 계약 분리 | 사용자 정의 정책 | 확정 |

---

## **구현 우선순위 및 순서**

**BE 구현 계획**

| Issue | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| CH-W00 | Chat 모듈 초기 기획 및 설계 문서 구성 | Member·Broadcast·Streaming 관련 계약 확인 | 기존 기획 원문 정리, 미결정 정책 검토, 모듈 경계, ERD, REST·STOMP 계약, 구현 순서, 테스트 명세 및 진행 관리 문서 작성 |
| CH-BE-01 | Chat 도메인 및 DB 기반 구성 | CH-W00 | ChatMessage Entity, MessageType Enum, 도메인 예외, JPA Repository, Flyway Migration, ID 기반 모듈 참조, UNIQUE 제약조건 및 조회·만료 삭제 인덱스 구성, 도메인·PostgreSQL 통합 테스트 통과 |
| CH-BE-02 | 채팅 기록 조회 REST API 및 커서 페이지네이션 | CH-BE-01 | 공개 방송 기록 조회, 비로그인 접근, 기본 30건 커서 페이지네이션, 정렬, 논리 삭제·만료 메시지 제외, 방송별 기록 격리, Controller·Swagger Spec 및 API 테스트 완료 |
| CH-BE-03 | WebSocket/STOMP 기반 및 인증·인가 | CH-W00, Member | Spring Simple Broker, WebSocket Endpoint, STOMP Destination, CONNECT 인증, 비로그인 구독, 로그인 사용자 SEND, Principal, JWT 만료·세션 폐기 검증, 직접 Topic SEND 차단, Origin·CSRF, Caddy 연결 호환 및 보안 테스트 완료 |
| CH-BE-04 | 메시지 작성·영속 저장·실시간 전파 | CH-BE-01, CH-BE-03, Broadcast | ChatStompController, ChatFacade, SendChatMessageUseCase, 메시지 입력 검증, Broadcast LIVE 상태 검증, clientMessageId 멱등성, PostgreSQL 저장, 커밋 후 실시간 전파, 개인 오류 응답, 동시 중복 저장 및 롤백 시 전파 방지 검증 |
| CH-BE-05 | Redis 기반 Rate Limit 및 도배 방지 | CH-BE-04 | 회원별 초당 2건·10초당 10건 제한, Redis 원자적 연산, TTL, 운영 설정값, 제한 초과 시 저장·전파 차단, 동시 요청·다중 연결·시간 경계·Redis 장애 검증 |
| CH-BE-06 | 방송 상태 이벤트 연동 및 채팅 제어 | CH-BE-03, CH-BE-04, Broadcast | Broadcast 시작·중단·복구·종료·삭제 이벤트 소비, 방송 상태 실시간 전파, 상태별 채팅 작성 제어, 현재 Broadcast 상태 기반 검증, 이벤트 지연·누락 및 상태 전환 경쟁 처리 검증 |
| CH-BE-07 | 메시지 삭제 및 관리 권한 | CH-BE-02, CH-BE-03, CH-BE-04 | 메시지 삭제 REST API, 작성자·방송 소유자 권한 검증, 논리 삭제, MESSAGE_DELETED 전파, 삭제 본문 비노출, 다른 방송 메시지 삭제 방지, 반복·동시 삭제 검증 및 Swagger 명세 완료 |
| CH-BE-08 | 재연결 및 누락 메시지 복구 계약 | CH-BE-02~04, CH-BE-06, CH-BE-07 | 마지막 수신 messageId 이후 기록 조회, 누락 기록 페이지네이션, 중복 제거 계약, 단절 중 삭제 상태 보정, 재연결 인증 검증, STOMP 전파 실패 복구, 조회·구독 경쟁 조건 및 동시 메시지 발생 검증 |
| CH-BE-09 | Redis 기반 접속 상태 및 접속자 수 | CH-BE-03, CH-BE-06 | WebSocket 연결 식별, 방송별 Redis 접속 상태 관리, TTL, 정상·비정상 종료 처리, 중복 탭 처리, 방송별 채팅 접속자 수 제공, 동시 접속·반복 해제·TTL 만료 검증 |
| CH-BE-10 | 30일 메시지 보관 및 만료 삭제 배치 | CH-BE-01, CH-BE-02, CH-BE-07 | createdAt 기준 30일 보관, 매일 1회 Scheduler 실행, 초기 1,000건 단위 반복 물리 삭제, 트랜잭션 부담 제한, 삭제 실패 재시도, 만료 경계·대량 삭제·반복 실행·중간 실패 복구 검증, 삭제 쿼리 실행 계획 확인 |
| CH-BE-11 | Chat 통합·동시성·보안·부하 검증 | CH-BE-01~10 | 실제 STOMP·PostgreSQL·Redis 통합 검증, 메시지 멱등성·Rate Limit·방송 상태 경쟁·삭제 경쟁·접속 상태 정합성 검증, 연결 단절·전파 실패·서버 재시작 복구, 동시 접속·메시지 부하 테스트 및 성능 측정, REST·STOMP 계약과 모듈 경계 검증 |
| CH-BE-12 | Donation 완료 이벤트 및 후원 채팅 알림 | CH-BE-04, CH-BE-10, Donation | DonationCompletedEvent 소비, DONATION 메시지 생성, 후원자·금액·메시지 제공, sourceDonationId 기반 멱등성, 커밋 후 실시간 전파, 30일 보관 정책 적용, 원본 후원 거래 보존, 중복·동시 이벤트 및 재처리 검증 |

## **FE 구현 계획**

| Issue | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| CH-FE-01 | 채팅 REST API 및 WebSocket/STOMP 기반 | CH-BE-02, CH-BE-03 | 기존 공통 REST Client 재사용, STOMP Client 구성, 요청·응답 및 메시지 타입 정의, Destination 계약 적용, WebSocket 연결·구독·구독 해제·종료 및 자원 정리, 통신 계층 테스트 완료 |
| CH-FE-02 | 실시간 채팅 UI 및 이전 기록 조회 | CH-FE-01, CH-BE-04 | React 방송 상세·시청 화면 채팅 패널, 비로그인 읽기, 실시간 메시지 수신 및 표시, 이전 기록 커서 페이지네이션, 메시지 정렬·중복 제거, XSS 안전 렌더링, 채팅 UI 테스트 완료 |
| CH-FE-03 | 메시지 작성·삭제 및 오류 처리 | CH-FE-02, CH-BE-05, CH-BE-07 | 로그인 사용자 메시지 입력·전송, 최대 300자 검증, clientMessageId 생성 및 재시도 처리, Rate Limit 및 서버 오류 표시, 작성자·방송 소유자 삭제 UI, MESSAGE_DELETED 실시간 반영, 권한·입력·삭제 테스트 완료 |
| CH-FE-04 | 방송 상태 연동·자동 재연결·누락 복구 | CH-FE-01~03, CH-BE-06, CH-BE-08 | 방송 상태별 입력 활성화·비활성화, WebSocket 자동 재연결, JWT·로그인 세션 관련 처리, REST 누락 메시지 복구, 실시간 메시지와 조회 결과 병합, 중복·삭제 상태 보정, 연결 경쟁 조건 및 로그아웃·인증 만료 테스트 완료 |
| CH-FE-05 | 채팅 접속자 수 표시 및 Chat 통합 E2E 검증 | CH-FE-01~04, CH-BE-09~11 | 채팅 접속자 수 표시, 실제 방송 시청자 수와 구분, PC·모바일 채팅 UI 검증, 다중 브라우저 실시간 채팅, 비로그인 조회·로그인 작성·삭제·도배 방지·방송 중단·종료·재연결·누락 복구 E2E 검증 |
| CH-FE-06 | 후원 채팅 메시지 UI 및 연동 | CH-FE-02, CH-BE-12 | DONATION 메시지 유형 렌더링, 후원자·금액·메시지 표시, 실시간 수신 및 이전 기록 조회 연계, 중복 표시 방지, 재연결 복구 및 삭제 처리, Donation 연계 테스트 완료 |

### 초기 구현에서 주의할 점

- 채팅 송신 성공과 DB 커밋을 분리하지 않는다.
- DB 저장 이전에 성공 메시지를 전송하지 않는다.
- 메시지 전송 실패 시 조회 API로 누락 기록을 복구한다.
- JWT 쿠키와 STOMP 연결 인증 정책을 일치시킨다.
- 재연결 및 방송 종료로 인한 쓰기 제한을 서버에서 검증한다.
