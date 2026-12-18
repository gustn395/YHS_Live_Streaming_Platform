# comment — source-plan (기획안 원문)

Comment 모듈 기획안 원문을 **수정하지 않고** 보관하는 입력 기록이다([CM-D001](decisions.md#1-확정-결정)).
작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 머리말

- **현재 규칙이 아니다.** 이 문서와 확정 정책이 다르면 [decisions.md](decisions.md)(`CM-D###`·`CM-U##`),
  [policy.md](../policy.md)(`G-D###`)와 다른 모듈 decisions(`MB-D`·`BC-D`·`CH-D`·`FE-D`)가 우선한다. 원문 본문은 고치지 않고,
  바뀐 내용은 아래 정정표와 대조표에 결정 ID로만 적는다.
- **버전**: 2026-12-14 채팅으로 받은 Comment 모듈 기획 문서 수신본이다. 수신본에는 문서 제목 줄이 없고 `## 1. 모듈 개요`부터
  `## 12. 구현 우선순위 및 순서`까지 1~12장(4장은 4.1~4.5)이다. 본문 표기(강조 표시 포함)는 수신본 그대로이며 제목을 더하지 않았다.
  함께 받은 프로젝트 Overview 문서는 보관하지 않고, 필요한 부분만 대조표에서 확정 결정으로 적는다.
- **추적**: 기능 요구사항 CM-01~CM-07, 8장 테스트 명세 CMT-01~CMT-17, 10장 완료 기준, 12장 원안 완료 기준은
  [test-spec.md](test-spec.md)의 `CM-T###`(FE 화면은 [FE comment test-spec](../frontend/comment/test-spec.md)의 `FE-T###`)로, 구현 순서는
  [PROGRESS.md](PROGRESS.md)로 추적한다.
- **Issue 안**: 12장의 BE·FE 표는 기획 당시 초안이다. 확정 구성은 [CM-D004](decisions.md#1-확정-결정)·[CM-D005](decisions.md#1-확정-결정)와
  [PROGRESS.md](PROGRESS.md)다. 원안 CM-BE-04·05는 확정 CM-BE-04로, 원안 CM-BE-06·07은 확정 CM-BE-05로 합쳐 별칭 번호가 원안과 다르다.
  CM-FE-04([CM-D022](decisions.md#1-확정-결정))·CM-FE-05([CM-D023](decisions.md#1-확정-결정))와 CM-BE-06·CM-FE-06([CM-D025](decisions.md#1-확정-결정))은 원안에 없는 추가 작업이다(확정 CM-BE-06은 원안 CM-BE-06과 다른 작업이다).
- **11장 "상태" 열**: 11장 표의 "확정" 표시는 기획 당시 표시다. 저장소에서 채택한 범위와 예외는 [CM-D003](decisions.md#1-확정-결정)이고,
  결정 상태의 원본은 decisions.md다.
- **공개 저장소 검토**: 비밀 값·실제 개인정보·내부 주소가 없다(예시 닉네임·예시 시각·예시 ID만 있음).

### 정정표 ([CM-D001](decisions.md#1-확정-결정))

정정은 원문의 사실·표기 오류를 바로잡는 것이다. 기술 사실 정정은 사실만 적을 뿐 구현 방식의 채택이 아니다.

| # | 원문 위치 | 원문 | 정정 | 근거 |
| --- | --- | --- | --- | --- |
| 1 | 2장 CM-02 "삭제된 댓글 본문 제외", CM-04·11장 "공개 목록에서 제외" | 삭제 댓글을 본문만 빼고 보일지 목록에서 뺄지 두 표현이 섞여 있다 | 삭제된 댓글은 공개 목록에서 제외한다(11장 확정 항목) | [CM-D001](decisions.md#1-확정-결정), [CM-D003](decisions.md#1-확정-결정) |
| 2 | 4.5 처리 흐름 "CommentController", 4.4·6장 "ApiV1CommentController" | 같은 구성 요소의 이름이 두 가지다 | Controller 이름은 4.4의 `ApiV1CommentController`이다(11장 확정 항목) | 원문 4.4·11장 |
| 3 | 5장 "JPA @Version 또는 조건부 UPDATE", 3장·11장 "JPA @Version" | 동시 수정 제어 방식이 두 가지로 적혀 있다 | 동시 수정 제어는 `@Version` 낙관적 잠금이다(11장 확정 항목). 요청 계약 세부는 [CM-D017](decisions.md#1-확정-결정) | [CM-D003](decisions.md#1-확정-결정), [CM-D017](decisions.md#1-확정-결정) |
| 4 | 12장 표의 "Issue" 열 | CM-BE-xx·CM-FE-xx를 Issue로 적었다 | CM-BE-xx·CM-FE-xx는 별칭이고 작업 ID(`CM-W##`)가 따로 붙는다 | [CM-D004](decisions.md#1-확정-결정), [docs/INDEX.md](../INDEX.md) 3장 |
| 5 | 12장 CM-BE-01 선행 "Member, Broadcast" | 선행이 남은 작업처럼 적혀 있다 | Member·Broadcast는 main에 구현돼 있어 CM-BE-01의 실제 선행은 CM-W00뿐이다 | [PROGRESS.md](PROGRESS.md) 1장 |

### 기존 확정 정책과 다른 원문 서술

원문을 고치지 않고, 아래 확정 결정을 따른다. 적용 요지는 [module.md](module.md) 1장이다.

| 원문 | 확정 정책 |
| --- | --- |
| 4.5 Architecture·6장 패키지 구조·11장 "요청 처리 흐름 Controller → Facade → UseCase → Domain → Repository", `out/CommentRepository` | `app`에 서비스와 Repository 포트, `out`에 JPA 어댑터를 두고 `app`은 `out`을 직접 참조하지 않는다([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)). Facade·UseCase 클래스를 따로 두지 않는다. 11장의 `ApiV1CommentController`·`ApiV1CommentSpec`·`in/dto`는 그대로 쓰고 서비스·포트·어댑터 클래스 이름은 구현 Issue에서 정한다([CM-D001](decisions.md#1-확정-결정)) |
| Overview 4.3 "모듈별 API는 Swagger UI에서 그룹으로 구분" | Swagger 그룹(`GroupedOpenApi`)을 두지 않고 기존 모듈과 같이 Tag(원문 4.4 "Tag: Comment")로 구분한다. 그룹 도입은 global 공통 설정 변경이라 Comment 범위가 아니다([CM-D001](decisions.md#1-확정-결정)) |
| Overview 13장 ERD의 `members`·`broadcasts` → `comments` 관계선 | 다른 모듈 테이블로 가는 물리 FK를 두지 않고 ID로만 참조한다(원문 3장 "ID 참조 우선", Overview 13.1). 다른 모듈 Entity와 JPA 연관을 두지 않는다([CM-D001](decisions.md#1-확정-결정)) |
| CM-06 "BroadcastDeletedEvent 연계", 6장 `in/BroadcastDeletedEventListener`, 7장 "소비: BroadcastDeletedEvent", 11장 "방송 삭제 이벤트" | 이벤트를 소비하지 않는다. 삭제된 방송의 댓글 신규 작성·공개 조회는 요청마다 방송 상태를 직접 확인해 막고, 댓글 데이터는 바꾸지 않는다. 작성자의 수정·삭제도 같은 방식으로 막는다([CM-D006](decisions.md#1-확정-결정), [CM-D019](decisions.md#1-확정-결정)) |
| 3장 인덱스·11장 "작성자 조회 인덱스 (author_id, created_at DESC)" | 이 인덱스를 쓰는 API가 계획에 없어, CM-BE-01에서 실제 사용처를 기준으로 유지 필요성을 다시 검토한다([CM-U02](decisions.md#2-미결)) |
| 12장 BE 7개·FE 3개 Issue 안 | 문서 1·BE 6·FE 6, 합계 13개다(원안에 없는 추가 작업 CM-FE-04·CM-FE-05·CM-BE-06·CM-FE-06 포함, [CM-D022](decisions.md#1-확정-결정)·[CM-D023](decisions.md#1-확정-결정)·[CM-D025](decisions.md#1-확정-결정)). 합친 Issue는 원안 완료 기준을 모두 옮긴다([CM-D004](decisions.md#1-확정-결정)·[CM-D005](decisions.md#1-확정-결정)) |

---

## 1. 모듈 개요

| 항목 | 내용 |
| --- | --- |
| 모듈명 | Comment |
| 책임 | 방송별 일반 댓글 CRUD |
| 아키텍처 | in / app / domain / out |
| 통신 | HTTP REST |
| 기본 데이터 접근 | Spring Data JPA |
| 선택적 MyBatis | 고급 댓글 조회·집계 |
| 인증 | Member JWT |
| API 명세 | Swagger Spec Interface |
| 화면 | React |
| 의존성 | Member, Broadcast |

### 1.1 목표

- 방송별 댓글 작성
- 공개 댓글 목록·페이징
- 작성자 수정·삭제
- 방송 종료 후에도 댓글 사용
- 방송 삭제와 댓글 공개 정책 연계
- 실시간 Chat과 별개로 관리

---

## 2. 기능 요구사항

### CM-01. 댓글 작성

- 로그인 사용자만 가능
- 방송 존재 및 삭제 여부 확인
- READY/LIVE/INTERRUPTED/ENDED 상태 모두 허용
- 내용 필수
- 최대 1,000자
- authorId는 서버 인증 정보 사용
- createdAt 저장

### CM-02. 댓글 목록

- 공개 조회
- 방송별 조회
- 작성자 닉네임 제공
- 생성·수정 시각 표시
- 최신순 정렬
- 페이징
- 삭제된 댓글 본문 제외

### CM-03. 댓글 수정

- 작성자만 수정
- 변경 내용 검증
- 수정 시각 갱신
- 삭제된 댓글 수정 불가
- 동시 수정 충돌 방지

### CM-04. 댓글 삭제

- 작성자만 삭제
- 논리 삭제
- 중복 삭제 안전 처리
- 공개 목록에서 제외
- 타 사용자 삭제 거부

### CM-05. 방송 종료 후 댓글

- 방송 ENDED 후에도 작성·조회 허용
- 방송 INTERRUPTED 상태에서도 댓글 이용
- Chat과 달리 LIVE 상태에 종속되지 않음

### CM-06. 방송 삭제

- 삭제 방송 댓글 공개 접근 차단
- BroadcastDeletedEvent 연계
- 댓글 즉시 물리 삭제는 기본 정책에서 제외
- 향후 데이터 보존 정책 변경 가능

### CM-07. 댓글 보관

- Chat의 30일 만료 정책과 분리
- 초기에는 자동 만료 없음
- 작성자 삭제 및 상위 방송 삭제 정책 적용

---

## 3. 데이터 모델

### comments

| 컬럼 | 타입 | 설명 |
| --- | --- | --- |
| id | BIGINT | PK |
| broadcast_id | BIGINT | 방송 ID |
| author_id | BIGINT | 작성자 |
| content | VARCHAR(1000) | 댓글 |
| version | BIGINT | 낙관적 잠금 |
| created_at | TIMESTAMPTZ | 작성 |
| updated_at | TIMESTAMPTZ | 수정 |
| deleted_at | TIMESTAMPTZ | 삭제 |

인덱스:

- (broadcast_id, created_at DESC, id DESC)
- (author_id, created_at DESC)

다른 도메인의 회원·방송 ID는 직접 Entity 연관관계보다 ID 참조를 우선한다.

### **예상 ERD**

```mermaid
erDiagram
    direction LR

    comments {
        BIGINT id PK
        BIGINT broadcast_id
        BIGINT author_id
        VARCHAR content
        BIGINT version
        TIMESTAMPTZ created_at
        TIMESTAMPTZ updated_at
        TIMESTAMPTZ deleted_at
    }

```

### 참조 관계

| 컬럼 | 관련 모듈 | 의미 |
| --- | --- | --- |
| broadcast_id | Broadcast | 댓글의 방송 |
| author_id | Member | 댓글 작성자 |

### 데이터 정책

- 내용 최대 1,000자
- 논리 삭제
- JPA `@Version`을 통한 수정 충돌 처리
- 방송별 페이지네이션 인덱스
- 30일 채팅 삭제 정책과 무관
- 방송 종료 후에도 댓글 작성 가능

---

## 4. API, Swagger 설계, 아키텍처

### 4.1 REST API

| Method | Endpoint | 기능 | 권한 |
| --- | --- | --- | --- |
| POST | /api/v1/broadcasts/{id}/comments | 댓글 작성 | 로그인 |
| GET | /api/v1/broadcasts/{id}/comments | 댓글 목록 | 공개 |
| PATCH | /api/v1/broadcasts/{id}/comments/{commentId} | 댓글 수정 | 작성자 |
| DELETE | /api/v1/broadcasts/{id}/comments/{commentId} | 댓글 삭제 | 작성자 |

### 4.2 작성 요청

```
{
  "content": "방송 잘 봤습니다!"
}
```

### 4.3 댓글 응답

```
{
  "id": 100,
  "broadcastId": 10,
  "authorId": 3,
  "authorNickname": "시청자01",
  "content": "방송 잘 봤습니다!",
  "createdAt": "2026-11-17T01:00:00Z",
  "updatedAt": "2026-11-17T01:00:00Z"
}
```

### 4.4 Swagger

- ApiV1CommentController
- ApiV1CommentSpec
- Tag: Comment

문서화 대상:

- 작성·수정 요청 유효성
- 방송 ID 및 댓글 ID
- 페이징
- 작성자 권한
- 400/401/403/404/409
- 논리 삭제 정책

Request/Response DTO는 `in/dto`에 위치한다.

### 4.5 **Architecture**

```mermaid
flowchart TD
    USER["React Comment UI"]
    MEMBER["Member 인증 Principal"]
    BROADCAST["Broadcast 공개 계약"]
    DB[("PostgreSQL")]

    subgraph IN["Comment / in"]
        CTRL["ApiV1CommentController"]
        SPEC["ApiV1CommentSpec"]
    end

    subgraph APP["Comment / app"]
        FACADE["CommentFacade"]
        CREATE["CreateCommentUseCase"]
        UPDATE["UpdateCommentUseCase"]
        DELETE["DeleteCommentUseCase"]
        QUERY["CommentQueryService"]
    end

    subgraph DOMAIN["Comment / domain"]
        ENTITY["Comment"]
    end

    subgraph OUT["Comment / out"]
        REPO["CommentRepository"]
    end

    USER --> CTRL
    CTRL -.->|"implements"| SPEC
    CTRL --> FACADE

    FACADE --> CREATE
    FACADE --> UPDATE
    FACADE --> DELETE
    FACADE --> QUERY

    CREATE --> MEMBER
    CREATE --> BROADCAST
    UPDATE --> MEMBER
    DELETE --> MEMBER

    CREATE --> ENTITY
    UPDATE --> ENTITY
    DELETE --> ENTITY

    CREATE --> REPO
    UPDATE --> REPO
    DELETE --> REPO
    QUERY --> REPO
    REPO --> DB
```

**처리 흐름**

- **댓글 작성**
    
    React → CommentController → CommentFacade → CreateCommentUseCase → 인증된 memberId 확인 → Broadcast 조회 → Comment Entity → JPA 저장
    
- **댓글 수정·삭제**
    
    React → CommentController → CommentFacade → 해당 UseCase → 댓글 작성자 검증 → 상태 변경 → 트랜잭션 커밋
    

---

## 5. 도메인 및 보안 정책

- 댓글 작성자 ID는 인증된 memberId
- 클라이언트 authorId 입력 신뢰 금지
- 수정·삭제 서버 권한 검증
- 빈 내용 및 길이 초과 거부
- HTML 스크립트 안전 렌더링
- 삭제 댓글의 수정 차단
- JPA @Version 또는 조건부 UPDATE로 동시 수정 충돌 처리
- 방송의 존재 및 삭제 상태는 Broadcast 공개 계약으로 검증
- 방송자에게 타인 댓글 삭제 권한을 부여하지 않음(초기 정책)
- 채팅 30일 보관 정책 적용하지 않음

---

## 6. 패키지 구조 및 모듈 경계

```
comment/
├── in/
│   ├── ApiV1CommentController.java
│   ├── ApiV1CommentSpec.java
│   ├── BroadcastDeletedEventListener.java
│   └── dto/
│       ├── CommentCreateRequest.java
│       ├── CommentUpdateRequest.java
│       └── CommentResponse.java
├── app/
│   ├── CommentFacade.java
│   ├── CreateCommentUseCase.java
│   ├── UpdateCommentUseCase.java
│   ├── DeleteCommentUseCase.java
│   └── CommentQueryService.java
├── domain/
│   ├── Comment.java
│   └── CommentException.java
└── out/
    ├── CommentRepository.java
    └── mybatis/  (필요 시)
```

### Comment 소유

- 댓글
- 댓글 수정·삭제
- 작성자 권한
- 댓글 조회

### Comment 비소유

- 방송
- 회원 인증
- 실시간 채팅
- 결제
- 녹화

다른 모듈의 Repository를 직접 호출하지 않는다.

---

## 7. 이벤트 정책

### 소비

- BroadcastDeletedEvent

### 향후 발행 후보

- CommentCreatedEvent
- CommentUpdatedEvent
- CommentDeletedEvent

초기 댓글 CRUD는 동기 처리한다.

이벤트가 지연되어도 삭제 방송에 대한 접근은 Broadcast 상태를 직접 검증한다.

---

## 8. 테스트 명세

| ID | 테스트 | 기대 결과 |
| --- | --- | --- |
| CMT-01 | 정상 작성 | 저장 |
| CMT-02 | 비로그인 작성 | 401 |
| CMT-03 | 공개 조회 | 성공 |
| CMT-04 | 작성자 수정 | 성공 |
| CMT-05 | 타 사용자 수정 | 403 |
| CMT-06 | 작성자 삭제 | 성공 |
| CMT-07 | 타 사용자 삭제 | 403 |
| CMT-08 | 삭제 댓글 수정 | 거부 |
| CMT-09 | 빈 댓글 | 400 |
| CMT-10 | 1,000자 초과 | 400 |
| CMT-11 | INTERRUPTED 댓글 작성 | 허용 |
| CMT-12 | ENDED 댓글 작성 | 허용 |
| CMT-13 | 삭제 방송 댓글 | 차단 |
| CMT-14 | 페이징 | 정상 |
| CMT-15 | XSS | 안전 출력 |
| CMT-16 | 30일 지난 댓글 | 자동 삭제 없음 |
| CMT-17 | Swagger 문서 | 계약 일치 |

---

## 9. 개발 체크리스트

- [ ]  Comment Entity
- [ ]  CommentRepository
- [ ]  Flyway 마이그레이션
- [ ]  CommentFacade
- [ ]  CRUD UseCase
- [ ]  작성자 검증
- [ ]  방송 삭제 검증
- [ ]  논리 삭제
- [ ]  페이징
- [ ]  동시 수정 제어
- [ ]  React 댓글 UI
- [ ]  ApiV1CommentController
- [ ]  ApiV1CommentSpec
- [ ]  Swagger 문서
- [ ]  테스트

---

## 10. 완료 기준

방송별 댓글 CRUD와 작성자 권한이 정확하게 동작해야 한다.

방송 종료 후에도 댓글을 조회·작성할 수 있어야 한다.

채팅 보관기간과 별개의 댓글 보존 정책을 적용해야 한다.

모든 REST API 요청·응답 및 오류가 Swagger Spec과 일치해야 한다.

---

## **11. Comment module 공통 정책**

| 항목 | 정책 | 출처 | 상태 |
| --- | --- | --- | --- |
| 모듈 책임 | 방송별 일반 댓글 작성·조회·수정·삭제 | Comment §1 | 확정 |
| 아키텍처 | in / app / domain / out 구조 | Overview §4.3 | 확정 |
| 모듈 의존성 | Member, Broadcast | Comment §1 | 확정 |
| 모듈 경계 | 다른 모듈의 Repository·Mapper 직접 호출 및 Entity 직접 수정 금지 | Overview §4.4 | 확정 |
| 모듈 간 통신 | 다른 모듈의 공개 서비스 계약 사용 | Overview §4.4 | 확정 |
| 순환 의존성 | 모듈 간 순환 의존성 금지 | Overview §4.4 | 확정 |
| 데이터 소유권 | Comment 모듈이 댓글 데이터 및 생명주기를 소유 | Comment §6 | 확정 |
| 데이터 참조 | 다른 모듈의 회원·방송 데이터는 Entity 연관관계보다 ID 참조 우선 | Comment §3 | 확정 |
| API 통신 | HTTP REST | Comment §1 | 확정 |
| CRUD 처리 방식 | 동기 처리 | Comment §7 | 확정 |
| 데이터베이스 | PostgreSQL | Overview §5.4 | 확정 |
| 스키마 관리 | Flyway | Overview §5.4 | 확정 |
| 기본 데이터 접근 | Spring Data JPA / Hibernate | Comment §1 | 확정 |
| 선택적 데이터 접근 | 복잡한 조회·집계 또는 성능상 필요한 경우 MyBatis 검토 | Overview §5.2 | 확정 |
| 인증 | 기존 Member JWT 인증 체계 사용 | Comment §1 | 확정 |
| 댓글 작성 권한 | 로그인 사용자만 작성 가능 | CM-01 | 확정 |
| 댓글 조회 권한 | 비로그인 사용자를 포함한 공개 조회 허용 | CM-02 | 확정 |
| 댓글 수정 권한 | 댓글 작성자만 수정 가능 | CM-03 | 확정 |
| 댓글 삭제 권한 | 댓글 작성자만 삭제 가능 | CM-04 | 확정 |
| 방송 소유자 권한 | 방송 소유자에게 타인 댓글 삭제 권한을 부여하지 않음 | Comment §5 | 확정 |
| 작성자 식별 | 서버 인증 정보의 memberId 사용. 클라이언트 입력 authorId 신뢰 금지 | CM-01, Comment §5 | 확정 |
| 방송 존재 검증 | Broadcast 공개 계약을 통해 방송 존재 및 삭제 여부 검증 | CM-01, Comment §5 | 확정 |
| READY 상태 | 댓글 작성 허용 | CM-01 | 확정 |
| LIVE 상태 | 댓글 작성 허용 | CM-01 | 확정 |
| INTERRUPTED 상태 | 댓글 작성·조회 허용 | CM-01, CM-05 | 확정 |
| ENDED 상태 | 방송 종료 후에도 댓글 작성·조회 허용 | CM-01, CM-05 | 확정 |
| 댓글 본문 필수 여부 | 빈 내용 거부 | CM-01, Comment §5 | 확정 |
| 댓글 본문 길이 | 최대 1,000자 | CM-01 | 확정 |
| 댓글 조회 범위 | 방송 ID 기준 댓글 조회 | CM-02 | 확정 |
| 작성자 정보 | 댓글 조회 시 작성자 닉네임 제공 | CM-02 | 확정 |
| 댓글 정렬 | 최신순 정렬 | CM-02 | 확정 |
| 댓글 페이징 | 방송별 댓글 목록에 페이지네이션 적용 | CM-02 | 확정 |
| 방송별 조회 인덱스 | (broadcast_id, created_at DESC, id DESC) | Comment §3 | 확정 |
| 작성자 조회 인덱스 | (author_id, created_at DESC) | Comment §3 | 확정 |
| 댓글 수정 검증 | 수정 요청에도 본문 유효성 검증 적용 | CM-03 | 확정 |
| 삭제 댓글 수정 | 논리 삭제된 댓글의 수정 금지 | CM-03 | 확정 |
| 댓글 삭제 방식 | deletedAt을 이용한 논리 삭제 | CM-04 | 확정 |
| 중복 삭제 | 중복 삭제 요청을 안전하게 처리 | CM-04 | 확정 |
| 삭제 댓글 조회 | 삭제된 댓글은 공개 목록에서 제외 | CM-04 | 확정 |
| 동시 수정 제어 | JPA @Version 기반 낙관적 잠금 적용 | Comment §3 | 확정 |
| 시간 데이터 타입 | PostgreSQL TIMESTAMPTZ 및 Java Instant 우선 사용 | Overview §5.4 | 확정 |
| 작성 시각 | 최초 작성 시 createdAt 저장 | CM-01 | 확정 |
| 수정 시각 | 댓글 수정 시 updatedAt 갱신 | CM-03 | 확정 |
| 삭제 시각 | 논리 삭제 시 deletedAt 저장 | Comment §3 | 확정 |
| 방송 삭제 정책 | 삭제된 방송에 대한 댓글 공개 접근 차단 | CM-06 | 확정 |
| 방송 삭제 이벤트 | BroadcastDeletedEvent 소비 | CM-06, Comment §7 | 확정 |
| 이벤트 소유권 | 이벤트 계약은 발행 모듈인 Broadcast가 소유 | Overview §8.3 | 확정 |
| 이벤트 지연 대응 | 이벤트 전달이 지연되어도 Broadcast 상태를 직접 검증하여 접근 차단 | Comment §7 | 확정 |
| 방송 삭제 후 댓글 데이터 | 댓글 즉시 물리 삭제는 초기 정책에서 제외 | CM-06 | 확정 |
| 댓글 보관기간 | 초기에는 자동 만료 정책을 적용하지 않음 | CM-07 | 확정 |
| Chat 모듈 분리 | 실시간 채팅과 댓글을 별도 모듈 및 데이터로 관리 | Comment §1 | 확정 |
| Chat 보관 정책 분리 | Chat의 30일 자동 삭제 정책을 댓글에 적용하지 않음 | CM-07 | 확정 |
| XSS 방어 | 댓글 본문을 안전하게 렌더링하여 스크립트 실행 방지 | Comment §5 | 확정 |
| 댓글 작성 API | `POST /api/v1/broadcasts/{id}/comments` | Comment §4.1 | 확정 |
| 댓글 목록 API | `GET /api/v1/broadcasts/{id}/comments` | Comment §4.1 | 확정 |
| 댓글 수정 API | `PATCH /api/v1/broadcasts/{id}/comments/{commentId}` | Comment §4.1 | 확정 |
| 댓글 삭제 API | `DELETE /api/v1/broadcasts/{id}/comments/{commentId}` | Comment §4.1 | 확정 |
| API 문서화 | Controller와 Swagger Spec Interface 분리 | Comment §4.4 | 확정 |
| Controller | ApiV1CommentController | Comment §4.4 | 확정 |
| Swagger Spec | ApiV1CommentSpec | Comment §4.4 | 확정 |
| Swagger Tag | Comment | Comment §4.4 | 확정 |
| DTO 위치 | Comment 모듈의 in/dto | Comment §4.4 | 확정 |
| 요청 처리 흐름 | Controller → Facade → UseCase → Domain → Repository | Comment §4.5 | 확정 |
| API 계약 검증 | 실제 HTTP 요청·응답·오류와 Swagger Spec 일치 | Comment §10 | 확정 |
| Frontend | React 기반 댓글 UI | Comment §1 | 확정 |

---

## 12. 구현 우선순위 및 순서

**BE 구현 계획**

| Issue | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| CM-BE-01 | Comment 모듈 기반 및 도메인·DB 구축 | Member, Broadcast | 모듈 등록, 패키지 구조, Comment Entity, Repository, Flyway 마이그레이션, 인덱스, @Version, 논리 삭제 기반 및 도메인 테스트 완료 |
| CM-BE-02 | 댓글 작성 API 및 모듈 간 계약 연동 | CM-BE-01 | Member 인증 정보 연동, Broadcast 공개 계약 연동, 방송 존재·삭제 여부 검증, 본문 유효성 검증, 4개 방송 상태에서 작성 허용, Swagger 및 테스트 완료 |
| CM-BE-03 | 공개 댓글 목록 조회 및 페이지네이션 | CM-BE-01 | 비로그인 조회, 방송별 댓글 조회, 작성자 닉네임 제공, 최신순 정렬, 페이지네이션, 삭제 댓글 제외, 방송 삭제 검증, N+1 방지, Swagger 및 테스트 완료 |
| CM-BE-04 | 댓글 수정 API 및 동시 수정 제어 | CM-BE-02 | 작성자 권한 검증, 방송·댓글 관계 검증, 본문 유효성 검증, 수정 시각 갱신, 삭제 댓글 수정 차단, 낙관적 잠금 충돌 처리, Swagger 및 테스트 완료 |
| CM-BE-05 | 댓글 삭제 API 및 논리 삭제 | CM-BE-02 | 작성자 권한 검증, 방송·댓글 관계 검증, 논리 삭제, 중복 삭제 안전 처리, 공개 목록 제외, Swagger 및 테스트 완료 |
| CM-BE-06 | Broadcast 삭제 이벤트 연계 및 댓글 보존 정책 적용 | CM-BE-02~05, BroadcastDeletedEvent 계약 | 삭제 방송 접근 차단, 이벤트 연계, 이벤트 지연·누락 시 접근 차단 검증, 댓글 데이터 보존 및 테스트 완료 |
| CM-BE-07 | 복합 동시성·보안·모듈 통합 검증 | CM-BE-01~06 | 동시 수정·삭제, 방송 삭제와 댓글 요청 간 경쟁 조건, 교차 방송 접근, 인증·인가, 모듈 경계, 조회 쿼리·인덱스, 댓글 보관 정책 및 API 계약 통합 검증 완료 |

**FE 구현 계획**

| Issue | 구현 작업 | 선행 작업 | 완료 기준 |
| --- | --- | --- | --- |
| CM-FE-01 | Comment API 연동 및 공개 댓글 목록 UI | CM-BE-03 | 기존 공통 API Client 재사용, 방송 상세 화면 댓글 영역 구성, 비로그인 조회, 작성자 닉네임 및 작성·수정 시각 표시, 최신순 페이징, 로딩·빈 목록·오류 상태 처리, 화면 테스트 완료 |
| CM-FE-02 | 댓글 작성·수정·삭제 UI 및 권한 처리 | CM-FE-01, CM-BE-02, CM-BE-04~05 | 로그인 사용자 댓글 작성, 작성자 전용 수정·삭제 UI, 본문 입력 검증, 중복 요청 방지, API 오류 및 수정 충돌 처리, CRUD 이후 목록 갱신, XSS 안전 렌더링, 화면 테스트 완료 |
| CM-FE-03 | Comment 독립 E2E 및 방송 상세 화면 통합 검증 | CM-FE-01~02, CM-BE-06~07 | 비로그인 조회, 로그인 사용자 CRUD, 작성자 권한, 방송 상태별 댓글 이용, 삭제 방송 접근 차단, 페이지네이션, 기존 방송 상세·시청·Chat UI와의 통합 검증 완료 |
