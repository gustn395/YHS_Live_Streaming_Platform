# broadcast — source-plan (기획안 원문)

Broadcast 모듈 기획안 원문을 **수정하지 않고** 보관하는 입력 기록이다([BC-D001](decisions.md#1-확정-결정)).
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 머리말

- **현재 규칙이 아니다.** 이 문서와 확정 정책이 다르면 [decisions.md](decisions.md)(`BC-D###`)·[policy.md](../policy.md)
  (`G-D###`, 2장 broadcast 절)가 우선한다. 원문 본문은 고치지 않고, 바뀐 내용은 결정 ID로만 적는다.
- **추적**: 기능 요구사항 B-01~B-11과 테스트 명세 BRD-01~19는 [test-spec.md](test-spec.md)의 `BC-T###`로, 구현 순서는
  [PROGRESS.md](PROGRESS.md)의 `BC-W##`로 추적한다. 원문 번호 B-xx는 2장(기능 요구사항)과 보충 원문(구현 순서)에서 뜻이
  다르다. 추적표의 "원문" 열은 기능 요구사항이면 `B-xx`, 보충 원문의 구현 순서이면 `순서 B-xx`로 쓴다.
- **버전**([BC-D016](decisions.md#1-확정-결정)): 본문은 2026-12-01 채팅으로 받은 수신본(1~11장)이다. 이 수신본 11장에는
  구현 순서 B-01~B-13 표가 없어서, 사용자가 같은 날 따로 전달한 최초 기획안 11장의 표를 "보충 원문"으로 끝에 둔다. 두 버전을
  대조했고 보충 원문에만 있는 요구는 없다(대조 결과는 BC-D016).
- **공개 저장소 검토**: 비밀 값·실제 개인정보·내부 주소가 없다(예시 닉네임·시각만 있음).
- 본문의 BE-01~BE-11·FE-01~FE-06 표는 기획 당시 Issue 안이다. 확정 Issue 구성은 [BC-D005](decisions.md#1-확정-결정)와
  [PROGRESS.md](PROGRESS.md)다.

---

## 원문 (2026-12-01 수신본)

## 1. 모듈 개요

| 항목 | 내용 |
| --- | --- |
| 모듈명 | Broadcast |
| 책임 | 방송 CRUD, 소유권, 방송 비즈니스 상태 |
| 아키텍처 | in / app / domain / out |
| 데이터 접근 | Spring Data JPA |
| 선택적 MyBatis | 방송 검색·집계 최적화 |
| 화면 | React, JSP/JSTL |
| 상태 | READY, LIVE, INTERRUPTED, ENDED |
| 재연결 유예 | 180초 |
| API 문서화 | Swagger Spec Interface |
| 연계 | Member, Streaming, Chat, Comment, Donation, Recording |

### 1.1 목표

- 방송 등록·조회·수정·삭제
- 방송 소유자 권한 검증
- 실제 송출 상태와 일치하는 방송 상태 관리
- 비정상 중단과 3분 복구
- 서버 재시작 후 방송 상태 복구
- JSP 관리 화면
- 도메인 이벤트 발행

---

## 2. 기능 요구사항

### B-01. 방송 생성

- 로그인 사용자만 생성 가능
- 제목 필수
- 설명 선택
- ownerId는 서버 인증 정보에서 결정
- 스트림 식별자 생성
- READY 상태 저장
- 중복 생성 요청 방지 검토

### B-02. 방송 목록

- 비로그인 조회 가능
- LIVE 방송 우선 정렬
- INTERRUPTED 상태 표시
- 제목·방송자 정보 표시
- 페이징
- 제목 검색
- 논리 삭제 방송 제외

### B-03. 방송 상세

- 제목, 설명
- 방송자 ID 및 닉네임
- 방송 상태
- 최초 시작·중단·종료 시각
- 재연결 마감 시각
- 시청·채팅·댓글·도네이션·다시보기 연결 정보

### B-04. 방송 수정

- 소유자만 허용
- 제목 및 설명 수정
- ownerId, 상태 및 내부 스트림 식별자 임의 변경 금지
- 변경 시 updatedAt 갱신

### B-05. 방송 삭제

- 소유자만 가능
- READY 또는 ENDED만 허용
- LIVE/INTERRUPTED 삭제 금지
- 논리 삭제
- BroadcastDeletedEvent 발행
- 후원 거래 데이터는 삭제하지 않음
- 댓글·채팅·녹화 데이터는 각 소유 모듈의 보존 정책 적용

### B-06. 최초 방송 시작

- READY에서만 허용
- Streaming의 송출 준비 및 실제 연결 확인 필요
- 실제 MediaMTX Publish 확인 시 LIVE 전환
- API 호출만으로 LIVE 전환하지 않음

### B-07. 비정상 송출 중단

- LIVE 중 예기치 않은 Publish 종료
- INTERRUPTED로 변경
- interruptedAt 저장
- reconnectDeadlineAt=interruptedAt+180초
- 상태 이벤트 발행
- 시청자는 재연결 대기
- 채팅·신규 후원 주문 일시 차단

### B-08. 방송 복구

- INTERRUPTED에서만 허용
- 방송 소유자 재인증
- 재연결 유예시간 확인
- 기존 방송 ID 유지
- 새로운 송출 세션 확인
- MediaMTX에서 실제 Publish 확인
- LIVE 복귀
- BroadcastResumedEvent 발행

### B-09. 방송 종료

- LIVE에서 명시적 종료
- INTERRUPTED에서 명시적 종료
- INTERRUPTED 만료 시 자동 종료
- ENDED 상태 확정
- ENDED 재시작 불허

### B-10. 자동 종료 및 복구

- 서버 기준 시각 사용
- reconnectDeadlineAt 영속 저장
- Scheduler가 만료 방송 검사
- 초기 검사 주기 5초
- 스케줄러 지연과 무관하게 저장된 마감 시각으로 판단
- 만료와 재연결 경쟁 상태 방지
- 재시작 후 미완료 중단 방송 복구
- 오래된 MediaMTX 이벤트 무시

### B-11. JSP 방송 관리

- 내 방송 목록
- 방송 등록
- 방송 수정
- 방송 삭제
- 현재 상태 표시
- 인증 쿠키 사용
- CSRF 보호
- PRG 패턴

---

## 3. 데이터 모델

### broadcasts

| 컬럼 | 타입 | 제약·설명 |
| --- | --- | --- |
| id | BIGINT | PK |
| owner_id | BIGINT | NOT NULL |
| title | VARCHAR(150) | NOT NULL |
| description | TEXT | NULL 허용 |
| stream_key | VARCHAR(128) | UNIQUE |
| status | VARCHAR(20) | NOT NULL |
| active_stream_session_id | UUID | 현재 세션 |
| started_at | TIMESTAMPTZ | 최초 LIVE |
| interrupted_at | TIMESTAMPTZ | 최근 중단 |
| reconnect_deadline_at | TIMESTAMPTZ | 복구 마감 |
| ended_at | TIMESTAMPTZ | 종료 |
| deleted_at | TIMESTAMPTZ | 논리 삭제 |
| version | BIGINT | 낙관적 잠금 |
| created_at | TIMESTAMPTZ | 생성 |
| updated_at | TIMESTAMPTZ | 수정 |

### 상태 Enum

```
public enum BroadcastStatus {
    READY,
    LIVE,
    INTERRUPTED,
    ENDED
}
```

권장 인덱스:

- (status, created_at DESC)
- (owner_id, created_at DESC)
- (status, reconnect_deadline_at)

상태 변경 시 `@Version` 또는 조건부 UPDATE로 경쟁 상태를 방지한다.

### **예상 ERD**

Broadcast 모듈은 방송 메타데이터, 소유자, 현재 상태 및 180초 재연결 정보를 관리한다.

```mermaid
erDiagram
    direction LR

    broadcasts {
        BIGINT id PK
        BIGINT owner_id
        VARCHAR title
        TEXT description
        VARCHAR stream_key UK
        VARCHAR status
        UUID active_stream_session_id
        TIMESTAMPTZ started_at
        TIMESTAMPTZ interrupted_at
        TIMESTAMPTZ reconnect_deadline_at
        TIMESTAMPTZ ended_at
        TIMESTAMPTZ deleted_at
        BIGINT version
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
    }
```

**다른 도메인과의 논리적 관계**

| 컬럼 | 참조 모듈 | 의미 |
| --- | --- | --- |
| owner_id | Member.members.id | 방송 소유자 |
| active_stream_session_id | Streaming.stream_sessions.id | 현재 연결된 송출 세션 |

두 참조는 서로 다른 도메인의 데이터이므로 JPA `@ManyToOne`이나 `@OneToOne`으로 직접 연결하지 않는 것을 기본으로 한다.

**상태 모델**

```mermaid
stateDiagram-v2
    [*] --> READY
    READY --> LIVE: 실제 송출 확인
    LIVE --> INTERRUPTED: 비정상 단절
    LIVE --> ENDED: 정상 종료
    INTERRUPTED --> LIVE: 180초 내 복구
    INTERRUPTED --> ENDED: 180초 만료
    INTERRUPTED --> ENDED: 명시적 종료
    ENDED --> [*]
```

---

## 4. API, Swagger 설계, 아키텍처

### 4.1 REST API

| Method | Endpoint | 기능 | 권한 |
| --- | --- | --- | --- |
| GET | /api/v1/broadcasts | 방송 목록 | 공개 |
| GET | /api/v1/broadcasts/{id} | 방송 상세 | 공개 |
| GET | /api/v1/broadcasts/me | 내 방송 | 로그인 |
| POST | /api/v1/broadcasts | 방송 생성 | 로그인 |
| PATCH | /api/v1/broadcasts/{id} | 방송 수정 | 소유자 |
| DELETE | /api/v1/broadcasts/{id} | 방송 삭제 | 소유자 |

송출 시작·재연결·종료 API는 Streaming에서 제공한다.

### 4.2 JSP 경로

| Method | Path | 기능 |
| --- | --- | --- |
| GET | /manage/broadcasts | 내 방송 |
| GET | /manage/broadcasts/new | 등록 화면 |
| POST | /manage/broadcasts | 등록 |
| GET | /manage/broadcasts/{id}/edit | 수정 화면 |
| POST | /manage/broadcasts/{id}/edit | 수정 |
| POST | /manage/broadcasts/{id}/delete | 삭제 |

### 4.3 방송 생성 요청

```
{
  "title": "개발 라이브",
  "description": "Spring Boot 프로젝트 개발 방송"
}
```

### 4.4 방송 상세 응답

```
{
  "id": 10,
  "ownerId": 3,
  "ownerNickname": "개발자",
  "title": "개발 라이브",
  "description": "Spring Boot 프로젝트 개발 방송",
  "status": "INTERRUPTED",
  "reconnectDeadlineAt": "2026-11-17T03:03:00Z"
}
```

### 4.5 Swagger

- ApiV1BroadcastController
- ApiV1BroadcastSpec
- Tag: Broadcast

Spec 문서 항목:

- 등록·수정 요청 스키마
- 목록 검색·페이징
- 상세 응답
- 방송 상태 Enum
- 401/403/404/409
- 소유자 권한
- LIVE/INTERRUPTED 삭제 불가
- 서버 기준 재연결 마감 시각

JSP ViewController에는 Swagger Spec을 강제하지 않는다.

### 4.6 **Architecture**

```mermaid
flowchart TD
    REACT["React 방송 목록·상세"]
    JSP["JSP 방송 관리"]
    STREAM["Streaming 공개 계약"]
    DB[("PostgreSQL")]
    EVENT["Spring Domain Events"]

    subgraph IN["Broadcast / in"]
        API["ApiV1BroadcastController"]
        SPEC["ApiV1BroadcastSpec"]
        VIEW["BroadcastViewController"]
    end

    subgraph APP["Broadcast / app"]
        FACADE["BroadcastFacade"]
        CRUD["CRUD UseCases"]
        STATE["Broadcast State UseCases"]
        QUERY["BroadcastQueryService"]
    end

    subgraph DOMAIN["Broadcast / domain"]
        ENTITY["Broadcast"]
        STATUS["BroadcastStatus"]
        EV["Broadcast Events"]
    end

    subgraph OUT["Broadcast / out"]
        REPO["BroadcastRepository"]
    end

    REACT --> API
    JSP --> VIEW
    API -.->|"implements"| SPEC
    API --> FACADE
    VIEW --> FACADE
    STREAM --> STATE

    FACADE --> CRUD
    FACADE --> QUERY
    CRUD --> ENTITY
    STATE --> ENTITY
    ENTITY --> STATUS
    CRUD --> REPO
    STATE --> REPO
    QUERY --> REPO
    REPO --> DB

    STATE --> EV
    EV --> EVENT
```

**책임 구분**

- `ApiV1BroadcastController`: REST API
- `ApiV1BroadcastSpec`: OpenAPI 명세
- `BroadcastViewController`: JSP 화면
- `BroadcastFacade`: 생성·조회·수정·삭제 조정
- 상태 UseCase: 실제 스트림 상태에 따른 상태 확정
- `Broadcast` Entity: 유효한 상태 전환 및 불변식
- `BroadcastRepository`: JPA 영속성

Broadcast의 상태 전환은 Streaming에서 공개 계약을 통해 요청한다. Streaming은 BroadcastRepository를 직접 사용하지 않는다.

---

## 5. 비즈니스 및 권한 정책

### 5.1 상태 전환

```
READY → LIVE
LIVE → INTERRUPTED
LIVE → ENDED
INTERRUPTED → LIVE
INTERRUPTED → ENDED
```

### 5.2 전환 조건

| 현재 | 조건 | 결과 |
| --- | --- | --- |
| READY | 실제 송출 시작 확인 | LIVE |
| LIVE | 비정상 연결 단절 | INTERRUPTED |
| LIVE | 정상 종료 완료 | ENDED |
| INTERRUPTED | 180초 이내 실제 재송출 확인 | LIVE |
| INTERRUPTED | 180초 초과 | ENDED |
| INTERRUPTED | 소유자 종료 | ENDED |
| ENDED | 재시작 | 거부 |

재연결 허용 마감은 `now < reconnectDeadlineAt`을 기준으로 판정한다.

### 5.3 보안

- 인증 정보에서 ownerId 확인
- 타 사용자 수정·삭제·시작·종료 거부
- 클라이언트 ownerId 무시
- 삭제 방송 공개 조회 차단
- 서버 측 상태 전환 검증
- JSP와 REST 모두 동일 권한 규칙 사용

### 5.4 정합성

- 실제 MediaMTX 송출 확인 후 LIVE
- 중복 상태 변경 이벤트 재발행 금지
- 이전 송출 세션의 Hook 무시
- 재시작 시 상태 대사
- 방송 상태 갱신은 원자적으로 처리

---

## 6. 패키지 구조 및 모듈 경계

```
broadcast/
├── in/
│   ├── ApiV1BroadcastController.java
│   ├── ApiV1BroadcastSpec.java
│   ├── BroadcastViewController.java
│   └── dto/
│       ├── BroadcastCreateRequest.java
│       ├── BroadcastUpdateRequest.java
│       └── BroadcastResponse.java
├── app/
│   ├── BroadcastFacade.java
│   ├── CreateBroadcastUseCase.java
│   ├── UpdateBroadcastUseCase.java
│   ├── DeleteBroadcastUseCase.java
│   ├── MarkBroadcastLiveUseCase.java
│   ├── InterruptBroadcastUseCase.java
│   ├── ResumeBroadcastUseCase.java
│   ├── EndBroadcastUseCase.java
│   └── BroadcastQueryService.java
├── domain/
│   ├── Broadcast.java
│   ├── BroadcastStatus.java
│   ├── BroadcastException.java
│   └── event/
│       ├── BroadcastStartedEvent.java
│       ├── BroadcastInterruptedEvent.java
│       ├── BroadcastResumedEvent.java
│       ├── BroadcastEndedEvent.java
│       └── BroadcastDeletedEvent.java
└── out/
    ├── BroadcastRepository.java
    └── mybatis/  (필요 시)
```

### Broadcast 소유

- 방송 메타데이터
- 소유자
- 상태 및 재연결 마감
- 논리 삭제

### Broadcast 비소유

- 실제 WebRTC 연결
- 송출 자격증명
- 채팅·댓글·후원·녹화 원본 데이터

다른 모듈의 Repository에 직접 접근하지 않는다.

---

## 7. 이벤트 정책

### 발행 이벤트

| 이벤트 | 발행 시점 |
| --- | --- |
| BroadcastStartedEvent | 최초 LIVE 커밋 |
| BroadcastInterruptedEvent | INTERRUPTED 커밋 |
| BroadcastResumedEvent | LIVE 복구 커밋 |
| BroadcastEndedEvent | ENDED 커밋 |
| BroadcastDeletedEvent | 논리 삭제 커밋 |

공통 필드:

- eventId
- broadcastId
- ownerId
- streamSessionId(해당하는 이벤트)
- occurredAt

### 소비자

- Chat: 채팅 활성화·일시정지·종료
- Recording: 녹화 시작·중단·재개·마감
- Comment: 방송 삭제 후 공개 접근 처리
- Donation: 필요한 후속 상태 처리

이벤트는 상태 변경의 결과를 전달한다. 실제 미디어 차단·확인은 Streaming에서 동기적으로 관리한다.

---

## 8. 테스트 명세

| ID | 테스트 | 기대 결과 |
| --- | --- | --- |
| BRD-01 | 정상 생성 | READY |
| BRD-02 | 비로그인 생성 | 401 |
| BRD-03 | 공개 목록 | 조회 성공 |
| BRD-04 | 소유자 수정 | 성공 |
| BRD-05 | 타인 수정 | 403 |
| BRD-06 | LIVE 삭제 | 거부 |
| BRD-07 | INTERRUPTED 삭제 | 거부 |
| BRD-08 | 실제 송출 확인 | LIVE |
| BRD-09 | 비정상 단절 | INTERRUPTED |
| BRD-10 | 180초 내 재연결 | LIVE |
| BRD-11 | 180초 초과 | ENDED |
| BRD-12 | 중단 중 명시 종료 | ENDED |
| BRD-13 | 오래된 Hook | 무시 |
| BRD-14 | 동시 만료·복구 | 정합성 유지 |
| BRD-15 | 서버 재시작 | 중단 마감 복구 |
| BRD-16 | 중복 상태 전환 | 중복 이벤트 없음 |
| BRD-17 | JSP CRUD | 정상 |
| BRD-18 | Swagger 상태 Enum | 일치 |
| BRD-19 | API 응답·오류 | Spec 일치 |

---

## 9. 개발 체크리스트

- [ ]  Broadcast Entity
- [ ]  BroadcastRepository
- [ ]  Flyway 스키마
- [ ]  BroadcastFacade
- [ ]  방송 CRUD UseCase
- [ ]  상태 전환 UseCase
- [ ]  INTERRUPTED 정책
- [ ]  180초 재연결
- [ ]  자동 종료 Scheduler
- [ ]  동시성 제어
- [ ]  이벤트 발행
- [ ]  REST Controller
- [ ]  ApiV1BroadcastSpec
- [ ]  JSP ViewController
- [ ]  JSP 관리 화면
- [ ]  React 목록·상세
- [ ]  Swagger 문서 검증
- [ ]  통합 테스트

---

## 10. 완료 기준

방송 정보 CRUD와 소유자 권한 검증이 정상적으로 동작해야 한다.

READY/LIVE/INTERRUPTED/ENDED 상태가 실제 미디어 상태와 일관되어야 한다.

180초 내 재연결 성공 시 기존 방송을 복구하고 초과 시 종료해야 한다.

REST API가 Swagger Spec에 문서화되고 JSP 관리 화면이 동일한 비즈니스 규칙을 사용해야 한다.

---

## 11. **구현 우선순위 및 순서**

**구현상 핵심 순서**

방송 CRUD → 소유권 → 최초 상태 전환 → INTERRUPTED → 재연결·종료 → 이벤트 → 상태 대사

자동 종료 Scheduler는 `INTERRUPTED`의 마감 정보를 DB에 저장하는 기능이 구현된 후 추가한다.

**BE 세부 구현 우선 순위**

기존 BE-01~BE-12를 실제 GitHub Issue 단위로 사용한다면 다음과 같이 조정하는 것을 추천합니다.

| Issue | 작업 | 우선 순위 |
| --- | --- | --- |
| BE-01 | Broadcast 도메인·영속성 기반 구축 | P0 |
| BE-02 | 방송 생성·상세 조회·내 방송 조회 | P0 |
| BE-03 | 방송 수정·논리 삭제·소유권 검증 | P0 |
| BE-04 | 공개 목록·검색·페이징 | P0 |
| BE-05 | JSP 관리 Controller 및 보안 | P1 |
| BE-06 | Streaming 모듈 연계 계약 | P1 |
| BE-07 | 최초 방송 시작·비정상 중단 | P1 |
| BE-08 | 180초 재연결·명시적 종료 | P1 |
| BE-09 | 자동 종료 Scheduler·재시작 상태 대사 | P1 |
| BE-10 | 동시성·멱등성·상태 정합성 검증 | P1 |
| BE-11 | 모듈 전체 통합 테스트·최종 검증 | P2 |

**FE 세부 구현 우선 순위**

| Issue | 작업 | 우선 순위 |
| --- | --- | --- |
| FE-01 | Broadcast API 연동 기반·React 방송 목록 | P0 |
| FE-02 | React 방송 상세 | P0 |
| FE-03 | JSP 방송 등록·내 방송 목록 | P1 |
| FE-04 | JSP 방송 수정·삭제 | P1 |
| FE-05 | 방송 상태별 UI·180초 재연결 안내 | P1 |
| FE-06 | React·JSP 통합 E2E·사용성 검증 | P2 |

---

## 보충 원문 — 최초 기획안 11장 (2026-12-01 사용자 전달)

| 순서 | 구현 작업 | 선행 작업 | 완료 기준 |
|---|---|---|---|
| B-01 | Broadcast Entity 및 상태 Enum | Member | 4개 상태 정의 |
| B-02 | Flyway 스키마·Repository | B-01 | JPA CRUD |
| B-03 | 방송 생성·조회 | B-02 | REST API |
| B-04 | 소유자 수정·삭제 | B-03 | 403 검증 |
| B-05 | 방송 검색·페이징 | B-03 | 공개 목록 |
| B-06 | JSP 관리 Controller·View | B-03~04 | 관리 화면 |
| B-07 | LIVE 상태 전환 | Streaming POC | 실제 연결 기반 |
| B-08 | INTERRUPTED 전환 | B-07 | 중단 시각 저장 |
| B-09 | 180초 복구 전환 | B-08 | LIVE 복구 |
| B-10 | ENDED 및 자동 종료 | B-08 | 만료 처리 |
| B-11 | 동시성·상태 대사 | B-07~10 | 경쟁 상태 방지 |
| B-12 | 상태 이벤트 | B-07~10 | 이벤트 발행 |
| B-13 | Swagger Spec·통합 테스트 | 각 API와 병행 | 계약 일치 |

핵심 순서: 방송 CRUD → 소유권 → 최초 상태 전환 → INTERRUPTED → 재연결·종료 → 이벤트 → 상태 대사.

Scheduler는 INTERRUPTED 마감 정보의 DB 영속화 이후 추가합니다.
