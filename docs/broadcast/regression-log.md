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
| 2026-12-05 약 22:50 | (#86 BC-W10) `.\gradlew.bat :modules:broadcast:compileTestJava` (S3 RED, 운영 코드 없음) | 실패(의도). 컴파일 오류 `cannot find symbol` `BroadcastAutoEndService`·`ExpiryTarget`·`ReconcileTarget` 등 | app 통합 테스트는 모듈 컴파일 실패로 컴파일 단계까지 가지 않음(app RED는 단언 실패로 확인하지 않음) |
| 2026-12-05 약 22:55 | 컴파일용 빈 골격(빈 결과·no-op)으로 `.\gradlew.bat :modules:broadcast:test --tests` 새·변경 테스트 8개 클래스 (S3 RED) | 실패(의도). 출력 상위 60줄에서 34건 이상 단언 실패(전체 수는 미확인): 추적기·자동 종료·대사 서비스·`expireIfDue`·스케줄러·실행기·어댑터·인덱스 계획 | `BroadcastIndexPlanTest`는 먼저 `List.getLast` 컴파일 오류 → 인덱스 접근으로 고친 뒤 실행 |
| 2026-12-05 약 23:05 | 구현 뒤 같은 명령 (GREEN 1차) | 실패 1건: `generatedExpiryQueryWithExclusionsCanUseDeadlineIndex`(`bind message supplies 0 parameters` — `EXPLAIN (GENERIC_PLAN)`을 JDBC 확장 프로토콜로 보내 자리표시자 바인딩 요구) | 테스트를 생성 SQL에 같은 값을 바인딩한 `EXPLAIN`으로 바꿈(운영 코드 변경 없음) |
| 2026-12-05 약 23:08 | `.\gradlew.bat :modules:broadcast:test` (GREEN) | 성공(exit 0) | |
| 2026-12-05 약 23:10 | `.\gradlew.bat :app:test --tests "*Broadcast*"` | 성공(exit 0). AutoEnd 3, Reconciliation 4, Concurrency 19, Lifecycle 13 포함 broadcast·manage 전부 통과, 실패 0 | |
| 2026-12-05 23:14~23:16 | `.\gradlew.bat :modules:broadcast:test :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.architecture.ModuleBoundaryTest' --tests 'com.yhs.livestreaming.LiveStreamingApplicationTests' --rerun --console=plain` (S5, clean 없음) | 성공(exit 0, 1m 41s). broadcast 233, app 123 통과, 실패·오류·건너뜀 0 | 문서(module As-Is) 변경은 테스트 대상 아님. `:app:build`는 Commit 직전 |
| 2026-12-05 약 23:22 | (#86 S6 반영) `.\gradlew.bat :modules:broadcast:test --tests '*BroadcastReconciliationServiceTest'` (RED) | 실패(의도). `nullLookupResultCountsAsFailureWithoutStoppingOthers` NPE: 포트 null 결과가 단계 전체를 멈춤 | 대사에서 null 결과를 그 방송의 실패로 처리 |
| 2026-12-05 23:27~23:29 | S6 반영(null 결과 실패 처리, `expireIfDue` `NEVER`, 실패 기록기 제네릭, 대사 통합 테스트 공허한 단언 제거·시각 상한, 만료가 지는 방향 경쟁 테스트) 뒤 같은 S5 명령(`--rerun`) | 성공(exit 0, 2m 4s). broadcast 234, app 124 통과(Concurrency 20), 실패·오류·건너뜀 0 | 추가한 경쟁 테스트 `expiryLosingToReconnectThatReadItsClockBeforeDeadlineChangesNothing`은 기존 `@Version` 동작을 지키는 회귀 테스트라 RED 없이 처음부터 통과 |
| 2026-12-05 약 23:38 | (#86 S6 보완) 새 테스트 `failedSnapshotLeavesRunUninitializedAndNextStepRetries`·`expiryIsRefusedInsideCallerTransactionThroughRealProxy`·`BroadcastMaintenanceIsolationIntegrationTest` 실행 | 성공(exit 0). 기존 동작을 지키는 테스트라 처음부터 통과(RED 없음) | 아래 변이 확인으로 결함 검출 확인 |
| 2026-12-05 약 23:39~23:41 | 변이 확인: `expireIfDue`의 `NEVER` 제거, 대상 조회 전 초기화 표시, 기동 이벤트 스레드에서 단계 실행 뒤 `.\gradlew.bat :modules:broadcast:test --tests '*BroadcastReconciliationServiceTest' :app:test --tests '*BroadcastAutoEndIntegrationTest' --tests '*BroadcastMaintenanceIsolationIntegrationTest' --continue` → 원복(스크래치패드 백업, 해시 일치 d8fc5534·bb07e192·54f2340c) | 변이: 실패(의도) 3건. 각 210행 단언, 행 변경(바깥 트랜잭션에 합류해 커밋), 포트 호출 스레드 `Test worker` | 원복 뒤 결과는 아래 S5 |
| 2026-12-05 23:41~23:44 | 같은 S5 명령(`--rerun`) | 성공(exit 0, 2m 34s). broadcast 235, app 126 통과, 실패·오류·건너뜀 0 | BC-D064 (1) 문구·BC-T069·module As-Is 반영 뒤 |
| 2026-12-06 15:13~15:15 | 같은 S5 명령(`--rerun`, S6 반영 뒤 S5 Skill 재호출) | 성공(exit 0, 1m 54s). broadcast 235, app 126 통과, 실패·오류·건너뜀 0 | 코드 변경 없음(23:41 결과와 같은 코드) |
| 2026-12-06 15:15~15:22 | `.\gradlew.bat :app:build --console=plain` (Commit 직전, clean 없음) | 성공(exit 0, 7m 21s). app 428 통과, 실패·오류·건너뜀 0 | 모듈 test는 증분 |
| 2026-12-06 약 15:45 | (#86 CodeRabbit R4·R5 사전 확인) `.\gradlew.bat -q :app:dependencyInsight --dependency org.postgresql:postgresql --configuration runtimeClasspath` | 확인. `org.postgresql:postgresql:42.7.14 (by constraint)`(Spring Boot BOM). 바인드 파라미터 상한은 드라이버 버전에 따르므로 문서에 특정 수치를 단정하지 않음 | 명령 종료 코드 255는 PowerShell 출력 자르기(`Select-Object -First`) 때문 |
| 2026-12-06 약 15:52 | (#86 CodeRabbit R4·R5) `.\gradlew.bat :modules:broadcast:compileTestJava` (RED, 운영 코드 변경 전) | 실패(의도). `FakeRepository ... does not override abstract method findExpiredInterrupted(Instant,Collection<ExpiryTarget>,int)`, `ExpiryTarget cannot be converted to Collection<ExpiryTarget>` | 새 keyset 시그니처를 쓰는 테스트 먼저 |
| 2026-12-06 약 15:56 | `.\gradlew.bat :modules:broadcast:test --tests '*BroadcastAutoEndServiceTest' --tests '*BroadcastRepositoryAdapterTest' --tests '*BroadcastIndexPlanTest' --tests '*BroadcastReconciliationRunnerTest' --rerun` (keyset 구현, 분할 조회 전) | 실패 2(40건 중). `idLookupsAreSplitIntoChunksOfAtMostOneThousandIds` 478행 바인드 수 단언(의도한 RED), `optimisticLockConflictIsNotCountedAsFailure` 121행(테스트 오류: 트랜잭션 대역이 조회 전에 예외 → 읽은 행 단언으로 수정) | |
| 2026-12-06 약 15:58 | 같은 명령(분할 조회 반영 뒤) | 성공(exit 0) | |
| 2026-12-06 약 15:59 | 변이 확인: Runner `scheduled.cancel(false)` 제거 + 서비스 페이지마다 `Instant.now(clock)` | 실패(의도) 2: `exceptionInStepDoesNotStopLaterStepsAndFinishedRunStops`(121행), `oneCycleUsesTheSameQueryTimeForEveryPage`. 원복 뒤 SHA-1 일치 | CodeRabbit R3·R4 |
| 2026-12-06 약 16:00 | 변이 확인: 제외 대상 건너뛰기 제거 | 실패(의도) 4: `fullyExcludedFirstPageIsSkippedAndNextPageIsProcessed`·`sameDeadlinePagesFollowIdOrderWithoutGapOrDuplicate` 등. 원복 뒤 SHA-1 일치 | CodeRabbit R4 |
| 2026-12-06 16:02~16:05 | S5 명령(`--rerun`, CodeRabbit R1~R5 반영 뒤 S5 Skill 호출) | 성공(exit 0, 3m 19s). broadcast 240, app 125 통과, 실패·오류·건너뜀 0 | 대사 기동 검증 1건을 격리 테스트로 옮겨 app 1건 감소 |
| 2026-12-06 16:12~16:15 | 같은 S5 명령(`--rerun`, S6 지적 반영 뒤 S5 Skill 재호출) | 성공(exit 0, 3m 22s). broadcast 240, app 125 통과, 실패·오류·건너뜀 0 | S6 반영: 매핑 정리·상수 주석·테스트 import, BC-D067 문서 |
| 2026-12-06 16:21~16:28 | `.\gradlew.bat :app:build --console=plain` (Commit 직전, clean 없음) | 성공. app 427 통과, 실패·오류·건너뜀 0(테스트 결과 XML). 출력 필터(`Select-Object -First`)로 종료 코드가 -1로 표시돼, 16:29:55 같은 명령을 로그 파일로 다시 실행: 모든 작업 `UP-TO-DATE`, `BUILD SUCCESSFUL in 3s`, exit 0 | 대사 기동 검증 1건 이동으로 app 1건 감소 |
| 2026-12-06 15:48 | (BC-W12 #90, S3 RED) `./gradlew :modules:member:test --tests '*MemberStatusLockPersistenceTest'` | 실패(의도). 컴파일 오류: `MemberStatusLockApi`·`MemberStatusLockService` 없음 | member 기록과 같음 |
| 2026-12-06 15:5x | (RED) `:modules:broadcast:test --tests '*BroadcastServiceCreateTest'` | 실패(의도). 컴파일 오류: `BroadcastService` 생성자에 `MemberStatusLockApi` 없음 | |
| 2026-12-06 15:5x | `BroadcastService.create` 잠금 판정 뒤 같은 명령 (GREEN) | 성공 7건 | BC-T070·T073 판정 |
| 2026-12-06 16:0x | (RED) `:app:test --tests '*BroadcastOpenApiIntegrationTest'` 외 3개 클래스 | 실패(의도) 1건: 생성 403 설명에 `AUTH_ACCESS_DENIED` 없음. 나머지 39건 통과(경쟁·REST·JSP 테스트는 구현 뒤 작성) | Spec 보완 뒤 7건 통과 |
| 2026-12-06 16:0x | 변이 확인 2건(커밋 안 함, 원복 해시 일치): ① 공유 잠금 → `isActive` 일반 조회 ② 비활성 거부 제거 | ① `BroadcastMemberStatusRaceIntegrationTest` 5건 모두 실패 ② BC-T070 REST 3건·JSP 1건 실패 | 테스트 검출력 확인 |
| 2026-12-06 16:1x | `./gradlew :modules:member:test :modules:broadcast:test` (증분) | 성공(exit 0). member 540·broadcast 200 통과, 실패·오류·건너뜀 0 | |
| 2026-12-06 16:1x | `./gradlew :app:test --tests 'com.yhs.livestreaming.broadcast.*' --tests 'com.yhs.livestreaming.manage.*' --tests 'com.yhs.livestreaming.architecture.*' --tests 'com.yhs.livestreaming.openapi.*' --tests '*WithdrawalApiIntegrationTest' --tests '*AdminMemberApiIntegrationTest' --tests '*MemberOpenApiIntegrationTest'` | 성공(exit 0). 22개 클래스 237건 통과, 실패·오류·건너뜀 0 | BC-T070~T074, `ModuleBoundaryTest` 포함. `:app:build` 미실행(Commit 직전) |
| 2026-12-06 16:14~16:20 | (S5) 결과 폴더를 지운 뒤 `./gradlew :modules:member:test :modules:broadcast:test :app:test --rerun --tests …`(위 app 범위와 같음) | 성공(exit 0). member 540·broadcast 200·app 22개 클래스 237건 통과, 실패·오류·건너뜀 0 | 문서 반영 뒤 재검증 |
| 2026-12-06 18:0x | (S6 R4·R7) `./gradlew :modules:broadcast:test :app:test --tests '*ManageBroadcastRenderingIntegrationTest' --tests '*BroadcastMemberStatusRaceIntegrationTest' --tests '*BroadcastApiIntegrationTest'` | 성공(exit 0). broadcast 200, app Manage 13(관리 화면 3상태·409 HTML 포함)·Race 5(MB-T135 실제 탈퇴 잠금 중 `isActive` 포함)·Api 18 | 생성 409 문구·소유자 없음 메시지 단일화(R2·R3) 포함 |
| 2026-12-06 18:1x | 변이 확인(커밋 안 함, 원복 해시 일치): 비활성 거부 제거 뒤 `:app:test --tests '*ManageBroadcastRenderingIntegrationTest'` | 실패 3건(관리 화면 PENDING·DISABLED·WITHDRAWN, expected 403 but was 303) | R4 검출력 |
| 2026-12-06 18:3x | (S6 Q2=a, S3 red) 55P03 판별을 항상 409로 바꾼 변이에서 `:modules:broadcast:test --tests '*BroadcastServiceCreateTest'` | 실패(의도) 4건: 40P01·40001·원인 없음·SQLState 없음이 409로 바뀜 | 원복 해시 일치 |
| 2026-12-06 18:3x | 원복 뒤 `./gradlew :modules:broadcast:test` (green) | 성공(exit 0). broadcast 204 통과(`BroadcastServiceCreateTest` 11) | `CannotAcquireLockException` 중 가장 깊은 원인 SQLState 55P03만 409 |
| 2026-12-06 18:51~18:57 | (S5) 결과 폴더를 지운 뒤 `./gradlew :modules:member:test :modules:broadcast:test :app:test --rerun --tests …`(16:1x app 범위와 같음) | 성공(exit 0). member 540·broadcast 204·app 22개 클래스 240건 통과, 실패·오류·건너뜀 0 | S6 반영 뒤 재검증. `:app:build` 미실행(Commit 직전) |
| 2026-12-06 19:16~19:23 | `./gradlew :app:build --console=plain` (Commit 직전, clean 없음) | 성공(exit 0, 7m 23s). app 40개 클래스 429건 통과, 실패·오류·건너뜀 0 | 모듈 test는 증분(18:51 S5 결과 재사용). origin/main 05f19e7(#89) 미반영 상태 |
| 2026-12-06 19:33~19:35 | (#90 ⑤, main 05f19e7(#89) 병합 726fe00 뒤) 결과 폴더를 지운 뒤 `./gradlew :modules:member:test :modules:broadcast:test :app:test --tests …`(16:1x app 범위와 같음) | 실패(exit 1, 테스트 컴파일). `BroadcastServiceCreateTest.FakeRepository`가 #89에서 `BroadcastRepository`에 더한 `findExpiredInterrupted`·`findInterruptedAmong`·`findLiveTargets`·`findLiveAmong` 미구현. member 540 통과, broadcast·app 미실행 | 텍스트 충돌 없는 병합 불일치. 운영 코드 영향 없음 |
| 2026-12-06 19:38~19:44 | 대역에 4개 메서드(`UnsupportedOperationException`) 추가 뒤 같은 명령 | 성공(exit 0). member 540·broadcast 204+#89 47 = 251·app 25개 클래스 250건 통과, 실패·오류·건너뜀 0 | |
| 2026-12-06 19:44~19:52 | `./gradlew :app:build --console=plain` (병합 뒤 Commit 직전, clean 없음) | 성공(exit 0, 8m 1s). app 43개 클래스 439건 통과, 실패·오류·건너뜀 0 | 모듈 test는 19:38 결과 재사용 |
| 2026-12-06 20:30~20:31 | (#90 CodeRabbit 1차 R1·R2) `./gradlew :modules:member:test --tests '*MemberStatusLockPersistenceTest' :app:test --tests '*BroadcastMemberStatusRaceIntegrationTest' --tests '*BroadcastCreateLockTimeoutIntegrationTest'` | 성공(exit 0). member 6·경쟁 4(테스트 전용 `lock-timeout` 30s)·대기 초과 1(500ms, 클래스 분리) 통과 | R1: 상한이 서비스 생성 때 고정돼 테스트별 설정 불가 → BC-T073만 분리 |
| 2026-12-06 20:31~20:32 | 변이 확인(커밋 안 함, 원복 해시 일치): `MemberStatusLockStoreAdapter`의 `lock_timeout` 설정 제거 뒤 `:modules:member:test --tests '*MemberStatusLockPersistenceTest'` | 기대대로 실패(exit 1). 실패 테스트가 멈추지 않고 10.6s에 시간 제한(`TimeoutException`)으로 실패 | R2 제한 시간 확인 |
| 2026-12-06 20:33~20:39 | (S5) 결과 폴더를 지운 뒤 19:38 행과 같은 명령 | 성공(exit 0). member 540·broadcast 251·app 26개 클래스 250건 통과, 실패·오류·건너뜀 0 | 클래스 분리로 app 클래스 +1, 건수 같음 |
| 2026-12-06 20:40~20:49 | `./gradlew :app:build --console=plain` (Commit 직전, clean 없음) | 성공(exit 0, 9m 8s). app 44개 클래스 439건 통과, 실패·오류·건너뜀 0 | |
| 2026-12-06 21:01~21:08 | (#90, main 9e03f2d(#93 BC-W14) 병합 2ad7c6a 뒤) 결과 폴더를 지운 뒤 19:38 행과 같은 명령(`manage.*` 포함) | 성공(exit 0). member 540·broadcast 251·app 26개 클래스 252건 통과(#93 BC-T075 2건 포함, `ManageRenderingIntegrationTest` 11), 실패·오류·건너뜀 0 | 문서 충돌 4개 해결(양쪽 보존), BC-T 표 67행 확인 |
| 2026-12-06 21:08~21:15 | `./gradlew :app:build --console=plain` (병합 뒤 Commit 직전, clean 없음) | 성공(exit 0, 7m 29s). app 44개 클래스 441건 통과, 실패·오류·건너뜀 0 | 모듈 test는 21:01 결과 재사용 |
| 2026-12-06 19:22 | (#91 BC-W14) `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.manage.ManageRenderingIntegrationTest" --console=plain` (RED, `.jspf` 수정 전) | 실패(의도, exit 1). 11건 중 2 실패: `manageHomeLayoutKoreanIsUtf8Encoded`·`managePathErrorPageLayoutKoreanIsUtf8Encoded`, 나머지 9 통과 | BC-T075. 원인 단언 실패 `to contain ">YHS Live 관리<"`: 실제 응답 바이트(UTF-8 디코딩)에서 조각 Header·title 접미사가 `YHS Live ê´ë¦¬` 등 이중 인코딩, 본문 JSP의 title 값(`관리 화면`·`페이지를 찾을 수 없습니다`)은 정상. Docker·컨텍스트 오류 없음 |
| 2026-12-06 19:23 | 같은 명령(GREEN, `.jspf` 3개 `pageEncoding="UTF-8"` 선언 뒤) | 성공(exit 0). 11건 통과, 실패·오류·건너뜀 0 | BC-T075, BC-D070 |
| 2026-12-06 19:25~19:26 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.manage.*" --console=plain` (S5 회귀, clean 없음) | 성공(exit 0, 1m 8s). manage 8개 클래스 81건 통과(EditRendering 7·EditSecurity 15·BroadcastRendering 9·BroadcastSecurity 13·ErrorDispatch 7·Rendering 11·Security 16·SessionStoreUnavailable 3), 실패·오류·건너뜀 0(테스트 결과 XML) | BC-T075와 기존 JSP 렌더링·오류 응답(BC-D036·BC-T049)·보안·CSRF 회귀 |
| 2026-12-06 19:41~19:50 | `.\gradlew.bat :app:build --console=plain` (#91 Commit 직전, clean 없음) | 성공(exit 0, 8m 44s). app 429건 통과, 실패·오류·건너뜀 0(테스트 결과 XML 42개, 모두 이번 실행 구간). `:app:bootWar`·`:app:war` 실행(UP-TO-DATE 아님), `compileJava`·`compileTestJava`는 UP-TO-DATE | 이번 build 산출물 확인: `build/libs/yhs-live-streaming-backend-0.0.1-SNAPSHOT.war`(실행 WAR, 19:41:49)·`-plain.war`(19:41:53) 생성, 두 WAR 안 `WEB-INF/views/manage/` `.jspf` 3개 모두 `pageEncoding="UTF-8"` 포함(unzip 확인) |
| 2026-12-06 22:28~22:29 | (#95 BC-W11) `./gradlew :app:test --tests "...BroadcastLifecycleConcurrencyIntegrationTest" --tests "...ModuleBoundaryTest" --tests "...BroadcastOpenApiIntegrationTest"` (첫 실행, 검증 전용 작업) | 44건 중 1 실패 | BC-T076 3건·ModuleBoundaryTest 새 규칙과 fixture 음성 검증 통과. 실패 1건은 OpenAPI 새 테스트의 기대 오류(생성 201에 본문이 없다고 가정, 실제 `BroadcastResponse` 본문, BC-D025와 일치) → 테스트 기대 수정. 운영 코드·Spec 결함 아님 |
| 2026-12-06 22:30 | 같은 명령 중 `BroadcastOpenApiIntegrationTest` | 성공(exit 0). 8건 통과 | BC-T031·T032(Endpoint별 응답 집합 정확 일치). 관찰: 생성 201 본문의 Spec 미디어 유형은 springdoc 추론값 `*/*`(실제 응답은 JSON). 계약 단언에서는 미디어 유형을 보지 않음, 별도 보고 |
| 2026-12-06 22:31 | `--tests "...BroadcastLifecycleConcurrencyIntegrationTest.reconnectBeatsExpiryAndEndThenARetriedEndIsTheNextTransition"` (S3 검출력, 임시 결함 주입) | 1건 실패(의도): `[경합 구간에서 읽은 version] expected: 2L but was: 3L` | 종료 직전 제목 수정을 커밋해 종료가 경합 스냅샷이 아닌 다음 version을 읽게 함 → 참여 확인 단언이 검출. 주입 코드는 원본으로 되돌림(해시 일치 확인). ArchUnit 음성 검증은 `ruleCatchesBroadcastEntryChangingStateOrUsingTheRepository`(상태 변경 호출·저장소 의존 fixture 검출, 허용 fixture 통과) |
| 2026-12-06 22:33~22:36 | `./gradlew :app:test --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.manage.*" --tests "com.yhs.livestreaming.architecture.*"` (S5 회귀, clean 없음) | 성공(exit 0, 3m 15s). 221건 통과, 실패·오류·건너뜀 0 | BC-T076·T031~T033 포함. 운영 코드 변경 없음(`git diff` src/main 0건)이라 `:modules:broadcast:test`는 실행하지 않음 |
| 2026-12-06 22:43 | `./gradlew :app:test --tests "...BroadcastLifecycleConcurrencyIntegrationTest" --tests "...ModuleBoundaryTest"` (S6 반영 뒤 S5 재검증) | 성공(exit 0). 23건·13건 통과, 실패·오류 0 | 이름·주석·fixture 운영 제외 확인·필드 위치만 바뀜(판정 로직 무변경). 다른 클래스는 22:33 회귀 결과 유지 |
| 2026-12-06 22:46~22:47 | `./gradlew :app:test --tests "...BroadcastApiIntegrationTest.createReturnsLocationOfNewBroadcast" --tests "...BroadcastOpenApiIntegrationTest"` (Spec 201 `application/json` 명시 뒤, S6 Q2=b) | 성공(exit 0) | OpenAPI 8건(201 content 키 = `application/json`, 스키마 `BroadcastResponse`) 통과. 실제 생성 응답 Content-Type `application/json`은 임시 단언으로 확인한 뒤 그 단언을 원본으로 되돌림(파일 변경 없음 확인) |
| 2026-12-06 22:55~23:03 | `./gradlew :app:build --console=plain` (#95 Commit 직전, clean 없음) | 성공(exit 0, 7m 37s). app 447건 통과, 실패·오류·건너뜀 0(테스트 결과 XML 44개, 모두 이번 실행 구간) | `:app:bootWar`·`:app:war` 실행(실행 WAR 22:55:26·plain WAR 22:55:28). S7은 사용자 생략 예외(PASS 아님) |
| 2026-12-06 23:42 | `./gradlew :app:test --tests "...BroadcastLifecycleConcurrencyIntegrationTest"` (CodeRabbit 1차 R1 반영 뒤) | 성공(exit 0). 23건 통과 | BC-T076 ① 마지막 자동 종료 주기에서 실패 추적 기록 재확인(`findInterruptedAmong`) 호출 없음 단언 추가. 만료 결과는 반환값이 아니라 효과(시도·롤백 + 실패 기록 없음)로 판정 |
| 2026-12-06 23:43 | 같은 명령, 임시 변이: 만료 스레드의 BEFORE_COMMIT에서 `IllegalStateException` | 의도대로 실패(exit 1). 23건 중 1건 실패(①만, 새 단언 `NeverWantedButInvoked` 564행). ①의 기존 단언(시도 기록·상태·이벤트·재호출)은 모두 통과, 나머지 22건 통과 | 실패 로그 `방송 자동 종료 실패: broadcastId=..., error=IllegalStateException` 1건. 다른 테스트 통과로 실패 추적 기록이 테스트 사이에 남지 않음 확인(경합 주기 첫머리 정리). 원복 뒤 해시 일치(6082ff71) |
| 2026-12-06 23:44 | 같은 명령(원복 뒤 S5 재검증) | 성공(exit 0). 23건 통과 | `git diff --check` 이상 없음, CRLF 유지. R2는 test-spec 문서 정정만(BC-D042 (3) 검증 순서 차이) |
| 2026-12-06 23:45~23:52 | `./gradlew :app:build --console=plain` (CodeRabbit 1차 반영, Commit 직전, clean 없음) | 성공(exit 0, 7m 32s). app 447건 통과, 실패·오류·건너뜀 0(결과 XML 모두 이번 실행 구간) | 운영 코드 변경이 없어 `:app:bootWar`·`:app:war`는 UP-TO-DATE(WAR 22:55 산출물 유지) |
| 2026-12-10 (#105, ④ 뒤) | (Streaming ST-W09) `./gradlew :modules:broadcast:test --tests '*BroadcastLifecycleServiceTest' --tests '*BroadcastRepositoryAdapterTest'` (RED) → `:modules:broadcast:test` → `:app:test --tests '*BroadcastLifecycleIntegrationTest'` | RED 기대한 실패(5필드·경로 조회 미구현) → 성공. 2026-12-10 22:23~22:27 S5 재실행: broadcast 23클래스 255건, app 관련 28클래스 243건, 실패·오류·건너뜀 0 | BC-T064(5필드)·BC-T077(송출 경로 조회), [BC-D073](decisions.md#1-확정-결정). 명령별 상세는 [streaming regression-log](../streaming/regression-log.md) #105 행 |
| 2026-12-11 (#115, ④ 뒤) | (Streaming ST-FE-02) `.\gradlew.bat :app:test --tests '*ManageBroadcastRenderingIntegrationTest'` (RED → GREEN) | 14건 중 1 실패(의도, 링크 없음) → 14건 통과 | BC-T048, BC-D074 |
| 2026-12-11 (#115, Commit 직전) | `.\gradlew.bat :app:build`(clean 없음) | 성공(exit 0). app 552건 통과, 실패·오류·건너뜀 0 | |
| — | 외부 Tomcat 11 plain WAR 실제 배포·렌더링 검증 (#91 BC-T075) | 미실행 | 1라운드 Q5=a. 근거: JSP 명세상 page encoding은 지시자가 있는 파일 단위로 적용되어 실행 환경(내장·외부 Tomcat)과 무관하다. 위 행은 패키징 검증이며 외부 Tomcat 실행 결과가 아니다 |
| 2026-12-12 (#126, ④ 뒤) | (Streaming ST-FE-05) `.\gradlew.bat :app:test --tests '*ManageBroadcastRenderingIntegrationTest'` (RED → GREEN) | 14건 중 1 실패(의도, INTERRUPTED 링크 없음) → 14건 통과. S6 리뷰 반영(주석) 뒤 `--rerun` 14건 통과 | BC-T048, BC-D076 |
| 2026-12-27 15:08 (#276, ④ 뒤) | (Recording RC-BE-02) `./gradlew :modules:broadcast:test --tests '*BroadcastInfo*'` (RED, 빈 결과 골격) → 구현 뒤 GREEN | 28건 중 26 실패(의도) → 28건 통과 | BC-T082·T083. RED에서 통과한 2건은 결과가 비어 있어야 하는 경우 |
| 2026-12-27 (#276) | `--tests '*BroadcastStartedOrderPlanTest'` (인덱스 측정) → `--tests '*BroadcastStartedOrderIndexTest'` (마이그레이션 없음 RED → 추가 뒤 GREEN) | 측정 1건 통과(3장), 회귀 3건 실패(의도, Sort 있음) → 3건 통과 | BC-T084. 회귀에서 실제로 선택된 계획은 최초·중간 custom, 후반 generic이고 custom·generic 모두 Sort 없음 |
| 2026-12-27 (#276) | `--tests '*BroadcastInfoRepositoryAdapterTest'`, 임시 변이 5종(하나씩, 확인 뒤 복원) | 모두 의도대로 실패: 상한 절삭 제거 3건, 커서 절삭 제거 3건, 상한 포함(`<=`) 6건, 같은 시각 ID 비교 제거 8건, ID 순 정렬 1건 | 500·600·999ns는 드라이버 반올림으로 경계가 1마이크로초 밀려 잡힌다 |
| 2026-12-27 15:15 (#276) | `:modules:broadcast:test` → `:app:test --tests '*ModuleBoundaryTest'` | broadcast 295건 통과. 경계 28건 중 1 실패 → 포트 목록에 `BroadcastInfoRepository` 등록 뒤 28건 통과 | 실패는 DB 저장소 포트 이름을 고정한 검사(`persistencePortPredicateFindsExactlyTheDatabasePorts`)이고 경계 위반이 아니다 |
| 2026-12-27 15:22 (#276, S6 반영) | `--tests '*BroadcastInfoRepositoryAdapterTest'`, 임시 변이(같은 시각 조건 없이 ID만 비교) | 보강 전 18건 통과(변이를 못 잡음) → 이어 읽기 단언 추가 뒤 1건 실패(의도) → 복원 뒤 18건 통과 | 먼저 만들고 늦게 시작한 방송을 한 건씩 이어 읽는 단언이 없었다(BC-T083) |
| 2026-12-27 15:23 (#276, S6 반영 뒤 S5) | `:modules:broadcast:test --rerun` → `:app:test --tests '*ModuleBoundaryTest' --rerun` | 성공(exit 0). broadcast 295건, 경계 28건 통과 | 측정 테스트는 마이그레이션의 인덱스 정의를 읽어 쓰도록 바꿈 |
| 2026-12-27 15:24~15:45 (#276, Commit 직전) | `./gradlew :app:build`(clean 없음) | 성공(exit 0, 21m 37s). app 1693건 통과, 실패·오류·건너뜀 0(결과 XML 160개, 모두 이번 실행 구간) | `:app:bootWar`·`:app:war` 실행. 새 마이그레이션을 포함해 기동 |
| 2026-12-27 16:15~16:18 (#276, CodeRabbit 대응) | `:modules:broadcast:test --tests '*MigrationTimeoutTest'` (상한 없음 RED → 추가 뒤 GREEN), 임시 변이 3종(확인 뒤 복원) | RED: 2건 중 1 실패(상한이 없어 60초 안전장치에 걸림). GREEN: 2건 통과. 변이는 모두 실패: `SET LOCAL`→`SET`, Flyway `group=true`는 같은 세션(PID 같음)의 다음 마이그레이션에 3s·10s가 남음. `lock_timeout` 제거는 55P03 대신 57014 | BC-T085. 57014로 `statement_timeout`도 Flyway 안에서 동작함을 확인 |
| 2026-12-27 16:21~16:23 (#276, S6 반영 뒤 최종 파일) | `:modules:broadcast:test --rerun` → `:app:test --tests '*ModuleBoundaryTest' --rerun` | 성공(exit 0). broadcast 297건(BC-T085 2건 포함), 경계 28건 통과 | 변이 복원과 리뷰 반영 뒤 재실행 |
| 2026-12-27 16:23~16:43 (#276, 2차 Commit 직전) | `./gradlew :app:build`(clean 없음) | 성공(exit 0, 19m 38s). app 1693건 통과, 실패·오류 0, 건너뜀 0(결과 XML 160개) | 대기 상한을 더한 마이그레이션으로 기동 |
| 2026-12-31 (#301, ④ 뒤) | (Recording RC-FE-03) `./gradlew :app:test --tests '*ManageBroadcastRenderingIntegrationTest'` (RED → GREEN) | 19건 중 1 실패(의도, ENDED의 녹화 관리 링크 없음) → 19건 통과. main be684b9a와 합친 뒤 `--rerun` 19건 통과 | BC-T048, BC-D086 |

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

## 3. 시작한 방송 조회 인덱스 측정 (BC-T084, BC-D083)

2026-12-27, `BroadcastStartedOrderPlanTest`, Testcontainers `postgres:17-alpine`, 로컬 PC. 시간은 장비마다 다르며 합격 기준이 아니다.

- 데이터: RF-04 분포 5만 건(LIVE 10000, INTERRUPTED 1000, READY 1000, ENDED 38000, READY·ENDED의 5%는 논리 삭제), 조회 대상 47100건. 시작 시각은 번호와 섞음.
- SQL: Repository가 만든 SQL을 `StatementInspector`로 모아 `EXPLAIN (ANALYZE, BUFFERS)`만 붙임. 개수 100, 상한 2027-01-01T00:00:00Z 고정.
  커서는 최초 `(EPOCH, 0)`, 중간은 23550번째 행, 후반은 44745번째 행.
- 순서: 인덱스 없음 → 있음 → 없음. 변형마다 `VACUUM (ANALYZE)`, 커서마다 워밍업 3회를 버리고 5회 측정. 세 변형의 조회 결과가 같음을 단언.

| 커서 | 없음 1 중앙값(개별) ms | 있음 중앙값(개별) ms | 없음 2 중앙값(개별) ms | 시간 감소(없음 2 대비) | Buffers 없음 → 있음 |
| --- | --- | --- | --- | --- | --- |
| 최초 | 14.085 (14.148, 14.085, 13.407, 14.190, 13.442) | 0.238 (0.236, 0.260, 0.269, 0.238, 0.217) | 13.255 (13.697, 13.010, 13.233, 15.433, 13.255) | 98.2% | 1007 → 102 (89.9%) |
| 중간 50% | 11.443 (9.684, 10.313, 14.296, 12.048, 11.443) | 0.331 (0.636, 0.331, 0.396, 0.243, 0.222) | 9.280 (9.211, 9.280, 9.506, 9.377, 9.173) | 96.4% | 1007 → 103 (89.8%) |
| 후반 95% | 5.994 (5.436, 5.536, 7.883, 5.994, 7.483) | 0.276 (0.213, 0.276, 0.237, 0.534, 0.502) | 4.645 (4.891, 4.685, 4.589, 4.527, 4.645) | 94.1% | 1007 → 103 (89.8%) |

| 실행 계획 | 인덱스 없음 | 인덱스 있음 |
| --- | --- | --- |
| 읽는 방법 | Seq Scan(5만 행 전부) | Index Scan `ix_broadcasts_started_order`(커서 위치부터) |
| Index Cond | 없음. 조건 전체가 Filter | `started_at >= 커서 AND started_at < 상한` |
| Sort | 있음(top-N heapsort 47kB). 정렬 입력 최초 47100, 중간 23550, 후반 2355행 | 없음 |
| Filter로 버린 행 | 최초 2900, 중간 26450, 후반 47645 | 최초 0, 중간 1, 후반 1(커서 행 자신) |

- 크기: 새 인덱스 1464kB. 테이블 8056kB, 새 인덱스를 포함한 전체 인덱스 8016kB.
- 같은 날 모듈 전체 실행에서 다시 잰 값도 방향이 같다: 최초 12.821 → 0.092 → 12.925ms, 중간 10.220 → 0.098 → 8.453ms, 후반 4.607 → 0.087 → 4.139ms, Buffers 동일.
- 판단: 세 커서 모두 채택 기준(시간 20% 이상 감소, Buffers 감소)을 넘어 채택한다([BC-D083](decisions.md#1-확정-결정)).
- 한계: 모든 블록이 메모리에 있는 상태(read=0)의 값이다. 시작 시각을 저장 순서와 섞어 인덱스에 불리한 배치라, 행마다 다른 블록을 읽는다(100행에 약 100블록). 쓰기 비용은 재지 않았다.

## 4. 시작한 방송 조회 인덱스 생성 시간 측정 (BC-T085, BC-D084)

2026-12-27, 일회용 컨테이너 `postgres:17-alpine`(17.12, `maintenance_work_mem` 64MB, 병렬 유지보수 작업자 2), 로컬 PC. 3장과 같은 비율의 데이터에 크기마다 `CREATE INDEX`를 5회 실행했다.

| 방송 수(테이블 크기) | 중앙값 ms | 개별 ms |
| --- | --- | --- |
| 5만(8MB) | 28.4 | 33.0, 28.4, 28.2, 28.8, 28.2 |
| 50만(80MB) | 201.1 | 191.2, 201.1, 181.8, 219.0, 226.4 |
| 200만(319MB) | 1528.6 | 1528.6, 1455.1, 1179.2, 1563.8, 1616.1 |

- 잠금 대기(200만 건, psql, 1회): 쓰기 트랜잭션을 열어 두자 `lock_timeout` 3초 뒤 55P03으로 실패했다. 인덱스 생성이 기다리는 동안 뒤에 온 다른 쓰기는 그때까지 기다렸다가 바로 진행됐다.
- 생성 시간 초과(200만 건, psql, 1회): `statement_timeout` 100ms로 줄여 57014로 취소되고 인덱스가 남지 않음을 확인했다. 대규모 데이터가 필요해 자동화 테스트로 두지 않는다.
- 한계: 로컬 PC에서 다른 부하 없이 잰 값이라 운영 서버에서는 더 느릴 수 있다. 3장처럼 데이터가 대부분 메모리에 있는 상태다.
