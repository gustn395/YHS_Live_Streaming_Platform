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
| 2026-12-03 22:41 | (#68 BC-W03) `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.BroadcastMutationApiIntegrationTest"` | 실패(exit 1). 23건 컨텍스트 초기화 실패 | Docker 연결 불가. 기능 미구현 RED로 인정하지 않음 |
| 2026-12-04 08:19 | 같은 명령 (Docker 연결 확인 후 RED) | 실패(exit 1). 23건 중 19건 의도한 실패, 4건 통과 | PATCH·DELETE 미구현으로 기대한 204·400·403·409 대신 405. 기존 인증·CSRF 4건 통과 |
| 2026-12-04 08:23 | 같은 명령 (기본 API GREEN) | 성공(exit 0). 23건 통과 | 상태별 수정·삭제, 설명 삭제·제목 필수, 동일 값 PATCH 시 version·updatedAt 유지, 소유권·CSRF. 이벤트·경쟁은 다음 검증 |
| 2026-12-04 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.broadcast.BroadcastMutationTransactionIntegrationTest" --tests "com.yhs.livestreaming.broadcast.BroadcastOpenApiIntegrationTest"` (이벤트·충돌 응답·Spec RED) | 실패(exit 1). 14건 중 8건 의도한 실패 | 이벤트 2건 미소비, 경쟁 4건 기대 409 대신 500, Swagger 2건 오류 스키마·보안 계약 누락. 실제 롤백·후속 404와 기존 Swagger 4건은 통과 |
| 2026-12-04 08:33~14:30 | `.\gradlew.bat :modules:broadcast:test --tests com.yhs.livestreaming.broadcast.domain.BroadcastMutationTest --tests com.yhs.livestreaming.broadcast.in.dto.BroadcastUpdateRequestTest :app:test --tests com.yhs.livestreaming.broadcast.BroadcastMutationApiIntegrationTest --tests com.yhs.livestreaming.broadcast.BroadcastMutationTransactionIntegrationTest --tests com.yhs.livestreaming.broadcast.BroadcastOpenApiIntegrationTest --console=plain` (집중 GREEN) | 성공(exit 0). 75건 통과(모듈 9+26, app 23+11+6), 실패·오류 0 | 실행 중 장시간 중단 후 재개. 실제 커밋·롤백·발행/소비 실패·4가지 경쟁·Swagger 포함. 이후 추가한 모듈 경계 검사와 주석·import 정리는 아직 미검증 |
| 2026-12-04 14:34 | `.\gradlew.bat :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest" --console=plain` (S5) | 성공(exit 0). 모듈 134건·App 66건 통과, 실패·오류·건너뜀 0 | 마지막 모듈 경계 검사·fixture 및 주석·import 정리 포함. `:app:build`는 아직 미실행 |
| 2026-12-04 19:50 | 같은 S5 명령 (S6 반영 뒤: 거부 응답 code 단언·401·404 이벤트 미소비·softDelete 순서) | 실패(exit 1). 모듈 134건 통과, App 66건 중 1건 실패 | 새로 추가한 테스트 준비 SQL이 LIVE 행에 `deleted_at`을 넣어 `ck_broadcasts_deletable_status` 위반. 운영 코드 결함 아님 |
| 2026-12-04 19:53 | 같은 명령 (테스트 준비를 ENDED 삭제 행으로 수정) | 성공(exit 0). App 66건 통과, 모듈은 직전 실행 결과(134건 통과)로 UP-TO-DATE, 실패·오류·건너뜀 0 | `:app:build`는 아직 미실행 |
| 2026-12-04 20:41 | `.\gradlew.bat :app:build --console=plain` (S6·S10·S7 뒤 Commit 직전 App build, clean 없음) | 성공(exit 0). app 290건 통과, 실패·오류·건너뜀 0 | policy.md 문구 수정 이후 상태 포함 |
| 2026-12-04 | (#69 BC-W04) `.\gradlew.bat :modules:broadcast:compileTestJava` (RED) | 컴파일 실패(의도) | `findPublic` 심볼 없음 |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastRepositoryAdapterTest" --tests "*BroadcastPublicListPlanTest"` (RED, 빈 페이지를 돌려주는 골격) | 13건 중 7 실패(의도) | 새 공개 목록 7건이 빈 결과로 실패. 기존 6건 통과 |
| 2026-12-04 | `.\gradlew.bat :app:test --tests "*BroadcastPublicListApiIntegrationTest" --tests "*BroadcastOpenApiIntegrationTest" --tests "*RedisUnavailableIntegrationTest"` (RED, 엔드포인트·공개 경로 없음) | 24건 중 12 실패(의도) | GET 목록 401(세션 저장소 장애 시 503), Spec 경로 없음. 통과 12건은 기존 테스트 11건(OpenAPI 3·RedisUnavailable 8)과 같은 경로 POST 401 회귀 1건(기존 동작) |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test --tests "*BroadcastRepositoryAdapterTest" --tests "*BroadcastPublicListPlanTest"` (Repository GREEN) | 성공(exit 0). 13건 통과 | 실제 생성 SQL `ilike ? escape '\'` 확인 |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.broadcast.*" --tests "*RedisUnavailableIntegrationTest" --tests "*ModuleBoundaryTest"` (GREEN) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | app: 공개 목록 9·OpenAPI 5·기존 방송 API 15(`/me` 회귀 포함)·RedisUnavailable 10·모듈 경계 7. 성능 측정은 2장 |
| 2026-12-04 | `.\gradlew.bat :modules:broadcast:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.broadcast.*" --tests "*RedisUnavailableIntegrationTest" --tests "*ModuleBoundaryTest"` (S5, 문서 반영 뒤) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | `git diff --check` 이상 없음, 비밀 값 grep 결과 없음 |
| 2026-12-04 | 위와 같은 대상(`--rerun` 없이, 소스 변경으로 다시 실행) (S6 반영 뒤 S5) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | Swagger 설명 상수화·테스트 이름·주석·import만 바뀌어 동작 변경 없음 |
| 2026-12-04 | 첫 S5와 같은 명령(`--rerun`) (S6·S10 뒤 S5 재검증) | 성공(exit 0). 모듈 106건, app 46건 통과(실패·건너뜀 0) | `git diff --check` 이상 없음. S10 지적 0건 |
| 2026-12-04 | `.\gradlew.bat :app:build` (Commit 직전, clean 없음) | 성공(exit 0). app 테스트 262건 통과(실패·건너뜀 0) | main merge 전 상태. merge 뒤 다시 실행 예정 |
| 2026-12-04 | (origin/main 97fac0d BC-W03 merge 뒤) `.\gradlew.bat :modules:broadcast:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.broadcast.*" --tests "*RedisUnavailableIntegrationTest" --tests "*ModuleBoundaryTest"` | 성공(exit 0). 모듈 141건, app 86건 통과(실패·건너뜀 0) | BC-W03(수정·삭제·이벤트)·BC-W04(공개 목록) 테스트를 함께 실행 |
| 2026-12-04 | `.\gradlew.bat :app:build` (merge 뒤 Push 직전, clean 없음) | 성공(exit 0). app 테스트 302건 통과(실패·건너뜀 0) | |
| 2026-12-04 | (#71 BC-W05) `./gradlew :app:test --tests "com.yhs.livestreaming.manage.*"` (RED, 운영 코드 없음) | 27건 중 20 실패(의도) | 401 대신 302 기대, JSON 대신 HTML 기대, `/manage` 404. 통과 7건은 REST 401·`/management` 등 기존 동작 |
| 2026-12-04 | 같은 명령 (GREEN, MockMvc·RANDOM_PORT) | 성공(exit 0). 27건 통과 | BC-T043~T046 |
| 2026-12-04 | `./gradlew :app:test --tests "...ManageRenderingIntegrationTest.anonymousMissingCsrfRendersForbiddenPageOnceWithoutRedirect"` (재진입 단언 추가, S4) | 실패(의도 밖): 403 HTML 대신 401 ProblemDetail, `instance`가 `/WEB-INF/views/error/manage-error.jsp` | 원인: 내장 Tomcat이 forward(FORWARD 디스패치)에도 인가 적용 → 익명 `anyRequest().authenticated()`. MockMvc는 forward하지 않아 못 잡음 |
| 2026-12-04 | `./gradlew :app:test --tests "...ManageSessionStoreUnavailableIntegrationTest"` (RANDOM_PORT로 전환) | 3건 중 1 실패: 503 기대, 401 | 같은 원인이 503 오류 화면에도 있음을 확인 |
| 2026-12-04 | `./gradlew :app:test --tests "com.yhs.livestreaming.manage.*"` (FORWARD + `/WEB-INF/views/**`만 허용 뒤) | 성공(exit 0). 28건 통과(Rendering 9, Security 16, SessionStore 3) | 직접 JSP 요청 차단 테스트 유지 |
| 2026-12-04 | `./gradlew :modules:global:test :modules:broadcast:test :app:test` (회귀) | 실패(exit 1). global 56·broadcast 134 통과, app 318건 중 1 실패 | `tamperedFormTokenIsForbidden`: `IllegalArgumentException: Decoding failed`(XOR 해제 결과가 잘못된 UTF-8, 무작위 변조 값 때문에 간헐) |
| 2026-12-04 | `./gradlew :modules:global:test --tests "*SpaCsrfTokenRequestHandlerTest"` (S4 결정적 재현, 2회) | 2회 모두 실패(의도): `IllegalArgumentException` | 수정 뒤 성공(exit 0). 3건 통과 |
| 2026-12-04 | `./gradlew :app:test --tests "...ManageSecurityIntegrationTest" --rerun` ×3 (결정적 변조 값 추가 뒤) / 수정 되돌려 `tamperedFormTokenIsForbidden` | 3회 성공 / 되돌린 상태 실패(`IllegalArgumentException`), 복구 뒤 성공 | 회귀 테스트가 결함을 잡는지 확인 |
| 2026-12-04 22:55~23:01 | `./gradlew :modules:global:test :modules:broadcast:test :app:test --console=plain` (S5, clean 없음) | 성공(exit 0). global 59, broadcast 134, app 318 통과, 실패·오류·건너뜀 0 | frontend 결과는 frontend regression-log |
| 2026-12-04 23:14~23:21 | `./gradlew :modules:global:test :app:test --console=plain` (S6 반영 뒤 S5: 주석·문서·`csrf-field.jspf`) | 성공(exit 0). global 59, app 318 통과, 실패·오류·건너뜀 0 | |
| 2026-12-04 23:38 | `./gradlew :app:build --console=plain` (S6·S10·S7 뒤 Commit 직전 App build, clean 없음) | 성공(exit 0). `:app:test`는 직전 실행(23:14~23:21, 318건 통과) 결과로 UP-TO-DATE, WAR 2개 | WAR에 `WEB-INF/views/**`·JSTL 포함, Jasper는 `lib-provided`, 테스트 전용 Controller 없음 확인 |
| 2026-12-04 23:43~23:50 | `./gradlew :modules:broadcast:test :app:build --console=plain` (#71 ⑤: origin/main 623a375 일반 merge 4fa3d42 뒤 재검증, clean 없음) | 성공(exit 0). broadcast 141, app 330 통과 | BC-BE-05 상태 기록에서 옮김(Issue #75 2-5). merge 뒤 BC-W04 테스트 포함 |
| 2026-12-05 00:55 | (#75 BC-W06) `./gradlew :app:test --tests "com.yhs.livestreaming.manage.ManageBroadcast*"` (RED) | 21건 중 18 실패(의도): 경로 미구현 404·폼 없음. 미인증 GET 302·CSRF 누락 403 등 기존 보안 동작 3건 통과 | BC-T047·T048 |
| 2026-12-05 00:57 | 같은 명령 (GREEN 1차) | 21건 중 3 실패(의도 밖): 목록 렌더링이 401 빈 본문 | S4: 원인 ① 패키지 전용 중첩 record를 JSP EL(RecordELResolver)이 반사로 못 읽음(`IllegalAccessException`) → record를 public으로. 원인 ② 렌더링 중 예외가 BC-D036 500 HTML이 아니라 ERROR 디스패치 인가 실패로 401 빈 본문(BC-BE-05 global 처리 범위. 사용자 결정 Q1=a로 이번 Issue에서 고치지 않고 [BC-U11](decisions.md#2-미결)·BC-W13에 결함으로 기록, 미해결) |
| 2026-12-05 00:58 | `...ManageBroadcastRenderingIntegrationTest.listShowsOnlyOwnUndeletedBroadcastsWithStatusLabelsAndSeoulTime` (S4 루프) → `--tests "com.yhs.livestreaming.manage.*"` | 성공(exit 0) / 성공(exit 0). 49건 통과(새 21, 기존 Rendering 9·Security 16·SessionStore 3) | |
| 2026-12-05 01:00~01:02 | `./gradlew :modules:global:test :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.manage.*" --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.*" --console=plain` (S5, clean 없음) | 성공(exit 0). global 59, broadcast 141, app 125 통과, 실패·오류·건너뜀 0 | app 전체·`:app:build`는 Commit 직전 |
| 2026-12-05 01:10 | `./gradlew :app:test --tests "com.yhs.livestreaming.manage.ManageBroadcast*"` (S6 반영: 폼 숨김 필드 변조 403, offset 경계 page 107374183·107374184 추가, `BASE_PATH` 이름, JSP `formErrors`) | 성공(exit 0). 22건 통과(Rendering 9, Security 13) | 변이 확인: `normalizePage`의 offset 검사를 빼면 `listPagesByTwentyAndNormalizesInvalidPages` 실패 → 원복 |
| 2026-12-05 01:13~01:15 | `./gradlew :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.manage.*" --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.*" --console=plain` (S6 반영 뒤 S5, clean 없음) | 성공(exit 0). broadcast 141, app 126 통과, 실패·오류·건너뜀 0 | global 변경 없음(01:00 S5 59건 유지) |
| 2026-12-05 01:42~01:48 | `./gradlew :app:build --console=plain` (Commit 직전 App build, clean 없음) | 성공(exit 0, 6m 12s). app 테스트 352건 통과, 실패·오류·건너뜀 0 | 실행 task 4, up-to-date 32 |
| 2026-12-05 02:07 | origin/main 11c5fe9(#76) 일반 merge 뒤 `./gradlew :app:build --console=plain` | 성공(exit 0). 실행 task 1, up-to-date 35 | main 병합은 backend 변경 없음(frontend·문서만). 테스트 재실행 없음(입력 불변) |
| 2026-12-05 14:46 | `./gradlew :modules:global:test --tests "com.yhs.livestreaming.global.security.manage.*"` (BC-W13 #78 RED, 동작 없는 골격) | 33건 중 10 실패(의도): `ManageErrorDispatchMatcherTest` 관리 경로·context path 양성 6, `ManageErrorPageFilterTest` 4 | BC-T049 |
| 2026-12-05 14:46~14:47 | `./gradlew :app:test --tests "com.yhs.livestreaming.manage.ManageErrorDispatchIntegrationTest"` (RED) | 7건 중 3 실패(의도): 렌더링 예외 expected 500 but was 401, 관리 `sendError` expected 409 but was 401(BC-U11 재현), 보안 체인 필터 등록 0. 관리 밖·유사 경로 ERROR 디스패치(401)·직접 `/error` 특성 고정 4건 통과 | BC-T049 |
| 2026-12-05 14:48~14:49 | 위 두 명령 (GREEN 1차) | app 2 실패(의도 밖): 여전히 401 | S4: ERROR 디스패치 안에서 한 오류 JSP forward가 보안 체인에 `DispatcherType.ERROR`로 보여 FORWARD 전용 JSP 허용 규칙에 걸리지 않음(태그 로그로 확인, 로그 제거). ERROR 종류 + 관리 오류 JSP 경로 하나만 허용 |
| 2026-12-05 14:50 | `./gradlew :app:test --tests "com.yhs.livestreaming.manage.ManageErrorDispatchIntegrationTest"` | 성공 7건 | BC-T049 GREEN |
| 2026-12-05 14:51~14:53 | `./gradlew :modules:global:test :app:test --tests "com.yhs.livestreaming.manage.*" --tests "com.yhs.livestreaming.security.*" --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.*"` | 성공(BUILD SUCCESSFUL 1m 52s). global 92·app 163, 실패·오류 0 | BC-W13 회귀(BC-T043~T046, REST ProblemDetail). BC-U11 해소 근거 |
| 2026-12-05 14:58~15:00 | `./gradlew :app:test --tests "com.yhs.livestreaming.manage.ManageBroadcastEdit*" --tests "com.yhs.livestreaming.broadcast.BroadcastMutationTransactionIntegrationTest"` (BC-W07 #78 RED) | 38건 중 23 실패: 수정·삭제 경로 없음으로 404(의도). CSRF 변조 1건은 테스트가 쿠키·헤더에 같은 값을 넣어 통과돼 404(테스트 오류, 쿠키 발급값·헤더 다른 값으로 수정) | BC-T050·T051 |
| 2026-12-05 15:05~15:06 | 같은 명령 (GREEN 1차) | 38건 중 3 실패(테스트 오류): record에 hamcrest `hasProperty`, `ApplicationEvents`가 일반 객체 이벤트를 `PayloadApplicationEvent`로 감싸 클래스 이름 필터가 0. JSP 경쟁 409·렌더링·커밋 뒤 이벤트는 통과 | 테스트 수정(값 직접 비교, payload 풀어 세기) |
| 2026-12-05 15:07 | `./gradlew :app:test --tests "com.yhs.livestreaming.manage.ManageBroadcastEditSecurityIntegrationTest"` | 성공 15건 | BC-T050·T051 |
| 2026-12-05 15:08 | `./gradlew :modules:broadcast:test --tests "com.yhs.livestreaming.broadcast.in.ManageBroadcastViewControllerTest"` | 14건 중 1 실패 → 성공 13건: 전각 숫자 "１"을 `Long.parseLong`이 1로 읽음. 존재·소유권 판정이 그대로라 막지 않고 테스트 값에서 뺌 | BC-T051 ID 경계 |
| 2026-12-05 15:22~15:25 | `./gradlew :modules:global:test :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.manage.*" --tests "com.yhs.livestreaming.security.*" --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.*"` (BC-W13+W07 회귀) | 성공: global 92, broadcast 154, app 190, 실패 0 | BC-T049~T051 + 기존 관리 화면·보안·broadcast·아키텍처 |
| 2026-12-05 15:40 | `./gradlew :modules:global:test --tests "com.yhs.livestreaming.global.security.manage.*"` (S6 후속 G-D022 (5) RED) | 57건 중 6 실패(의도): 처리 표지 내부 렌더링 불일치, 처리 뒤 표지 남음, 위조 표지 인정 | BC-T049 보완 |
| 2026-12-05 15:42~15:45 | `./gradlew :modules:global:test :modules:broadcast:test :app:test --tests "com.yhs.livestreaming.manage.*" --tests "com.yhs.livestreaming.security.*" --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.*"` (GREEN·회귀) | 성공: global 116, broadcast 156, app 190, 실패 0. 실제 렌더링 500·409 화면 통과로 표지 방식 내부 렌더링 인가 확인 | BC-T049~T051, S6-Q2=a |
| 2026-12-05 16:09~16:15 | `./gradlew :app:build` (Commit 전 App build) | 성공(BUILD SUCCESSFUL in 5m 47s): app 테스트 386건 실패 0. clean·전체 build는 미실행 | BC-BE-07 #78 ⑤ 전 |
| 2026-12-05 15:35 | (#79 BC-W08) `./gradlew :modules:broadcast:test --tests 'com.yhs.livestreaming.broadcast.app.BroadcastLifecycleServiceTest'` (RED, 계약 타입 + 메서드가 `UnsupportedOperationException`인 서비스 스텁) | 17건 중 16 실패(의도, 스텁 예외·전파 대상 불일치) | 통과 1은 공개 상태 enum 값 일치(계약 타입만으로 성립) |
| 2026-12-05 15:36~15:38 | `./gradlew :app:test --tests 'com.yhs.livestreaming.broadcast.BroadcastLifecycle*'` (RED) | 16건 중 15 실패 | 의도: 스텁 예외 13, NEVER 미적용 1. 의도 아님 1: commit flush 예외 확인 테스트의 근본 원인 기대값 오류(실제 `ObjectOptimisticLockingFailureException` ← `StaleObjectStateException` ← 근본 `StaleStateException`) → 기대값을 실제 체인으로 고침. 통과 1은 포트 구현체 Bean 없음(계약 타입만으로 성립) |
| 2026-12-05 15:39 | 같은 모듈 단위 테스트 (GREEN) | 성공(exit 0). 17건 통과 | BC-T060·T063·T064 |
| 2026-12-05 15:40 | 같은 app 통합 테스트 (GREEN) | 성공(exit 0). 16건 통과(Lifecycle 7, Concurrency 9) | BC-T014~T016·T022(W08 몫)·T026·T060~T062·T064·T065. BEFORE_COMMIT 경쟁: 경쟁 트랜잭션이 version 0을 읽고 먼저 커밋 → 우리 commit flush 충돌 → CONFLICT·롤백·이벤트 0 |
| 2026-12-05 15:40~15:42 | `./gradlew :modules:broadcast:test :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.architecture.ModuleBoundaryTest' --tests 'com.yhs.livestreaming.LiveStreamingApplicationTests'` (S5, clean 없음) | 성공(exit 0). broadcast 158, app 95 통과, 실패·오류·건너뜀 0 | ModuleBoundaryTest 11(새 app.api 타입 포함, BC-T033), LiveStreamingApplicationTests 3. app 전체·`:app:build`는 Commit 직전 |
| 2026-12-05 15:52~15:53 | 같은 S5 명령 (S6 반영 뒤 재검증: `PublishAllowance.isAllowed()` 제거, `ModuleBoundaryTest` 클래스 포함 확인에 `BroadcastTransitionApi`·`BroadcastQueryApi` 추가, 문서 문구) | 성공(exit 0). broadcast 158, app 95 통과, 실패·오류·건너뜀 0 | ModuleBoundaryTest 11 |
| 2026-12-05 16:32~16:38 | `./gradlew :app:build --console=plain` (Commit 직전 App build, clean 없음, 기준 origin/main 9c8c177) | 성공(exit 0, 6m 31s). app 테스트 368건 통과, 실패·오류·건너뜀 0 | 실행 task 5, up-to-date 31. 이후 origin/main이 c40e304(#80)로 진행 → merge 뒤 다시 실행 필요 |
| 2026-12-05 16:49~16:52 | origin/main c40e304(#80) 일반 merge(--no-commit, 문서 4개 충돌 해소) 뒤 `./gradlew :modules:global:test :modules:broadcast:test :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.manage.*' --tests 'com.yhs.livestreaming.security.*' --tests 'com.yhs.livestreaming.architecture.*' --tests 'com.yhs.livestreaming.LiveStreamingApplicationTests' --console=plain` (S5 통합 회귀, clean 없음) | 성공(exit 0). global 116, broadcast 173, app 209 통과, 실패·오류·건너뜀 0 | BC-W07·W13(#80)과 BC-W08(#79) 함께 확인. 코드 충돌 없음 |
| 2026-12-05 16:52~16:59 | 같은 merge 상태에서 `./gradlew :app:build --console=plain` (Push 전 App build, clean 없음) | 성공(exit 0, 6m 37s). app 테스트 402건 통과, 실패·오류·건너뜀 0 | 실행 task 4, up-to-date 32 |
| 2026-12-05 17:50~17:52 | (PR #81 CodeRabbit 3차) 같은 세션 INTERRUPTED 송출 확인 거부 단언 추가 뒤 변이 확인: `Broadcast.start`의 멱등 조건을 현재 세션 일치로 넓힌 임시 변경으로 `./gradlew :modules:broadcast:test --tests '*BroadcastLifecycleServiceTest.confirmPublishMapsDomainNoChangeOutcomesWithoutEvents'` → 원복(해시 일치) 뒤 `./gradlew :modules:broadcast:test`, `./gradlew :app:build --console=plain` (clean 없음) | 변이: 실패(의도, 97행 `expected: REJECTED but was: ALREADY_APPLIED`). 원복 뒤 broadcast 173건 통과, `:app:build` 성공(app 402, `:app:test`·`:modules:broadcast:jar` UP-TO-DATE: 모듈 테스트 소스만 바뀌어 입력 동일), 실패·오류·건너뜀 0 | BC-T062 최신 상태 판정·BC-D054 (1) 경계. 단언은 기존 테스트 안에 추가해 건수 변화 없음 |
| 2026-12-05 19:2x(분 미기록) | (BC-W09, Issue #82) `./gradlew :modules:broadcast:compileTestJava` (S3 RED 1차) | 실패(의도, 컴파일). `end`·`hasUsedStreamSession`·Resumed·Ended 타입 없음 | 새 테스트 작성 직후 |
| 2026-12-05 19:2x(분 미기록) | 타입·시그니처 뼈대만 넣고 `./gradlew :modules:broadcast:test --tests '*BroadcastTest' --tests '*BroadcastLifecycleServiceTest' --tests '*BroadcastSchemaConstraintTest' --tests '*BroadcastSessionBackfillMigrationTest' --tests '*BroadcastRepositoryAdapterTest'` (S3 RED 2차) | 실패(의도). 재연결 3건 REJECTED(기존 start 경로), 종료 3건 뼈대 예외, 도메인 2건 이력 없음, 스키마 2·backfill 1·어댑터 전부 이력 테이블 없음 | app 통합 테스트는 구현 전 컴파일 실패만 확인(동작 RED 미실행) → 아래 변이 확인으로 보완 |
| 2026-12-05 약 19:29 | 구현 뒤 `./gradlew :modules:broadcast:test` (GREEN 1차) | 실패 5건(의도 아님): 서비스가 이벤트 broadcastId에 `broadcast.getId()`를 써서 단위 대역(id 없음)에서 NPE | 원인은 오류 메시지로 바로 확인, 기존 코드처럼 명령 인자 broadcastId를 쓰도록 수정 |
| 2026-12-05 약 19:30 | 같은 명령 (GREEN) | 성공(exit 0). broadcast 187 통과, 실패·오류·건너뜀 0 | 이력 SQL 순서 UPDATE(version)→INSERT 1건·삭제 없음, version 2→3 |
| 2026-12-05 19:31~19:32 | `./gradlew :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests '*ModuleBoundaryTest'` (clean 없음) | 성공(exit 0). app 110 통과(Lifecycle 13, Concurrency 16, ModuleBoundary 11 외 broadcast 기존 70), 실패·오류·건너뜀 0 | BEFORE_COMMIT 경쟁 구조 변경 없이 재연결·종료·중단 경쟁 CONFLICT, 실제 UNIQUE 위반은 `DataIntegrityViolationException` 전파·상태 롤백 |
| 2026-12-05 19:47~19:48 | 변이 확인: 서비스의 사용한 세션 거부를 임시로 끈 뒤 `./gradlew :app:test --tests '*BroadcastLifecycleIntegrationTest'`, `./gradlew :modules:broadcast:test --tests '*BroadcastLifecycleServiceTest'` → 원복(해시 일치 240a05e368f91b6f) | 변이: 실패(의도) 각 1건(`reconnectWithCurrentOrPreviouslyUsedSessionIsRejectedWithoutHistory`, `confirmPublishRejectsReconnectWithPreviouslyUsedSession`) | 원복 뒤 결과는 위 GREEN과 같은 코드 |
| 2026-12-05 20:04~20:07 | `./gradlew :modules:broadcast:test :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.architecture.ModuleBoundaryTest' --tests 'com.yhs.livestreaming.LiveStreamingApplicationTests' --rerun --console=plain` (S5, clean 없음) | 성공(exit 0, 2m 39s). broadcast 187, app 113 통과, 실패·오류·건너뜀 0 | ModuleBoundaryTest 11(새 이벤트 2개 포함), LiveStreamingApplicationTests 3. `:app:build`는 Commit 직전 |
| 2026-12-05 20:10 | S6 반영(`BroadcastTransitionApi` Javadoc "전파되는 예외" 단락만) 뒤 같은 S5 명령(`--rerun` 없음) | 성공(exit 0). `:modules:broadcast:compileJava` 실행, 테스트 task는 UP-TO-DATE(Javadoc만 바뀌어 클래스 입력 동일 → 20:04 결과 broadcast 187·app 113 그대로) | 코드 동작 변경 없음 |
| 2026-12-05 20:27~20:34 | `./gradlew :app:build --console=plain` (Commit 직전, clean 없음) | 성공(exit 0, 7m 16s). app 415 통과, 실패·오류·건너뜀 0 | 모듈 test는 증분(broadcast는 20:04 결과 재사용) |
| 2026-12-05 20:57 | (PR #82 CodeRabbit R2) `./gradlew :modules:broadcast:test --tests '*domain.BroadcastTest'` (S3 RED) | 실패(의도). 38건 중 2건: `interruptBeforeLastReconnectIsInvalidAndKeepsState`·`endBeforeLastReconnectIsInvalidAndKeepsState`(예외 없이 통과) | 재연결 시각 같음 허용·변화 없는 결과(STALE_IGNORED·ALREADY_APPLIED) 유지 2건은 통과 |
| 2026-12-05 20:58 | `Broadcast` 중단·종료에 마지막 LIVE 전이 시각 검사 뒤 `./gradlew :modules:broadcast:test` (GREEN) | 성공(exit 0). broadcast 191 통과, 실패·오류·건너뜀 0 | 어댑터 테스트의 트랜잭션 밖 중단·종료도 통과(지연 로딩 문제 없음) |
| 2026-12-05 21:01~21:02 | (PR #82 CodeRabbit 1차 반영) `./gradlew :modules:broadcast:test :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.architecture.ModuleBoundaryTest' --tests 'com.yhs.livestreaming.LiveStreamingApplicationTests' --rerun --console=plain` (S5, clean 없음) | 성공(exit 0, 1m 7s). broadcast 191, app 113 통과, 실패·오류·건너뜀 0 | 문서 변경(policy·streaming·PROGRESS)은 테스트 대상 아님 |
| 2026-12-05 21:02~21:09 | `./gradlew :app:build --console=plain` (Commit 직전, clean 없음) | 성공(exit 0, 7m 26s). app 415 통과, 실패·오류·건너뜀 0 | |
| 2026-12-05 21:26 | (PR #82 CodeRabbit 2차 재현) `./gradlew :app:test --tests '*BroadcastLifecycleConcurrencyIntegrationTest'` | 실패(재현). 18건 중 2건: `endLosingToReconnectCommittedAfterItsClockReadIsConflict`(`IllegalArgumentException: now must not be before last LIVE transition`), `sameNewSessionReconnectReadingHistoryAfterWinnerCommitIsConflict`(expected CONFLICT, was REJECTED) | 테스트 Clock(`@TestBean`)으로 시각 읽기 직후 정지, 기존 `race`(조회 직후 정지) 사용 |
| 2026-12-05 21:33~21:35 | 포트 시그니처 뼈대(기존 조회 위임)로 `:modules:broadcast:test --tests '*BroadcastRepositoryAdapterTest' --tests '*BroadcastLifecycleServiceTest'`·`:app:test --tests '*BroadcastLifecycleConcurrencyIntegrationTest'` (S3 RED) | 실패(의도). 어댑터 단일 SQL 1건(SELECT 2문장), 경쟁 재현 2건과 `race` 대상 변경 6건(서비스가 새 조회를 아직 안 씀) | 첫 실행은 서비스 테스트 대역 미구현 컴파일 오류 → 대역에 위임 메서드 추가. READY 조회 테스트는 뼈대에서도 통과(회귀 방지용) |
| 2026-12-05 21:37 | fetch join 조회·세 명령 적용 뒤 `./gradlew :modules:broadcast:test :app:test --tests '*BroadcastLifecycleConcurrencyIntegrationTest'` (GREEN) | 성공(exit 0). broadcast 193, Concurrency 18 통과 | |
| 2026-12-05 21:38~21:40 | `./gradlew :modules:broadcast:test :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.architecture.ModuleBoundaryTest' --tests 'com.yhs.livestreaming.LiveStreamingApplicationTests' --rerun --console=plain` (S5, clean 없음) | 성공(exit 0, 1m 31s). broadcast 193, app 115 통과, 실패·오류·건너뜀 0 | |
| 2026-12-05 21:41~21:47 | `./gradlew :app:build --console=plain` (Commit 직전, clean 없음) | 성공(exit 0, 6m 27s). app 417 통과, 실패·오류·건너뜀 0 | PR #82 CodeRabbit 2차 반영 |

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
