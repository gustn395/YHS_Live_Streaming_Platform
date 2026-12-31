# broadcast — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

설계 원문은 [source-plan.md](source-plan.md) 3~7장이고, 아래는 확정 결정으로 바뀌거나 보완된 요지다.

- 계층: `in`(REST `ApiV1BroadcastController`·`ApiV1BroadcastSpec`, JSP `BroadcastViewController`) → `app`(Facade·UseCase·조회 서비스,
  포트·공개 이벤트 계약) → `domain`(Broadcast·BroadcastStatus) ← `out`(JPA Repository). REST와 JSP는 같은 app 서비스와 권한 규칙을 쓴다(원문 5.3).
  다른 모듈이 소비할 이벤트는 [backend/README 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 공개 API 경계에 따라 `broadcast.app.api`에 둔다.
- 상태 머신: READY→LIVE, LIVE→INTERRUPTED, LIVE→ENDED, INTERRUPTED→LIVE, INTERRUPTED→ENDED. ENDED 재시작은 거부한다. 전이는 조건부(`@Version`.
  조건부 UPDATE는 BC-W10 검토 결과 도입하지 않음, [BC-D062](decisions.md#1-확정-결정))로 하고, 상태가 바뀌지 않은 요청은 이벤트를 내지 않는다. 전이 규칙은 Entity 메서드에 두고, 허용되지 않은 요청은
  사유를 구분한 "변화 없음" 결과로 돌려준다([BC-D019](decisions.md#1-확정-결정)). 경쟁 방지 장치의 도입 순서는 [BC-D021](decisions.md#1-확정-결정).
- 재연결: 마감 = `interruptedAt + 180초`(도메인 상수, global Clock), 허용 조건 `now < reconnectDeadlineAt`([BC-D010](decisions.md#1-확정-결정)).
  재인증은 세션·소유자·ACTIVE([BC-D009](decisions.md#1-확정-결정)). 재연결되면 마감을 비우고 중단 시각은 남긴다([BC-D020](decisions.md#1-확정-결정)).
- 종료: ENDED를 먼저 커밋하고 Streaming이 송출을 끊는다. 중복 종료와 ENDED 이후 Hook은 상태·이벤트 변화가 없다([BC-D008](decisions.md#1-확정-결정)).
- Streaming 연계: 시작·재연결·종료 API와 Hook 수신은 Streaming이 맡고, Broadcast 공개 계약으로 요청자 memberId·송출 세션 ID와 함께 전이를 요청한다.
  Broadcast는 MediaMTX를 직접 호출하지 않는다. 송출 생명주기 공개 계약은 전이 명령과 조회 두 개이고 송출 생명주기 app 서비스가 구현한다([BC-D051](decisions.md#1-확정-결정)).
  전이 명령(송출 확인·비정상 중단, [BC-D054](decisions.md#1-확정-결정))은 결과 enum으로 업무 결과를 돌려주고([BC-D050](decisions.md#1-확정-결정)),
  호출자 트랜잭션 밖에서 자기 트랜잭션을 commit까지 마치며 낙관적 잠금 충돌은 롤백 뒤 충돌 결과로 돌려준다([BC-D052](decisions.md#1-확정-결정)·[BC-D053](decisions.md#1-확정-결정)).
  조회는 송출 허용([BC-D055](decisions.md#1-확정-결정))과 상태·소유([BC-D056](decisions.md#1-확정-결정)), 대사 포트는 계약만([BC-D057](decisions.md#1-확정-결정)),
  Started·Interrupted 이벤트 필드는 [BC-D058](decisions.md#1-확정-결정).
- 자동 종료·재시작 대사(BC-W10): 마감이 지난 INTERRUPTED는 방송별 트랜잭션에서 다시 읽어 기존 종료 로직으로 끝내고 종료 시각은 저장된 마감이다
  (조건부 UPDATE 미도입, [BC-D062](decisions.md#1-확정-결정)). 기동 뒤 1회 LIVE 대사는 세션 단위 포트 조회 뒤 같은 세션의 LIVE만 INTERRUPTED로
  바꾼다([BC-D063](decisions.md#1-확정-결정)). 자동 종료는 공용 스케줄러, 대사는 모듈 전용 단일 스레드에서 돈다([BC-D064](decisions.md#1-확정-결정)).
  실패 격리·백오프·포기는 [BC-D065](decisions.md#1-확정-결정), 한 주기 상한·정렬은 [BC-D066](decisions.md#1-확정-결정), 제외 대상 건너뛰기는 [BC-D067](decisions.md#1-확정-결정). 둘 다 내부 app 경로이고 공개 명령을 더하지 않는다.
- 방송 정보 조회(RC-BE-02, Issue #276, As-Is는 2장): 다른 모듈용 계약 `BroadcastInfoQueryApi`를 따로 두고 내부 저장소 포트 `BroadcastInfoRepository`로 필요한 컬럼만 읽는다([BC-D080](decisions.md#1-확정-결정)).
  제목·시각의 단건·일괄 조회는 [BC-D081](decisions.md#1-확정-결정), (시작 시각, 방송 ID) 순서의 시작한 방송 조회는 [BC-D082](decisions.md#1-확정-결정), 그 인덱스는 [BC-D083](decisions.md#1-확정-결정).
- 송출 세션 판정([BC-D008](decisions.md#1-확정-결정)·[BC-D009](decisions.md#1-확정-결정)의 적용): 현재 세션(`active_stream_session_id`)은
  LIVE 전이가 커밋될 때만 바뀐다. 최초 시작이면 그 세션으로 정하고, 재연결이면 새 세션으로 바꾼다. INTERRUPTED·ENDED로 바뀔 때는 마지막
  세션을 그대로 둔다. 요청별 판정은 다음과 같다.
  - 시작(실제 송출 확인): READY이면 어느 세션이든 LIVE로 전이한다. INTERRUPTED이면 이 방송에서 한 번도 쓰지 않은 새 세션일 때만
    재연결로 LIVE가 된다. 현재 세션과 이전에 쓴 세션은 거부하고 상태·이벤트를 바꾸지 않는다. 새 세션은 사용한 세션 기록으로
    판정한다([BC-D059](decisions.md#1-확정-결정)). LIVE·ENDED이면 상태를 바꾸지 않는다.
  - 비정상 중단 Hook: LIVE이고 요청 세션이 현재 세션일 때만 INTERRUPTED가 된다. 그 밖의 경우(재연결 뒤 늦게 도착한 이전 세션의 Hook 등)는
    상태와 이벤트를 바꾸지 않는다.
  - 순서 역전 예방: 송출 허용 조회([BC-D011](decisions.md#1-확정-결정))는 LIVE 방송에 새 송출을 허용하지 않는다. 그래서 현재 세션 A가 LIVE인 동안
    새 세션 B는 송출할 수 없고, A의 중단이 반영돼 INTERRUPTED가 된 뒤 B가 다시 시도해 재연결된다. 예방을 거치지 않은 불일치(방송은 INTERRUPTED인데
    다른 세션의 활성 송출이 있음)는 Streaming이 그 세션의 송출 확인을 다시 요청해 위 재연결 규칙으로 복구하고, 마감이 지나 ENDED면 그 송출을
    차단한다([ST-D040](../streaming/decisions.md#1-확정-결정)·[ST-D041](../streaming/decisions.md#1-확정-결정)).
  - 명시적 종료: 세션이 아니라 소유자와 상태로 판정하고 회원 ACTIVE는 보지 않는다([BC-D060](decisions.md#1-확정-결정)).
    Resumed·Ended 이벤트 필드는 [BC-D061](decisions.md#1-확정-결정).
- 수정·삭제: [BC-D028~BC-D030](decisions.md#1-확정-결정)에 따라 app 서비스에서 삭제 제외 조회·소유권·상태를 판정한다. 수정 DTO의 제목 필수·설명 삭제 의미를 Spec에 명시하고 성공 본문은 없다. 경쟁은 기존 `@Version`으로 판정한다.
- 이벤트: Started·Interrupted·Resumed·Ended·Deleted. 발행·소비 방식은 [G-D019](../policy.md#3-공통-결정-이력), 필드는 [BC-T014](test-spec.md#1-요구사항과-합격-기준)를 따른다. BC-W03에서 Deleted부터 구현하며 실제 소비자는 해당 모듈 작업에서 연결한다. [BC-U06](decisions.md#2-미결)은 Chat 몫만 확정됐고 다른 소비자 몫은 미결이다.
- 화면: React는 공개 목록·상세, JSP(`/manage/broadcasts/**`)는 방송 관리([BC-D003](decisions.md#1-확정-결정)). JSP 기반은 [BC-D004](decisions.md#1-확정-결정). 관리 화면 경로 보안 처리는 [G-D021](../policy.md#3-공통-결정-이력), 화면 흐름·오류 화면·실행 검증은 [BC-D035~BC-D037](decisions.md#1-확정-결정).
- 관리 화면 방송 등록·내 방송 목록(BC-W06): `GET /manage/broadcasts`(내 방송 목록)·`GET /manage/broadcasts/new`(등록 폼)·`POST /manage/broadcasts`(등록). 생성·조회는 REST와 같은 app 서비스와 입력 규칙을 쓰고 ownerId는 인증 주체에서 정한다. 폼 검증 실패·PRG·중복 클릭 방지·목록 페이징·표시는 [BC-D038~BC-D041](decisions.md#1-확정-결정), React 진입 링크는 [FE-D099](../frontend/decisions.md#1-확정-결정), READY 방송의 스튜디오 링크는 [BC-D074](decisions.md#1-확정-결정).
- 관리 화면 방송 수정·삭제(BC-W07): `GET·POST /manage/broadcasts/{id}/edit`(수정 폼·수정)·`POST /manage/broadcasts/{id}/delete`(논리 삭제). REST와 같은 app 서비스·판정 순서(삭제 제외 조회 → 소유권 → 상태)를 쓰고, GET 수정 화면도 소유권을 판정한다. 잘못된 `{id}`는 Controller에서 404로 처리한다. 폼·PRG·삭제 확인·409 오류 화면은 [BC-D042~BC-D044](decisions.md#1-확정-결정).
- 관리 화면 컨테이너 오류(BC-W13): View 렌더링 예외·`sendError`의 ERROR 디스패치는 원래 URI가 관리 경로일 때만 global 보안 체인이 허용하고 관리 HTML 오류 화면으로 응답한다([G-D022](../policy.md#3-공통-결정-이력)). 구현 위치(global `security.manage`·`GlobalSecurityConfig`)는 global 모듈 문서 As-Is에 적는다.
- 상세 응답에는 Broadcast 소유 데이터만 담는다([BC-D013](decisions.md#1-확정-결정)).
- 생성의 회원 상태 판정(BC-W12, Issue #90, 구현은 2장 As-Is): 생성 트랜잭션 맨 앞에서 member 공개 계약으로 소유자 회원 행에 공유 잠금을 걸고, ACTIVE가 아니면 403·저장 0건, 잠금 대기 초과만 409로 응답한다. 잠금은 생성 커밋까지 유지해 탈퇴·정지와 직렬화한다([BC-D068](decisions.md#1-확정-결정)·[BC-D069](decisions.md#1-확정-결정)).
- 공개 목록: 노출·정렬 [BC-D031](decisions.md#1-확정-결정), 검색어 [BC-D032](decisions.md#1-확정-결정), 페이지·항목·닉네임 일괄 조회 [BC-D033](decisions.md#1-확정-결정), JPA 조회와 성능 확인 [BC-D034](decisions.md#1-확정-결정).

## 2. As-Is

2026-12-06 main 기준(BC-W01~W10·W12~W14 Merge, 각 항목의 PR 번호). BC-W11(Issue #95)은 운영 코드를 바꾸지 않는 검증 작업이라 아래 항목을 바꾸지 않고, 진입 계층 경계 규칙만 더했다(맨 끝 항목). 실제 실행 결과는 [regression-log.md](regression-log.md)를 따른다.

- 빌드: [modules/broadcast/build.gradle.kts](../../backend/modules/broadcast/build.gradle.kts) — global·member 프로젝트 의존(member는 `MemberQueryApi`만 사용), springdoc(Spec 애너테이션),
  테스트는 Testcontainers PostgreSQL·Flyway.
- domain: `Broadcast`(Entity, `BaseTimeEntity`·`@Version`, 전이 메서드 `start`·`interrupt`·`resume`·`end`, 상수 `RECONNECT_GRACE`),
  `BroadcastStatus`, `TransitionOutcome`([BC-D019](decisions.md#1-확정-결정)), 제목·설명 수정 `updateDetails`와 논리 삭제 `softDelete`.
  시각은 호출자가 넘기고 마이크로초로 잘라 저장·판정한다. 상태 전이의 null·역행 시각은 입력 오류(예외)이며, 삭제 시각은 서비스의 Clock에서 받는다.
- app: `BroadcastService`(생성·상세·내 방송·수정·삭제·공개 목록, 소유자 닉네임은 `MemberQueryApi.findById`, 없으면 `IllegalStateException` → 500·생성 롤백 [BC-D027](decisions.md#1-확정-결정).
  공개 목록은 검색어 정규화·검사, 소유자 ID 중복 제거 뒤 `findAllByIds` 1회·빈 페이지는 생략, 없는 소유자는 같은 예외 [BC-D032](decisions.md#1-확정-결정)·[BC-D033](decisions.md#1-확정-결정)),
  `BroadcastDetail`, `BroadcastErrorCode`(`BROADCAST_NOT_FOUND`·`BROADCAST_DELETE_NOT_ALLOWED`·`BROADCAST_CHANGE_CONFLICT`), 저장소 포트 `BroadcastRepository`(save·findById·findActiveById·findActiveByOwner·findPublic),
  `StreamPathIdGenerator`(`@Component`). page·size·곱 범위 검사는 서비스의 private `PageArgs`가 내 방송·공개 목록에 같이 쓴다([BC-D025](decisions.md#1-확정-결정)·[BC-D033](decisions.md#1-확정-결정)).
  수정·삭제는 `@Transactional`과 JPA Dirty Checking을 사용하며 소유권 거부는 공통 `ACCESS_DENIED`다. 정규화된 동일 값 수정은 강제 갱신하지 않는다(BC-D028).
- 생성의 예상 memberId 검증(RF-03, Issue #219, [BC-D077](decisions.md#1-확정-결정)): `BroadcastService.create(ownerId, expectedMemberId, …)`가 맨 앞에서 `app.ExpectedMemberCheck.require`로 인증 주체와 비교한다. 다르면 `BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH`(409, 코드 문자열은 member와 같고 member 타입을 참조하지 않음)이고 잠금·저장을 하지 않는다. `BroadcastCreateRequest`는 `expectedMemberId`(`@NotNull @Positive`)를 두고 JSON은 `@JsonCreator`로 정수 리터럴만 받는다(폼 바인딩은 생성자 바인딩).
- 생성의 회원 상태 판정(BC-W12, Issue #90, PR #92): `BroadcastService.create`가 저장 전에 `member.app.api.MemberStatusLockApi.lockStatusForShare`(회원 행 `FOR SHARE`, 생성 트랜잭션에 합류)로 상태를 읽는다. 없으면 `IllegalStateException` → 500. 소유자 없음 ERROR 로그(BC-D027)는 경로에 따라 구분된다: 저장된 방송을 읽는 상세·내 방송·공개 목록은 기존대로 실제 `broadcastId`, 생성은 저장 전 판정이라 `broadcastId=none`(메시지 형식은 `ownerNotFound` 한 곳). ACTIVE가 아니면 `BusinessException(ACCESS_DENIED)` → 403(관리 화면은 `ManageExceptionResolver`의 403 HTML), 잠금 호출에서 나온 `CannotAcquireLockException` 중 가장 깊은 원인(`NestedExceptionUtils.getMostSpecificCause`)이 SQLState 55P03인 `SQLException`일 때만 `BROADCAST_CHANGE_CONFLICT` 409(문구는 생성용 `CREATE_CONFLICT_DETAIL`)로 바꾼다. 40P01·40001·SQLState 확인 불가와 그 밖의 DB 오류는 원래 예외를 그대로 던진다(실제 체인 `CannotAcquireLockException` → Hibernate `LockTimeoutException` → `PSQLException`, MB-T134에서 확인. [BC-D068](decisions.md#1-확정-결정)·[BC-D069](decisions.md#1-확정-결정)). Spec 생성 API에 403(`AUTH_ACCESS_DENIED`)·409 설명을 더했다. 테스트: 모듈 `BroadcastServiceCreateTest`, app `BroadcastApiIntegrationTest`·`ManageBroadcastRenderingIntegrationTest`(BC-T070), `BroadcastMemberStatusRaceIntegrationTest`(BC-T071·T072·T074, MB-T135, 대기하는 쪽이 테스트 대기보다 오래 기다리도록 테스트 전용 `lock-timeout` 30s), `BroadcastCreateLockTimeoutIntegrationTest`(BC-T073, 500ms), 관리 화면 409 HTML은 `ManageBroadcastRenderingIntegrationTest`(BC-T073), `BroadcastOpenApiIntegrationTest`.
- out: `BroadcastJpaRepository`(삭제 제외 조회 파생 쿼리, 공개 목록 JPQL `@Query` 2개(검색 없음·있음)와 명시적 countQuery. 검색은 Hibernate HQL 확장 `ilike ... escape '\'`),
  `BroadcastRepositoryAdapter`(내 방송 정렬 createdAt·id 내림차순, 공개 목록 검색어 `\`·`%`·`_` 이스케이프 뒤 `%…%` 바인딩) [BC-D031](decisions.md#1-확정-결정)·[BC-D034](decisions.md#1-확정-결정).
- 스키마: `db/migration/V20261201_1__broadcast_create_broadcasts.sql` — 15열, CHECK 5개([BC-D022](decisions.md#1-확정-결정)), UNIQUE `stream_path_id`,
  부분 인덱스 3개([BC-D023](decisions.md#1-확정-결정)). FK 없음. `V20261205_1__broadcast_stream_sessions.sql`(BC-W09) — `broadcast_stream_sessions`
  (broadcast_id FK → broadcasts, stream_session_id UUID, used_at TIMESTAMPTZ, 기본 키 (broadcast_id, stream_session_id)), 시작된 방송의 현재 세션 backfill([BC-D059](decisions.md#1-확정-결정)).
  `V20261221_1__broadcast_public_list_order_index.sql`(RF-04, Issue #224) — 공개 목록 정렬 인덱스 `ix_broadcasts_public_order`
  (`CASE status LIVE→0 ELSE 1`, `started_at DESC`, `id DESC`, 조건 `deleted_at IS NULL AND status IN ('LIVE','INTERRUPTED')`). 공개 목록 JPQL의
  `PUBLIC_WHERE`·`PUBLIC_ORDER`와 같은 식이라 정렬 없이 앞에서부터 읽는다. 두 상수를 바꾸면 인덱스도 함께 바꾼다. 실제로 선택되는 계획에
  Sort가 없는지는 `BroadcastPublicListOrderIndexTest`가 확인한다([RF-D025](../refactoring/decisions.md#1-확정-결정) (3)).
  `V20261227_3__broadcast_started_order_index.sql`(RC-BE-02, Issue #276) — 시작한 방송 조회 인덱스 `ix_broadcasts_started_order`(`started_at`, `id`,
  조건 `deleted_at IS NULL AND started_at IS NOT NULL`). `BroadcastInfoJpaRepository.findStarted`의 조건·정렬을 바꾸면 인덱스도 함께 바꾼다. 선택되는 계획에
  Sort가 없는지는 `BroadcastStartedOrderIndexTest`가 확인한다([BC-D083](decisions.md#1-확정-결정)). 만드는 동안 `broadcasts` 쓰기가 잠긴다(`CONCURRENTLY` 아님, 기존 인덱스와 같은 방식). 이 파일에만 잠금 대기와 문장 시간의 상한을 두며,
  넘으면 새 앱의 기동이 실패한다([BC-D084](decisions.md#1-확정-결정), `BroadcastStartedOrderMigrationTimeoutTest`).
- 방송 정보 조회(RC-BE-02, Issue #276): app `BroadcastInfoQueryService`가 `BroadcastInfoQueryApi`를 구현한다(읽기 전용 트랜잭션). 개수 상한·빈 입력·중복 제거와 시각의 마이크로초 절삭만 맡는다.
  포트 `BroadcastInfoRepository` ← out `BroadcastInfoRepositoryAdapter`·`BroadcastInfoJpaRepository`(CRUD 없는 `Repository`, 엔티티 대신 컬럼을 읽는 JPQL 2개).
  `findStarted`는 `startedAt >= 커서 시각`을 따로 두어 인덱스의 시작 위치로 쓰고, 같은 시각의 이미 읽은 행은 `startedAt > 커서 시각 or id > 커서 ID`로 뺀다([BC-D082](decisions.md#1-확정-결정)).
  테스트: `BroadcastInfoQueryServiceTest`·`BroadcastInfoRepositoryAdapterTest`·`BroadcastStartedOrderPlanTest`(측정)·`BroadcastStartedOrderIndexTest`(회귀). BC-T082~T084. 쓰는 모듈은 아직 없다.
- in: `ApiV1BroadcastController`·`ApiV1BroadcastSpec`(3장), DTO `BroadcastCreateRequest`·`BroadcastUpdateRequest`(strip·정규식 검증, ownerId 없음 [BC-D024](decisions.md#1-확정-결정)),
  `BroadcastResponse`·`MyBroadcastResponse`·`MyBroadcastPageResponse`·`PublicBroadcastResponse`·`PublicBroadcastPageResponse`,
  `BroadcastPublicEndpoints`(GET `/api/v1/broadcasts/{id:\d+}`와 GET `/api/v1/broadcasts`만 공개),
  `BroadcastOpenApiConfig`(생성·수정·삭제의 쿠키·CSRF 요구를 하나로 합침). Controller의 지역 예외 처리기가 `OptimisticLockingFailureException`을 409로 변환한다.
- 공개 이벤트: `app.api.BroadcastDeletedEvent`(불변 record). 서비스의 삭제 트랜잭션 안에서 발행한다. 실제 업무 소비자는 chat의 상태·삭제 알림이고([CH-D032](../chat/decisions.md#1-확정-결정), #161) 테스트 소비자도 `AFTER_COMMIT`을 사용한다(G-D019·BC-U06).
- Streaming 연계 공개 계약(BC-W08, Issue #79, PR #81): 계약 타입은 3장 "다른 모듈용 공개 계약" 표. 대사 포트 구현체는 streaming `StreamActivityLookup`(ST-W08, [ST-D017](../streaming/decisions.md#1-확정-결정)), 호출은 BC-W10 기동 대사(아래 항목).
  구현은 app `BroadcastLifecycleService`([BC-D050](decisions.md#1-확정-결정)~[BC-D058](decisions.md#1-확정-결정)):
  전이 명령은 `@Transactional(propagation = NEVER)` 안에서 `TransactionOperations`(Spring Boot 기본 `TransactionTemplate` Bean)로 트랜잭션을 열고,
  commit 실패로 롤백이 끝난 뒤 그 바깥에서 `ObjectOptimisticLockingFailureException`만 `CONFLICT`로 바꾼다(실제 commit flush 예외 체인: `StaleObjectStateException` → `StaleStateException`).
  변경은 JPA Dirty Checking, 전이 규칙은 Entity `start`·`interrupt` 재사용, 회원 확인은 `MemberQueryApi.isActive`(송출 확인·허용 조회만), 시각은 global Clock.
  조회는 `@Transactional(readOnly = true)`. 테스트: 모듈 `BroadcastLifecycleServiceTest`, app `BroadcastLifecycleIntegrationTest`·`BroadcastLifecycleConcurrencyIntegrationTest`(BC-T060~T065).
  송출 경로 조회(Streaming ST-W09, Issue #105, [BC-D073](decisions.md#1-확정-결정)): `BroadcastStatusView`에 `streamPathId`를 더했고, `findStatusByStreamPathId`는
  형식(`[0-9a-f]{32}`)을 먼저 확인한 뒤 `BroadcastRepository.findActiveByStreamPathId` ← `BroadcastJpaRepository.findByStreamPathIdAndDeletedAtIsNull`(기존 UNIQUE 인덱스 사용)로
  읽는다. 테스트: `BroadcastLifecycleServiceTest`·`BroadcastRepositoryAdapterTest`·app `BroadcastLifecycleIntegrationTest`(BC-T064·T077).
- 재연결·명시적 종료(BC-W09, Issue #82, PR #84): 사용한 세션 이력은 Entity `Broadcast.usedStreamSessions`(`@ElementCollection` `Map<UUID, Instant>`,
  테이블 `broadcast_stream_sessions`, 지연 로딩, 밖으로 내보내지 않고 조회는 `hasUsedStreamSession`). `start`·`resume`이 CHANGED일 때만 그 세션을 더한다
  ([BC-D059](decisions.md#1-확정-결정)). Hibernate commit flush가 방송 UPDATE(version 검사) 뒤에 새 원소만 INSERT하므로 명시적 flush·저장소 포트 추가가 없고,
  전이당 version은 1회 오른다(SQL 순서·삭제 재삽입 없음은 `BroadcastRepositoryAdapterTest`로 확인). 중단·종료의 실제 상태 변경 경로는 마지막 LIVE 전이 시각(이력 값의 최댓값)보다 이른 시각을 기존 시각 선후 규칙대로 입력 오류로 거부한다(PR #82 CodeRabbit R2, 재연결은 중단 시각 검사로 충분). 송출 확인·중단·종료 명령은 방송과 이력을 포트 `findActiveWithSessionsById`(JPQL `left join fetch`, 이력 없는 READY도 조회)로 한 SQL·같은 스냅샷에서 읽는다. 지연 로딩이면 READ COMMITTED에서 두 SELECT 사이에 커밋된 경쟁 전이가 이력에만 보여, 진 요청이 version 충돌 대신 입력 오류·전이 거부를 받는다(PR #82 CodeRabbit 2차 R1). 조회 계약(`findStatus`·`checkPublishAllowance`)은 기존 조회를 쓴다. `BroadcastLifecycleService.confirmPublish`는 판정 시각을
  한 번 정해(마이크로초 절삭) INTERRUPTED면 사용한 세션 거부 → Entity `resume` → BroadcastResumedEvent(occurredAt = 같은 시각), 그 밖은 기존 `start`.
  `end`는 삭제 제외 조회 → 소유자 → Entity `end`(회원 조회 없음, [BC-D060](decisions.md#1-확정-결정)) → BroadcastEndedEvent(마지막 세션·종료 시각, [BC-D061](decisions.md#1-확정-결정)),
  종료 전이·이벤트는 private `endBroadcast` 한 곳. 이력 INSERT의 제약 위반은 결과 값으로 바꾸지 않고 전파되며 상태 변경과 함께 롤백된다.
  테스트: 모듈 `BroadcastTest`·`BroadcastLifecycleServiceTest`·`BroadcastRepositoryAdapterTest`·`BroadcastSchemaConstraintTest`·`BroadcastSessionBackfillMigrationTest`,
  app `BroadcastLifecycleIntegrationTest`·`BroadcastLifecycleConcurrencyIntegrationTest`(BC-T014·T018~T022·T026·T027·T066·T067).
- 자동 종료·기동 LIVE 대사(BC-W10, Issue #86, PR #89): 계획의 단일 유지보수 서비스 대신 작업마다 서비스를 나눴다. 두 작업의 실행·실패 기록이 독립이고,
  대사는 "아직 초기화 전"과 "모두 처리함"을 실행 단위로 구분해야 해서다([BC-D064](decisions.md#1-확정-결정)).
  - app `BroadcastAutoEndService.runOnce`: 실패 기록이 있는 방송 중 지금도 같은 마감의 INTERRUPTED만 남기고(`findInterruptedAmong`, 종료·삭제·새 중단 주기의 기록은 포기한 것도 지움),
    주기 시작 때 고정한 기준 시각으로 `findExpiredInterrupted(now, 마지막으로 읽은 행, 100)`을 페이지마다 부르고(keyset), 주기 시작 때 고정한 제외 목록의 (방송 ID, 마감)은 건너뛰며(상한에 세지 않음), 나머지마다 `BroadcastLifecycleService.expireIfDue(id, 마감)`(package-private)을 처리 100건까지 부른다([BC-D067](decisions.md#1-확정-결정)). `expireIfDue`는 자기 트랜잭션(`NEVER`로 호출자 트랜잭션 금지)에서
    `findActiveWithSessionsById`로 다시 읽어 같은 마감의 INTERRUPTED이고 `now >= 마감`일 때만 private `endBroadcast(마감)`을 쓴다(종료 시각·Ended occurredAt = 저장된 마감,
    `updatedAt`은 JPA Auditing, [BC-D062](decisions.md#1-확정-결정)). CONFLICT는 실패로 세지 않고, 예외는 실패로 기록한다([BC-D065](decisions.md#1-확정-결정)).
  - app `BroadcastReconciliationService.start`: 포트 구현체가 없으면 WARN 뒤 빈 결과. 있으면 실행 객체(`ReconciliationRun`, 구현은 private 내부 클래스)를 돌려주고,
    첫 `step`에서 LIVE 스냅샷(`findLiveTargets`, 방송 ID·현재 세션)을 만든다(조회가 성공해야 초기화, 실패하면 예외가 실행기 로그로 가고 다음 단계에서 다시 조회). 단계마다 `findLiveAmong`으로 같은 세션의 LIVE가 아닌 대상을 조회 없이 빼고, 백오프 중이 아닌 대상을
    상한까지 방송 ID 순으로([BC-D066](decisions.md#1-확정-결정)) 트랜잭션 밖에서 `ActiveStreamLookup.findActiveStream(id, 세션)`으로 묻는다. ACTIVE는 완료, UNAVAILABLE·예외·null 결과는 실패,
    INACTIVE는 새 메서드 없이 공개 `interrupt(id, 세션)`(같은 세션의 LIVE만 중단, 중단 시각 = 확인 시각)을 쓴다([BC-D063](decisions.md#1-확정-결정)). 끝난 실행은 스냅샷을 다시 만들지 않는다.
  - app `MaintenanceFailureTracker`(package-private, 작업·실행마다 인스턴스, `ConcurrentHashMap`): 대상(마감 또는 세션)별 연속 실패·백오프·포기([BC-D065](decisions.md#1-확정-결정)의 수치는 상수 `INITIAL_BACKOFF`·`MAX_BACKOFF`·`GIVE_UP_AFTER`, 상한은 각 서비스 `BATCH_SIZE`). 대상 타입은 제네릭(자동 종료는 마감, 대사는 세션).
    값 레코드 `ExpiryTarget`·`ReconcileTarget`.
  - out: `BroadcastRepositoryAdapter.findExpiredInterrupted`는 `after`가 없으면 `findExpiredInterruptedFirst`, 있으면 `findExpiredInterruptedAfter`(`마감 > 마지막 행 마감 or (같은 마감 and id > 마지막 행 id)`)를 쓴다.
    둘 다 정적 JPQL `@Query`(상태 리터럴 `INTERRUPTED`, 논리 삭제 제외, 마감·id 오름차순, `Limit`)라 파라미터 수가 제외 대상 수와 무관하다. 두 생성 SQL이 부분 인덱스 `ix_broadcasts_interrupted_deadline`을 쓰는지는 `BroadcastIndexPlanTest`가 같은 값을 바인딩한 `EXPLAIN`으로 확인한다([BC-D066](decisions.md#1-확정-결정)).
    `BroadcastJpaRepository`에 `findInterruptedAmong`·`findLiveTargets`·`findLiveAmong`(JPQL `@Query`). ID 목록 조회 두 개는 어댑터가 `ID_CHUNK_SIZE`(1000)개씩 나눠 부르고 결과를 합친다(빈 목록은 쿼리 없음, CodeRabbit R4·R5).
  - in: `BroadcastAutoEndScheduler`(`SchedulingConfigurer`, 공용 스케줄러에 `FixedDelayTask` 5초·첫 실행 5초 뒤, 예외는 WARN 뒤 삼킴),
    `BroadcastReconciliationRunner`(`ApplicationReadyEvent`에서 실행 객체를 만들고 Bean이 아닌 단일 스레드 `ThreadPoolTaskScheduler`(`broadcast-reconcile-`)에 5초 fixed delay로 등록,
    끝나면 작업 취소, `@PreDestroy`에서 종료). 둘 다 `@ConditionalOnProperty`(`broadcast.auto-end.enabled`·`broadcast.reconciliation.enabled`, 기본 켜짐)이고 app 테스트 프로필은 끈다.
  - 포트 `ActiveStreamLookup.findActiveStream(long broadcastId, UUID streamSessionId)`로 바꿨다(3장).
  - 테스트: 모듈 `MaintenanceFailureTrackerTest`·`BroadcastAutoEndServiceTest`·`BroadcastReconciliationServiceTest`·`BroadcastLifecycleServiceTest`·`BroadcastRepositoryAdapterTest`·`BroadcastIndexPlanTest`·
    `BroadcastAutoEndSchedulerTest`·`BroadcastReconciliationRunnerTest`, app `BroadcastAutoEndIntegrationTest`(호출자 트랜잭션 안 `NEVER` 거부 포함)·`BroadcastReconciliationIntegrationTest`(자동 실행 끈 프로필에서 수동 단계)·`BroadcastMaintenanceIsolationIntegrationTest`(자동 실행 켬: 포트 대기 중 자동 종료 완료, 공용 스케줄러·전용 실행기 기동)·`BroadcastLifecycleConcurrencyIntegrationTest`(만료와 재연결 경쟁, 테스트 Clock 고정 시각)·
    `BroadcastLifecycleIntegrationTest`(포트 시그니처). BC-T023~T025·T065·T068·T069.
- 관리 화면(JSP) 기반(BC-W05, Issue #71, PR #74): in `ManageHomeViewController`(GET `/manage` → View `manage/home`, `?result=`은 global
  `ManageResult` 허용 목록일 때만 모델에 넣음, [BC-D035](decisions.md#1-확정-결정)). JSP는 app `src/main/webapp/WEB-INF/views/`
  (`manage/layout-top.jspf`·`layout-bottom.jspf`·`home.jsp`, `error/manage-error.jsp`, 모두 `session="false"`, 출력은 `c:out`,
  [BC-D037](decisions.md#1-확정-결정)). 정적 include 조각 `.jspf` 3개(`layout-top`·`layout-bottom`·`csrf-field`)는 각자
  `<%@ page pageEncoding="UTF-8" %>`를 선언한다(BC-W14 #91, [BC-D070](decisions.md#1-확정-결정), 검증 BC-T075). 미인증 리다이렉트·HTML 오류 화면·폼 CSRF는 global `security.manage` 패키지가 맡는다(global module.md As-Is,
  [G-D021](../policy.md#3-공통-결정-이력)·[BC-D036](decisions.md#1-확정-결정)). 테스트: app `ManageSecurityIntegrationTest`(MockMvc, 운영 체인)·
  `ManageRenderingIntegrationTest`(RANDOM_PORT Tomcat·Jasper, 실제 HttpSession 생성 수 0)·`ManageSessionStoreUnavailableIntegrationTest`(RANDOM_PORT, 503 HTML),
  테스트 전용 POST·예외 Controller는 스캔 밖 `testsupport.ManageTestEndpoints`(운영 WAR 제외). BC-T043~T046.
- 관리 화면 방송 등록·내 방송 목록(BC-W06, Issue #75, PR #77): in `ManageBroadcastViewController`(GET `/manage/broadcasts` → `manage/broadcasts/list`,
  GET `/manage/broadcasts/new` → `manage/broadcasts/new`, POST `/manage/broadcasts`). 소유자는 `@CurrentMember`, 폼은 REST와 같은
  `BroadcastCreateRequest`를 `@Valid @ModelAttribute("form")`으로 바인딩(ownerId 필드 없음)하고 `BroadcastService.create`·`findMine`을 그대로 쓴다.
  등록 폼은 화면을 그린 회원 ID를 숨은 필드 `expectedMemberId`로 넣는다. 제출은 숨은 필드 형식(없거나 틀리면 `CommonErrorCode.INVALID_INPUT`을 던져 관리 화면 오류 처리기가 400 공통 오류 화면) → 회원 일치(서비스와 같은 `ExpectedMemberCheck`, 불일치만 Controller가 잡아 `error/manage-error`를 409·`errorReason=expected-member-mismatch`로 그리고 JSP가 BC-D044와 다른 고정 문구를 고른다) → 제목·설명 검증 순서다([BC-D077](decisions.md#1-확정-결정) (2)).
  검증 실패는 같은 View를 400으로(다시 그리는 값은 BC-D024 정규화(strip, 공백만인 설명은 null) 뒤 값), 성공은 `RedirectView` 303 `?result=created`(global `ManageResult.CREATED`, [BC-D038](decisions.md#1-확정-결정)·[BC-D039](decisions.md#1-확정-결정)).
  page 정규화는 Controller의 `normalizePage`(크기 20), 목록 줄은 public 중첩 record `ManageBroadcastItem`(상태 문구·`Asia/Seoul` 시각, JSP EL이
  반사로 읽으므로 public, [BC-D041](decisions.md#1-확정-결정)). JSP `manage/broadcasts/new.jsp`(폼 안 `csrf-field.jspf`, 제목 `required`, 인라인 중복 제출 방지
  스크립트 `data-submit-once`, [BC-D040](decisions.md#1-확정-결정))·`list.jsp`(READY 행에 스튜디오 링크, [BC-D074](decisions.md#1-확정-결정). INTERRUPTED 행에 `다시 연결` 링크, [BC-D076](decisions.md#1-확정-결정). ENDED 행에 방송 상세로 가는 `녹화 관리` 링크, [BC-D086](decisions.md#1-확정-결정)), `manage/home.jsp`에 내 방송 링크. 출력은 모두 `c:out`.
  테스트: app `ManageBroadcastSecurityIntegrationTest`(MockMvc, 운영 체인, REST와 같은 경계 판정)·`ManageBroadcastRenderingIntegrationTest`(RANDOM_PORT,
  폼 숨김 필드 실제 제출·이스케이프·세션 0). BC-T047·T048, BC-T044·T046 이월분. JSP 렌더링 단계 예외는 BC-W13(#78)부터 500 HTML 오류 화면이다([BC-U11](decisions.md#2-미결) 해소, [G-D022](../policy.md#3-공통-결정-이력), 구현은 global).
- 관리 화면 방송 수정·삭제(BC-W07, Issue #78, PR #80): 같은 `ManageBroadcastViewController`에 GET·POST `/manage/broadcasts/{id}/edit`(View
  `manage/broadcasts/edit`)·POST `/{id}/delete`. 경로 ID는 문자열로 받아 `parseId`(`Long.parseLong`, 1 미만·형식 오류는 `BROADCAST_NOT_FOUND` 404)로
  바꾼다. 부호(`+5`)·앞자리 0(`007`)은 같은 ID로 읽는다(S6-Q2=a, 존재·소유권 판정은 그대로). GET은 `BroadcastService.getOwned`(기존 `ownedBroadcast`: 삭제 제외 조회 → 소유권, 읽기 전용 트랜잭션), POST는 REST DTO
  `BroadcastUpdateRequest`를 `@Valid @ModelAttribute("form")`으로 바인딩하고 검증 실패 때도 `getOwned`로 존재·소유권을 먼저 판정한 뒤 400 재렌더링,
  성공은 `update`·`delete` 뒤 `RedirectView` 303 `?result=updated|deleted`(global `ManageResult.UPDATED`·`DELETED`). 서비스 트랜잭션의
  `OptimisticLockingFailureException`은 Controller가 `BROADCAST_CHANGE_CONFLICT`(409)로 바꿔 던지고, 삭제 불가 상태는 서비스의 `BROADCAST_DELETE_NOT_ALLOWED`(409)를
  그대로 던져 관리 화면 오류 처리기가 HTML 오류 화면(409 고정 문구)으로 응답한다([BC-D042~BC-D044](decisions.md#1-확정-결정)). 수정 화면 값은 public 중첩 record
  `ManageBroadcastEdit`(상태·문구·삭제 가능 여부, 삭제 가능 여부는 도메인 `Broadcast.isDeletableStatus()`로 `softDelete`와 같은 규칙), 목록 줄
  `ManageBroadcastItem`에 `id`를 더해 "수정" 링크를 둔다. JSP `edit.jsp`(두 폼 모두 `csrf-field.jspf`, 삭제 폼 `data-confirm-delete`, 인라인 스크립트가 확인 취소 때
  제출·비활성화를 하지 않고 `data-submit-once`·`pageshow` 복구는 BC-D040과 같음). 테스트: app `ManageBroadcastEditSecurityIntegrationTest`(MockMvc)·
  `ManageBroadcastEditRenderingIntegrationTest`(RANDOM_PORT), `BroadcastMutationTransactionIntegrationTest`(JSP 경쟁 409·커밋 뒤 이벤트 1회), broadcast
  `ManageBroadcastViewControllerTest`(ID 경계). BC-T050·T051.
- 테스트: 기존 BC-T001~T005·T040·T036~T039 외에 BC-W03 범위의 BC-T008~T014·T041, BC-W04 범위의 BC-T006·T007·T042 및 BC-T031·T032를 검증한다([test-spec.md](test-spec.md)). `created_at`·`updated_at`은 JPA Auditing(시스템 시각)이고 전이·삭제 시각은 호출자 Clock이다.
- 진입 계층 경계(BC-W11, Issue #95, [BC-D072](decisions.md#1-확정-결정) (5)): JSP·REST Controller(`broadcast.in`)는 `BroadcastService` 등 app 계층으로 처리하고 `broadcast.out`·`BroadcastRepository`에 의존하지 않으며 `Broadcast` 상태 변경 메서드(`create`·`updateDetails`·`softDelete`·`start`·`interrupt`·`resume`·`end`)를 직접 부르지 않는다. getter·순수 판정·DTO·Enum 참조는 허용한다. 강제: app `ModuleBoundaryTest`(ArchUnit, fixture 음성 검증). BC-T033.

## 3. 공개 API

REST(Tag Broadcast, [BC-D025](decisions.md#1-확정-결정)·[BC-D026](decisions.md#1-확정-결정)·[BC-D031](decisions.md#1-확정-결정)~[BC-D033](decisions.md#1-확정-결정)). 다른 모듈용 공개 이벤트는 `BroadcastDeletedEvent`·`BroadcastStartedEvent`·`BroadcastInterruptedEvent`·`BroadcastResumedEvent`·`BroadcastEndedEvent`다.

### 다른 모듈용 공개 계약 (BC-W08 / Issue #79, BC-W09 / Issue #82, `broadcast.app.api`)

| 계약 | 메서드·타입 | 결과·조건 원본 |
| --- | --- | --- |
| `BroadcastTransitionApi` | `confirmPublish(broadcastId, memberId, streamSessionId)`(INTERRUPTED면 재연결), `interrupt(broadcastId, streamSessionId)`, `end(broadcastId, memberId)` → `BroadcastTransitionResult`(CHANGED·ALREADY_APPLIED·STALE_IGNORED·REJECTED·NOT_FOUND·NOT_OWNER·MEMBER_INACTIVE·CONFLICT). 호출자 트랜잭션 밖에서만 호출 | BC-D050·D052~D054, BC-D059·D060 |
| `BroadcastQueryApi` | `findStatus(broadcastId)` → `Optional<BroadcastStatusView>`(broadcastId·ownerId·status·reconnectDeadlineAt·streamPathId), `findStatusByStreamPathId(streamPathId)` → 같은 결과(논리 삭제 제외, 형식이 소문자 hex 32자가 아니면 조회 없이 비어 있음), `checkPublishAllowance(broadcastId, memberId)` → `PublishAllowance`(ALLOWED·NOT_FOUND·NOT_OWNER·MEMBER_INACTIVE·ALREADY_LIVE·ENDED·RECONNECT_DEADLINE_PASSED). `streamPathId`는 REST 응답에 내보내지 않는다. `findLiveBroadcasts(afterBroadcastId, limit)` → `List<LiveBroadcast>`(broadcastId·activeStreamSessionId, 논리 삭제 제외, 방송 ID 순서로 시작 위치 다음부터 준 개수까지) | BC-D055·D056, BC-D073, BC-D075, BC-D085 |
| `ActiveStreamLookup`(포트, streaming 구현) | `findActiveStream(broadcastId, streamSessionId)` → `ActiveStreamStatus`(ACTIVE·INACTIVE·UNAVAILABLE), 그 세션의 활성 여부(BC-W10에서 세션 단위로 변경) | BC-D057, BC-D063 |
| `BroadcastInfoQueryApi`(RC-BE-02 / Issue #276) | `findOverview(broadcastId)` → `Optional<BroadcastOverview>`(broadcastId·title·startedAt·endedAt), `findOverviews(broadcastIds)` → `List<BroadcastOverview>`(중복 포함 최대 100개, 순서 미보장), `findStartedBroadcasts(afterStartedAt, afterBroadcastId, startedBefore, limit)` → `List<StartedBroadcast>`(broadcastId·ownerId·streamPathId·startedAt·endedAt, (시작 시각, 방송 ID) 오름차순, `startedBefore` 미만. `limit`은 1~100이고 반환은 0~`limit`개다. 조건에 맞는 방송이 없거나 끝까지 읽었으면 빈 목록). `streamPathId`는 REST 응답에 내보내지 않는다 | BC-D080~D082 |
| 이벤트 | `BroadcastStartedEvent`·`BroadcastInterruptedEvent`·`BroadcastResumedEvent`·`BroadcastEndedEvent`(eventId·broadcastId·ownerId·streamSessionId·occurredAt) | BC-D058·D061 |

| Method | 경로 | 인증 | 응답 |
| --- | --- | --- | --- |
| POST | `/api/v1/broadcasts` | Access 쿠키 + CSRF | 201 + Location + 상세(`application/json`). 400·401·403·409([BC-D069](decisions.md#1-확정-결정), 예상 memberId 불일치 [BC-D077](decisions.md#1-확정-결정))·500 |
| GET | `/api/v1/broadcasts/{id}` (숫자) | 공개 | 200 상세. 404 `BROADCAST_NOT_FOUND`·500 |
| GET | `/api/v1/broadcasts/me` | Access 쿠키 | 200 페이지(page·size). 400·401 |
| GET | `/api/v1/broadcasts` | 공개 | 200 공개 목록 페이지(keyword·page·size, LIVE·INTERRUPTED만). 400·500 |

### 수정·삭제 API (BC-W03 / Issue #68)

| Method | 경로 | 인증 | 응답·계약 원본 |
| --- | --- | --- | --- |
| PATCH | `/api/v1/broadcasts/{id}` | Access 쿠키 + CSRF | 204, 400·401·403·404·409. BC-D028~030 |
| DELETE | `/api/v1/broadcasts/{id}` | Access 쿠키 + CSRF | 204, 401·403·404·409. BC-D029~030 |

위 두 API·삭제 이벤트의 검증 진행 상태는 [regression-log.md](regression-log.md)를 따른다.

## 4. 다른 모듈 의존

To-Be([BC-D007](decisions.md#1-확정-결정)). BC-W03까지 구현한 것: broadcast → global(인증 주체·공개 경로·오류 응답·Clock)과 broadcast → member(`MemberQueryApi.findById`). BC-W08(Issue #79, PR #81)에서 `MemberQueryApi.isActive` 사용과 streaming용 공개 계약(3장)을 더했다. 계약은 streaming이 호출하고, 이벤트는 chat이 소비한다(#161). 그 밖의 모듈의 이벤트 소비는 구현 전이다.

| 방향 | 내용 |
| --- | --- |
| broadcast → global | 인증 주체(`@CurrentMember`), 공개 경로 등록(`PublicEndpointContributor`), 오류 응답, Clock, 스케줄링 |
| broadcast → member | `member.app.api`의 `MemberQueryApi`(닉네임 일괄 조회 최대 100개, 활성 회원 여부, MB-D029) |
| broadcast → member (BC-W12, Issue #90, PR #92) | `member.app.api`의 `MemberStatusLockApi`(생성 트랜잭션 안에서만 호출, [MB-D049](../member/decisions.md#1-확정-결정)·[BC-D068](decisions.md#1-확정-결정)) |
| streaming → broadcast | `broadcast.app.api`(상태 전환 명령, 상태·소유·송출 허용 조회). 전이 명령은 트랜잭션 밖에서 호출([BC-D051](decisions.md#1-확정-결정)~[BC-D056](decisions.md#1-확정-결정)) |
| 포트(broadcast 정의, streaming 구현) | 세션 단위 활성 송출 조회(활성·비활성·조회 불가). 구현체가 없으면 LIVE 대사를 건너뛴다. 계약 정의는 BC-W08, 호출·세션 단위 변경은 BC-W10([BC-D057](decisions.md#1-확정-결정)·[BC-D063](decisions.md#1-확정-결정)) |
| chat·comment·donation·recording → broadcast | 이벤트 수신, 공개 상태 조회([BC-D015](decisions.md#1-확정-결정)). recording은 방송 정보 조회 `BroadcastInfoQueryApi`도 쓴다(계약만 구현, 소비는 recording 작업, [BC-D080](decisions.md#1-확정-결정)) |

## 5. 데이터 모델

To-Be는 [source-plan.md](source-plan.md) 3장 `broadcasts` 표(15열)와 권장 인덱스 3개다. 바뀐 점: `stream_key`는 비밀이 아닌 송출 경로
식별자이고([BC-D006](decisions.md#1-확정-결정)) 이름·형식은 `stream_path_id`다([BC-D018](decisions.md#1-확정-결정)). 상태별 DB 제약은 [BC-D022](decisions.md#1-확정-결정), 인덱스는 부분
인덱스 3개다([BC-D023](decisions.md#1-확정-결정)). 그 뒤 성능 근거로 더한 인덱스는 2장 스키마 항목에 적는다(공개 목록 정렬 인덱스는
[RF-D025](../refactoring/decisions.md#1-확정-결정), 시작한 방송 조회 인덱스는 [BC-D083](decisions.md#1-확정-결정)). `owner_id`·`active_stream_session_id`는
다른 모듈 데이터를 가리키는 논리 참조이며 FK·JPA 연관을 두지 않는다. 테이블은 BC-W01에서 만들었다(2장).

사용한 세션 기록(BC-W09): 방송 ID·세션 ID, (방송 ID, 세션 ID) UNIQUE, `broadcasts` FK(같은 모듈). 기록 시점·원자성·backfill은 [BC-D059](decisions.md#1-확정-결정).
