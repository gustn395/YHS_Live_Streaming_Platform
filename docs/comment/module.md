# comment — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

기획안 원문은 [source-plan.md](source-plan.md)이고, 원문과 다른 확정 정책은 그 머리말 대조표에 있다. 미결의 후보안은 여기에 적지 않고
결정한 Issue가 이 절을 고친다([CM-D002](decisions.md#1-확정-결정)).

### 1.1 책임과 경계

- 소유: 댓글 데이터(저장·조회·수정·논리 삭제)와 그 생명주기, 작성자 권한 판정(원문 6장, [CM-D003](decisions.md#1-확정-결정)).
- 소유하지 않음: 방송 존재·삭제·상태 판정(broadcast), 회원 인증·로그인 세션(member·global), 실시간 채팅(chat), 결제(donation), 녹화(recording).
- 다른 모듈의 Entity·Repository를 쓰지 않고 공개 계약과 ID만 쓴다. 패키지는 `app`에 서비스·Repository 포트, `out`에 JPA 어댑터를 둔다
  ([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙), [G-D015](../policy.md#3-공통-결정-이력), [CM-D001](decisions.md#1-확정-결정)).
- CRUD는 동기 처리이며 다른 모듈 이벤트를 소비하지 않는다. 삭제된 방송은 요청마다 상태를 직접 확인한다([CM-D006](decisions.md#1-확정-결정)).

### 1.2 기존 계약 재사용 (확정, 코드 기준 2026-12-14)

| 필요 | 쓰는 계약 | 원본 | 비고 |
| --- | --- | --- | --- |
| 현재 회원 | `@CurrentMember`(`AuthenticatedMember`: memberId·role·sessionId) | [G-D006](../policy.md#3-공통-결정-이력) | 작성자 ID를 정한다. 요청마다 계정 상태를 다시 확인한다([MB-D028](../member/decisions.md#1-확정-결정)) |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 목록 조회 경로 등록(CM-BE-03) |
| 회원 닉네임 | `member.app.api.MemberQueryApi`(`findById`, `findAllByIds` 최대 100개) | [member module.md](../member/module.md) 3장, [MB-D029](../member/decisions.md#1-확정-결정) | 탈퇴 회원은 고정 닉네임. 사용 방식은 [CM-U06](decisions.md#2-미결) |
| 방송 존재·삭제·상태 | `broadcast.app.api.BroadcastQueryApi.findStatus` | [broadcast module.md](../broadcast/module.md) 3장, [BC-D056](../broadcast/decisions.md#1-확정-결정) | 없거나 삭제된 방송은 빈 결과. 현재 코드는 잠금 없이 읽는다([CM-U03](decisions.md#2-미결)) |
| 오류 응답 | global ProblemDetail 형식 | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | 작성·수정·삭제 |
| 모듈 경계 검사 | ArchUnit `ModuleBoundaryTest`(app 모듈 테스트) | [G-D015](../policy.md#3-공통-결정-이력) | comment도 broadcast·member 공개 패키지 규칙의 대상이다 |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| 방송 삭제 이벤트 소비 | — | — | 필요 없음([CM-D006](decisions.md#1-확정-결정)). [BC-U06](../broadcast/decisions.md#2-미결)의 Comment 몫은 "소비 불필요"이고 broadcast 문서는 바꾸지 않는다 |
| 방송 상세 화면의 댓글 영역 연결 | Comment(CM-FE-01), 화면 파일은 frontend | CM-FE-01 | 대기([BC-D013](../broadcast/decisions.md#1-확정-결정), [CM-U13](decisions.md#2-미결)) |

### 1.4 REST API (원안, 원문 4.1)

확정 계약은 구현 때 Swagger Spec(`ApiV1CommentSpec`, Tag Comment)과 이 표에 적는다. 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력)이다.

| Method | 경로 | 원안 권한 | 결정 시점 |
| --- | --- | --- | --- |
| POST | `/api/v1/broadcasts/{id}/comments` | 로그인, Access 쿠키 + CSRF | CM-BE-02([CM-U03](decisions.md#2-미결)·[CM-U04](decisions.md#2-미결)) |
| GET | `/api/v1/broadcasts/{id}/comments` | 공개 | CM-BE-03([CM-U05](decisions.md#2-미결)·[CM-U06](decisions.md#2-미결)) |
| PATCH | `/api/v1/broadcasts/{id}/comments/{commentId}` | 작성자, Access 쿠키 + CSRF | CM-BE-04([CM-U07](decisions.md#2-미결)·[CM-U08](decisions.md#2-미결)·[CM-U09](decisions.md#2-미결)) |
| DELETE | `/api/v1/broadcasts/{id}/comments/{commentId}` | 작성자, Access 쿠키 + CSRF | CM-BE-04([CM-U08](decisions.md#2-미결)·[CM-U09](decisions.md#2-미결)) |

삭제된 방송에서 신규 작성(POST)과 공개 조회(GET)는 막는다([CM-D006](decisions.md#1-확정-결정)). 응답 상태는 위 미결에서 정한다.

### 1.5 본문 입력 계약

작성·수정 요청의 본문(`content`)에 함께 적용한다. 규칙의 원본은 [CM-D008](decisions.md#1-확정-결정)이고, 구현은 Domain 값 객체 한 곳이다.

- 저장·반환하는 값은 정규화한 값이다. 허용 문자·정규화·빈 본문·길이 규칙과 검사 순서는 [CM-D008](decisions.md#1-확정-결정) (1)~(4)다.
- FE의 빈 본문·길이 검증은 서버와 같은 정규화와 코드 포인트 계산을 쓴다. JavaScript의 `trim()`과 `length`는 서버 계산과 달라 그대로 쓰지 않는다
  ([CM-D008](decisions.md#1-확정-결정) (6), [FE-T112](../frontend/comment/test-spec.md#1-요구사항과-합격-기준)).
- 본문에는 방향 제어 문자가 있을 수 있다. 화면은 댓글 표시 영역을 격리한다([CM-D008](decisions.md#1-확정-결정) (7),
  [FE-T111·FE-T112](../frontend/comment/test-spec.md#1-요구사항과-합격-기준)).

## 2. As-Is

2026-12-16 코드 기준(CM-W02, Issue #175). 저장 기반만 있고 서비스·REST API(`in`)는 아직 없다.

- 빌드: [modules/comment/build.gradle.kts](../../backend/modules/comment/build.gradle.kts) — global·broadcast·member 의존과 영속성 테스트 의존.
- `domain`: `CommentContent`(본문 규칙, 1.5), `InvalidCommentContentException`(거부 사유), `Comment`(Entity).
  - `edit`: 본문을 바꾼다. 삭제된 댓글이면 `IllegalStateException`이다.
  - `softDelete`: 삭제 시각을 마이크로초로 기록하고 본문은 남긴다. 이미 삭제됐으면 최초 시각을 유지한다.
- `app`: `CommentRepository` 포트(`save`, `findById`). `findById`는 논리 삭제된 댓글도 돌려준다. 목록 조회 메서드는 없다(CM-BE-03).
- `out`: `CommentJpaRepository`, `CommentRepositoryAdapter`. 버전 충돌은 `ObjectOptimisticLockingFailureException`으로 올라간다.
- 테스트: `CommentContentTest`, `CommentTest`, `CommentRepositoryAdapterTest`, `CommentSchemaTest`(뒤 둘은 Testcontainers PostgreSQL). 모듈 경계는 app의
  `ModuleBoundaryTest`가 검사한다.

## 3. 공개 API

- 없음. 다른 모듈이 쓰는 공개 계약(`comment.app.api`)을 두지 않았다.

## 4. 다른 모듈 의존

| 모듈 | 현재 사용 |
| --- | --- |
| global | `BaseTimeEntity`·JPA 감사 설정([G-D010](../policy.md#3-공통-결정-이력)) |
| broadcast·member | Gradle 의존만 연결했고 코드에서는 아직 쓰지 않는다([CM-D005](decisions.md#1-확정-결정) (3)). 쓸 계약은 1.2다 |

## 5. 데이터 모델

스키마 원본은 Flyway
[V20261216_1__comment_create_comments.sql](../../backend/modules/comment/src/main/resources/db/migration/V20261216_1__comment_create_comments.sql)이고
테이블은 `comments` 하나다. 방송·회원 ID는 다른 모듈 데이터를 가리키는 ID 참조이고, 다른 모듈 테이블로 가는
물리 FK와 다른 모듈 Entity와의 JPA 연관을 두지 않는다([CM-D001](decisions.md#1-확정-결정)).
본문은 `VARCHAR(1000)`이고 입력 규칙은 [CM-D008](decisions.md#1-확정-결정)이다. 인덱스는 방송별 목록용 `(broadcast_id, created_at DESC, id DESC)`만 두고 작성자 조회 인덱스는
만들지 않는다([CM-D009](decisions.md#1-확정-결정)).

| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| `id` | BIGINT IDENTITY | PK |
| `broadcast_id`, `author_id` | BIGINT NOT NULL | ID 참조 |
| `content` | VARCHAR(1000) NOT NULL | 빈 값 금지(CHECK). 나머지 본문 규칙은 Domain에만 둔다 |
| `version` | BIGINT NOT NULL | `@Version` |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | JPA 감사. `updated_at`은 논리 삭제 때도 바뀐다 |
| `deleted_at` | TIMESTAMPTZ | 논리 삭제 시각. 삭제되지 않았으면 NULL |
