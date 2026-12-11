# streaming — source-plan (기획안 원문)

Streaming 모듈 기획안 원문을 **수정하지 않고** 보관하는 입력 기록이다([ST-D001](decisions.md#1-확정-결정)).
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 머리말

- **현재 규칙이 아니다.** 이 문서와 확정 정책이 다르면 [decisions.md](decisions.md)(`ST-D###`·`ST-U##`),
  [broadcast decisions.md](../broadcast/decisions.md)(`BC-D###`), [policy.md](../policy.md)(`G-D###`)가 우선한다. 원문 본문은 고치지 않고,
  바뀐 내용은 아래 정정표와 결정 ID로만 적는다.
- **버전**: 2026-12-06 채팅으로 받은 Notion "Streaming 기획 명세" 수신본(1~12장)이다. 본문 표기(오탈자·빈 칸 포함)는 수신본 그대로다.
- **추적**: 기능 요구사항 S-01~S-12와 테스트 명세 STR-01~STR-20은 [test-spec.md](test-spec.md)의 `ST-T###`(FE 화면·실기기는
  [FE streaming test-spec](../frontend/streaming/test-spec.md)의 `FE-T###`)로, 구현 순서는 [PROGRESS.md](PROGRESS.md)의 `ST-W##`로 추적한다.
- **Issue 안**: 12장의 ST-BE-01~12·ST-FE-01~10 표는 기획 당시 초안이다. 확정 구성은 [ST-D004](decisions.md#1-확정-결정)와 [PROGRESS.md](PROGRESS.md)다.
  12장 표의 별칭과 확정 별칭은 번호가 다르다(대응은 PROGRESS "원안" 열).
- **11장 "상태" 열**: 11장 표의 "확정"·"추가 결정 필요" 표시는 기획 당시 표시다. 저장소의 결정 상태는 decisions.md가 원본이다.
- **공개 저장소 검토**: 비밀 값·실제 개인정보·내부 주소가 없다(예시 도메인 `stream.example.com`과 예시 UUID만 있음).

### 정정표 ([ST-D001](decisions.md#1-확정-결정))

정정은 원문의 사실·표기 오류를 바로잡는 것이다. 기술 사실 정정(5~7)은 MediaMTX의 실제 이름·경로를 적을 뿐, 그 기능을 쓰는 구현 방식을
채택한다는 결정이 아니다. 구현 방식은 해당 미결(`ST-U##`)에서 정한다.

| # | 원문 위치 | 원문 | 정정 | 근거 |
| --- | --- | --- | --- | --- |
| 1 | 11.6 REST API 경로 5행 | `/api/v1/broadcasts//start` 등 `{id}` 누락 | `/api/v1/broadcasts/{id}/start`·`/reconnect`·`/stop`·`/stream`·`/stream/status`(4.1 기준) | 원문 4.1 |
| 2 | 11.8 "기술 POC" 출처 | `Streaming §11` | Phase 0 POC 기록 [poc-mediamtx-webrtc.md](../testing/poc-mediamtx-webrtc.md)와 원문 9장 체크리스트("WHIP POC"·"WHEP POC") | 원문 11장은 공통 정책 표이며 POC 내용이 없다 |
| 3 | 12장 ST-BE-01·ST-FE-01 선행 | ST-BE-01 선행 "기술 POC", ST-FE-01(기술 POC) 선행 "ST-BE-01" (순환) | ST-BE-01의 선행은 Phase 0 POC(완료 기록), 남은 POC 검증(모바일·다른 기기·외부망)은 확정 ST-BE-01에 통합 | [ST-D004](decisions.md#1-확정-결정) |
| 4 | 12장 ST-BE-10·ST-BE-11 선행 칸 | 칸 안 줄바꿈으로 표가 깨짐 | ST-BE-10: ST-BE-05, ST-BE-07~09 / ST-BE-11: ST-BE-03, ST-BE-06 (원안 번호) | 수신본 표 구조 |
| 5 | 12장 ST-BE-12 선행·완료 기준 | 빈 칸 | 확정 ST-BE-11(통합·동시성 검증)의 선행·완료 기준으로 보완 | [ST-D004](decisions.md#1-확정-결정), [PROGRESS.md](PROGRESS.md) |
| 6 | 2장 S-10, 4.2, 4.6, 7장, 11.5·11.6 Hook 이름 | "Stream Ready / Not Ready" Hook | MediaMTX v1.21.4의 해당 Hook 이름은 `runOnAvailable`·`runOnUnavailable`이다. `runOnReady`·`runOnNotReady`는 폐기된 이름(경고 뒤 새 이름으로 대응). Hook은 HTTP 요청이 아니라 셸 없이 실행되는 외부 명령이다. 원문의 내부 Hook API를 어떻게 받을지는 정하지 않았다 | MediaMTX `v1.21.4` `internal/conf/path.go`·`internal/externalcmd/cmd_os_other.go`·`docs/2-features/19-hooks.md`. 수신 방식 [ST-U05](decisions.md#2-미결) |
| 7 | 4.6 `MediaMtxClient`, 9장 "MediaMTX Control API" | 경로 표기 없음(POC 계획 문서 등에서 `/v3/webrtcsessions`) | v1.21.4 정식 경로는 `/v3/webrtc/sessions/{list,get/:id,kick/:id}`, `/v3/webrtcsessions/...`는 폐기 별칭이다. 사용 범위는 정하지 않았다 | MediaMTX `v1.21.4` `internal/api/api.go`·`api/openapi.yaml`. 사용은 [ST-U03](decisions.md#2-미결)·[ST-U11](decisions.md#2-미결) |
| 8 | 4.3·4.4 `publishUrl`·`playbackUrl` 예시 | 경로에 방송 ID(`/live/10/whip`) | 송출 경로 식별자는 broadcast `stream_path_id`로 정해져 있다(비밀이 아닌 경로 식별자, [BC-D006](../broadcast/decisions.md#1-확정-결정)·[BC-D018](../broadcast/decisions.md#1-확정-결정), [GLOSSARY](../GLOSSARY.md)). 실제 경로 이름은 정하지 않았다 | 경로 이름 [ST-U06](decisions.md#2-미결) |
| 9 | 3장 세션 상태도 | — | 누락 사실만 기록한다: PREPARING·CONNECTING이 만료·실패할 때의 전이, CONNECTING에서 CLOSED로 가는 경우, STOPPING에서 종료 확인이 실패할 때, PREPARING→CONNECTING이 일어나는 시점이 정의돼 있지 않다. 전이 규칙은 정하지 않았다 | 전이 규칙 [ST-U08](decisions.md#2-미결)(ST-BE-02) |
| 10 | 4.6 재연결 순서도 `B-->>P: Reconnect deadline 180s` | Broadcast가 방송자에게 마감을 알림 | Broadcast는 방송자에게 직접 통신하지 않는다. 마감은 Broadcast가 정하고 저장하며([BC-D010](../broadcast/decisions.md#1-확정-결정)) 화면은 REST 조회로 받는다([FE-D102](../frontend/broadcast/decisions.md#1-확정-결정)·[FE-D103](../frontend/broadcast/decisions.md#1-확정-결정)) | 순서도의 표현 오류 |

### 기존 확정 정책과 다른 원문 서술

원문을 고치지 않고, 아래 확정 결정을 따른다. 적용 요지는 [module.md](module.md) 1장이다.

| 원문 | 확정 정책 |
| --- | --- |
| S-09 명시적 종료 순서(인증 폐기 → 연결 종료 → 중단 확인 → ENDED 요청), 11.4 "종료 처리 순서 추가 검토 필요" | ENDED를 먼저 커밋하고 그 뒤 Streaming이 실제 송출을 끊는다([BC-D008](../broadcast/decisions.md#1-확정-결정)·[BC-D060](../broadcast/decisions.md#1-확정-결정)). 차단 실패 복구는 [ST-U04](decisions.md#2-미결) |
| S-08·S-11·4.6 Streaming의 180초 판정·INTERRUPTED 마감 처리·재시작 복구 | 마감 정의·저장·판정과 자동 종료·기동 LIVE 대사는 broadcast 소유([BC-D010](../broadcast/decisions.md#1-확정-결정)·[BC-D062](../broadcast/decisions.md#1-확정-결정)~[BC-D067](../broadcast/decisions.md#1-확정-결정)). Streaming은 받은 `reconnectDeadlineAt`과 송출 허용 조회 결과만 쓴다 |
| S-08 "이전 송출 세션과 구분" | 새 세션 판정은 broadcast 사용 세션 기록([BC-D059](../broadcast/decisions.md#1-확정-결정)) |
| S-05·S-08 소유권·READY·마감 검증 | broadcast 송출 허용 조회([BC-D011](../broadcast/decisions.md#1-확정-결정)·[BC-D055](../broadcast/decisions.md#1-확정-결정))와 송출 확인 명령([BC-D054](../broadcast/decisions.md#1-확정-결정))의 판정을 재사용 |
| S-05 최초 송출 준비 순서(자격증명 발급 → 미디어 트랙 획득) | 화면은 트랙을 먼저 얻고 송출 준비를 요청한다([FE-D114](../frontend/streaming/decisions.md#1-확정-결정)) |
| 4.2 내부 API를 MediaMTX가 직접 호출 | global 체인은 비공개 경로에 인증, 모든 POST에 CSRF를 요구한다([G-D004](../policy.md#3-공통-결정-이력)·[G-D014](../policy.md#3-공통-결정-이력)). 보호 방식은 [ST-U07](decisions.md#2-미결) |

---

# 원문

## 1. 모듈 개요

| 항목 | 내용 |
| --- | --- |
| 모듈명 | Streaming |
| 책임 | 라이브 미디어 송출·시청·연결 제어 |
| 아키텍처 | in / app / domain / out |
| 미디어 프로토콜 | WebRTC |
| 송출 | WHIP |
| 시청 | WHEP |
| 미디어 서버 | MediaMTX |
| 화면 | React |
| 데이터 접근 | Spring Data JPA |
| 선택적 MyBatis | 시청·송출 통계 조회 |
| API 문서화 | Swagger Spec Interface |
| 의존성 | Member 인증, Broadcast 공개 계약 |

### 1.1 목표

- PC 화면·마이크·지원되는 시스템 오디오 송출
- 모바일 카메라·마이크 송출
- 다른 기기에서 실시간 시청
- 방송 소유자 Publish 권한
- MediaMTX 상태 감지
- 송출 세션 관리
- 방송 비정상 중단 및 180초 재연결
- 상태 복구 및 외부 네트워크 대응

---

## 2. 기능 요구사항

### S-01. PC 화면 캡처

- 브라우저 getDisplayMedia 사용
- 모니터·창·탭 선택
- 영상 트랙 획득
- 화면 공유 권한 거부 처리
- 화면 공유 중단 감지

### S-02. 마이크 캡처

- getUserMedia 사용
- 마이크 권한 요청
- 음성 트랙 획득
- 음소거 기능
- 입력 장치 변경 처리

### S-03. 화면 오디오 믹싱

- 화면 공유에서 제공되는 오디오 트랙 확인
- 마이크 트랙과 합성
- Web Audio API 사용
- 하나의 송출 오디오 트랙 구성
- 브라우저가 지원하지 않는 오디오 캡처 시 안내

초기 주요 검증 환경은 Windows Chrome이다.

브라우저의 시스템 오디오 지원 여부에 따라 기능이 제한될 수 있다.

### S-04. 모바일 방송

- getUserMedia로 카메라·마이크 캡처
- 전면·후면 카메라 선택
- 영상·음성 송출
- 카메라·마이크 권한 거부 처리
- 화면 회전 대응
- 모바일 브라우저 및 네트워크 테스트

### S-05. 최초 송출 준비

1. 사용자의 JWT 인증
2. Broadcast 소유권 검증
3. READY 확인
4. StreamSession 생성
5. 방송별 단기 Publish 인증 발급
6. 브라우저 미디어 트랙 획득
7. MediaMTX WHIP 연결
8. 실제 Publish 확인
9. Broadcast LIVE 전환 요청

송출 준비 API의 성공만으로 LIVE가 되지 않는다.

### S-06. 실시간 시청

- LIVE 방송 공개 시청
- WHEP 이용
- 비로그인 시청
- 영상·음성 동시 재생
- 브라우저 자동재생 정책 대응
- 미디어 연결 오류 표시
- 방송 종료 시 재생 중단

### S-07. 비정상 송출 중단

원인:

- 방송자 네트워크 단절
- 브라우저 강제 종료
- 화면 공유 종료
- WebRTC 연결 종료
- MediaMTX 오류

처리:

- 실제 Publish 연결 종료 감지
- 정상 종료 요청과 구분
- Broadcast INTERRUPTED 전환 요청
- 시청자에게 대기 상태 안내
- 180초 재연결 유예 적용

### S-08. 재연결

- 방송 소유자만 가능
- INTERRUPTED 상태 확인
- 서버의 reconnectDeadlineAt 확인
- 단기 인증 재발급
- 새로운 송출 연결 시도
- 이전 송출 세션과 구분
- MediaMTX 실제 Publish 확인
- Broadcast LIVE 복구 요청
- 기한 만료 시 재연결 거부

### S-09. 명시적 송출 종료

- 소유자 권한 검증
- LIVE/INTERRUPTED에서 허용
- 새 Publish 요청 차단
- 기존 송출 인증 폐기
- MediaMTX 활성 송출 연결 종료
- 실제 송출 중단 확인
- Broadcast ENDED 전환 요청
- 브라우저 MediaStream 트랙 종료

### S-10. MediaMTX Hook 처리

- Stream Ready 감지
- Stream Not Ready 감지
- 내부 Hook 출처 검증
- 관련 broadcastId·sessionId 검증
- 중복 이벤트 무시
- 오래된 이벤트 무시
- 현재 연결 상태 조회

### S-11. 상태 대사

- 미디어 서버 상태와 DB 상태 비교
- 서버 재시작 이후 세션 복구
- Hook 누락 시 재조회
- ACTIVE 세션이 실제로 존재하는지 확인
- INTERRUPTED 유예 마감에 따른 처리
- 종료된 세션의 자격증명 무효화

### S-12. 시청자 수

- MediaMTX Reader 연결 정보 활용
- 채팅 접속자 수와 별도 관리
- 일시적 중복 연결 처리
- 연결 종료 시 집계 갱신

정확한 집계 기준은 MediaMTX Reader와 브라우저 세션을 구분하여 설계한다.

---

## 3. 데이터 모델

### stream_sessions

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | UUID | PK |
| broadcast_id | BIGINT | 방송 ID |
| publisher_id | BIGINT | 소유자 ID |
| status | VARCHAR(20) | 세션 상태 |
| connection_id | VARCHAR(150) | MediaMTX 연결 식별자 |
| credential_expires_at | TIMESTAMPTZ | 인증 만료 |
| started_at | TIMESTAMPTZ | 실제 송출 시작 |
| ended_at | TIMESTAMPTZ | 종료 |
| created_at | TIMESTAMPTZ | 생성 |
| updated_at | TIMESTAMPTZ | 수정 |

### 세션 상태

- PREPARING
- CONNECTING
- ACTIVE
- STOPPING
- CLOSED
- FAILED

Broadcast 상태와 StreamSession 상태는 구분한다.

한 방송에 동시에 유효한 Publish 세션이 여러 개 생기지 않도록 조건부 UNIQUE 제약과 동시성 제어를 적용한다.

### **예상 ERD**

Streaming은 실제 WebRTC 송출 세션을 관리한다.

방송 메타데이터는 Broadcast가 소유하며, Streaming에는 송출 세션과 연결 이력을 저장한다.

```mermaid
erDiagram
    direction LR

    stream_sessions {
        UUID id PK
        BIGINT broadcast_id
        BIGINT publisher_id
        VARCHAR status
        VARCHAR connection_id
        TIMESTAMPTZ credential_expires_at
        TIMESTAMPTZ started_at
        TIMESTAMPTZ ended_at
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
    }
```

**다른 도메인과의 논리적 관계**

| 컬럼 | 참조 모듈 | 의미 |
| --- | --- | --- |
| broadcast_id | Broadcast.broadcasts.id | 소속 방송 |
| publisher_id | Member.members.id | 방송 송출자 |

하나의 방송은 재연결을 포함하여 여러 송출 세션 이력을 가질 수 있다.

활성 송출 세션은 방송당 하나만 허용한다.

**세션 상태**

```mermaid
stateDiagram-v2
    [*] --> PREPARING
    PREPARING --> CONNECTING: Publish 준비
    CONNECTING --> ACTIVE: 실제 연결
    CONNECTING --> FAILED: 연결 실패
    ACTIVE --> STOPPING: 종료 요청
    ACTIVE --> CLOSED: 비정상 단절
    STOPPING --> CLOSED: 종료 확인
    FAILED --> [*]
    CLOSED --> [*]
```

---

## 4. API, Swagger 설계, 아키텍처

### 4.1 REST API

| Method | Endpoint | 기능 | 권한 |
| --- | --- | --- | --- |
| POST | /api/v1/broadcasts/{id}/start | 송출 준비 | 소유자 |
| POST | /api/v1/broadcasts/{id}/reconnect | 송출 재연결 | 소유자 |
| POST | /api/v1/broadcasts/{id}/stop | 송출 종료 | 소유자 |
| GET | /api/v1/broadcasts/{id}/stream | 재생 정보 | 공개 |
| GET | /api/v1/broadcasts/{id}/stream/status | 상태 조회 | 공개 |

### 4.2 내부 연동 API

- POST /internal/streaming/auth
- POST /internal/streaming/hooks/ready
- POST /internal/streaming/hooks/not-ready

실제 MediaMTX Hook 및 인증 요청 계약은 사용하는 MediaMTX 버전과 일치시킨다.

내부 API는 외부 Swagger 공개 문서에 기본적으로 포함하지 않는다.

### 4.3 송출 준비 응답

```
{
  "broadcastId": 10,
  "streamSessionId": "f0c1bdb4-5e22-45b1-a82d-05a11e976e63",
  "publishUrl": "https://stream.example.com/live/10/whip",
  "credentialExpiresIn": 300
}
```

### 4.4 시청 정보 응답

```
{
  "broadcastId": 10,
  "status": "LIVE",
  "playbackUrl": "https://stream.example.com/live/10/whep"
}
```

### 4.5 Swagger 문서화

- ApiV1StreamingController
- ApiV1StreamingSpec
- Tag: Streaming

문서화 대상:

- 시작·재연결·종료
- 시청 정보
- 방송 상태 조회
- 소유자 권한
- 180초 재연결 만료
- HTTP 401/403/404/409/503
- 미디어 서버 장애 응답

WHIP/WHEP의 미디어 프로토콜 자체는 일반 REST API와 구분하여 별도 기술 문서로 관리한다.

### 4.6 **Architecture**

```mermaid
flowchart TD
    PC["PC React Studio"]
    MOBILE["Mobile React Studio"]
    VIEWER["React Viewer"]
    MEDIA["MediaMTX"]
    DB[("PostgreSQL")]
    BROADCAST["Broadcast 공개 계약"]

    subgraph IN["Streaming / in"]
        CTRL["ApiV1StreamingController"]
        SPEC["ApiV1StreamingSpec"]
        HOOK["MediaMtxHookController"]
    end

    subgraph APP["Streaming / app"]
        FACADE["StreamingFacade"]
        PREPARE["PrepareStreamUseCase"]
        RECONNECT["ReconnectStreamUseCase"]
        STOP["StopStreamUseCase"]
        RECONCILE["ReconcileStreamUseCase"]
    end

    subgraph DOMAIN["Streaming / domain"]
        SESSION["StreamSession"]
    end

    subgraph OUT["Streaming / out"]
        REPO["StreamSessionRepository"]
        CLIENT["MediaMtxClient"]
    end

    PC --> CTRL
    MOBILE --> CTRL
    VIEWER --> CTRL
    CTRL -.->|"implements"| SPEC
    CTRL --> FACADE

    FACADE --> PREPARE
    FACADE --> RECONNECT
    FACADE --> STOP
    FACADE --> RECONCILE

    PREPARE --> BROADCAST
    RECONNECT --> BROADCAST
    STOP --> BROADCAST

    PREPARE --> SESSION
    RECONNECT --> SESSION
    STOP --> SESSION
    SESSION --> REPO
    REPO --> DB

    PC <-->|"WebRTC WHIP"| MEDIA
    MOBILE <-->|"WebRTC WHIP"| MEDIA
    VIEWER <-->|"WebRTC WHEP"| MEDIA

    MEDIA -->|"Ready / NotReady"| HOOK
    HOOK --> RECONCILE
    RECONCILE --> BROADCAST
    RECONCILE --> CLIENT
    CLIENT --> MEDIA
```

**핵심 구조**

- **제어 경로**
    
    브라우저 → Spring Boot → StreamingFacade → Broadcast 권한 검증 → Publish 준비
    
- **미디어 경로**
    
    방송자 브라우저 → MediaMTX → 시청자 브라우저
    
    영상·음성 데이터는 Spring Boot Controller를 통과하지 않는다.
    
- **실제 방송 상태 확정**
    
    MediaMTX Ready/NotReady → Streaming Hook 처리 → 현재 세션 검증 → Broadcast 상태 변경
    

**재연결 처리 흐름**

```mermaid
sequenceDiagram
    participant P as Publisher
    participant S as Streaming
    participant M as MediaMTX
    participant B as Broadcast

    P->>M: WHIP Publish
    M-->>S: Stream Ready
    S->>B: Mark LIVE

    M-->>S: Unexpected Stream NotReady
    S->>B: Mark INTERRUPTED
    B-->>P: Reconnect deadline 180s

    alt 180초 이내
        P->>S: Reconnect request
        S->>B: Owner and deadline check
        S-->>P: New publish credential
        P->>M: New WHIP Publish
        M-->>S: New Stream Ready
        S->>B: Resume LIVE
    else 180초 만료
        B->>B: Scheduled ENDED transition
        S->>M: Revoke or close publisher
    end
```

---

## 5. 미디어 및 보안 정책

### 5.1 Publish 인증

- 방송 소유자 검증
- 방송별 단기 인증
- MediaMTX 외부 HTTP 인증
- Publish/Read 권한 분리
- 송출 종료 시 Publish 권한 폐기
- Member JWT를 미디어 서버 Publish 자격증명으로 직접 사용하지 않음

### 5.2 WebRTC

- HTTPS 사용
- ICE 주소 설정
- UDP 포트 설정
- 필요할 경우 TURN 도입
- PC·모바일 실기기 검증
- 재생 오류 처리

### 5.3 재연결

- 180초 유예
- 브라우저 카운트다운은 안내용
- 서버가 마감 시각 판정
- 새로운 송출 세션의 실제 연결 성공 확인
- 오래된 Hook 무시
- 재연결과 자동 종료 경쟁 방지

### 5.4 미디어 서버 보안

- Control API 내부 전용
- 내부 인증 API 보호
- Hook 위조 방지
- Publish 비밀값 로그 출력 금지
- 공개 Read 접근과 Publish 접근 분리

---

## 6. 패키지 구조 및 모듈 경계

```
streaming/
├── in/
│   ├── ApiV1StreamingController.java
│   ├── ApiV1StreamingSpec.java
│   ├── MediaMtxHookController.java
│   └── dto/
│       ├── StreamStartResponse.java
│       ├── StreamStatusResponse.java
│       └── StreamPlaybackResponse.java
├── app/
│   ├── StreamingFacade.java
│   ├── PrepareStreamUseCase.java
│   ├── ReconnectStreamUseCase.java
│   ├── StopStreamUseCase.java
│   ├── AuthenticatePublisherUseCase.java
│   ├── HandleStreamReadyUseCase.java
│   ├── HandleStreamNotReadyUseCase.java
│   └── ReconcileStreamUseCase.java
├── domain/
│   ├── StreamSession.java
│   ├── StreamSessionStatus.java
│   └── StreamingException.java
└── out/
    ├── StreamSessionRepository.java
    ├── MediaMtxClient.java
    └── mybatis/  (필요 시)
```

### Streaming 소유

- WebRTC 송출 세션
- Publish 인증
- 미디어 서버 연결
- 실제 송출 상태 감지

### Streaming 비소유

- 방송 제목·설명
- 방송 비즈니스 상태의 최종 결정
- 채팅·도네이션
- 녹화 메타데이터

Streaming은 Broadcast 공개 계약을 이용해 상태 변경을 요청한다.

---

## 7. 이벤트 정책

### 외부 기술 이벤트

- MediaMTX Stream Ready
- MediaMTX Stream Not Ready

기술 이벤트를 검증한 후 Broadcast의 상태 전환 UseCase를 호출한다.

### 도메인 이벤트 연계

- BroadcastStartedEvent
- BroadcastInterruptedEvent
- BroadcastResumedEvent
- BroadcastEndedEvent

Broadcast가 비즈니스 상태 확정 후 도메인 이벤트를 발행한다.

실제 미디어 차단을 이벤트 전달에만 의존하지 않는다.

---

## 8. 테스트 명세

| ID | 테스트 | 기대 결과 |
| --- | --- | --- |
| STR-01 | PC 화면 송출 | 영상 정상 |
| STR-02 | PC 마이크 | 음성 정상 |
| STR-03 | 화면 오디오+마이크 | 동시 송출 |
| STR-04 | PC → 모바일 | 시청 성공 |
| STR-05 | 모바일 카메라 | 영상 정상 |
| STR-06 | 모바일 마이크 | 음성 정상 |
| STR-07 | 모바일 → PC | 시청 성공 |
| STR-08 | 비로그인 시청 | 허용 |
| STR-09 | 타 사용자 Publish | 거부 |
| STR-10 | 중복 Publish | 거부 |
| STR-11 | 브라우저 강제 종료 | INTERRUPTED |
| STR-12 | 180초 내 복구 | LIVE |
| STR-13 | 180초 초과 | 재연결 거부 |
| STR-14 | 정상 종료 | 실제 송출 중단 |
| STR-15 | 중복 Hook | 안전 처리 |
| STR-16 | 오래된 Hook | 현재 세션 보호 |
| STR-17 | 서버 재시작 | 상태 대사 |
| STR-18 | 외부 네트워크 | 송출·시청 가능 |
| STR-19 | MediaMTX 장애 | 오류·복구 |
| STR-20 | Swagger 응답·오류 | Spec 일치 |

---

## 9. 개발 체크리스트

- [ ]  MediaMTX 구성
- [ ]  WHIP POC
- [ ]  WHEP POC
- [ ]  StreamSession Entity
- [ ]  JPA Repository
- [ ]  PC 화면 캡처
- [ ]  마이크 캡처
- [ ]  오디오 믹싱
- [ ]  모바일 카메라·마이크
- [ ]  방송 시작·재연결·종료
- [ ]  Publish 인증
- [ ]  MediaMTX Hook
- [ ]  MediaMTX Control API
- [ ]  상태 대사
- [ ]  180초 재연결
- [ ]  React 스튜디오
- [ ]  React 플레이어
- [ ]  ApiV1StreamingSpec
- [ ]  Swagger 문서 검증
- [ ]  실기기·네트워크 E2E

---

## 10. 완료 기준

PC와 모바일 브라우저에서 실제 영상·음성을 송출할 수 있어야 한다.

비로그인 사용자가 다른 기기에서 실시간 시청할 수 있어야 한다.

방송 소유자만 Publish할 수 있어야 한다.

비정상 연결 종료 후 180초 내 재연결하면 동일 방송을 복구하고, 기한 초과 시 ENDED 처리되어야 한다.

송출 제어 REST API가 Swagger Spec과 일치해야 한다.

---

## 11. **Streaming module 공통 정책**

## **11.1 아키텍처 및 모듈 경계**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 모듈 책임 | 라이브 미디어 송출·시청·연결 제어 | Streaming §1 | 확정 |
| 패키지 구조 | in / app / domain / out | Overview §4.3, Streaming §6 | 확정 |
| 아키텍처 | Modular Monolith | Overview §4 | 확정 |
| 미디어 프로토콜 | WebRTC | Streaming §1 | 확정 |
| 송출 프로토콜 | WHIP | Streaming §1 | 확정 |
| 시청 프로토콜 | WHEP | Streaming §1 | 확정 |
| 미디어 서버 | MediaMTX | Streaming §1 | 확정 |
| 프론트엔드 | React 기반 PC·모바일 스튜디오 및 시청 화면 | Streaming §1, Overview §9 | 확정 |
| 제어 경로 | 브라우저 → Spring Boot → Streaming → Broadcast 공개 계약 | Streaming §4.6 | 확정 |
| 미디어 경로 | 방송자 브라우저 → MediaMTX → 시청자 브라우저. 실제 영상·음성은 Spring Boot를 경유하지 않음 | Streaming §4.6 | 확정 |
| Streaming 소유권 | 송출 세션·Publish 인증·미디어 서버 연결·실제 송출 상태 감지 | Streaming §6 | 확정 |
| Broadcast 소유권 | 방송 메타데이터 및 방송 비즈니스 상태의 최종 결정 | Streaming §6 | 확정 |
| 타 모듈 접근 | Member·Broadcast 공개 계약 사용. 타 모듈 Repository·Entity 직접 접근 금지 | Overview §4.4 | 확정 |
| 모듈 간 통신 | 즉시 결과가 필요한 인증·권한·송출 상태 전환은 동기 처리 | Overview §8.1 | 확정 |
| 순환 의존성 | 모듈 간 순환 코드 의존성 금지 | Overview §4.4 | 확정 |
| 녹화 책임 | 녹화 메타데이터는 Recording 모듈이 소유 | Streaming §6 | 확정 |

## **11.2 데이터 및 송출 세션 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 데이터베이스 | PostgreSQL | Overview §5 | 확정 |
| 데이터 접근 | Spring Data JPA / Hibernate 기본 | Streaming §1 | 확정 |
| MyBatis | 시청·송출 통계 등 필요한 경우에만 선택적 도입 | Streaming §1 | 조건부 |
| DB 마이그레이션 | Flyway | Overview §5.4 | 확정 |
| 영속 테이블 | stream_sessions | Streaming §3 | 확정 |
| 세션 식별자 | UUID | Streaming §3 | 확정 |
| 모듈 간 데이터 참조 | broadcast_id, publisher_id 기반 논리적 참조 | Streaming §3 | 확정 |
| 시간 타입 | PostgreSQL TIMESTAMPTZ, Java Instant 우선 | Overview §5.4 | 확정 |
| 세션 상태 | PREPARING / CONNECTING / ACTIVE / STOPPING / CLOSED / FAILED | Streaming §3 | 확정 |
| 상태 분리 | Broadcast 상태와 StreamSession 상태를 별도로 관리 | Streaming §3 | 확정 |
| 세션 이력 | 하나의 방송은 여러 송출 세션 이력을 가질 수 있음 | Streaming §3 | 확정 |
| 활성 세션 제한 | 방송당 동시에 유효한 Publish 세션은 하나만 허용 | Streaming §3 | 확정 |
| 동시성 제어 | 조건부 UNIQUE 제약 및 동시성 제어 적용 | Streaming §3 | 확정 |
| MediaMTX 연결 식별 | connection_id를 통해 실제 연결 관리 | Streaming §3 | 확정 |
| 재연결 세션 | 기존 broadcastId 유지, 이전 송출 세션과 새로운 송출 세션 구분 | Streaming S-08, Overview §13.4 | 확정 |
| 세션 정리 | 종료된 세션의 Publish 자격증명 무효화 | Streaming S-11 | 확정 |
| 세션 만료 처리 | 준비·연결 중 만료 및 실패 세션 정리의 구체적인 기준 | Streaming §3, S-11 | 추가 결정 필요 |

## **11.3 인증 및 보안 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 서비스 인증 | Member JWT 인증 사용 | Streaming S-05 | 확정 |
| 송출 권한 | 방송 소유자만 Publish 가능 | Streaming §5.1 | 확정 |
| 송출 준비 | 방송 소유권 및 READY 상태 검증 | Streaming S-05 | 확정 |
| Publish 인증 | 방송별 단기 자격증명 발급 | Streaming §5.1 | 확정 |
| 인증 만료시간 | 송출 준비 응답 예시에 300초 명시. 최종 TTL은 별도 결정 | Streaming §4.3 | 추가 결정 필요 |
| 자격증명 분리 | Member JWT를 MediaMTX Publish 자격증명으로 직접 사용하지 않음 | Streaming §5.1 | 확정 |
| MediaMTX 인증 | 외부 HTTP 인증 사용 | Streaming §5.1 | 확정 |
| 권한 분리 | Publish / Read 권한 분리 | Streaming §5.1 | 확정 |
| 시청 권한 | 비로그인 사용자도 LIVE 방송 시청 가능 | Streaming S-06 | 확정 |
| 종료 권한 | 방송 소유자만 명시적 송출 종료 가능 | Streaming S-09 | 확정 |
| 재연결 권한 | 방송 소유자만 재연결 가능 | Streaming S-08 | 확정 |
| 인증 폐기 | 방송 종료 시 기존 Publish 인증 폐기 및 신규 Publish 차단 | Streaming S-09 | 확정 |
| Control API | 외부 공개 금지, 내부 전용 | Streaming §5.4 | 확정 |
| 내부 인증 API | 외부 접근 및 비인가 요청 방지 | Streaming §5.4 | 확정 |
| Hook 보안 | 출처 검증 및 Hook 위조 방지 | Streaming S-10, §5.4 | 확정 |
| 로그 보안 | Publish 비밀값 로그 출력 금지 | Streaming §5.4 | 확정 |
| HTTPS | 브라우저 미디어 연결 및 서비스에 HTTPS 적용 | Streaming §5.2 | 확정 |
| 자격증명 구현 | 자격증명 생성·저장·검증·폐기의 구체적인 구현 방식 | Streaming §5.1 | 추가 결정 필요 |

## **11.4 방송 상태 및 재연결 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 방송 상태 | READY / LIVE / INTERRUPTED / ENDED | Overview §7.1 | 확정 |
| 최초 방송 시작 | 송출 준비 API 성공만으로 LIVE 전환하지 않음 | Streaming S-05 | 확정 |
| LIVE 확정 | MediaMTX 실제 Publish 연결 확인 후 Broadcast 상태 전환 요청 | Streaming S-05 | 확정 |
| 비정상 중단 | 네트워크 단절·브라우저 종료·화면 공유 종료·WebRTC 종료·MediaMTX 오류 감지 | Streaming S-07 | 확정 |
| INTERRUPTED 전환 | 실제 Publish 단절 감지 후 Broadcast에 상태 전환 요청 | Streaming S-07 | 확정 |
| 정상 종료 구분 | 명시적 종료 요청과 비정상 미디어 단절을 구분 | Streaming S-07 | 확정 |
| 재연결 유예시간 | 180초 | Streaming §5.3, Overview §7.1 | 확정 |
| 재연결 마감 판정 | 서버의 reconnectDeadlineAt 기준 | Streaming S-08 | 확정 |
| 카운트다운 | 브라우저 카운트다운은 사용자 안내용 | Streaming §5.3 | 확정 |
| 재연결 인증 | 새로운 단기 Publish 인증 발급 | Streaming S-08 | 확정 |
| 재연결 성공 | 새로운 송출 세션의 실제 Publish 확인 후 LIVE 복구 | Streaming S-08 | 확정 |
| 재연결 만료 | 유예시간 초과 시 재연결 거부 및 방송 ENDED 처리 | Streaming S-08, §4.6 | 확정 |
| 명시적 종료 가능 상태 | LIVE / INTERRUPTED | Streaming S-09 | 확정 |
| 실제 미디어 종료 | Publish 인증 폐기, 활성 연결 종료, 실제 송출 중단 확인 | Streaming S-09 | 확정 |
| ENDED 상태 | 최종 상태이며 기존 방송 재시작 불가 | Overview §7.1 | 확정 |
| 오래된 Hook | 이전 세션의 Hook으로 현재 세션을 종료하지 않음 | Streaming S-10 | 확정 |
| 경쟁 조건 | 재연결과 자동 종료 간 경쟁 방지 | Streaming §5.3 | 확정 |
| 종료 처리 순서 | Broadcast 상태 확정과 MediaMTX 연결 차단 사이의 구체적인 처리 순서 및 실패 복구 | Streaming S-09 | 추가 검토 필요 |

## **11.5 MediaMTX 연동 및 장애 복구 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| Ready Hook | 실제 송출 준비 완료 감지 | Streaming S-10 | 확정 |
| NotReady Hook | 실제 송출 중단 감지 | Streaming S-10 | 확정 |
| Hook 식별 | broadcastId·sessionId 검증 | Streaming S-10 | 확정 |
| Hook 멱등성 | 중복 이벤트 안전 처리 | Streaming S-10 | 확정 |
| 오래된 이벤트 | 현재 세션과 일치하지 않는 이벤트 무시 | Streaming S-10 | 확정 |
| 실제 연결 확인 | MediaMTX 현재 연결 상태 조회 | Streaming S-10 | 확정 |
| 상태 대사 | MediaMTX 실제 상태와 DB 상태 비교 | Streaming S-11 | 확정 |
| 서버 재시작 | 재시작 이후 송출 세션 상태 복구 | Streaming S-11 | 확정 |
| Hook 누락 | 실제 미디어 서버 상태 재조회로 보정 | Streaming S-11 | 확정 |
| ACTIVE 검증 | DB의 ACTIVE 세션이 MediaMTX에 실제 존재하는지 확인 | Streaming S-11 | 확정 |
| 유예 만료 처리 | INTERRUPTED 상태의 재연결 기한 만료에 따른 처리 | Streaming S-11 | 확정 |
| 장애 대응 | MediaMTX 오류 응답 및 복구 처리 | Streaming STR-19 | 확정 |
| 상태 대사 주기 | 스케줄러 실행 주기·재시도·외부 장애 시 처리 기준 | Streaming S-11 | 추가 결정 필요 |
| 시청자 수 | MediaMTX Reader 연결 정보 활용 | Streaming S-12 | 확정 |
| 시청자 집계 분리 | 채팅 접속자 수와 별도 관리 | Streaming S-12 | 확정 |
| 중복 시청 연결 | 일시적 중복 연결 처리 및 연결 종료 시 집계 갱신 | Streaming S-12 | 확정 |
| 시청자 집계 기준 | MediaMTX Reader와 브라우저 세션을 구분하여 설계 | Streaming S-12 | 추가 결정 필요 |

## **11.6 API 및 이벤트 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| REST Controller | ApiV1StreamingController | Streaming §4.5 | 확정 |
| Swagger Spec | ApiV1StreamingSpec | Streaming §4.5 | 확정 |
| Swagger Tag | Streaming | Streaming §4.5 | 확정 |
| 송출 준비 API | POST /api/v1/broadcasts//start | Streaming §4.1 | 확정 |
| 재연결 API | POST /api/v1/broadcasts//reconnect | Streaming §4.1 | 확정 |
| 종료 API | POST /api/v1/broadcasts//stop | Streaming §4.1 | 확정 |
| 재생 정보 API | GET /api/v1/broadcasts//stream | Streaming §4.1 | 확정 |
| 상태 조회 API | GET /api/v1/broadcasts//stream/status | Streaming §4.1 | 확정 |
| 내부 인증 API | POST /internal/streaming/auth | Streaming §4.2 | 확정 |
| 내부 Ready API | POST /internal/streaming/hooks/ready | Streaming §4.2 | 확정 |
| 내부 NotReady API | POST /internal/streaming/hooks/not-ready | Streaming §4.2 | 확정 |
| 내부 API 문서화 | 외부 공개 Swagger에서 기본 제외 | Streaming §4.2 | 확정 |
| 오류 응답 | HTTP 401/403/404/409/503 및 미디어 서버 장애 응답 문서화 | Streaming §4.5 | 확정 |
| API 계약 | 실제 HTTP 응답과 Swagger Spec 일치 | Overview §4.3 | 확정 |
| 미디어 프로토콜 문서 | WHIP/WHEP 프로토콜과 일반 REST API 문서 분리 | Streaming §4.5 | 확정 |
| 기술 이벤트 | MediaMTX Stream Ready / Stream NotReady | Streaming §7 | 확정 |
| 도메인 이벤트 발행 | Broadcast가 비즈니스 상태 확정 이후 이벤트 발행 | Streaming §7 | 확정 |
| 상태 이벤트 | BroadcastStartedEvent / BroadcastInterruptedEvent / BroadcastResumedEvent / BroadcastEndedEvent | Streaming §7 | 확정 |
| 핵심 처리 보장 | 실제 미디어 차단 및 상태 확정을 이벤트 전달 성공에만 의존하지 않음 | Streaming §7, Overview §8.3 | 확정 |
| MediaMTX 계약 | 실제 적용하는 MediaMTX 버전의 인증·Hook 계약과 일치 | Streaming §4.2 | 확정 |

## **11.7 프론트엔드 및 미디어 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| PC 화면 캡처 | getDisplayMedia 사용, 모니터·창·탭 선택 | Streaming S-01 | 확정 |
| PC 마이크 캡처 | getUserMedia 사용 | Streaming S-02 | 확정 |
| 마이크 제어 | 음소거 및 입력 장치 변경 지원 | Streaming S-02 | 확정 |
| 오디오 믹싱 | Web Audio API로 화면 오디오와 마이크 합성 | Streaming S-03 | 확정 |
| 송출 오디오 | 하나의 송출 오디오 트랙으로 구성 | Streaming S-03 | 확정 |
| 시스템 오디오 | 브라우저 지원 범위에 따라 제공하며 미지원 시 안내 | Streaming S-03 | 확정 |
| 초기 PC 검증 환경 | Windows Chrome | Streaming S-03 | 확정 |
| 모바일 캡처 | getUserMedia를 이용한 카메라·마이크 캡처 | Streaming S-04 | 확정 |
| 모바일 카메라 | 전면·후면 카메라 선택 | Streaming S-04 | 확정 |
| 모바일 화면 회전 | 화면 회전 대응 | Streaming S-04 | 확정 |
| 권한 거부 | 화면·카메라·마이크 권한 거부 처리 | Streaming S-01~04 | 확정 |
| 화면 공유 종료 | 화면 공유 종료 감지 | Streaming S-01 | 확정 |
| 실시간 플레이어 | WHEP 기반 영상·음성 동시 재생 | Streaming S-06 | 확정 |
| 자동재생 | 브라우저 자동재생 정책 대응 | Streaming S-06 | 확정 |
| 연결 오류 | 송출·재생 연결 오류 안내 | Streaming S-06, §5.2 | 확정 |
| 방송 중단 안내 | INTERRUPTED 상태 및 재연결 대기 안내 | Streaming S-07 | 확정 |
| 방송 종료 | 플레이어 재생 중단 및 송출 MediaStream 트랙 종료 | Streaming S-06, S-09 | 확정 |
| ICE | 외부 네트워크 연결을 위한 ICE 주소 설정 | Streaming §5.2 | 확정 |
| UDP | WebRTC 연결을 위한 UDP 포트 설정 | Streaming §5.2 | 확정 |
| TURN | 직접 연결이 어려운 경우 필요에 따라 도입 | Streaming §5.2 | 조건부 |
| 실기기 검증 | PC·모바일 양방향 송출·시청 검증 | Streaming §5.2, §10 | 확정 |

## **11.8 테스트 및 품질 검증 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 기술 POC | 본 기능 구현 전 WHIP/WHEP 및 미디어 연결 검증 | Streaming §11 | 확정 |
| BE 단위 테스트 | 송출 세션 상태 전환 및 권한·상태 검증 | Overview §10, Streaming §8 | 확정 |
| BE 통합 테스트 | PostgreSQL·MediaMTX·REST API 연동 검증 | Overview §10 | 확정 |
| 보안 테스트 | 타 사용자 Publish 및 중복 Publish 거부 | Streaming STR-09~10 | 확정 |
| Hook 테스트 | 중복 및 오래된 Hook 안전 처리 | Streaming STR-15~16 | 확정 |
| 복구 테스트 | 비정상 단절·180초 재연결·기한 만료 검증 | Streaming STR-11~13 | 확정 |
| 종료 테스트 | 정상 종료 후 실제 미디어 송출 중단 검증 | Streaming STR-14 | 확정 |
| 장애 복구 테스트 | 서버 재시작·MediaMTX 장애·상태 대사 검증 | Streaming STR-17, STR-19 | 확정 |
| FE 및 실기기 검증 | PC·모바일 송출·오디오 믹싱·비로그인 시청 | Streaming STR-01~08 | 확정 |
| 외부 네트워크 검증 | HTTPS 및 외부 네트워크에서 실제 송출·시청 확인 | Streaming STR-18 | 확정 |
| Swagger 검증 | 실제 응답·오류와 Spec 일치 | Streaming STR-20 | 확정 |
| CI | GitHub Actions 기반 BE·FE 자동 검증 | Overview §10, §15 | 확정 |
| 실기기 E2E | 일반 PR CI와 분리하여 필요 시 실행 | Overview §10 | 확정 |
| 코드 리뷰 | CodeRabbit 자동 리뷰 및 실제 요구사항 기반 검토 | Overview §15.6 | 확정 |

---

## 12. **구현 우선순위 및 순서**

- **BE 구현 계획**

BE는 미디어 서버 기반 구성 → 송출 세션 영속화 → 인증·인가 → 실제 미디어 상태 감지 → 방송 생명주기 제어 → 장애 복구 → 통합 검증 순서로 구성합니다.

| Issue | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| ST-BE-01 | **MediaMTX 인프라 구성** — Docker Compose, Caddy HTTPS, ICE 주소, UDP 포트, Control API 내부 접근 설정 | Global, 기술 POC | MediaMTX 정상 실행 및 내부 Control API 접근, 브라우저 미디어 연결 가능 |
| ST-BE-02 | **StreamSession Domain 및 Persistence** — Entity, Enum, 상태 전환, Flyway, JPA Repository, 조건부 UNIQUE 제약 | Broadcast Domain | 송출 세션 영속화, 상태 전환 검증, 방송당 중복 유효 세션 방지 |
| ST-BE-03 | **MediaMTX Client 및 Broadcast 공개 계약 연동** — Control API Client, 실제 연결 조회·종료, Broadcast 권한·상태 조회 및 변경 계약 연동 | ST-BE-01~02, Broadcast 상태 전환 계약 | 실제 미디어 연결 조회·제어 가능, 모듈 경계 및 외부 API 장애 처리 검증 |
| ST-BE-04 | **송출 준비 및 Publish 인증** — 소유자 검증, READY 확인, StreamSession 생성, 단기 자격증명 발급·검증, MediaMTX 외부 HTTP 인증 | ST-BE-02~03, Member | 정상 소유자 Publish 허용, 비인가·중복 Publish 거부, 인증 만료 검증 |
| ST-BE-05 | **MediaMTX Hook 처리 및 최초 방송 시작** — Ready/NotReady Hook 수신 기반, 내부 요청 검증, 세션 식별, Hook 멱등성, 실제 Publish 확인, ACTIVE 및 LIVE 전환 | ST-BE-03~04 | 실제 송출 확인 후 LIVE 전환, 위조·중복·오래된 Hook 방어 |
| ST-BE-06 | **공개 시청 정보 및 송출 상태 조회 API** — WHEP 재생 정보, 방송 상태 및 송출 상태 조회 | ST-BE-03~05 | 비로그인 재생 정보 조회 가능, 방송 상태에 맞는 응답 제공 |
| ST-BE-07 | **비정상 송출 중단 처리** — NotReady Hook 처리, 현재 세션 검증, 정상 종료와 비정상 종료 구분, 세션 종료 및 INTERRUPTED 전환 요청 | ST-BE-05 | 비정상 단절 시 INTERRUPTED 전환, 이전 세션 Hook으로 인한 현재 방송 중단 방지 |
| ST-BE-08 | **180초 재연결 처리** — 소유자·상태·마감 검증, 신규 송출 세션 생성, Publish 인증 재발급, 실제 연결 확인 후 LIVE 복구 | ST-BE-04~05, ST-BE-07 | 180초 내 동일 방송 복구, 기한 만료 요청 거부, 이전 세션과 신규 세션 구분 |
| ST-BE-09 | **명시적 방송 종료 및 미디어 차단** — 종료 권한 검증, 신규 Publish 차단, 자격증명 폐기, MediaMTX 연결 종료, ENDED 계약 연동 | ST-BE-03~05, ST-BE-07~08 | LIVE/INTERRUPTED 종료 가능, 실제 미디어 송출 차단, 종료된 방송 재송출 방지 |
| ST-BE-10 | **상태 대사 및 장애 복구** — 서버 재시작, Hook 누락, DB·MediaMTX 상태 불일치, 만료 세션 정리, 자동 종료 연계 | ST-BE-05, 
ST-BE-07~09 | 서버 재시작·Hook 누락·MediaMTX 장애 이후 상태 정합성 복구 |
| ST-BE-11 | **시청자 수 집계** — MediaMTX Reader 조회, 중복 연결 처리, 연결 종료 시 집계 갱신 | ST-BE-03, 
ST-BE-06 | 확정된 집계 정책에 따른 시청자 수 제공, 채팅 접속자 수와 분리 |
| ST-BE-12 | **Streaming 통합 및 동시성 검증** — 중복 Publish, 중복·지연 Hook, 재연결·종료 경쟁, 자동 종료 경쟁, 장애 복구, API 계약 및 모듈 경계 검증 |  |  |
- **FE 구현 계획**

FE는 WebRTC 기술 POC → 공통 미디어 기반 → PC 송출 → 오디오 믹싱 → 모바일 송출 → 시청 → 방송 상태 및 재연결·종료 → E2E 순서로 구성합니다.

| Issue | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| ST-FE-01 | **WebRTC WHIP/WHEP 기술 POC** — Windows Chrome WHIP 송출, 다른 기기 WHEP 재생, 모바일 카메라, 오디오 믹싱, HTTPS·ICE 연결 검증 | ST-BE-01 | PC·모바일 실제 미디어 송출 및 타 기기 시청 가능성 확인 |
| ST-FE-02 | **Streaming API 및 WebRTC 공통 기반** — API Client, 타입, 송출·시청 연결 관리, PeerConnection 및 MediaStream 생명주기 관리, 공통 오류 처리 | ST-FE-01, ST-BE-04~06 | Streaming API 연동 및 WHIP/WHEP 공통 연결 기반 구성 |
| ST-FE-03 | **PC 방송 스튜디오** — getDisplayMedia, getUserMedia, 모니터·창·탭 선택, 마이크, 음소거, 입력 장치 변경, 권한 거부 및 화면 공유 종료 처리 | ST-FE-02 | PC 화면·마이크 송출 및 미디어 장치 제어 가능 |
| ST-FE-04 | **PC 화면 오디오 믹싱** — Web Audio API, 화면·탭 오디오와 마이크 합성, 단일 오디오 트랙 구성, 미지원 환경 안내 | ST-FE-03 | 지원 환경에서 화면 오디오와 마이크 동시 송출 |
| ST-FE-05 | **모바일 방송 스튜디오** — 카메라·마이크 캡처, 전면·후면 카메라 선택, 화면 회전 대응, 권한 거부 처리 | ST-FE-02 | 모바일 카메라·마이크 송출 및 카메라 선택 가능 |
| ST-FE-06 | **실시간 시청 플레이어** — 공개 재생 정보 API, WHEP, 영상·음성 재생, 자동재생 정책 대응, 연결 오류 처리 | ST-FE-02, ST-BE-06 | 비로그인 사용자도 다른 기기에서 실시간 방송 시청 가능 |
| ST-FE-07 | **방송 상태 및 180초 재연결 UI** — 비정상 연결 종료 감지, INTERRUPTED 안내, 서버 마감 시각 기반 카운트다운, 신규 WHIP 연결, LIVE 복구 처리 | ST-FE-03~06, ST-BE-07~08 | 비정상 송출 단절 시 재연결 가능, 서버 상태에 따른 방송자·시청자 UI 반영 |
| ST-FE-08 | **명시적 방송 종료 UI** — 종료 API 호출, PeerConnection 및 MediaStream 트랙 종료, 방송자·시청자 종료 상태 표시 | ST-FE-03~07, ST-BE-09 | 방송 종료 이후 송출·재생 중단 및 ENDED 상태 표시 |
| ST-FE-09 | **실시간 시청자 수 표시** — 확정된 집계 계약에 따른 조회 및 UI 갱신 | ST-FE-06, ST-BE-11 | BE 집계 정책에 맞는 시청자 수 표시 |
| ST-FE-10 | **Streaming 통합 및 실기기 E2E** — PC→모바일, 모바일→PC, 비로그인 시청, 오디오 믹싱, 권한 거부, 비정상 단절, 재연결, 정상 종료, 외부 네트워크 검증 | ST-FE-01~09, ST-BE-12 | 실제 기기와 외부 네트워크에서 핵심 방송 시나리오 통과 및 FE CI 통과 |
