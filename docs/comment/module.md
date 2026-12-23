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
| 현재 회원 | `@CurrentMember`(`AuthenticatedMember`: memberId·role·sessionId) | [G-D006](../policy.md#3-공통-결정-이력) | 작성자 ID를 정한다. 여기까지 검증하는 것은 JWT와 로그인 세션뿐이고 회원 계정 상태는 확인하지 않는다(아래 "인증과 계정 상태의 책임") |
| 비로그인 허용 경로 | global `PublicEndpointContributor` | [G-D004](../policy.md#3-공통-결정-이력), [G-D018](../policy.md#3-공통-결정-이력) | 목록 조회 경로 등록(CM-BE-03) |
| 회원 닉네임 | `member.app.api.MemberQueryApi`(`findById`, `findAllByIds` 최대 100개) | [member module.md](../member/module.md) 3장, [MB-D029](../member/decisions.md#1-확정-결정) | 탈퇴 회원은 고정 닉네임. 작성은 회원 상태 확인과 응답 닉네임에 `findById`를 쓴다([CM-D011](decisions.md#1-확정-결정)·[CM-D012](decisions.md#1-확정-결정)). 수정·삭제도 `findById`로 회원 상태를 확인하고, 수정은 그 닉네임을 응답에 쓴다([CM-D017](decisions.md#1-확정-결정)·[CM-D020](decisions.md#1-확정-결정)). 목록은 `findAllByIds`를 페이지마다 한 번 쓴다([CM-D015](decisions.md#1-확정-결정)) |
| 방송 존재·삭제·상태 | `broadcast.app.api.BroadcastQueryApi.findStatus` | [broadcast module.md](../broadcast/module.md) 3장, [BC-D056](../broadcast/decisions.md#1-확정-결정) | 없거나 삭제된 방송은 빈 결과. 잠금 없이 읽는다. 허용 기준은 작성 [CM-D010](decisions.md#1-확정-결정), 목록 [CM-D016](decisions.md#1-확정-결정), 수정·삭제 [CM-D019](decisions.md#1-확정-결정) |
| 오류 응답 | global ProblemDetail 형식 | [G-D003](../policy.md#3-공통-결정-이력) | REST |
| 상태 변경 보호 | CSRF 이중 제출 | [G-D014](../policy.md#3-공통-결정-이력) | 작성·수정·삭제 |
| 모듈 경계 검사 | ArchUnit `ModuleBoundaryTest`(app 모듈 테스트) | [G-D015](../policy.md#3-공통-결정-이력) | comment도 broadcast·member 공개 패키지 규칙의 대상이다 |

인증과 계정 상태의 책임(코드 기준 2026-12-16):

| 확인 | 담당 | 내용 |
| --- | --- | --- |
| JWT | global `AccessTokenAuthenticationFilter` | Access 쿠키의 토큰을 검증한다. 없거나 잘못·만료됐으면 익명으로 계속하고 보호 API는 뒤에서 401이 된다 |
| 로그인 세션 | 같은 필터가 `LoginSessionVerifier`(구현은 member, Redis)를 호출 | 세션이 있고 그 회원이 JWT의 memberId와 같을 때만 인증 주체를 만든다. 저장소 장애는 보호 API에서 503이다([G-D007](../policy.md#3-공통-결정-이력)) |
| 회원 계정 상태(ACTIVE 등) | 필터와 `@CurrentMember`는 확인하지 않는다. 필요한 유스케이스가 member 계약으로 확인한다 | 댓글 작성은 [CM-D011](decisions.md#1-확정-결정), 수정·삭제는 [CM-D020](decisions.md#1-확정-결정), 내 정보 API는 member가 [MB-D028](../member/decisions.md#1-확정-결정)로 확인한다 |

### 1.3 다른 모듈 계약 부족·변경 필요

이번 문서 작업에서는 다른 모듈 코드를 바꾸지 않는다.

| 필요 | 담당 | 시점 | 상태 |
| --- | --- | --- | --- |
| 방송 삭제 이벤트 소비 | — | — | 필요 없음([CM-D006](decisions.md#1-확정-결정)). [BC-U06](../broadcast/decisions.md#2-미결)의 Comment 몫은 "소비 불필요"이고 broadcast 문서는 바꾸지 않는다 |
| 방송 상세 화면의 댓글 영역 연결 | Comment(CM-FE-01), 화면 파일은 frontend | CM-FE-01 | 구현(Issue #191, [FE comment module](../frontend/comment/module.md) 2장, [BC-D013](../broadcast/decisions.md#1-확정-결정), [FE-D176](../frontend/comment/decisions.md#1-확정-결정)) |

### 1.4 REST API

4개 API 모두 확정 계약이다(구현 상태는 2장). 계약은 구현 때 Swagger Spec(`ApiV1CommentSpec`, Tag Comment)과 이 표에 적는다. 오류 형식은 [G-D003](../policy.md#3-공통-결정-이력)이다.

| Method | 경로 | 권한 | 결정 |
| --- | --- | --- | --- |
| POST | `/api/v1/broadcasts/{id}/comments` | 로그인, Access 쿠키 + CSRF | 확정: [CM-D010](decisions.md#1-확정-결정)~[CM-D013](decisions.md#1-확정-결정), [CM-D024](decisions.md#1-확정-결정)(아래) |
| GET | `/api/v1/broadcasts/{id}/comments` | 공개 | 확정: [CM-D014](decisions.md#1-확정-결정)~[CM-D016](decisions.md#1-확정-결정)(아래) |
| PATCH | `/api/v1/broadcasts/{id}/comments/{commentId}` | 작성자, Access 쿠키 + CSRF | 확정: [CM-D017](decisions.md#1-확정-결정)~[CM-D020](decisions.md#1-확정-결정)(아래) |
| DELETE | `/api/v1/broadcasts/{id}/comments/{commentId}` | 작성자, Access 쿠키 + CSRF | 확정: [CM-D018](decisions.md#1-확정-결정)~[CM-D020](decisions.md#1-확정-결정)(아래) |

삭제된 방송에서는 네 API를 모두 막는다([CM-D006](decisions.md#1-확정-결정), [CM-D019](decisions.md#1-확정-결정)).

작성(POST) 요청은 `content`와 `expectedMemberId`(화면이 보여 준 회원 ID, 필수)를 받는다. 판정 순서의 원본은 [CM-D024](decisions.md#1-확정-결정) (4)다.

작성(POST) 응답. 판정 기준과 이유의 원본은 표의 결정이다.

| 상태 | 코드 | 경우 | 결정 |
| --- | --- | --- | --- |
| 201 | — | 저장 커밋 뒤. 저장된 댓글과 작성자 닉네임, `Location` 없음 | [CM-D012](decisions.md#1-확정-결정) |
| 400 | `COMMON_INVALID_INPUT` + `errors[]`(field=expectedMemberId) | `expectedMemberId` 없음·null·0·음수 | [CM-D024](decisions.md#1-확정-결정) |
| 400 | `COMMON_INVALID_INPUT` + `errors[]`(field=content) | 본문 규칙(1.5) 위반 | [CM-D013](decisions.md#1-확정-결정) |
| 401 | `AUTH_UNAUTHENTICATED` | 인증 없음·로그인 세션 없음, 회원 조회 결과 없음 | [CM-D011](decisions.md#1-확정-결정) |
| 403 | `AUTH_ACCESS_DENIED` | ACTIVE가 아닌 회원 | [CM-D011](decisions.md#1-확정-결정) |
| 403 | `AUTH_CSRF_INVALID` | CSRF 토큰 없음·불일치 | [G-D014](../policy.md#3-공통-결정-이력) |
| 404 | `BROADCAST_NOT_FOUND` | 없는 방송·삭제된 방송 | [CM-D013](decisions.md#1-확정-결정) |
| 500 | `COMMON_INTERNAL_ERROR` | 회원 조회 장애 등 처리하지 않은 오류 | [CM-D011](decisions.md#1-확정-결정) |
| 409 | `MEMBER_EXPECTED_MEMBER_MISMATCH` | `expectedMemberId`가 인증된 회원과 다름. 저장하지 않고 쿠키를 바꾸지 않는다 | [CM-D024](decisions.md#1-확정-결정) |
| 503 | `AUTH_SESSION_STORE_UNAVAILABLE` | 로그인 세션 저장소 장애(공통 보안 체인) | [G-D007](../policy.md#3-공통-결정-이력) |
| 400 | `COMMON_BAD_REQUEST` | 요청 본문 없음·JSON 문법·타입 오류(정수가 아닌 `expectedMemberId` 포함), 숫자 범위를 넘는 방송 ID | 공통 처리([G-D003](../policy.md#3-공통-결정-이력)), [CM-D024](decisions.md#1-확정-결정) |

목록(GET) 응답. 요청은 선택 파라미터 `page`·`size`다. 항목은 작성 응답과 같은 7개 필드이고 최신순(작성 시각 내림차순, 같으면 ID 내림차순)이다.

| 상태 | 코드 | 경우 | 결정 |
| --- | --- | --- | --- |
| 200 | — | 한 페이지. 댓글이 없거나 마지막 페이지를 넘으면 빈 items | [CM-D014](decisions.md#1-확정-결정) |
| 400 | `COMMON_INVALID_INPUT` | page·size 범위 위반, page×size 초과 | [CM-D014](decisions.md#1-확정-결정) |
| 400 | `COMMON_BAD_REQUEST` | 숫자가 아니거나 숫자 범위를 넘는 page·size, 숫자 범위를 넘는 방송 ID | 공통 처리([G-D003](../policy.md#3-공통-결정-이력)) |
| 404 | `BROADCAST_NOT_FOUND` | 없는 방송·삭제된 방송 | [CM-D016](decisions.md#1-확정-결정) |
| 500 | `COMMON_INTERNAL_ERROR` | 작성자 누락, 회원 조회 장애 등 처리하지 않은 오류 | [CM-D015](decisions.md#1-확정-결정) |

수정(PATCH)·삭제(DELETE) 응답. 수정 요청은 `content`만 받는다. 판정 순서의 원본은 [CM-D018](decisions.md#1-확정-결정) (1)이다.

| 상태 | 코드 | 경우 | 결정 |
| --- | --- | --- | --- |
| 200 | — | 수정 커밋 뒤. 작성 응답과 같은 7개 필드. 정규화한 본문이 같으면 변경 없이 200 | [CM-D017](decisions.md#1-확정-결정) |
| 204 | — | 삭제 커밋 뒤. 작성자의 재삭제는 변경 없이 204 | [CM-D018](decisions.md#1-확정-결정) |
| 400 | `COMMON_INVALID_INPUT` + `errors[]`(field=content) | 수정 본문 규칙(1.5) 위반 | [CM-D013](decisions.md#1-확정-결정) |
| 400 | `COMMON_BAD_REQUEST` | 수정 요청 본문 없음·JSON 오류, 숫자 범위를 넘는 방송·댓글 ID | 공통 처리([G-D003](../policy.md#3-공통-결정-이력)) |
| 401 | `AUTH_UNAUTHENTICATED` | 인증 없음·로그인 세션 없음, 회원 조회 결과 없음 | [CM-D020](decisions.md#1-확정-결정) |
| 403 | `AUTH_ACCESS_DENIED` | ACTIVE가 아닌 회원, 작성자가 아닌 회원(삭제된 댓글 포함) | [CM-D020](decisions.md#1-확정-결정), [CM-D018](decisions.md#1-확정-결정) |
| 403 | `AUTH_CSRF_INVALID` | CSRF 토큰 없음·불일치 | [G-D014](../policy.md#3-공통-결정-이력) |
| 404 | `BROADCAST_NOT_FOUND` | 없는 방송·삭제된 방송 | [CM-D019](decisions.md#1-확정-결정) |
| 404 | `COMMENT_NOT_FOUND` | 없는 댓글·다른 방송의 댓글, 삭제된 댓글의 수정 | [CM-D018](decisions.md#1-확정-결정) |
| 409 | `COMMENT_CHANGE_CONFLICT` | 겹친 변경에서 진 요청(낙관적 잠금) | [CM-D017](decisions.md#1-확정-결정), [CM-D018](decisions.md#1-확정-결정) |
| 500 | `COMMON_INTERNAL_ERROR` | 회원 조회 장애, 충돌이 아닌 저장 장애 등 처리하지 않은 오류 | [CM-D017](decisions.md#1-확정-결정), [CM-D020](decisions.md#1-확정-결정) |
| 503 | `AUTH_SESSION_STORE_UNAVAILABLE` | 로그인 세션 저장소 장애(공통 보안 체인) | [G-D007](../policy.md#3-공통-결정-이력) |

### 1.5 본문 입력 계약

작성·수정 요청의 본문(`content`)에 함께 적용한다. 규칙의 원본은 [CM-D008](decisions.md#1-확정-결정)이고, 구현은 Domain 값 객체 한 곳이다.

- 저장·반환하는 값은 정규화한 값이다. 허용 문자·정규화·빈 본문·길이 규칙과 검사 순서는 [CM-D008](decisions.md#1-확정-결정) (1)~(4)다.
- FE의 빈 본문·길이 검증은 서버와 같은 정규화와 코드 포인트 계산을 쓴다. JavaScript의 `trim()`과 `length`는 서버 계산과 달라 그대로 쓰지 않는다
  ([CM-D008](decisions.md#1-확정-결정) (6), FE 구현 위치 [FE-D182](../frontend/comment/decisions.md#1-확정-결정) (6), [FE-T112](../frontend/comment/test-spec.md#1-요구사항과-합격-기준)).
- 본문에는 방향 제어 문자가 있을 수 있다. 화면은 댓글 표시 영역을 격리한다([CM-D008](decisions.md#1-확정-결정) (7),
  [FE-T111·FE-T112](../frontend/comment/test-spec.md#1-요구사항과-합격-기준)).

## 2. As-Is

2026-12-18 코드 기준(CM-W07 Issue #200, 테스트는 CM-W06 Issue #206). 저장 기반과 작성·공개 목록·수정·삭제 API가 있다.

- 빌드: [modules/comment/build.gradle.kts](../../backend/modules/comment/build.gradle.kts) — global·broadcast·member 의존, Swagger 어노테이션(springdoc), 영속성 테스트 의존.
- `domain`: `CommentContent`(본문 규칙, 1.5), `InvalidCommentContentException`(거부 사유), `Comment`(Entity).
  - `edit`: 본문을 바꾸고 실제로 달라졌는지 돌려준다. 삭제된 댓글이면 `IllegalStateException`이다.
  - `softDelete`: 삭제 시각을 마이크로초로 기록하고 본문은 남긴다. 이미 삭제됐으면 최초 시각을 유지한다.
- `app`:
  - `CommentCreateService`: 쓰기 트랜잭션 하나에서 예상 회원 일치 → 본문 → 회원 → 방송 → 저장 순서로 처리하고 앞에서 거부되면 뒤를 조회하지 않는다. 결과는 `CommentDetail`(댓글과 닉네임)이다.
  - `CommentListService`: 읽기 전용 트랜잭션 하나에서 페이지 인자 → 방송 → 댓글 → 작성자 닉네임 순서로 처리하고 앞에서 거부되면 뒤를 조회하지 않는다.
    page×size는 long으로 계산한다. 작성자를 찾지 못하면 `IllegalStateException`(broadcastId·authorId·commentId)을 던지고 ERROR 로그와 500은 global 예외 처리가 맡는다.
  - `CommentChangeService`: 수정·삭제를 각각 쓰기 트랜잭션 하나에서 처리한다. 본문(수정만) → 회원 → 방송 → 댓글 존재·방송 일치 → 작성자 → 삭제 여부 순서이고 앞에서 거부되면 뒤를 조회하지 않는다.
    수정은 본문이 달라졌을 때만 `update`를 부르고 회원 확인 때 얻은 닉네임을 응답에 쓴다. 삭제는 변경 감지로 커밋 때 UPDATE한다. 회원·방송 확인 코드는 작성·목록 서비스와 공유하지 않는다.
  - `CommentErrorCode`: `BROADCAST_NOT_FOUND`, `COMMENT_NOT_FOUND`, `COMMENT_CHANGE_CONFLICT`, `EXPECTED_MEMBER_MISMATCH`(코드 문자열은 `MEMBER_EXPECTED_MEMBER_MISMATCH`). 400·401·403은 global `CommonErrorCode`를 쓴다.
  - `CommentRepository` 포트(`save`, `append`, `update`, `findById`, `findVisibleByBroadcast`). `append`는 새 댓글을 저장하고 실제 저장된 값을 돌려주며 호출자 트랜잭션이 필요하다. `update`는 그 트랜잭션에서 읽어 바꾼 댓글만 받아 flush한 뒤 저장된 값을 돌려준다. `findById`는 논리 삭제된 댓글도 돌려준다.
    `findVisibleByBroadcast`는 논리 삭제되지 않은 댓글 한 페이지와 전체 수를 돌려준다.
- `out`: `CommentJpaRepository`, `CommentRepositoryAdapter`. 버전 충돌은 `ObjectOptimisticLockingFailureException`으로 올라간다.
  `append`와 `update`는 flush 뒤 그 댓글만 refresh한다. 감사 시각이 메모리에서는 마이크로초보다 세밀할 수 있지만 TIMESTAMPTZ는 마이크로초까지 저장하기 때문이다. `update`는 save·merge를 부르지 않고 관리 상태가 아닌 댓글을 거부한다.
  목록은 JPA 파생 쿼리이고 정렬은 어댑터에 고정돼 있다. 전체 수를 목록 결과로 알 수 있으면 Spring Data가 COUNT를 실행하지 않는다.
- `in`: `ApiV1CommentController`(작성·목록·수정·삭제)·`ApiV1CommentSpec`, `CommentPublicEndpoints`(목록 GET만 공개, 방송 ID가 숫자일 때), `CommentOpenApiConfig`(보안 요구사항을 "쿠키 그리고 CSRF"로 합침), `in/dto`의 요청·응답. `CommentCreateRequest`는 `expectedMemberId`를 Long 범위의 JSON 정수로만 받고, `content`는 Bean Validation으로 검증하지 않는다([CM-D024](decisions.md#1-확정-결정)).
  낙관적 잠금 실패(수정은 flush, 삭제는 커밋)는 이 컨트롤러의 `@ExceptionHandler`가 409로 바꾸고 다른 저장 장애는 공통 처리(500)에 맡긴다.
  본문 예외는 이 컨트롤러의 `@ExceptionHandler`가 `CommentContentProblems`로 바꾼다. 호출 코드의 오류(`NOT_NORMALIZED`)는 500이다.
- 테스트: 모듈의 `CommentContentTest`, `CommentTest`, `CommentCreateServiceTest`, `CommentListServiceTest`, `CommentChangeServiceTest`, `CommentContentProblemsTest`, `CommentRepositoryAdapterTest`, `CommentListPlanTest`, `CommentSchemaTest`(뒤 셋은
  Testcontainers PostgreSQL)와 app의 `CommentCreateApiIntegrationTest`, `CommentListApiIntegrationTest`, `CommentChangeApiIntegrationTest`, `CommentOpenApiIntegrationTest`. 모듈 경계는 app의 `ModuleBoundaryTest`가 검사한다.
  - 통합·동시성 검증(CM-W06, [CM-D026](decisions.md#1-확정-결정)): app의 `CommentBroadcastDeleteRaceIntegrationTest`, `CommentMemberStatusRaceIntegrationTest`, `CommentConcurrentChangeIntegrationTest`,
    `CommentRealCookieApiIntegrationTest`, `CommentRetentionIntegrationTest`. 실제 포트·실제 Access 쿠키·CSRF로 요청하고(`CommentHttpFixtures`), 경쟁 순서는 공개 계약·저장소 포트 대역의 멈춤 지점(`RaceGates`, 요청 헤더로 고른다)으로 정한다. 운영 코드는 바꾸지 않았다.

## 3. 공개 API

- 없음. 다른 모듈이 쓰는 공개 계약(`comment.app.api`)을 두지 않았다.

## 4. 다른 모듈 의존

| 모듈 | 현재 사용 |
| --- | --- |
| global | `BaseTimeEntity`·JPA 감사 설정([G-D010](../policy.md#3-공통-결정-이력)), `@CurrentMember`, 오류 계약(`BusinessException`·`ErrorCode`·`CommonErrorCode`), 공개 경로 등록(`PublicEndpointContributor`), OpenAPI 보안 스킴 이름 |
| broadcast | `BroadcastQueryApi.findStatus`(작성·목록·수정·삭제의 방송 존재 확인) |
| member | `MemberQueryApi.findById`(작성·수정·삭제 회원의 상태, 작성·수정 응답의 닉네임), `findAllByIds`(목록의 작성자 닉네임) |

## 5. 데이터 모델

스키마 원본은 Flyway
[V20261216_1__comment_create_comments.sql](../../backend/modules/comment/src/main/resources/db/migration/V20261216_1__comment_create_comments.sql)이고
테이블은 `comments` 하나다. 방송·회원 ID는 다른 모듈 데이터를 가리키는 ID 참조이고, 다른 모듈 테이블로 가는
물리 FK와 다른 모듈 Entity와의 JPA 연관을 두지 않는다([CM-D001](decisions.md#1-확정-결정)).
본문은 `VARCHAR(1000)`이고 입력 규칙은 [CM-D008](decisions.md#1-확정-결정)이다. 인덱스는 지우지 않은 댓글만 담는 방송별 목록용 부분 인덱스
`(broadcast_id, created_at DESC, id DESC) WHERE deleted_at IS NULL`만 두고([CM-D027](decisions.md#1-확정-결정),
[V20261223_1](../../backend/modules/comment/src/main/resources/db/migration/V20261223_1__comment_visible_list_index.sql)) 작성자 조회 인덱스는
만들지 않는다([CM-D009](decisions.md#1-확정-결정)).

| 컬럼 | 타입 | 비고 |
| --- | --- | --- |
| `id` | BIGINT IDENTITY | PK |
| `broadcast_id`, `author_id` | BIGINT NOT NULL | ID 참조 |
| `content` | VARCHAR(1000) NOT NULL | 빈 값 금지(CHECK). 나머지 본문 규칙은 Domain에만 둔다 |
| `version` | BIGINT NOT NULL | `@Version` |
| `created_at`, `updated_at` | TIMESTAMPTZ NOT NULL | JPA 감사. `updated_at`은 논리 삭제 때도 바뀐다 |
| `deleted_at` | TIMESTAMPTZ | 논리 삭제 시각. 삭제되지 않았으면 NULL |
