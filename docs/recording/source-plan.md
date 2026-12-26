# recording — source-plan (기획안 원문)

Recording 모듈 기획안 원문을 **수정하지 않고** 보관하는 입력 기록이다([RC-D001](decisions.md#1-확정-결정)).
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 머리말

- **현재 규칙이 아니다.** 이 문서와 확정 정책이 다르면 [decisions.md](decisions.md)(`RC-D###`·`RC-U##`), [policy.md](../policy.md)(`G-D###`)와 다른 모듈
  decisions(`BC-D`·`ST-D`·`CH-D`·`CM-D`·`FE-D`)가 우선한다. 원문 본문은 고치지 않고, 바뀐 내용은 아래 정정표와 대조표에 결정 ID로만 적는다.
- **버전**: 2026-12-26 채팅으로 받은 두 문서다. (1) Recording 모듈 기획서 수신본(제목 줄 없이 1~11장)은 "원문 1"에 전부 보관한다.
  (2) 프로젝트 전체 Overview("00. 실시간 방송 플랫폼 — Overview")의 원본은 **이 저장소에 없다**. Recording과 관련된 줄만 "원문 2"에 절 번호와 함께
  발췌한다. 본문 표기(오탈자·강조 표시 포함)는 수신본 그대로다.
- **추적**: 2장 기능 요구사항 R-01~R-12, 8장 테스트 명세 REC-01~REC-19, 10장 완료 기준은 [test-spec.md](test-spec.md)의 `RC-T###`(FE 화면은
  `FE-T###`)로, 구현 순서는 [PROGRESS.md](PROGRESS.md)로 추적한다.
- **번호 주의**: 11장 구현 순서의 R-01~R-14는 2장 기능 요구사항 R-01~R-12와 표기만 같은 다른 목록이다. 다른 문서에서 "R-xx"는 2장을, "11장 R-xx"는 11장을 가리킨다.
- **공개 저장소 검토**: 비밀 값·실제 개인정보·내부 주소가 없다(예시 주소 `media.example.com`과 예시 ID만 있음).

### 정정표 ([RC-D001](decisions.md#1-확정-결정))

정정은 원문의 전제가 확인된 사실과 다른 곳이다. 사실만 적을 뿐 구현 방식의 채택이 아니다.

| # | 원문 위치 | 원문 | 정정 | 근거 |
| --- | --- | --- | --- | --- |
| 1 | 원문 1의 R-01 "MediaMTX 녹화 기능 사용", 8장 REC-09·REC-17·REC-18 | 지금의 송출을 그대로 녹화할 수 있다는 전제 | PC 송출 실측의 영상 코덱은 VP8이었다. MediaMTX 공식 문서의 녹화 지원 코덱 목록에는 VP8이 없다. 이 저장소가 쓰는 버전에서의 실제 동작은 실측하지 않았고 RC-BE-01에서 확인한다. 처리 방식은 [RC-D004](decisions.md#1-확정-결정) | [FE streaming regression-log](../frontend/streaming/regression-log.md) 1장의 LAN 실기기 기록, [MediaMTX 녹화 문서](https://mediamtx.org/docs/features/record)(2026-12-26 확인) |
| 2 | 원문 1의 R-01 "방송 ID와 송출 세션 ID 연결", 3.2 `stream_session_id` | 녹화 파일에서 송출 세션을 알 수 있다는 전제 | MediaMTX 녹화 Hook이 주는 값은 경로 이름과 파일 경로(완료 때는 길이 포함)이고, 우리 송출 세션 ID는 없다. 처리 방식은 [RC-D003](decisions.md#1-확정-결정) | [MediaMTX Hook 문서](https://mediamtx.org/docs/features/hooks)(2026-12-26 확인) |
| 3 | 원문 1의 4.5 "BroadcastEndedEvent → 세그먼트 마감" | 종료 이벤트가 오면 파일이 마감됐다는 흐름으로 읽힘 | 명시적 종료는 ENDED를 먼저 커밋한 뒤 실제 송출을 끊는다. 종료 이벤트를 받은 시점에는 파일이 아직 쓰이는 중일 수 있다. 처리 방식은 [RC-D009](decisions.md#1-확정-결정) | [streaming PROGRESS](../streaming/PROGRESS.md) ST-W13 완료 기준 |

### 대조표 (원문과 다른 확정 결정)

| 원문 위치 | 확정 |
| --- | --- |
| 원문 1의 R-12 "초기에는 자동 만료 없음" | 방송 종료 시각부터 30일 뒤 자동 만료([RC-D013](decisions.md#1-확정-결정)) |
| 원문 1의 R-07 "영상 병합 또는 HLS 패키징", R-09 "HTML5 또는 HLS 플레이어", 4.3 `format: HLS` | 방송당 MP4 파일 하나로 병합하고 Range로 탐색한다. HLS는 쓰지 않는다([RC-D005](decisions.md#1-확정-결정)) |
| 원문 1의 R-03 "녹화 INTERRUPTED 상태", 3.1·3.3·5.1의 INTERRUPTED 상태와 전이 | 방송 중단을 녹화 상태로 중복 저장하지 않는다([RC-D003](decisions.md#1-확정-결정)). 상태 이름과 전이는 [RC-U06](decisions.md#2-미결) |
| 원문 1의 R-01·R-04·3.2·3.3 송출 세션 ID 연결 | 구간의 필수 값이 아니다([RC-D003](decisions.md#1-확정-결정)) |
| 원문 1의 R-05·4.5·5.1 "BroadcastEndedEvent → PROCESSING" | 이벤트는 시작 신호일 뿐이고 파일 마감을 확인한 뒤 후처리한다([RC-D009](decisions.md#1-확정-결정)) |
| 원문 1의 6장 `domain/event`, 7장 발행 이벤트 2개, 원문 2의 8.2 `RecordingCompletedEvent` | 완료·실패 이벤트는 받는 모듈이 생길 때 추가한다([RC-D002](decisions.md#1-확정-결정)) |
| 원문 1의 R-03 "재연결 유예 180초 유지", 5.3 | 유예 판정은 broadcast만 한다. Recording은 180초를 따로 정의하지 않는다([RC-D002](decisions.md#1-확정-결정), [BC-D010](../broadcast/decisions.md#1-확정-결정)) |
| 원문 1의 7장 "상태 대사와 재처리", 5.5 | DB 작업 상태가 기준이고 이벤트·Hook은 신호다. 녹화 행이 없는 방송도 복구하고, 대사 범위를 고정된 최근 기간으로 제한하지 않는다([RC-D009](decisions.md#1-확정-결정), [RC-D010](decisions.md#1-확정-결정)) |
| 원문 2의 8.3 "중요 이벤트의 유실 가능성에 대비해 Outbox, 작업 상태 및 재처리" | Recording은 Outbox를 쓰지 않고 작업 상태와 대사로 복구한다([RC-D009](decisions.md#1-확정-결정)). Outbox는 후원 확정 이벤트에만 쓴다([G-D024](../policy.md#3-공통-결정-이력)) |
| 원문 1의 R-07 "중단 구간 처리", 5.3 | 무송출 구간은 건너뛰어 이어 재생하고, 확인된 유실·손상은 공개를 보류한다([RC-D005](decisions.md#1-확정-결정), [RC-D006](decisions.md#1-확정-결정)) |
| 원문 1의 1장 "S3 호환 Object Storage", 4.5 "Caddy 또는 별도 CDN/서명 URL", 5.4 "필요 시 서명 URL" | Cloudflare R2(로컬·CI는 SeaweedFS), 비공개 객체와 짧은 서명 URL([RC-D007](decisions.md#1-확정-결정), [RC-D008](decisions.md#1-확정-결정)) |
| 원문 1의 R-10(방송 삭제 연계는 7장 소비 이벤트에만 있음) | 방송을 삭제하면 다시보기도 삭제한다. 이벤트가 유실돼도 공개를 막는다([RC-D012](decisions.md#1-확정-결정)) |
| 원문에 없음 | H264 우선 송출과 라이브 보호([RC-D004](decisions.md#1-확정-결정)), 방송당 녹화 한도와 용량 보호([RC-D014](decisions.md#1-확정-결정)), 공개 보류([RC-D006](decisions.md#1-확정-결정)), Hook·파일 보안([RC-D015](decisions.md#1-확정-결정)), Chat Replay([RC-D016](decisions.md#1-확정-결정)~[RC-D019](decisions.md#1-확정-결정)), 분할 업로드 잔여 정리([RC-D011](decisions.md#1-확정-결정)) |
| 원문 1의 1장 "연계: Broadcast, Streaming", 4.5 `Streaming Media State → LISTENER`, 원문 2의 14장 의존관계도 `S --> R` | Streaming의 새 공개 계약이나 이벤트를 쓰지 않는다. 미디어 상태는 MediaMTX 녹화 Hook과 파일로, 방송은 broadcast 공개 계약으로 확인한다([RC-D002](decisions.md#1-확정-결정), [RC-D009](decisions.md#1-확정-결정)) |
| 원문 1의 1장·원문 2의 5.1 "선택적 MyBatis" | 지금 계획에 없다. 조회 방식은 구현 Issue에서 정한다([RC-D001](decisions.md#1-확정-결정)) |
| 원문 1의 4.5·6장 클래스 구성(`RecordingFacade`·`*UseCase` 등), 3장 컬럼 | 패키지 규칙은 [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)을 따르고 클래스·컬럼은 구현 Issue에서 정한다([RC-D001](decisions.md#1-확정-결정)) |
| 원문 1의 11장 14단계(업로드 → 영상 처리·재생 검증 순서) | 16개 Issue이고, 병합·검증을 마친 파일만 업로드한다([RC-D001](decisions.md#1-확정-결정), [PROGRESS.md](PROGRESS.md)) |
| 원문 1의 8장 REC-17·REC-18, 원문 2의 10장 Object Storage 통합 테스트 | CI는 SeaweedFS만 쓰고 R2와 실기기는 수동으로 검증해 기록한다([RC-D020](decisions.md#1-확정-결정)) |
| 원문 2의 13.2 `broadcasts \|\|--o{ recordings`(1:N) | 방송당 다시보기는 최대 하나다([RC-D003](decisions.md#1-확정-결정)) |

# 원문 1 — Recording 모듈 기획서

## 1. 모듈 개요

| 항목 | 내용 |
| --- | --- |
| 모듈명 | Recording |
| 책임 | 방송 녹화, 영상 저장 및 다시보기 |
| 아키텍처 | in / app / domain / out |
| 미디어 녹화 | MediaMTX |
| 영구 저장소 | S3 호환 Object Storage |
| DB | PostgreSQL |
| 기본 데이터 접근 | Spring Data JPA |
| 선택적 MyBatis | 대량 녹화 조회·집계 |
| API 문서화 | Swagger Spec Interface |
| 화면 | React |
| 연계 | Broadcast, Streaming |

### 1.1 목표

- 방송 시작 시 자동 녹화
- 영상·음성 녹화
- 녹화 세그먼트 관리
- INTERRUPTED 동안 기존 파일 보존
- 재연결 후 녹화 연계
- Object Storage 영속 저장
- 다시보기 목록·상세·재생
- 녹화 작업 장애 복구

---

## 2. 기능 요구사항

### R-01. 녹화 시작

- 실제 방송 LIVE 확인
- MediaMTX 녹화 기능 사용
- 실제 파일 생성 확인
- 녹화 작업 생성
- 방송 ID와 송출 세션 ID 연결
- 중복 녹화 작업 생성 방지

### R-02. 녹화 세그먼트

- MediaMTX 녹화 파일 추적
- 세그먼트 식별 및 순서 관리
- 세그먼트 시작·종료 시각 저장
- 파일 크기·길이 기록
- 파일 중복 및 누락 검사

### R-03. INTERRUPTED 처리

- 방송 중단 시 녹화 INTERRUPTED 상태
- 기존 세그먼트 보존
- 녹화 최종 완료를 보류
- 재연결 유예 180초 유지
- 유예기간 중 실제 영상·음성이 없는 구간을 처리
- 세그먼트 덮어쓰기 금지

### R-04. 녹화 재개

- BroadcastResumedEvent 수신
- 실제 Publish 연결 확인
- 같은 방송의 녹화 작업을 재개
- 새로운 송출 세션의 세그먼트 연결
- 순서 유지
- 중복 이벤트 처리 방지

### R-05. 녹화 종료

- ENDED 방송 확인
- 미디어 서버의 녹화 파일 마감 확인
- 녹화 PROCESSING 전환
- 업로드·파일 처리 시작
- 녹화 완료 시각 기록

### R-06. 파일 영속 저장

- MediaMTX 로컬 녹화 파일
- 임시 파일 관리
- Object Storage 업로드
- 업로드 성공 확인
- 경로·파일 크기·무결성 기록
- 업로드 실패 재시도
- 처리 후 임시 파일 정리

### R-07. 다시보기 생성

- 세그먼트 재생 순서 구성
- 필요하면 영상 병합 또는 HLS 패키징
- 중단 구간 처리
- 재생 가능 여부 검증
- 재생 길이 확인
- 완료 후 READY

### R-08. 다시보기 목록

- 비로그인 조회
- 녹화 제목 및 방송자
- 녹화 시각
- 영상 길이
- 페이징
- READY 영상만 공개
- 방송별 다시보기 목록

### R-09. 다시보기 상세·재생

- 녹화 ID로 조회
- 영상 메타데이터 제공
- 재생 URL 생성
- HTML5 또는 HLS 플레이어
- 일시정지·탐색
- 모바일 브라우저 지원
- 실제 파일 누락 시 오류 처리

### R-10. 다시보기 삭제

- 소유자만 삭제
- 공개 조회 차단
- Object Storage 삭제
- 삭제 작업 실패 시 재시도
- 메타데이터 삭제 상태 저장

### R-11. 실패 복구

- 방송 강제 종료
- 파일 누락
- 업로드 실패
- 영상 처리 실패
- DB 기록 실패
- Object Storage 장애
- 서버 재시작

재시도 가능한 작업 상태를 저장하고, 파일과 DB 상태를 대사한다.

### R-12. 녹화 보관기간

- Chat의 30일 정책과 별도
- 초기에는 자동 만료 없음
- 방송 소유자 삭제 허용
- 향후 저장 용량과 비용에 따라 보관기간 도입 가능

---

## 3. 데이터 모델

### 3.1 recordings

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | BIGINT | PK |
| broadcast_id | BIGINT | 방송 ID |
| owner_id | BIGINT | 방송 소유자 |
| status | VARCHAR(30) | 녹화 상태 |
| storage_key | VARCHAR(500) | 최종 영상 경로 |
| duration_seconds | BIGINT | 재생 길이 |
| file_size | BIGINT | 파일 크기 |
| started_at | TIMESTAMPTZ | 최초 시작 |
| ended_at | TIMESTAMPTZ | 종료 |
| completed_at | TIMESTAMPTZ | 처리 완료 |
| created_at | TIMESTAMPTZ | 생성 |
| deleted_at | TIMESTAMPTZ | 논리 삭제 |

녹화 상태:

- RECORDING
- INTERRUPTED
- PROCESSING
- READY
- FAILED
- DELETED

### 3.2 recording_segments

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | BIGINT | PK |
| recording_id | BIGINT | 녹화 ID |
| stream_session_id | UUID | 송출 세션 ID |
| sequence_no | BIGINT | 세그먼트 순서 |
| storage_key | VARCHAR(500) | 파일 경로 |
| duration_seconds | BIGINT | 길이 |
| file_size | BIGINT | 크기 |
| status | VARCHAR(30) | 처리 상태 |
| started_at | TIMESTAMPTZ | 시작 |
| ended_at | TIMESTAMPTZ | 종료 |

제약:

- UNIQUE(recording_id, sequence_no)
- 중복 세그먼트 생성 금지
- 녹화 파일 경로의 중복 처리 방지

### 3.3 **예상 ERD**

Recording 모듈은 방송별 녹화 결과와 세그먼트 정보를 저장한다.

```mermaid
erDiagram
    direction LR

    recordings {
        BIGINT id PK
        BIGINT broadcast_id
        BIGINT owner_id
        VARCHAR status
        VARCHAR storage_key
        BIGINT duration_seconds
        BIGINT file_size
        TIMESTAMPTZ started_at
        TIMESTAMPTZ ended_at
        TIMESTAMPTZ completed_at
        TIMESTAMPTZ created_at
        TIMESTAMPTZ deleted_at
    }

    recording_segments {
        BIGINT id PK
        BIGINT recording_id FK
        UUID stream_session_id
        BIGINT sequence_no
        VARCHAR storage_key
        BIGINT duration_seconds
        BIGINT file_size
        VARCHAR status
        TIMESTAMPTZ started_at
        TIMESTAMPTZ ended_at
    }

    recordings ||--o{ recording_segments : contains
```

**다른 도메인과의 논리적 관계**

| 컬럼 | 참조 대상 | 의미 |
| --- | --- | --- |
| recordings.broadcast_id | Broadcast | 원본 방송 |
| recordings.owner_id | Member | 녹화 소유자 |
| recording_segments.stream_session_id | Streaming | 녹화 발생 송출 세션 |

하나의 방송에는 기본적으로 하나의 다시보기 녹화 결과를 생성하고, 중단·재연결로 여러 세그먼트가 만들어질 수 있도록 설계한다.

**녹화 상태**

```mermaid
stateDiagram-v2
    [*] --> RECORDING
    RECORDING --> INTERRUPTED: 방송 중단
    INTERRUPTED --> RECORDING: 방송 복구
    RECORDING --> PROCESSING: 방송 종료
    INTERRUPTED --> PROCESSING: 복구 실패
    PROCESSING --> READY: 업로드 및 재생 검증 성공
    PROCESSING --> FAILED: 처리 실패
    FAILED --> PROCESSING: 재처리
    READY --> DELETED: 소유자 삭제
    DELETED --> [*]
```

**데이터 정책**

- `recordings`는 녹화 메타데이터 소유
- `recording_segments`는 세그먼트 순서 및 파일 위치 관리
- `(recording_id, sequence_no)` UNIQUE
- 실제 영상 파일은 Object Storage에 저장
- DB에는 파일 경로와 메타데이터만 저장
- INTERRUPTED 기간에도 기존 세그먼트 보존

---

## 4. API, Swagger 설계, 아키텍처

### 4.1 REST API

| Method | Endpoint | 기능 | 권한 |
| --- | --- | --- | --- |
| GET | /api/v1/recordings | 다시보기 목록 | 공개 |
| GET | /api/v1/recordings/{id} | 다시보기 상세 | 공개 |
| GET | /api/v1/broadcasts/{id}/recordings | 방송별 다시보기 | 공개 |
| GET | /api/v1/recordings/{id}/playback | 재생 정보 | 공개 |
| DELETE | /api/v1/recordings/{id} | 녹화 삭제 | 소유자 |

녹화 시작·중단·재개·마감은 내부 서비스와 MediaMTX 연동으로 처리한다.

### 4.2 다시보기 상세 응답

```
{
  "id": 100,
  "broadcastId": 10,
  "status": "READY",
  "durationSeconds": 3600,
  "startedAt": "2026-11-17T01:00:00Z",
  "completedAt": "2026-11-17T02:05:00Z"
}
```

### 4.3 재생 정보 응답

```
{
  "recordingId": 100,
  "format": "HLS",
  "playbackUrl": "https://media.example.com/recordings/100/index.m3u8"
}
```

HLS는 최종 파일 처리 결과에 따라 사용할 수 있다.

### 4.4 Swagger

- ApiV1RecordingController
- ApiV1RecordingSpec
- Tag: Recording

문서화 대상:

- 공개 녹화 조회
- 방송별 녹화 조회
- 재생 정보
- 소유자 삭제
- 녹화 상태 Enum
- 401/403/404/409/503
- READY가 아닌 영상의 재생 제한

MediaMTX 녹화 Hook과 파일 저장 작업은 공개 Swagger 문서 대상이 아니다.

### 4.5 **Architecture**

```mermaid
flowchart TD
    B["Broadcast Events"]
    S["Streaming Media State"]
    MEDIA["MediaMTX Recording"]
    STORAGE[("S3 Object Storage")]
    DB[("PostgreSQL")]
    VIEW["React VOD Player"]

    subgraph IN["Recording / in"]
        CTRL["ApiV1RecordingController"]
        SPEC["ApiV1RecordingSpec"]
        LISTENER["BroadcastRecordingEventListener"]
    end

    subgraph APP["Recording / app"]
        FACADE["RecordingFacade"]
        START["StartRecordingUseCase"]
        RESUME["InterruptResumeUseCase"]
        FINAL["FinalizeRecordingUseCase"]
        UPLOAD["UploadRecordingUseCase"]
        QUERY["RecordingQueryService"]
    end

    subgraph DOMAIN["Recording / domain"]
        REC["Recording"]
        SEG["RecordingSegment"]
    end

    subgraph OUT["Recording / out"]
        REPO["RecordingRepository"]
        SREPO["RecordingSegmentRepository"]
        FILE["RecordingFileProcessor"]
        CLIENT["RecordingStorageClient"]
    end

    B --> LISTENER
    S --> LISTENER
    LISTENER --> FACADE

    FACADE --> START
    FACADE --> RESUME
    FACADE --> FINAL
    FACADE --> UPLOAD
    FACADE --> QUERY

    MEDIA --> FILE
    START --> REC
    RESUME --> REC
    FINAL --> REC
    UPLOAD --> SEG

    REC --> REPO
    SEG --> SREPO
    REPO --> DB
    SREPO --> DB
    FILE --> CLIENT
    CLIENT --> STORAGE

    VIEW --> CTRL
    CTRL -.->|"implements"| SPEC
    CTRL --> FACADE
    QUERY --> REPO
    CTRL -.->|"재생 URL"| VIEW
```

**핵심 처리 경로**

- **라이브 녹화**
    
    MediaMTX → 녹화 세그먼트 생성 → Recording 작업 상태 추적
    
- **방송 중단**
    
    BroadcastInterruptedEvent → 녹화 중단 상태 → 기존 세그먼트 보존
    
- **방송 복구**
    
    BroadcastResumedEvent → 실제 미디어 재개 확인 → 새 세그먼트 연결
    
- **방송 종료**
    
    BroadcastEndedEvent → 세그먼트 마감 → 파일 처리 → Object Storage → 파일 검증 → Recording READY
    

**다시보기 처리 흐름**

```mermaid
sequenceDiagram
    participant B as Broadcast
    participant R as Recording
    participant M as MediaMTX
    participant O as Object Storage
    participant DB as PostgreSQL
    participant U as Viewer

    B-->>R: BroadcastEndedEvent
    R->>M: Check recording files
    M-->>R: Segments
    R->>R: Process media and playlist
    R->>O: Upload files
    O-->>R: Upload confirmed
    R->>DB: Mark READY

    U->>R: Get recording playback
    R->>DB: Query READY recording
    R-->>U: Playback URL
    U->>O: Stream recorded media
```

Object Storage를 브라우저에서 직접 조회할 수 없는 배포환경이면 Caddy 또는 별도 CDN/서명 URL을 사용한다.

---

## 5. 녹화·저장·복구 정책

### 5.1 상태 전환

```
LIVE → RECORDING
INTERRUPTED → INTERRUPTED
LIVE 재개 → RECORDING
ENDED → PROCESSING
처리 성공 → READY
처리 실패 → FAILED
삭제 → DELETED
```

### 5.2 녹화 완료 조건

다음 조건을 모두 만족하면 READY로 전환한다.

- 실제 녹화 종료 확인
- 필요한 세그먼트 존재
- 파일 처리 완료
- Object Storage 업로드 완료
- 파일 접근·재생 확인
- 메타데이터 저장 완료

### 5.3 INTERRUPTED 처리

- 기존 파일을 즉시 폐기하지 않음
- 180초 내 복구하면 동일 방송 녹화와 연결
- 미디어가 없는 시간 구간을 녹화된 영상이라고 간주하지 않음
- 복구 실패 시 기존 세그먼트를 마감해 다시보기 처리

### 5.4 Object Storage 보안

- 영상 원본 저장
- 접근권한 분리
- 필요 시 서명 URL
- 파일 경로만 DB 저장
- 인증정보 Git 커밋 금지
- 업로드 및 삭제 재시도

### 5.5 복구

- 미완료 작업 조회
- 서버 재시작 후 재처리
- Object Storage와 DB 대사
- 중복 업로드 방지
- 실패 사유 및 시도 횟수 기록
- 필요하면 별도 작업 테이블로 확장

---

## 6. 패키지 구조 및 모듈 경계

```
recording/
├── in/
│   ├── ApiV1RecordingController.java
│   ├── ApiV1RecordingSpec.java
│   ├── BroadcastRecordingEventListener.java
│   └── dto/
│       ├── RecordingResponse.java
│       ├── RecordingDetailResponse.java
│       └── RecordingPlaybackResponse.java
├── app/
│   ├── RecordingFacade.java
│   ├── StartRecordingUseCase.java
│   ├── InterruptRecordingUseCase.java
│   ├── ResumeRecordingUseCase.java
│   ├── FinalizeRecordingUseCase.java
│   ├── UploadRecordingUseCase.java
│   ├── DeleteRecordingUseCase.java
│   └── RecordingQueryService.java
├── domain/
│   ├── Recording.java
│   ├── RecordingSegment.java
│   ├── RecordingStatus.java
│   ├── RecordingException.java
│   └── event/
│       ├── RecordingCompletedEvent.java
│       └── RecordingFailedEvent.java
└── out/
    ├── RecordingRepository.java
    ├── RecordingSegmentRepository.java
    ├── RecordingStorageClient.java
    └── RecordingFileProcessor.java
```

### Recording 소유

- 녹화 메타데이터
- 세그먼트
- 파일 처리·저장
- 다시보기 정보
- 녹화 삭제

### Recording 비소유

- 실제 WebRTC 송출 인증
- 방송 상태의 최종 결정
- 회원 인증
- 채팅 및 결제 데이터

---

## 7. 이벤트 정책

### 소비

- BroadcastStartedEvent
- BroadcastInterruptedEvent
- BroadcastResumedEvent
- BroadcastEndedEvent
- BroadcastDeletedEvent

### 발행

- RecordingCompletedEvent
- RecordingFailedEvent

녹화 성공 여부는 이벤트 수신이 아니라 실제 파일 및 재생 가능성 확인으로 판단한다.

같은 이벤트를 여러 번 받아도 녹화 작업이 중복 생성되지 않아야 한다.

Spring Event 누락에 대비하여 상태 대사와 재처리를 제공한다.

---

## 8. 테스트 명세

| ID | 테스트 | 기대 결과 |
| --- | --- | --- |
| REC-01 | LIVE 시작 | 녹화 시작 |
| REC-02 | 세그먼트 생성 | 저장 확인 |
| REC-03 | 방송 중단 | 세그먼트 보존 |
| REC-04 | 180초 내 복구 | 녹화 재개 |
| REC-05 | 180초 만료 | 녹화 마감 |
| REC-06 | 정상 방송 종료 | PROCESSING |
| REC-07 | 파일 처리 성공 | READY |
| REC-08 | 공개 목록 | READY 조회 |
| REC-09 | 영상 재생 | 영상·음성 정상 |
| REC-10 | 업로드 실패 | 재시도 |
| REC-11 | 파일 누락 | 복구·오류 |
| REC-12 | 서버 재시작 | 작업 복구 |
| REC-13 | 중복 종료 이벤트 | 중복 녹화 없음 |
| REC-14 | 타 사용자 삭제 | 403 |
| REC-15 | 소유자 삭제 | 성공 |
| REC-16 | 삭제 영상 접근 | 차단 |
| REC-17 | PC 송출 녹화 | 재생 성공 |
| REC-18 | 모바일 송출 녹화 | 재생 성공 |
| REC-19 | Swagger 응답·권한 | 일치 |

---

## 9. 개발 체크리스트

- [ ]  MediaMTX 녹화 설정
- [ ]  Recording Entity
- [ ]  RecordingSegment Entity
- [ ]  JPA Repository
- [ ]  Flyway 마이그레이션
- [ ]  녹화 시작
- [ ]  INTERRUPTED 처리
- [ ]  녹화 재개
- [ ]  녹화 종료
- [ ]  세그먼트 처리
- [ ]  Object Storage 업로드
- [ ]  재생 파일 생성
- [ ]  READY 검증
- [ ]  다시보기 목록·상세
- [ ]  재생 정보 API
- [ ]  React 플레이어
- [ ]  파일 삭제
- [ ]  실패 작업 재처리
- [ ]  ApiV1RecordingSpec
- [ ]  Swagger 문서 확인
- [ ]  PC·모바일 녹화 E2E

---

## 10. 완료 기준

PC와 모바일 라이브 방송을 녹화할 수 있어야 한다.

방송이 INTERRUPTED가 되면 기존 파일을 보존하고, 180초 내 복구 시 같은 방송의 녹화를 이어갈 수 있어야 한다.

영상 파일이 Object Storage에 영속 저장되고, 다시보기 목록·상세·재생 기능이 동작해야 한다.

파일 저장 실패나 서버 재시작 이후에도 녹화 작업을 복구할 수 있어야 한다.

모든 공개 REST API가 Swagger Spec과 일치해야 한다.

---

## 11. **구현 우선순위 및 순서**

| 순서 | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| R-01 | MediaMTX 녹화 POC | Streaming POC | 녹화 파일 생성 |
| R-02 | Recording Entity·Repository | Broadcast | 상태 저장 |
| R-03 | RecordingSegment Entity | R-02 | 세그먼트 관리 |
| R-04 | 방송 시작 녹화 연계 | Streaming | 녹화 시작 |
| R-05 | INTERRUPTED 세그먼트 보존 | Broadcast, R-04 | 기존 파일 유지 |
| R-06 | 방송 복구 녹화 연계 | R-05 | 같은 방송의 후속 구간 |
| R-07 | ENDED 파일 마감 | R-04~R-06 | PROCESSING |
| R-08 | Object Storage 업로드 | R-07 | 파일 저장 |
| R-09 | 영상 처리·재생 검증 | R-08 | READY |
| R-10 | 다시보기 REST API | R-09 | 목록·상세·재생 |
| R-11 | React VOD Player | R-10 | 실제 재생 |
| R-12 | 녹화 삭제 | R-10 | 소유자 권한 |
| R-13 | 업로드 실패·재시작 복구 | R-08~R-09 | 정합성 |
| R-14 | Swagger Spec·E2E | 각 API와 병행 | 계약·재생 검증 |

### 중요한 구현 포인트

- 녹화 완료는 단순히 BroadcastEndedEvent가 발생했다는 사실만으로 판단하지 않는다.
- 실제 파일이 저장되었는지 확인해야 한다.
- 녹화 중단 후 같은 방송의 새 세그먼트를 이전 녹화 결과와 연결한다.
- 다시보기 READY는 실제 재생 가능한 상태를 의미한다.
- Object Storage 오류가 발생해도 녹화 작업을 재처리할 수 있어야 한다.

# 원문 2 — 프로젝트 Overview 중 Recording 관련 부분(발췌)

원본 제목은 "00. 실시간 방송 플랫폼 — Overview"이고 원본은 이 저장소에 없다. 아래 `##` 제목은 원본 절 번호·제목에 발췌 범위(— 뒤)를 붙인
표시이고 원문이 아니다. 그 아래 줄은 원본 줄을 고치지 않고 옮겼으며, 같은 절에서 떨어진 줄을 모은 곳은 원본 순서를 지켰다.

## 1. 프로젝트 개요 — 녹화 행

| 항목 | 내용 |
| --- | --- |
| 녹화 | MediaMTX, S3 호환 Object Storage |

## 1.1 프로젝트 목적 — 녹화를 언급한 문장

일반적인 라이브 방송 서비스의 주요 기능인 회원 인증, 방송 관리, 실시간 채팅, 댓글, 후원, 녹화 및 다시보기를 하나의 서비스에 통합한다.

## 1.2 기술적 목적 — 녹화 항목

- 녹화 파일의 영속 저장과 복구

## 2.3 선택 기능 — Recording 부분

**Recording**

- 라이브 방송 녹화
- 영상 저장
- 다시보기 목록·상세
- 영상 재생
- 녹화 실패 복구

## 3. 기술 스택 — Recording 관련 행

| 영역 | 기술 | 역할 |
| --- | --- | --- |
| Media Server | MediaMTX | 미디어 중계·녹화 |
| Storage | S3 호환 Object Storage | 녹화 파일 |
| Event | Spring ApplicationEvent | 도메인 후속 처리 |

## 4.1 기본 구성 — Recording 관련 줄(다이어그램의 줄은 `text` 블록에 옮김)

```text
            RECORDING["Recording"]
        STORAGE["Object Storage"]
    STREAMING --- RECORDING
    EXTERNAL --> STORAGE
```

Spring Boot는 인증, 비즈니스 규칙, 방송 상태, 결제, 녹화 메타데이터를 담당한다.

## 4.2 모듈 구성 — Recording 행

| 모듈 | 책임 | 주요 데이터 |
| --- | --- | --- |
| Recording | 녹화·다시보기 | recordings, recording_segments |

## 4.3 패키지 아키텍처 — Storage 항목

- Object Storage Client

## 4.4 모듈 경계 — 관련 항목

- 비즈니스 사실 전달은 도메인 이벤트로 처리한다.

## 5.1 기본 선택 — 녹화 항목

- 녹화 메타데이터 관리

## 7.5 녹화 — 전체

- MediaMTX로 라이브 녹화
- Object Storage에 파일 저장
- PostgreSQL에 메타데이터 저장
- INTERRUPTED 동안 기존 세그먼트 보존
- 재연결 시 같은 방송의 녹화 이어가기
- 영상 단절 구간은 실제 미디어가 없는 구간으로 취급
- ENDED에서 녹화 마감·후처리
- 재생 검증 후 READY 게시

## 8.2 이벤트 처리 — Recording 관련 행

| 이벤트 | 발행 모듈 | 주요 소비 모듈 |
| --- | --- | --- |
| BroadcastStartedEvent | Broadcast | Chat, Recording |
| BroadcastInterruptedEvent | Broadcast | Chat, Recording |
| BroadcastResumedEvent | Broadcast | Chat, Recording |
| BroadcastEndedEvent | Broadcast | Chat, Recording |
| BroadcastDeletedEvent | Broadcast | Comment, Chat, Recording |
| RecordingCompletedEvent | Recording | 추후 알림·조회 기능 |

## 8.3 이벤트 계약 — 전체

이벤트는 발행 모듈이 소유한다.

기본 필드:

- eventId: UUID
- aggregateId: Long
- occurredAt: Instant
- 관련 비즈니스 식별자

Spring ApplicationEvent를 사용한다.

DB 커밋 이후 후속 작업에는 TransactionalEventListener를 사용할 수 있다.

중요 이벤트의 유실 가능성에 대비해 Outbox, 작업 상태 및 재처리 기능을 적용한다.

미디어 상태 확정과 결제 승인 등 핵심 처리는 Spring Event의 전달 성공에 의존하지 않는다.

## 9. 프론트엔드 정책 — 다시보기 항목

- 다시보기 목록·상세·재생

## 10. 테스트 전략 — Recording 관련 항목

- 녹화 상태 전환
- MediaMTX
- Object Storage
- 녹화 및 다시보기
- 서버 재시작 후 데이터 복구
- Recording: 파일 처리·Object Storage 테스트

## 11. 개발 단계 — Phase 8

- MediaMTX 녹화
- Object Storage
- 다시보기
- 장애 복구

## 12. 전체 완료 기준 — 녹화 항목

- [ ]  방송 녹화
- [ ]  다시보기 목록·재생
**완료 정의:** 모든 모듈이 독립적인 책임을 유지하면서 하나의 서비스로 동작하고, 실제 방송·시청·채팅·후원·녹화 흐름을 재현하고 검증할 수 있어야 한다.

## 13.2 전체 ERD — Recording 관련 줄(다이어그램의 줄은 `text` 블록에 옮김)

```text
    recordings {
        BIGINT id PK
        BIGINT broadcast_id
        BIGINT owner_id
        VARCHAR status
        VARCHAR storage_key
        BIGINT duration_seconds
        BIGINT file_size
        TIMESTAMPTZ started_at
        TIMESTAMPTZ ended_at
        TIMESTAMPTZ completed_at
        TIMESTAMPTZ created_at
        TIMESTAMPTZ deleted_at
    }

    recording_segments {
        BIGINT id PK
        BIGINT recording_id FK
        UUID stream_session_id
        BIGINT sequence_no
        VARCHAR storage_key
        BIGINT duration_seconds
        BIGINT file_size
        VARCHAR status
        TIMESTAMPTZ started_at
        TIMESTAMPTZ ended_at
    }
    members ||--o{ recordings : owns
    broadcasts ||--o{ recordings : creates
    recordings ||--o{ recording_segments : contains
    stream_sessions ||--o{ recording_segments : produces
```

## 13.3 모듈별 테이블 — Recording 행

| 모듈 | 테이블 | 역할 |
| --- | --- | --- |
| Recording | recordings | 녹화 및 다시보기 정보 |
| Recording | recording_segments | 녹화 구간·세그먼트 |

## 13.4 주요 관계 설명 — Recording 부분

**Broadcast → Recording**

- 하나의 방송은 녹화 결과를 가질 수 있다.
- 녹화는 여러 세그먼트로 구성할 수 있다.
- INTERRUPTED 후 재연결 시 같은 방송의 녹화 결과에 세그먼트를 이어 붙인다.

## 13.5 핵심 제약조건 — Recording 부분

**Recording**

- recording_segments(recording_id, sequence_no): UNIQUE
- 동일 녹화 세그먼트 중복 생성 방지
- 녹화 메타데이터와 실제 파일 상태 대사

## 14. 전체 모듈 구현 우선순위 — Recording 행

| 단계 | 영역 | 우선 순위 | 선행 조건 |
| --- | --- | --- | --- |
| 8 | Recording | P1 | Broadcast, Streaming |

## 14. 전체 모듈 의존관계 — Recording 관련 줄(다이어그램의 줄은 `text` 블록에 옮김)

```text
    B["Broadcast"]
    S["Streaming"]
    R["Recording"]
    S --> R
    B --> R
    B -.->|"Broadcast 상태 이벤트"| R
```

점선은 이벤트 통신, 실선은 구현에 필요한 선행 의존성을 나타냅니다. 실제 코드에서는 각 모듈이 필요한 **공개 계약만 참조**하며, 이 도식이 양방향 코드 의존성을 뜻하지는 않습니다.
