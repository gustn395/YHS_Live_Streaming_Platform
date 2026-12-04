# broadcast — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-01 | (#56 BC-W01) `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*"` (RED, 컴파일용 빈 골격) | 23건 중 23 실패(의도) | 전이 결과 null, 마감 null, 유예 상수 0초 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*"` (GREEN) | 성공(exit 0). 23건 통과 | BC-T036 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*StreamPathIdGeneratorTest*"` (RED → GREEN) | 2건 실패(빈 문자열, 의도) → 2건 통과 | BC-T036 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test` (영속성 RED, 마이그레이션 없음) | 63건 중 38 실패(의도) | 컨텍스트 실패 `Schema validation: missing table [broadcasts]` |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test` (마이그레이션 추가 뒤) | 성공(exit 0). 63건 통과 | BC-T036~T039 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --rerun` (S5) | 성공(exit 0). 63건 통과(단위 25, 영속성 38) | Testcontainers `postgres:17-alpine` |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*" --tests "*BroadcastRepositoryAdapterTest*"` (S6 지적 회귀 테스트, 수정 전 RED) | 31건 중 3 실패(의도) | `InvalidTime`: null 시각·시작보다 이른 중단·이른 종료가 예외 없이 처리됨. 근본 원인 `StaleObjectStateException` 확인은 기존 동작이라 통과 |
| 2026-12-01 | 같은 명령 (S6 반영 후) | 성공(exit 0). 31건 통과 | |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --rerun` (S5 재검증) | 성공(exit 0). 67건 통과(단위 29, 영속성 38) | |
| 2026-12-01 | `.\gradlew.bat :app:build` (Commit 직전) | 성공(exit 0). app 테스트 218건 통과(Flyway에 broadcast 마이그레이션 포함 기동), WAR 2개 | |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastTest*"` (CodeRabbit PR 지적 회귀 테스트, 수정 전 RED) | 31건 중 2 실패(의도) | 중단 시각보다 이른 재연결·재중단이 예외 없이 처리됨. 정상 재연결·재중단 2건은 통과 |
| 2026-12-01 | `.\gradlew.bat :modules:broadcast:test --rerun` (S5, 반영 후) | 성공(exit 0). 71건 통과 | |
| 2026-12-01 | `.\gradlew.bat :app:build` (Commit 직전) | 성공(exit 0). app 테스트 218건 통과 | |
| 2026-12-02 | (#64 BC-W02) `.\gradlew.bat :modules:broadcast:test` (RED, Docker 미기동) | DTO 25건 실패(의도, 빈 record). 영속성 3클래스 initializationError | Testcontainers가 Docker에 연결하지 못함(환경). Docker 기동 뒤 다시 실행 |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastCreateRequestTest"` (GREEN) | 성공(exit 0). 26건 통과 | BC-T003 |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test` (영속성 RED, 빈 조회 메서드) | 99건 중 2 실패(의도) | `findActiveById`·`findActiveByOwner` 빈 결과 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.*"` (RED, 엔드포인트 없음) | 19건 중 16 실패(의도) | 통과 3건은 기존 보안 기본값(비로그인 401·CSRF 없음 403·공개 경로 경계) |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test` (GREEN) | 성공(exit 0). 99건 통과 | BC-T003·BC-T004·BC-T005 영속성, 기존 BC-T036~T039 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.*"` (GREEN) | 성공(exit 0). 19건 통과(API 15, OpenAPI 4) | BC-T001~T005·T031·T032(이번 3개)·T040 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.security.*" --tests "com.yhs.livestreaming.architecture.*" --tests "com.yhs.livestreaming.openapi.*" --tests "*MemberOpenApiIntegrationTest" --tests "*AuthOpenApiIntegrationTest"` (회귀) | 성공(exit 0). 50건 통과 | 보안 체인·CSRF·Access 쿠키·모듈 경계·OpenAPI |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test --rerun`, `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.*" --rerun` (S5) | 성공(exit 0). 99건·19건 통과 | |
| 2026-12-02 | 같은 두 명령 `--rerun` (S6 반영 뒤 S5: 로그 단언 강화·변수 이름) | 성공(exit 0). 99건·19건 통과 | ERROR 로그 줄과 `broadcastId=<숫자>, ownerId=987654`를 테스트 출력에서 확인 |
| 2026-12-02 | `.\gradlew.bat :modules:broadcast:test --rerun :app:build` (S10 뒤 S5, Commit 직전 App build, clean 없음) | 성공(exit 0). 모듈 99건, app 246건 통과(실패·건너뜀 0) | app 전체 테스트 포함 |
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.BroadcastOpenApiIntegrationTest"` (CodeRabbit R1 Swagger 설명 수정 뒤) | 성공(exit 0). 4건 통과 | 컴파일·OpenAPI 생성 확인. R2는 문서만 |
| 2026-12-02 | `.\gradlew.bat :app:build` (CodeRabbit R1·R2 반영 뒤 S5, Commit 직전, clean 없음) | 성공(exit 0). app 246건 통과(실패 0) | |
| 2026-12-04 | (#69 BC-W04) `.\gradlew.bat :modules:broadcast:compileTestJava` (RED) | 컴파일 실패(의도) | `findPublic` 심볼 없음 |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastRepositoryAdapterTest" --tests "*BroadcastPublicListPlanTest"` (RED, 빈 페이지를 돌려주는 골격) | 13건 중 7 실패(의도) | 새 공개 목록 7건이 빈 결과로 실패. 기존 6건 통과 |
| 2026-12-04 | `.\gradlew.bat :app:test --tests "*BroadcastPublicListApiIntegrationTest" --tests "*BroadcastOpenApiIntegrationTest" --tests "*RedisUnavailableIntegrationTest"` (RED, 엔드포인트·공개 경로 없음) | 24건 중 12 실패(의도) | GET 목록 401(세션 저장소 장애 시 503), Spec 경로 없음. 통과 12건은 기존 테스트 11건(OpenAPI 3·RedisUnavailable 8)과 같은 경로 POST 401 회귀 1건(기존 동작) |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastRepositoryAdapterTest" --tests "*BroadcastPublicListPlanTest"` (Repository GREEN) | 성공(exit 0). 13건 통과 | 실제 생성 SQL `ilike ? escape '\'` 확인 |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.broadcast.*" --tests "*RedisUnavailableIntegrationTest" --tests "*ModuleBoundaryTest"` (GREEN) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | app: 공개 목록 9·OpenAPI 5·기존 방송 API 15(`/me` 회귀 포함)·RedisUnavailable 10·모듈 경계 7. 성능 측정은 2장 |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.broadcast.*" --tests "*RedisUnavailableIntegrationTest" --tests "*ModuleBoundaryTest"` (S5, 문서 반영 뒤) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | `git diff --check` 이상 없음, 비밀 값 grep 결과 없음 |
| 2026-12-04 | 위와 같은 대상(`--rerun` 없이, 소스 변경으로 다시 실행) (S6 반영 뒤 S5) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | Swagger 설명 상수화·테스트 이름·주석·import만 바뀌어 동작 변경 없음 |
| 2026-12-04 | 첫 S5와 같은 명령(`--rerun`) (S6·S10 뒤 S5 재검증) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | `git diff --check` 이상 없음. S10 지적 0건 |
| 2026-12-04 | `.\gradlew.bat :app:build` (Commit 직전, clean 없음) | 성공(exit 0). app 테스트 262건 통과(실패·건너뜀 0) | main merge 전 상태. merge 뒤 다시 실행 예정 |

## 2. 공개 목록 성능 측정 (BC-T042, BC-D034)

2026-12-04, `BroadcastPublicListPlanTest`(위 GREEN 실행), Testcontainers `postgres:17-alpine`, 로컬 PC. 시간은 장비마다 다르며 합격 기준이 아니다.

- Fixture 1만 건(커밋 뒤 `ANALYZE broadcasts`): LIVE 1000, INTERRUPTED 500, READY 3500 + 삭제 500, ENDED 4000 + 삭제 500. 제목 10건 중 1건에 "Java".
  startedAt은 id 순서와 섞이게 흩뜨림.
- 공개 목록 건수 1500, 검색어 "Java" 일치 150건, 깊은 페이지는 공개 목록 건수 기준 마지막 페이지 74(size 20, offset 1480, 20건).
- SQL: Repository를 실제로 호출해 Hibernate `StatementInspector`로 모은 SQL에 `EXPLAIN (ANALYZE, BUFFERS)`만 붙여 같은 바인딩 값으로 실행.
  공통 조건 `status in ('LIVE','INTERRUPTED') and deleted_at is null`, 검색은 `and title ilike ? escape '\'`, 정렬
  `order by case when status='LIVE' then 0 else 1 end, started_at desc, id desc`, 페이지 `offset ? rows fetch first ? rows only`(offset 0이면 offset 없음).
  마지막 페이지는 Spring Data가 Count를 생략하므로, 깊은 페이지 Count는 같은 조건의 첫 페이지 Count SQL로 쟀다.

| 쿼리 | 바인딩 | 실행 계획 요지 | Planning | Execution | Buffers |
| --- | --- | --- | --- | --- | --- |
| 첫 페이지 Content | [20] | `ix_broadcasts_status_created_at` Bitmap Index Scan(1500행) → Bitmap Heap Scan → Sort(top-N heapsort 33kB) → Limit 20 | 0.095 ms | 0.953 ms | shared hit=44 |
| 첫 페이지 Count | [] | 같은 Bitmap Scan(1500행) → Aggregate | 0.095 ms | 0.409 ms | shared hit=44 |
| 검색 Content | [%Java%, 20] | 같은 Bitmap Scan → Filter `title ~~* '%Java%'`(1350행 제거, 150행) → Sort(top-N heapsort 33kB) → Limit 20 | 0.258 ms | 1.608 ms | shared hit=44 |
| 검색 Count | [%Java%] | 같은 Bitmap Scan → Filter(1350행 제거) → Aggregate | 0.223 ms | 1.384 ms | shared hit=44 |
| 깊은 페이지 Content | [1480, 20] | 같은 Bitmap Scan(1500행) → Sort(quicksort 435kB, 전체 1500행) → Limit offset 1480 | 0.143 ms | 3.832 ms | shared hit=44 |
| 깊은 페이지 Count | [] | 첫 페이지 Count와 같음 | 0.178 ms | 0.692 ms | shared hit=44 |

- 관찰: 모든 쿼리가 부분 인덱스로 공개 대상 1500행만 읽는다(인덱스 블록 13, 힙 31). 정렬은 CASE 식이라 인덱스 순서를 쓰지 못하고 정렬 노드가 있으며,
  깊은 페이지일수록 정렬량이 늘어난다(top-N → 전체 정렬). 이 규모에서는 문제로 보지 않으며 BC-D034대로 새 인덱스·MyBatis를 들이지 않는다.
- 원본 출력(96줄)은 실행 때 표준 출력의 `[BC-T042]` 줄이다(테스트 결과 XML, Git에 올리지 않음). 다시 재려면 같은 테스트를 실행한다.
