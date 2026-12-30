# chat — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

CH-W02(CH-BE-01)부터 기능 테스트를 실행한다. 실행하지 않은 CH-T는 [test-spec.md](test-spec.md) 2장 집계를 본다.

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-12-13 17:31 | (#136 CH-W00) 문서 검증 스크립트(스크래치패드, 저장소에 넣지 않음): 변경 파일 상대 링크·앵커, docs 전체 CH·FE ID 정의 중복, C-01~C-12·CHAT-01~22 추적, source-plan 원문 본문과 받은 원문 일치, 비밀값·이메일 패턴, 표 열 수 | 성공(exit 0). 변경 20개 파일, 깨진 링크·앵커 0, ID 정의 중복 0, CH-D 5·CH-U 19·CH-T 44, 추적 누락 0(C 12/12·CHAT 22/22), 원문 일치, 패턴 0 | 문서 정합성 검사이며 기능 테스트가 아니다. source-plan은 원문 입력 기록이라 ID 정의 검사에서 뺐다 |
| 2026-12-13 17:53 | (#136 CH-W00, S6 리뷰 반영 뒤) 같은 검증 스크립트 재실행 + 원격 브랜치·Worktree의 FE-T104~FE-T110·FE-D137 정의 검색 | 성공(exit 0). 변경 22개 파일, 깨진 링크·앵커 0, ID 정의 중복 0, CH-T 45, 추적 누락 0, 원문 일치. 다른 브랜치·Worktree 정의 0(stbe13 최대 FE-T103·FE-D136). 패턴 1건은 main에 이미 있던 E2E 테스트 주소(`docs/frontend/test-spec.md`)라 해당 없음 | 기능 테스트 아님 |
| 2026-12-13 17:39 | (#136 CH-W00, Commit 직전) `.\gradlew.bat :app:build` | 성공(exit 0). BUILD SUCCESSFUL in 4s, 37 tasks(1 실행·36 up-to-date) | 코드 변경 없음. 문서 작업이라 추가 빌드·기능 테스트·실측은 하지 않았다 |
| 2026-12-13 18:52 | (#139 CH-W02) `.\gradlew.bat :modules:chat:test :app:test --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest"` (Testcontainers `postgres:17-alpine`) | 성공(exit 0). chat 56건 통과(MessageContentTest 28, ChatMessageTest 6, ChatMessageLockKeyTest 4, ChatMessageSchemaConstraintTest 9, ChatMessageRepositoryAdapterTest 4, ChatMessageAppendLockIntegrationTest 5), ModuleBoundaryTest 15건 통과. 실패·건너뜀 0 | CH-T001 전부, CH-T037·CH-T046의 CH-W02 몫. TDD로 테스트마다 먼저 실패(기능 없음)를 확인했다. 잠금 테스트는 대기마다 10초·클래스 120초 제한. 테스트 컨테이너는 Testcontainers가 정리(남은 것 없음 확인) |
| 2026-12-13 19:18 | (#139 CH-W02, S6 리뷰 반영 뒤) `.\gradlew.bat :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest"` | 성공(exit 0). chat 58건 통과(MessageContentTest 28, ChatMessageTest 6, ChatMessageLockKeyTest 4, ChatMessageSchemaConstraintTest 9, ChatMessageRepositoryAdapterTest 5, ChatMessageAppendLockIntegrationTest 6), ModuleBoundaryTest 15건 통과. 실패·건너뜀 0 | `lockBroadcast` 추가. 새 테스트 2건은 빈 구현으로 먼저 실패를 확인했다(같은 키 재전송은 `uk_chat_messages_sender_client_message` 위반, 트랜잭션 없이 호출해도 예외 없음). CH-T016의 CH-W02 저장소 몫 포함 |
| 2026-12-13 19:46 | (#139 CH-W02, Commit 직전) `.\gradlew.bat :app:build` | 성공(exit 0). BUILD SUCCESSFUL in 8m 59s, 38 actionable tasks(4 실행·34 up-to-date) | clean·전체 build는 실행하지 않았다 |
| 2026-12-13 20:09 | (#139 CH-W02, CodeRabbit 반영 뒤 S5) `.\gradlew.bat :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest"` | 성공(exit 0). chat 58건 통과(테스트 수 변동 없음), ModuleBoundaryTest 15건 통과. 실패·건너뜀 0 | `ChatMessageAppendLockIntegrationTest`에서 스레드 기록 순서를 재던 `commitOrder` 단언 제거(잠금 중 시퀀스 미발급·ID 비교는 유지). 모듈 `@DataJpaTest` 위치는 member·broadcast·streaming 선례에 따라 유지 |
| 2026-12-13 20:15 | (#139 CH-W02, Bot 반영분 S6 지적 반영 뒤 S5) 같은 명령 재실행 | 성공(exit 0). chat 58건·ModuleBoundaryTest 15건 통과, 실패·건너뜀 0 | 테스트 Javadoc(커밋 순서는 잠금 대기로 보장, 직접 측정 안 함)과 문서만 변경 |
| 2026-12-13 20:27 | (#139 CH-W02, Bot 반영 Commit 직전) `.\gradlew.bat :app:build` | 성공(exit 0). BUILD SUCCESSFUL in 9m 48s, 38 actionable tasks(2 실행·36 up-to-date) | README 5장 3항·global AGENTS 참조 정리 포함. clean·전체 build는 실행하지 않았다 |
| 2026-12-14 14:04 | (#146 CH-W03, S5) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.architecture.ModuleBoundaryTest" --tests "com.yhs.livestreaming.security.SecurityChainIntegrationTest" --tests "com.yhs.livestreaming.chat.*" --tests "*OpenApi*" --tests "*BroadcastPublicListApiIntegrationTest" --tests "*BroadcastApiIntegrationTest"` (Testcontainers `postgres:17-alpine`) | 성공(BUILD SUCCESSFUL). chat 92건 통과(새로 ChatHistoryServiceTest 24, ChatRetentionPropertiesTest 3, ChatMessageHistoryQueryTest 7, 기존 58), app 103건 통과(새로 ChatHistoryApiIntegrationTest 10, ChatOpenApiIntegrationTest 2, ModuleBoundaryTest 15, SecurityChainIntegrationTest 15, OpenAPI 묶음·Broadcast 상세·공개 목록 회귀). 실패·건너뜀 0 | CH-T002·CH-T005·CH-T047·CH-T048 전부, CH-T003·CH-T004·CH-T035의 CH-W03 몫, CH-T037 재실행. TDD로 먼저 실패를 확인했다(조회 쿼리 빈 구현 7건, 설정 기본값·0 이하 2건, 서비스 골격 21건, REST 공개 경로 없음 401 9건). OpenAPI 테스트는 Spec을 먼저 써서 처음부터 통과했고, Spec 일시 변형(Tag·404 코드)으로 1건 실패를 확인한 뒤 원복했다 |
| 2026-12-14 14:18 | (#146 CH-W03, S6 반영 뒤 S5) 같은 명령 재실행 | 성공(BUILD SUCCESSFUL). chat 92건, app 107건 통과(ChatHistoryApiIntegrationTest 10→14). 실패·건너뜀 0 | S6 반영: 형식 오류 응답을 global 내부 처리기 대신 지역 처리기에서 공통 형식으로 직접 만들고 detail에 파라미터 이름(경로 broadcastId 포함). 새 테스트 4건 중 detail 검사 1건은 먼저 실패를 확인했고, 같은 커서 재조회·nextCursor 순회 중 새 메시지·삭제/만료 섞인 size+1 경계 3건은 기존 동작이라 처음부터 통과했다 |
| 2026-12-14 16:10 | (#146 CH-W03, Commit 직전) `./gradlew :app:build` | 성공(BUILD SUCCESSFUL in 9m 58s). app 테스트 702건 통과, 실패·건너뜀 0 | 구현 대상 App build. clean·전체 build는 하지 않았다 |
| 2026-12-14 17:29 | (#146 CH-W03, CodeRabbit 반영 뒤 S5) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests …`(같은 범위) | 성공(BUILD SUCCESSFUL). chat 92건, app 109건 통과(ChatHistoryApiIntegrationTest 14→16). 실패·건너뜀 0 | CodeRabbit 지적(빈 `before=`·`size=`가 생략처럼 200): 재현 테스트 `emptyValuesAreInvalidInputNotOmission`이 먼저 실패(400 기대, 200)한 것을 확인했고, 컨트롤러 `@InitBinder`로 빈 값을 거부해 통과. 생략 회귀 `omittedParametersKeepNewestPageAndDefaultSize`는 기존 동작이라 처음부터 통과 |
| 2026-12-14 17:33 | (#146 CH-W03, CodeRabbit 반영 S6 뒤 S5) 같은 명령 재실행 | 성공(BUILD SUCCESSFUL). chat 92건, app 114건 통과(ChatHistoryApiIntegrationTest 21건: 빈 값 검사를 매개변수화 6건으로 나눔). 실패·건너뜀 0 | S6 반영: 빈 값 테스트를 `@ParameterizedTest`로 나눠 경우별로 보이게 했고, 설명 근거를 사용자 지시로 고치고 Javadoc 중복을 줄였다. 동작 변경 없음 |
| 2026-12-14 17:36 | (#146 CH-W03, CodeRabbit 반영 Commit 직전) `./gradlew :app:build` | 성공(BUILD SUCCESSFUL in 8m 53s). app 테스트 709건 통과, 실패·건너뜀 0 | 구현 대상 App build. clean·전체 build는 하지 않았다 |
| 2026-12-14 18:2x | (#149 CH-W04, S3 RED) `./gradlew :modules:global:test --tests …AccessTokenExpiryTest --tests …AccessTokenAuthenticationFilterTest`, `:modules:chat:test --tests …ChatWebSocketPropertiesTest`·5개 단위 테스트 묶음, `:app:test --tests …ChatWebSocketIntegrationTest` | 기대한 RED: details null(필터), 설정 4건, 단위 66/76건 assertion 실패, 통합 29건 실패(STOMP 구성 없음) | 첫 설정 테스트 RED는 생성자 2개로 바인딩 자체가 실패해 원인이 달랐다. 생성자를 하나로 줄여 기능 부재 RED를 다시 확인 |
| 2026-12-14 18:3x | (#149 CH-W04, GREEN) 같은 명령 | global 120건, chat 176건(단위 76건 포함), `ChatWebSocketIntegrationTest` 29건 통과 | 통합 1차는 27/29: CONNECT 전 SUBSCRIBE·SEND의 code가 `COMMON_INTERNAL_ERROR`. S4 원인은 Spring 7 `StompSubProtocolHandler`의 CONNECT 전 차단(module.md 2장). 회귀 테스트 3건 RED → GREEN |
| 2026-12-14 18:4x | (#149 CH-W04) `./gradlew :app:test --tests …ChatWebSocketSessionStoreFailureIntegrationTest` | 성공. 1건 통과(Redis 일시정지 중 SEND → ERROR `AUTH_SESSION_STORE_UNAVAILABLE`, 종료 1002) | 기능 구현 뒤에 쓴 통합 테스트(code 변환은 단위 테스트에서 먼저 RED 확인) |
| 2026-12-14 18:44~18:55 | (#149 CH-W04 회귀) `./gradlew :modules:global:test :modules:chat:test :app:test --continue` | **실패**(exit 1). global 120·chat 176 통과, app 739건 중 1건 실패: `BroadcastMaintenanceIsolationIntegrationTest.autoEndCompletesWhileReconciliationWaitsOnPort`(TaskScheduler 빈이 `taskScheduler` 대신 `messageBrokerTaskScheduler`만 있음) | STOMP 브로커가 TaskScheduler 빈을 더해 Boot 기본 `taskScheduler`가 만들어지지 않음. 처리 방식 결정 대기 |
| 2026-12-14 18:5x | (#149 CH-W04 기동 확인, ② 보완 3) `:app:bootRun`(실측 env, `CHAT_WEBSOCKET_ALLOWED_ORIGINS` 뺌) / 같은 env에 변수 넣고 `:app:bootRun` | 변수 없음: `APPLICATION FAILED TO START`(허용 출처 형식 오류, exit 1). 변수 있음: `Started LiveStreamingApplication` | local 기동 확인. test는 통합 테스트, CI·e2e-ci는 PR에서 확인(미실행) |
| 2026-12-14 18:57·18:59 | (#149 CH-W04 실측, CH-D019 (2)) 컨테이너 Caddy 방식 `yhs-chbe03-device`(출처 `https://localhost:38443`) + `yhs-chbe03-e2e` + Backend(SERVER_ADDRESS=127.0.0.1) → `DEVICE_ENV_FILE=<스크래치 env> DEVICE_PROJECT=yhs-chbe03-device SMOKE_MAILPIT_URL=… smoke-device.sh` | 1차 PASS 91 / FAIL 1 / SKIP 1(8절 가입 503: HIBP 스텁 미기동, 이번 변경과 무관) → 스텁 띄워 2차 **성공**(exit 0) PASS 99 / FAIL 0 / SKIP 1. WebSocket: Upgrade `/ws/chat`(Origin 이 출처) 101, Origin 없음 403(Spring), `/ws/chat/x`·`/ws`·`/ws/other` Spring 미전달(200 SPA), STOMP CONNECT → CONNECTED | Upgrade와 CONNECT를 따로 판정. SKIP 1은 출처가 IP가 아니라 6절 생략. 호스트 Caddy 방식·실기기(다른 기기)는 미실행. 실행 뒤 Backend·HIBP 스텁 종료, 두 Compose stop(Volume 유지), 실행 중 컨테이너 0, 포트 LISTEN 0 |
| 2026-12-14 19:0x~19:20 | (#149 CH-W04, 18:44 회귀 실패 S4) `./gradlew :app:test --tests …BroadcastMaintenanceIsolationIntegrationTest` 단독 2회 → 사용자 Q1=a로 global 공용 스케줄러 명시 | 단독 재현 22초 RED(같은 이유) → 수정 뒤 통과. 원인·검증 세부는 global regression-log GL-T024 행 | 원인: Boot `taskScheduler` 조건 `@ConditionalOnMissingBean(TaskScheduler, ScheduledExecutorService)`(javap 확인) |
| 2026-12-14 19:27 | (#149 CH-W04, test-spec 대조 뒤 보강) `./gradlew :app:test --tests …ChatWebSocketIntegrationTest --tests …ChatWebSocketSessionStoreFailureIntegrationTest` | **실패**(exit 1). 통합 34건 통과(추가: UNSUBSCRIBE·연결 종료 뒤 구독 정리 2, 재연결 인증 3, 만료 테스트는 세션 유지·토큰만 만료로 분리), 저장소 장애 2건 중 1건 실패(`AUTH_UNAUTHENTICATED`) | 추가 테스트 8건은 구현 뒤 작성(RED 미확인). 실패 원인(S4 계속): 두 테스트가 같은 세션 ID를 쓰고 Redis를 지우지 않아 두 번째 `create`가 `COLLISION` → 회원 불일치로 비로그인 연결(단언 추가로 확인) |
| 2026-12-14 19:3x | (#149 CH-W04) `@AfterEach`에 Redis `auth:*` 삭제 추가 뒤 같은 명령 | 성공(exit 0). `ChatWebSocketIntegrationTest` 34, `ChatWebSocketSessionStoreFailureIntegrationTest` 2 통과 | 호스트 Caddy 방식 smoke·다른 기기 실측은 미실행: 이 PC에 `caddy` 실행 파일 없음(설치·다운로드 안 함, 사용자 결정). CH-D019 (2) 정정으로 컨테이너 방식 18:59 통과로 갈음하고 CH-FE-01로 이월 |
| 2026-12-14 19:40 | (#149 CH-W04, S5) `./gradlew :modules:global:test :modules:chat:test :app:test --continue` | 성공(exit 0). global 124, chat 176, app 745 통과, 실패·건너뜀 0. 결과 파일 시각이 마지막 코드 변경 뒤 | 스케줄러 회귀 수정·통합 테스트 보강 포함 |
| 2026-12-14 19:4x | (#149 CH-W04, S6 지적 반영 RED) `./gradlew :modules:chat:test --tests …ChatOriginHandshakeInterceptorTest --tests …ChatStompErrorHandlerTest` | 기대한 RED 7건: 대소문자·`:443` Origin 5건 통과됨, 브로커발 ERROR 2건이 비밀 문자열을 그대로 냄 | S6 Spec (c)1·(c)2 |
| 2026-12-14 19:4x~19:49 | (#149 CH-W04, S6 반영 GREEN) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests …ModuleBoundaryTest` | 성공(exit 0). chat 183, app chat 59, ModuleBoundaryTest 15 통과 | Origin 정확 비교, ERROR 재작성, 연결 표시 공용화, `ErrorCode` 타입, `issueCsrf` 공용화 |
| 2026-12-14 19:50~20:0x | (#149 CH-W04, S6 반영 뒤 S5) `./gradlew :modules:global:test :modules:chat:test :app:test --continue` | 성공(exit 0). chat 183, app 745 통과(마지막 코드 변경 뒤 실행), global 124는 up-to-date(19:30 실행분, 그 뒤 global 변경 없음). 실패·건너뜀 0 | |
| 2026-12-14 20:42 | (#149 CH-W04, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL). war 2개 생성, `:app:test`는 입력 변경이 없어 UP-TO-DATE(19:50~20:0x 실행분 745건 통과) | |
| 2026-12-14 21:1x | (#149 CH-W04, CodeRabbit 지적 2 RED) `./gradlew :modules:chat:test --tests …ChatWebSocketPropertiesTest` | 기대한 RED: 7건 중 2건 실패(IPv6 확장형·압축형이 같은 값으로 정규화되지 않음, zone·형식 오류 IPv6가 기동됨) | |
| 2026-12-14 21:1x | (#149 CH-W04, CodeRabbit 지적 1·2 반영 GREEN) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --continue` | 성공(exit 0). chat 185, app chat 59 통과, 실패·건너뜀 0 | 구독 확인은 브로커 registry 등록 대기 뒤 PING 1회 발행으로 바꿨다(두 통합 테스트) |
| 2026-12-14 21:19~21:2x | (#149 CH-W04, CodeRabbit 지적 4·5 반영) 컨테이너 Caddy 방식 `yhs-chbe03-device`(출처 `https://localhost:38443`) + `yhs-chbe03-e2e` + Backend + HIBP 스텁 → `smoke-device.sh` | **성공**(exit 0) PASS 99 / FAIL 0 / SKIP 1(출처가 IP가 아니라 6절 생략). WebSocket Upgrade 101, Origin 없음 403, `/ws/chat/x`·`/ws`·`/ws/other` 200(Spring 미전달), STOMP CONNECT → CONNECTED | 비기본 포트(38443)라 Origin은 포트를 유지했다. 443 분기는 셸에서 같은 식으로 확인(443 → 포트 생략, 8443·38443 유지). 연결 실패 분기는 닫힌 포트(000)에 같은 판정식을 적용해 새 판정 FAIL·옛 판정 PASS(오판) 재현. 호스트 Caddy 방식·다른 기기는 미실행(CH-FE-01). 실행 뒤 Backend·스텁 종료, 두 Compose stop(Volume 유지), 실행 중 컨테이너 0, 포트 LISTEN 0 |
| 2026-12-14 21:2x | (#149 CH-W04, CodeRabbit 반영분 S6 지적 반영 뒤 S5) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --continue` | 성공(exit 0). app chat 59 통과(마지막 변경 뒤 실행), chat 185는 up-to-date(21:1x 실행분, 그 뒤 chat 모듈 변경 없음). 실패·건너뜀 0 | S6 반영: 구독 대기 루프를 클래스 안 헬퍼로 합침, import 순서 |
| 2026-12-14 21:3x~21:4x | (#149 CH-W04, CodeRabbit 반영 Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL 9m 36s). `:app:test` 재실행 745건 통과(실패·건너뜀 0), war 2개 생성 | |
| 2026-12-14 22:2x | (#153 CH-W05, S3 RED) `./gradlew :modules:chat:test --tests …ChatMessagePropertiesTest --tests …ChatSendServiceTest --tests …ChatMessageAuthorizationManagerTest --tests …ChatMessageSendFailureIntegrationTest`, `:app:test --tests …ChatMessageSendIntegrationTest --tests …ChatSendStateRaceIntegrationTest` (컴파일만 되는 골격) | 기대한 RED: 설정 8/8, 서비스 22/23(골격 예외·기대 예외 없음), 인가 1/45(개인 큐 구독 거부), PG 4/5(잠금 초과·UNIQUE 대기·충돌 변환 없음, 다른 제약 1건은 기존 동작이라 통과), app 28/29·2/2(개인 큐 구독 거부로 구독 대기 초과) | 테스트 쪽 결함 2건을 고쳐 RED 사유를 기능 부재로 맞췄다: 서비스 테스트의 `given(…append…)` 스텁 방식(Mockito 오류), app 준비 코드의 방송 INSERT 상태 열 제약 위반(INTERRUPTED 중단·마감 시각, 삭제는 ENDED) |
| 2026-12-14 22:3x | (#153 CH-W05, GREEN) `./gradlew :modules:chat:test` | 성공(exit 0). chat 228건 통과 | 서비스 첫 실행 6건 실패는 테스트 결함: `given(mock.call())` 재스텁이 기존 응답을 한 번 실행해 순서 기록에 끼어듦 → `willAnswer(…).given(mock)`로 바꿈 |
| 2026-12-14 22:3x | (#153 CH-W05, GREEN) `./gradlew :app:test --tests …ChatMessageSendIntegrationTest --tests …ChatSendStateRaceIntegrationTest` | 1차 30/31 → 수정 뒤 성공(exit 0) 31건 통과 | 실패 1건(같은 회원 2연결 + 다른 회원)의 원인: 준비 코드가 두 회원 로그인 세션에 같은 Refresh 해시를 써 두 번째 `create`가 거부됨(두 키 모두 없을 때만 저장) → 다른 회원 연결이 비로그인이 되어 개인 큐 구독 거부. 회원별 해시로 수정 |
| 2026-12-14 22:4x | (#153 CH-W05) `./gradlew :app:test --tests "com.yhs.livestreaming.chat.*" --tests "com.yhs.livestreaming.architecture.*" --tests "com.yhs.livestreaming.openapi.*" --tests "com.yhs.livestreaming.security.*" --tests …LiveStreamingApplicationTests` | 성공(exit 0). 142건 통과, 실패·건너뜀 0 | 기존 WebSocket·기록 조회·경계·보안·OpenAPI 회귀 |
| 2026-12-14 22:4x | (#153 CH-W05) `./gradlew :app:test --tests …ChatMessageSendIntegrationTest` | 성공(exit 0). 30건 통과 | CH-T007 CH-W05 몫 `anonymousValidSendIsNeitherSavedNorPropagated` 추가. 인가가 이미 막아 처음부터 통과(RED 미확인) |
| 2026-12-14 22:4x~22:55 | (#153 CH-W05, S5) `./gradlew :modules:global:test :modules:chat:test :app:test --continue` | 성공(exit 0). app 777건 통과(새로 실행), chat 228건은 up-to-date(22:36 실행분, 그 뒤 chat 모듈 변경 없음), global 124건은 up-to-date(19:30 실행분, 이번 작업에서 global 변경 없음). 실패·건너뜀 0 | 전체 app 회귀(브로커 `/queue` 추가·selector 끔 포함) |
| 2026-12-14 23:0x | (#153 CH-W05, S6 반영) `./gradlew :modules:chat:test`, `:app:test --tests "com.yhs.livestreaming.chat.*" --tests "com.yhs.livestreaming.architecture.*"` | 성공(exit 0). chat 229건(새로 `ChatMessageConcurrentConflictIntegrationTest` 1), app 107건(`ChatSendStateRaceIntegrationTest` 2→3) 통과, 실패 0 | S6 Spec (a) 동시 경로 테스트 2건 추가: 다른 방송 같은 키는 늦은 INSERT의 UNIQUE 대기를 `pg_stat_activity`로, 같은 방송 재전송은 두 요청의 잠금 대기를 `pg_locks`로 확인한 뒤 진행. 기존 동작이라 처음부터 통과(RED 미확인). S6 Standards 반영 리팩터링(`ChatHistoryItem.of`, 개인 오류 `ErrorCode` 인자, 원인 사슬 Stream) 동작 변경 없음 |
| 2026-12-14 23:0x~23:13 | (#153 CH-W05, S6 반영 뒤 S5) `./gradlew :modules:chat:test :app:test --continue` | 성공(exit 0). app 778건 통과(새로 실행), chat 229건은 up-to-date(23:01 실행분, 그 뒤 chat 변경 없음). 실패·건너뜀 0 | S6 반영 리팩터링·동시 경로 테스트 포함 전체 app 회귀 |
| 2026-12-14 23:2x | (#153 CH-W05, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 8s). 38 actionable tasks(3 실행·35 up-to-date), `:app:test`는 입력 변경이 없어 UP-TO-DATE(23:0x~23:13 실행분 778건 통과) | 구현 대상 App build. clean·전체 build는 하지 않았다 |
| 2026-12-14 23:43~23:48 | (#153 CH-W05, CodeRabbit 반영: `ChatSendFixtures` 개인 오류 큐 등록 확인을 이 fixture가 만든 서버 WebSocket 세션 ID별로) `./gradlew :app:test --tests "com.yhs.livestreaming.chat.ChatMessageSendIntegrationTest" --tests "com.yhs.livestreaming.chat.ChatSendStateRaceIntegrationTest"` → `./gradlew :app:test --tests "com.yhs.livestreaming.chat.*"` | 성공(exit 0). 앞 명령 33건(전송 30·상태 경쟁 3), 뒤 명령 app chat 패키지 6개 클래스 92건 통과, 실패·건너뜀 0 | 테스트 도구만 바뀜(운영 코드 변경 없음). 앞 테스트의 끊긴 세션이 남아 대기가 일찍 끝나는 간헐 실패는 재현하지 못해 RED 미확인 |
| 2026-12-14 23:48~23:50 | (#153 CH-W05, CodeRabbit 반영분 자체 리뷰 지적 2건 반영: 브로커 구독 수 헬퍼·세션별 큐 접두사 상수) `./gradlew :app:test --tests "com.yhs.livestreaming.chat.*"` | 성공(exit 0). app chat 패키지 6개 클래스 92건 통과, 실패·건너뜀 0 | 테스트 도구 리팩터링만(동작 변경 없음) |
| 2026-12-14 23:54~2026-12-15 00:04 | (#153 CH-W05, CodeRabbit 반영 뒤 Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 10m 4s). `:app:test` 새로 실행해 778건 통과, 실패·건너뜀 0 | 테스트 도구 변경으로 app 테스트 전체 재실행. clean·전체 build는 하지 않았다 |
| 2026-12-15 00:5x | (#157 CH-W06, S3 RED) `./gradlew :modules:chat:test --tests …ChatRateLimitPropertiesTest --tests …ChatSendServiceTest --tests …RedisChatSendRateLimit*`(구현 없는 빈 껍데기) | **의도한 실패**. 63건 중 43건 실패(설정 검증·전송 제한 순서·어댑터 해석·Lua 경계·TTL) | 첫 컴파일은 새 타입이 없어 실패했다. 구현 뒤 같은 범위 1차는 63건 중 2건 실패: 테스트 기대값 오류 1(마이크로초 절삭 뒤 TTL 올림), 코드 결함 1(List가 아닌 결과에서 ClassCastException) → 둘 다 수정 |
| 2026-12-15 01:0x | (#157 CH-W06, GREEN) `./gradlew :modules:chat:test`, `:app:test --tests "com.yhs.livestreaming.chat.*" --tests "*ModuleBoundaryTest*"` | chat 269건 통과. app 114건 중 1건 실패: `ChatSendRateLimitIntegrationTest#logoutAndDisconnectDoNotResetTheLimit` → 준비 도구 분리 뒤 해당 클래스 재실행 통과 | 실패 원인은 제품이 아니라 테스트 준비(`ChatSendFixtures`가 끊긴 연결의 구독 수까지 기다림). 재로그인 연결은 새 준비 도구로 센다 |
| 2026-12-15 12:35~12:38 | (#157 CH-W06, S5) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.chat.*" --tests "com.yhs.livestreaming.architecture.*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 3m 2s). chat 270건, app 114건 통과, 실패·건너뜀 0 | 환경변수 바인딩 테스트 1건을 더한 뒤 새로 실행했다 |
| 2026-12-15 12:41 | (#157 CH-W06, 테스트 민감도 확인) `ChatSendService`에서 전송 제한 호출을 잠시 뺀 뒤 `:app:test --tests "*ChatSendRateLimitIntegrationTest"` | **의도한 실패**(exit 1). 7건 모두 실패 | app 통합 테스트는 구현 뒤에 처음 실행해 RED를 보지 못했으므로 변형으로 확인했다. 소스는 해시 일치로 원복했다 |
| 2026-12-15 12:4x | (#157 CH-W06, S6 반영 RED) `./gradlew :modules:chat:test --tests "*RateLimit*"` | **의도한 실패**(exit 1). 36건 중 1건 실패: `RedisChatSendRateLimiterTest#untranslatedRedisClientFailureIsAlsoUnavailable` | S6 지적: `DataAccessException`으로 바뀌지 않는 Redis 클라이언트 예외가 fail-closed 개인 오류가 되지 않았다 |
| 2026-12-15 12:45~12:48 | (#157 CH-W06, S6 반영 뒤) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.chat.*" --tests "com.yhs.livestreaming.architecture.*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 3m 10s). chat 276건, app 114건 통과, 실패·건너뜀 0 | 기동 실패 컨텍스트 검증·긴 창 경계 직후·같은 회원 다른 연결 미수신·전체 로거 누출 검사를 더하고, 시간 의존 테스트의 창을 넓혔다 |
| 2026-12-15 12:4x | (#157, CH-W05 이월) main GitHub Actions 결과 조회(공개 API) | 08365c8(#153 PR #155): Backend·Frontend·E2E CI 모두 성공 | 2491c50(CH-W04)은 Backend·E2E CI 실패였고 다음 main 커밋 08365c8에서 성공했다. 실패 원인은 조회하지 않았다 |
| 2026-12-15 12:52~12:55 | (#157 CH-W06, S6 반영·S10 뒤 S5) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.chat.*" --tests "com.yhs.livestreaming.architecture.*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 3m 36s). chat 276건, app 114건 통과, 실패·건너뜀 0 | S10 지적 0건. 앞 실행 뒤 바뀐 것은 설정 주석과 문서뿐 |
| 2026-12-15 13:04~13:18 | (#157 CH-W06, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 14m 22s). 38 actionable tasks(5 실행·33 up-to-date), app 785건 통과, 실패·건너뜀 0 | 구현 대상 App build. clean·전체 build는 하지 않았다. 부하·동시성 최종 검증은 CH-BE-11 |
| 2026-12-15 13:2x | (#157 CH-W06, ⑤ 조건: 정밀도 확인) 임시 컨테이너 `redis:7.4-alpine`에서 `redis-cli --eval send_rate_limit.lua`를 직접 실행(저장소 테스트 아님) | 확인. 창 2^53µs에서 `now − window`·`2^53 − 1`·점수가 1µs까지 정확, 짧은 창 1초 경계의 1µs 전은 거부·정확한 경계는 허용, Redis `TIME` 경로의 점수도 마이크로초 전부 보존 | `%.0f` 없이 `tostring`을 쓰면 같은 시각이 `1.7650000001235e+15`로 깎인다. 컨테이너는 확인 뒤 중지·삭제했다 |
| 2026-12-15 14:5x | (#161, CH-W06 이월) main GitHub Actions 결과 조회(공개 API) | 80682da(#157 PR #159): Backend·Frontend CI 성공, E2E CI 실패 | E2E CI는 `Build executable WAR (bootWar)` 단계에서 실패했다(1회차 실행). 로그를 볼 수 없어 원인은 미확인이고 이 Issue에서 고치지 않는다 |
| 2026-12-15 14:45~14:48 | (#161 CH-W07, RED) 빈 구현에서 `./gradlew :modules:chat:test --tests "*ChatBroadcastEventListenerTest" :app:test --tests "*ChatBroadcastEventIntegrationTest" --tests "*ChatSendStateRaceIntegrationTest" --tests "*ChatMessageSendIntegrationTest" --continue` | 예상한 실패. chat 2건 중 2건, app 41건 중 8건 실패 | 모두 알림이 오지 않아 실패했다. 알림이 없어야 하는 3건은 빈 구현에서도 통과하므로 아래 변형으로 확인했다 |
| 2026-12-15 14:5x | (#161 CH-W07, GREEN) 구현 뒤 같은 명령 | 성공(exit 0). chat 2건, app 41건 통과 | — |
| 2026-12-15 14:5x | (#161 CH-W07, 민감도) 리스너를 잠시 변형해 `ChatBroadcastEventListenerTest`·`ChatBroadcastEventIntegrationTest` 실행 | 변형 3/3 실패 확인: `fallbackExecution = true`(1건), 일반 `@EventListener`(4건), 예외 재전파(2건) | 변형은 원복했다(해시 일치) |
| 2026-12-15 14:58~15:03 | (#161 CH-W07, S5) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.chat.*" --tests "com.yhs.livestreaming.broadcast.*" --tests "com.yhs.livestreaming.architecture.*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 4m 53s). chat 278건, app 246건(chat 107·broadcast 124·architecture 15) 통과, 실패·건너뜀 0 | 삭제된 방송의 기록 조회 404·구독 거부 기존 테스트 포함 |
| 2026-12-15 15:10~15:15 | (#161 CH-W07, S6 리뷰 반영 뒤 S5) 14:58 실행과 같은 명령 | 성공(exit 0, BUILD SUCCESSFUL in 4m 36s). chat 278건, app 246건 통과, 실패·건너뜀 0 | 삭제 알림이 다른 방송 구독자에게 가지 않는 확인을 기존 삭제 테스트에 더했다 |
| 2026-12-15 15:25~15:37 | (#161 CH-W07, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 11m 36s). app 테스트 793건 통과, 실패·건너뜀 0 | clean·전체 build·E2E는 미실행 |
| 2026-12-15 16:4x | (#164, CH-W07 이월) main GitHub Actions 결과 조회(공개 API) | 04549b5(#161 PR #163): Backend·Frontend·E2E CI 모두 성공(1회차 실행) | 80682da의 E2E CI `bootWar` 실패는 이 커밋에서 나지 않았다. 그 실패의 원인은 여전히 미확인이다 |
| 2026-12-15 16:50~16:51 | (#164 CH-W08, RED) 빈 구현에서 `./gradlew :modules:chat:test --tests "*ChatMessageTest" --tests "*ChatRetentionPropertiesTest" --tests "*ChatDeleteServiceTest" --tests "*ChatMessageRepositoryAdapterTest" :app:test --tests "*ChatMessageDeleteIntegrationTest" --tests "*ChatOpenApiIntegrationTest" --continue` | 예상한 실패. chat 30건 중 15건, app 16건 중 13건 실패 | 삭제 기능이 없어 실패했다. 빈 구현에서도 통과한 새 테스트는 2건이다: 인증·CSRF 거부(기존 보안 체인이 처리), 다른 방송·없는 메시지 미변경(아래 변형으로 확인) |
| 2026-12-15 16:53~17:08 | (#164 CH-W08, GREEN) 구현 뒤 같은 명령에 `ChatHistoryServiceTest`·`ChatSendServiceTest`를 더해 실행 | app 16건 통과, chat 88건 중 2건 실패 → 테스트 수정 뒤 `ChatDeleteServiceTest` 성공(exit 0) | 실패 2건은 테스트 결함이다. `given(mock.호출())`로 다시 스텁하면서 앞선 Answer가 실행돼 순서 목록에 호출이 하나 더 남았다. `willAnswer(...).given(mock)` 형식으로 바꿨고 구현은 고치지 않았다 |
| 2026-12-15 17:08~17:12 | (#164 CH-W08, S5) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 3m 43s). chat 294건, app 136건(chat 121·architecture 15) 통과, 실패·건너뜀 0 | — |
| 2026-12-15 17:13~17:15 | (#164 CH-W08, 민감도) 구현을 잠시 변형해 관련 테스트 실행 | 변형 3/3 실패 확인: UPDATE 조건에서 `broadcast_id` 제거(1건), `deleted_at IS NULL` 제거(3건, 동시 삭제 포함), 커밋 전 발행(4건) | 변형은 원복했다(파일 일치) |
| 2026-12-15 17:20~17:23 | (#164 CH-W08, S6 리뷰 반영 뒤 S5) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 3m 32s). chat 295건, app 136건 통과, 실패·건너뜀 0 | 커밋이 실패하면 알리지 않는 테스트 1건을 더했다. 보안 리뷰(S10) 지적 0건 |
| 2026-12-15 17:26~17:27 | (#164 CH-W08, 삭제 Spec에 503 추가) `./gradlew :app:test --tests "*ChatOpenApiIntegrationTest"`를 Spec 수정 전·후에 실행 | 수정 전 예상한 실패 1건, 수정 뒤 성공(exit 0) | 503 응답 자체는 global 보안 계층이 내며 이 작업에서 바꾸지 않았다. 삭제 API에서 Redis 장애를 재현하는 테스트는 하지 않았다 |
| 2026-12-15 17:36~17:48 | (#164 CH-W08, Commit 직전) `./gradlew :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 11m 46s). chat 295건, app 807건 통과, 실패·건너뜀 0 | clean·전체 build·E2E는 미실행 |
| 2026-12-15 18:12~18:13 | (#164 CH-W08, CodeRabbit 반영) `./gradlew :app:test --tests "*ChatMessageDeleteIntegrationTest"` | 성공(exit 0). 13건 통과, 실패·건너뜀 0 | 같은 clientMessageId 재전송은 성공해도 응답이 없어, 실제 전송 처리의 완료 신호(`DUPLICATE`, 최대 10초)를 받은 뒤 무수신·DB를 확인하도록 바꿨다. 재전송을 새 메시지처럼 처리하는 변형에서 이 테스트가 실패하는 것을 확인하고 원복했다 |
| 2026-12-15 18:15~18:27 | (#164 CH-W08, CodeRabbit 반영 Commit 직전) `./gradlew :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 11m 23s). app 807건 통과, 실패·건너뜀 0 | chat 모듈 테스트는 입력 변경이 없어 UP-TO-DATE(직전 실행 295건 통과). clean·전체 build·E2E는 미실행 |
| 2026-12-15 19:0x | (#167, CH-W08 이월) main GitHub Actions 결과 조회(공개 API) | 14ddc3c(#164 PR #165): Backend·Frontend·E2E CI 모두 성공(1회차 실행) | — |
| 2026-12-15 19:07~19:12 | (#167 CH-W09, 구현 전 RED) 빈 구현으로 `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --continue` | 실패(exit 1). 452건 중 28건 실패 | 27건은 `after` 조회·RECEIPT가 없어서 난 예상한 실패. 1건은 새 테스트의 준비 데이터 오류(삭제된 방송을 LIVE로 넣어 DB 제약 위반) |
| 2026-12-15 19:13~19:17 | (#167 CH-W09, 첫 구현) 같은 명령 | **실패**(exit 1). 452건 중 1건 실패 | 새 테스트가 구독 거부 code를 `BROADCAST_NOT_FOUND`로 잘못 기대했다([CH-D017](decisions.md#1-확정-결정)은 `AUTH_ACCESS_DENIED`). 테스트를 고쳤다 |
| 2026-12-15 19:17~19:38 | (#167 CH-W09, 변이 확인) 등록 확인·구독 ID·실패·`receipt` 확인 생략, 처리 전 발행, `after` 경계·정렬, size+1, 구독 ID 재사용 표시·정리를 하나씩 바꿔 관련 테스트 실행 | 바꾼 코드마다 관련 테스트가 실패했고 원복한 파일이 원본과 같음(sha1) | 이 과정에서 결함 1건 발견: registry 조회 캐시가 있으면 다른 방송에 재사용한 구독 ID에도 RECEIPT가 나갔다. 실패 테스트(3건 실패)를 먼저 쓰고 고쳤다. 첫 변이 실행은 Gradle이 시작되지 않아 무효로 하고 다시 했다 |
| 2026-12-15 19:38~19:42 | (#167 CH-W09) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 3m 43s). chat 320건, app 150건(모듈 경계 포함) 통과, 실패·건너뜀 0 | `:app:build`·clean·전체 build·E2E는 미실행 |
| 2026-12-15 19:51~19:56 | (#167 CH-W09, S6 리뷰 반영) 구독 ID를 연결마다 한 번만 확인: 실패 테스트 → 구현 → 변이 8개 | RED: `ChatSubscriptionReceiptInterceptorTest` 23건 중 4건 실패(예상). 구현 뒤 기준 실행 성공, 변이 8개 모두 관련 테스트 실패, 원복 확인(sha1) | 정상·비정상 종료와 종료 뒤 등록 경쟁에서 세션 속성이 회수됨(변이 "세션 밖 정적 보관"은 3건 실패) |
| 2026-12-15 20:01~20:05 | (#167 CH-W09, S10 리뷰 반영) ID 이력 상한 100개·128자([CH-D041](decisions.md#1-확정-결정) (6)): 실패 테스트 → 구현 → 변이 9개 | RED: 30건 중 6건 실패(예상). 구현 뒤 기준 실행 성공, 변이 9개 모두 관련 테스트 실패, 원복 확인(sha1) | — |
| 2026-12-15 20:09~20:10 | (#167 CH-W09, S10 재검토 반영) ID 기록 시점을 `preSend`로 변경 | RED: 31건 중 1건 실패(예상) → 수정 뒤 성공 | 개인 오류 큐 등록이 그 프레임의 브로커 작업보다 앞서면, 재사용한 ID에 잘못된 RECEIPT가 나가던 결함 |
| 2026-12-15 20:10~20:14 | (#167 CH-W09, 리뷰 반영 뒤 재검증) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 4m 36s). chat 334건, app 153건(모듈 경계 포함) 통과, 실패·건너뜀 0 | `:app:build`·clean·전체 build·E2E는 미실행 |
| 2026-12-15 20:23~20:37 | (#167 CH-W09) `./gradlew :app:build` | 성공(exit 0, 13m 24s). app 823건 통과, 실패·건너뜀 0 | 이 뒤 S6 재리뷰 반영으로 테스트·주석을 고쳐 아래에서 다시 실행 |
| 2026-12-15 20:38~20:51 | (#167 CH-W09, 커밋 전) `./gradlew :modules:chat:test :app:build --continue` | 성공(exit 0, BUILD SUCCESSFUL in 12m 29s). chat 334건, app 823건 통과, 실패·건너뜀 0 | clean·전체 build·E2E는 미실행 |
| 2026-12-15 21:15~21:19 | (#167 CH-W09, CodeRabbit 지적 반영) `./gradlew :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*"` | 성공(exit 0). 153건 통과, 실패·건너뜀 0 | 전파 실패 테스트가 전송 처리 완료를 기다리게 고쳤다. 무수신만 확인하고 spy를 되돌려, 처리가 늦으면 실패해야 할 메시지가 전파될 수 있었다. 전송 처리를 1.5초 늦춘 실행에서 기존 테스트는 실패, 수정한 테스트는 통과(지연 코드는 제거). 운영 코드 변경 없음 |
| 2026-12-15 21:21~21:32 | (#167 CH-W09, CodeRabbit 지적 반영, 커밋 전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 11m 1s). app 823건 통과, 실패·건너뜀 0 | clean·전체 build·E2E는 미실행 |
| 2026-12-15 22:2x | (#171, CH-W09 이월) main GitHub Actions 결과 조회(공개 API) | 1bb4bef(#167 PR #169): Backend·Frontend·E2E CI 모두 성공(1회차 실행) | — |
| 2026-12-15 22:22~22:27 | (#171 CH-W10) 단위·Redis 테스트 작성 → 빈 골격으로 실행 → 구현 뒤 `./gradlew :modules:chat:test` | RED: 66건 중 53건 실패(예상, 기능 없음). 구현 뒤 성공(exit 0), chat 393건 통과, 실패·건너뜀 0 | 첫 실행은 테스트 문법 오류(Java 17에서 `ExecutorService` try-with-resources)로 컴파일 실패해 고쳤다 |
| 2026-12-15 22:29~22:33 | (#171 CH-W10) App 통합 테스트(`*ChatPresence*`·`*ChatOpenApi*`) RED 두 단계, 세션 종료 리스너 단위 테스트 RED | 연결 전 22건 중 19건 실패(예상). API·구독 인터셉터만 붙인 뒤 3건 실패(예상: 방송 삭제·heartbeat·자동 갱신 미연결). 리스너 1건 실패(예상) | — |
| 2026-12-15 22:33~22:39 | (#171 CH-W10) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 5m 44s). chat 394건, app 190건 통과, 실패·건너뜀 0 | Redis 일시정지·복구, 실제 포트 heartbeat 끊김 포함 |
| 2026-12-15 22:40~22:42 | (#171 CH-W10) 변이 3개(예약 표시를 마지막에 내림, 변경 표시를 쓴 뒤에 지움, 끝난 연결 검사 제거) | 모두 관련 테스트 실패(4건·1건·2건), 원복 확인 | 작업 중 변경 신호 유실과 종료 경쟁 테스트가 결함을 잡는지 확인 |
| 2026-12-15 22:42~22:49 | (#171 CH-W10) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests "*ChatPresence*"` 3회 반복 | 3회 모두 성공(exit 0). 회마다 415건(chat 397건, app 18건) 통과, 실패·건너뜀 0 | 시간 의존 테스트의 간헐 실패 확인. `:app:build`·E2E는 아직 미실행 |
| 2026-12-15 22:51~22:55 | (#171 CH-W10, 리뷰 전) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 4m 15s). chat 397건, app 190건 통과, 실패·건너뜀 0 | — |
| 2026-12-15 23:11~23:16 | (#171 CH-W10, S6 리뷰 반영 뒤) 같은 명령 | 성공(exit 0, BUILD SUCCESSFUL in 4m 16s). chat 397건, app 191건 통과, 실패·건너뜀 0 | heartbeat 끊김 테스트가 먼저 1로 세어진 것을 확인하게 고치고, 인가에서 거부된 구독이 집계되지 않는 테스트를 추가했다. `:app:build`·E2E는 아직 미실행 |
| 2026-12-15 23:30~23:43 | (#171 CH-W10, Commit 직전) `./gradlew :app:build` | 실패(exit 1, BUILD FAILED in 12m 48s). app 843건 중 1건 실패: `ChatPresenceIntegrationTest.silentConnectionWithHeartbeatIsClosedAndLeaves`(기대 1, 실제 0) | 테스트의 시간 가정 결함(제품 코드 아님). 직전 기록이 있으면 다음 기록이 병합 간격(1초)만큼 밀리는데, 이 테스트의 연결은 침묵 900ms에 끊겨 세어지기 전에 사라졌다. 조건별 6회 반복에서 "직전 기록 + 침묵"만 2회 실패, heartbeat를 보내거나 직전 기록이 없으면 0회 |
| 2026-12-15 ~23:58 | (#171 CH-W10, 테스트 수정 뒤) 같은 테스트를 실패하던 조건(직전 기록)으로 20회 반복 | 성공(exit 0). 20건 통과 | 1로 세어질 때까지 heartbeat를 보내고 그 뒤에 침묵하게 고쳤다. 반복용 임시 코드는 제거 |
| 2026-12-16 00:00~00:12 | (#171 CH-W10, Commit 직전 재실행) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 12m 4s). app 843건 통과, 실패·건너뜀 0. `bootWar`는 UP-TO-DATE | main(d7e469f)에는 이 브랜치 기준점 뒤의 `backend/` 변경이 없다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 00:43~00:45 | (#171 CH-W10, CodeRabbit 1차 대응) 병합 간격·개인 오류 큐와 같은 구독 ID의 새 테스트, 수정 전 | 예상한 실패 7건(모듈 6, app 1). 실제 서버에서 접속자 수 기대 1, 실제 2 | 해제하지 않은 구독 ID를 Topic에 다시 쓰면 브로커가 등록은 거부하지만 조회 캐시에 넣어 등록된 것처럼 조회된다(spring-messaging 7.0.11) |
| 2026-12-16 00:53~00:59 | (#171 CH-W10, 수정 뒤) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 5m 39s). chat 406건, app 192건 통과, 실패·건너뜀 0 | — |
| 2026-12-16 01:00~01:15 | (#171 CH-W10, S6 반영 뒤 Commit 직전) `./gradlew :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 14m 40s). chat 407건, app 844건 통과, 실패·건너뜀 0 | 주석을 정정하고 Topic이 먼저 등록된 순서의 테스트를 추가했다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 01:35 | (#171 CH-W10, CodeRabbit 2차 대응) 늦은 오류 큐 알림이 해제된 ID를 되살리지 않는지 보는 새 테스트, 수정 전 | 예상한 실패 1건(`ChatPresenceTrackerTest` 20건 중) | 저장 전에 브로커 등록 여부를 확인하지 않았다 |
| 2026-12-16 13:08~13:09 | (#171 CH-W10, 수정 뒤) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 실패(exit 1). chat 359건 중 8건, app 192건 중 177건 | 환경 문제: Docker Desktop이 꺼져 있어 Testcontainers를 쓰는 테스트가 시작하지 못했다. Docker가 필요 없는 접속 상태 테스트는 통과 |
| 2026-12-16 13:10~13:16 | (#171 CH-W10) Docker를 켠 뒤 같은 명령 | 성공(exit 0, BUILD SUCCESSFUL in 5m 37s). chat 407건, app 192건 통과, 실패·건너뜀 0 | 코드는 바꾸지 않고 다시 실행했다 |
| 2026-12-16 13:19~13:32 | (#171 CH-W10, S6 반영 뒤 Commit 직전) `./gradlew :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 13m 43s). chat 407건, app 844건 통과, 실패·건너뜀 0 | 주석과 문서만 정정했다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 13:35 무렵 | (#171 CH-W10, 조회 시간 실험) 저장소 밖 프로그램으로 실제 Spring registry만 만들어 한 스레드로 Topic을 2,000번씩 조회. 연결마다 개인 오류 큐와 Topic 구독 1개씩, Topic 20개 | 중앙값/99%: 한도 0에서 연결 1,000개 0.08ms/0.13ms, 5,000개 0.6ms/1.7ms, 10,000개 1.3ms/3.7ms. 한도 1,024는 약 0.001ms | 로컬 단독 조회 결과이며 서버의 발행 처리량·지연 시간이 아니다. 실제 측정은 CH-BE-11([CH-D049](decisions.md#1-확정-결정) (6)) |
| 2026-12-16 13:54~13:55 | (#171 CH-W10, 조회 캐시 한도 0 적용 전) `./gradlew :modules:chat:test --tests '*ChatPresenceTrackerTest' :app:test --tests '*ChatPresenceIntegrationTest' --continue` | 실패(exit 1). 예상한 실패 3건(app 20건 중: 캐시 한도, 거부된 구독의 조회, 거부된 구독의 메시지 수신). 예상 밖 실패 1건(모듈 21건 중 동시 구독·해제) | 예상 밖 실패: 같은 구독의 등록·해제까지 동시에 처리하게 한 첫 테스트에서 registry 335개, 집계 441개였다. 더 센 연결은 모두 구독을 전부 해제한 연결이다. 원인은 다음 행 |
| 2026-12-16 13:57~14:28 | (#171 CH-W10, 원인 비교 실험) 저장소 밖 프로그램으로 실제 Spring registry와 추적기만 실행. 새 구독 ID, 작업 스레드 6개, 조건마다 연결 6,000개 | 등록 처리 뒤 해제: 어긋남 0(한도 1,024는 발행 초당 0·100·1,000회와 쉬지 않음, 한도 0은 0·100·1,000회). 등록·해제 동시(발행 0·100·1,000회, 3번씩, 모두 54,000건): 더 센 연결 한도 1,024에서 1,009, 한도 0에서 164. 끝난 뒤 조회에 남은 해제된 구독은 1,009와 0 | Spring은 registry에 넣은 뒤 캐시를 고치므로, 그 사이 해제가 끝나면 해제된 구독이 캐시에 들어간다. 기본 캐시에도 있던 문제다. 겹치게 몰아넣은 조건이라 실제 발생 비율이 아니다. 한도 0의 "쉬지 않음"은 시간 초과로 미측정. 사용자 결정으로 동시성 검증은 등록 처리 뒤 해제를 기준으로 하고 나머지는 한계로 기록했다([CH-D049](decisions.md#1-확정-결정) (3)) |
| 2026-12-16 14:29~14:30 | (#171 CH-W10, 한도 0 적용·동시성 테스트 조정 뒤) 13:54와 같은 명령 | 실패(exit 1). 모듈 21건 통과, app 20건 중 1건 실패 | 테스트 도구 문제: 해제한 개인 오류 큐까지 등록되기를 기다렸다. 미수신·개인 오류 단언은 그 전에 통과했다 |
| 2026-12-16 14:31~14:32 | (#171 CH-W10, 대기 방식 수정 뒤) `./gradlew :app:test --tests '*ChatPresenceIntegrationTest'` | 성공(exit 0). app 20건 통과 | 모듈 `ChatPresenceTrackerTest`는 3번 더 통과. 변이 확인: 연결 종료 때 제거를 빼거나 등록 확인을 빼면 동시성 테스트가 실패하고, 원복한 파일이 원본과 같음 |
| 2026-12-16 14:33~14:39 | (#171 CH-W10, 조회 캐시 한도 0 적용 뒤) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 5m 26s). chat 408건, app 194건 통과, 실패·건너뜀 0 | 구독 등록 확인(RECEIPT)과 개인 오류 테스트는 고치지 않고 통과했다 |
| 2026-12-16 14:46~15:00 | (#171 CH-W10, S6 반영 뒤 Commit 직전) `./gradlew :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 13m 49s). chat 408건, app 846건 통과, 실패·건너뜀 0 | 변이 확인: 캐시 한도를 1,024로 되돌리면 `ChatPresenceIntegrationTest` 3건이 실패한다(원복). clean·전체 build·E2E는 미실행 |
| 2026-12-16 15:3x | (#176, CH-W10·CH-FE-04 이월) main GitHub Actions 결과 조회(공개 API) | 3e88d32(#172 PR #174): Backend·Frontend·E2E CI 모두 성공(1회차). 7b0111a(#171 PR #173): Frontend·E2E CI 성공, Backend CI **실패**(1회차, `backend-build`의 Build and test 단계) | 실패한 테스트와 원인은 미확인이다(실행 49734771972, 로그·리포트 조회에 로그인 필요). 수정 범위는 로그 확인 뒤 별도로 정한다 |
| 2026-12-16 16:06~16:07 | (#176 CH-W11) 설정·서비스·예약·PostgreSQL·app 통합 테스트 작성 → 빈 골격으로 `./gradlew :modules:chat:test --tests '*ChatRetentionCleanup*' :app:test --tests '*ChatRetentionCleanup*' --continue` | RED: 예상한 실패. chat 37건 중 35건, app 3건 중 3건(기능 없음) | 통과한 2건은 빈 골격의 반환값·설정과 우연히 맞은 것이다 |
| 2026-12-16 16:20~16:21 | (#176 CH-W11, 첫 구현 뒤) 같은 명령 | 실패(exit 1). chat 37건 중 2건, app 3건 중 1건 | 예상 밖 실패이고 모두 테스트 결함이다(제품 코드 아님). (1) 예약 테스트가 서비스 클래스의 `@EnableConfigurationProperties`로 이미 등록되는 설정 빈을 또 등록했다. (2) 경쟁 테스트가 트랜잭션 프록시에 스텁을 걸어 그 호출이 `MANDATORY` 검사에 걸렸다. 프록시 안쪽 대역에 걸게 고쳤다 |
| 2026-12-16 16:21~16:23 | (#176 CH-W11, 테스트 수정·실행 계획 테스트 추가 뒤) `*ChatRetention*`·`*ChatMessageExpiryPlan*` | 성공(exit 0). chat 43건, app 3건 통과 | 묶음 제한 시간 1초로 실제 DELETE가 잠긴 행을 기다리다 취소되고, 같은 묶음의 잠기지 않은 행도 남는 것을 확인했다 |
| 2026-12-16 16:24 무렵 | (#176 CH-W11, 삭제 문장 비교) 임시 PostgreSQL 17.12 컨테이너에서 만료 5,000건·묶음 1,000건의 `EXPLAIN (ANALYZE, BUFFERS)`를 문장마다 3번(삭제는 롤백) | 실행 시간: `id in (select …)` 10만 행 약 18ms(**테이블 전체 읽기**), 30만 행 3.4~5.3ms, 100만 행 3.1~3.7ms, 300만 행 2.9~3.1ms. `id = any(array(select …))`는 네 크기 모두 1.2~2.5ms이고 인덱스만 썼다. 대상 선정은 두 문장 모두 `ix_chat_messages_created_at` | 로컬에서 한 문장만 실행한 결과이며 운영 처리량이 아니다. 뒤의 문장을 쓰기로 했다. 새 인덱스는 필요하지 않았다. 컨테이너는 삭제했다 |
| 2026-12-16 16:25~16:27 | (#176 CH-W11) 실행 계획 테스트에 "전체 읽기 없음" 조건 추가 → 문장 변경 | RED: 2건 중 1건 실패(10만 행). 변경 뒤 성공(exit 0) | — |
| 2026-12-16 16:27~16:37 | (#176 CH-W11) 변이 4개: 묶음 제한 시간 120초, 같은 시각의 ID 순서 반대로, 경계 `<`, 성공 뒤 횟수 초기화 제거 | 모두 관련 테스트 실패(2건·1건·1건·1건), 원복 확인 | 제한 시간·대상 순서·경계·초기화 테스트가 결함을 잡는지 확인 |
| 2026-12-16 16:38~16:44 | (#176 CH-W11, 리뷰 전) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 6m 7s). chat 448건, app 197건 통과, 실패·건너뜀 0 | `:app:build`·E2E는 아직 미실행 |
| 2026-12-16 16:56~16:57 | (#176 CH-W11, S6 리뷰 반영) `enabled` 값별 예약 여부 테스트 추가, 수정 전 | RED: `ChatRetentionCleanupRunnerTest` 13건 중 3건 실패(`1`·`on`·`yes`) | 설정 변환은 참으로 받지만 `@ConditionalOnProperty`는 문자열 `true`만 인정해 예약하지 않았다. 빈을 항상 만들고 설정 값으로 판단하게 고쳤다 |
| 2026-12-16 16:57 무렵 | (#176 CH-W11, S6 리뷰 확인) 임시 PostgreSQL 17 컨테이너에서 삭제 문장을 `force_generic_plan`으로 실행 | 10만 행 1.086ms, 100만 행 1.360ms. 두 크기 모두 인덱스만 사용 | 로컬 단독 실행이며 운영 처리량이 아니다. 컨테이너는 삭제했다 |
| 2026-12-16 17:00~17:02 | (#176 CH-W11, S6 리뷰 반영 뒤) `*ChatRetention*`(chat)·`*ChatRetentionCleanup*`(app) | 성공(exit 0) | 논리 삭제와 만료 삭제가 같은 행의 잠금을 기다리는 두 순서를 실제 PostgreSQL로 확인하는 테스트를 더했다. 이 두 건은 처음부터 통과했다(기존 동작 확인) |
| 2026-12-16 17:03~17:09 | (#176 CH-W11, S6 리뷰 반영 뒤) `./gradlew :modules:chat:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 6m 10s). chat 458건, app 197건 통과, 실패·건너뜀 0 | `:app:build`·E2E는 아직 미실행 |
| 2026-12-16 17:31~17:43 | (#176 CH-W11, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 12m 6s). app 849건 통과, 실패·건너뜀 0 | 브랜치 기준(7b0111a) 실행이며 main 7d76052(댓글 모듈)와 합친 상태는 실행하지 않았다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 18:05~18:07 | (#176 CH-W11, CodeRabbit 대응) 재시도 간격이 대기 함수에 손실 없이 전달되는지 보는 테스트 5건, 수정 전 → 수정 뒤 `./gradlew :modules:chat:test --tests '*ChatRetentionCleanup*'` | RED: 53건 중 3건 실패(1ns·1.5ms·1초+1ns). 수정 뒤 성공(exit 0) | `toMillis()`가 밀리초 미만을 버려 허용된 짧은 간격이 0이 됐다. 전달 값만 확인하며 실제로 쉬는 시간은 재지 않는다 |
| 2026-12-16 18:09~18:23 | (#176 CH-W11, CodeRabbit 대응, Commit 직전) `./gradlew :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 13m 36s). chat 463건, app 849건 통과, 실패·건너뜀 0 | main 7d76052와 합친 상태는 실행하지 않았다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 18:58 | (#180, CH-W11 이월) main GitHub Actions 결과 조회(공개 API) | 806fc13(#176 PR #179): Backend·Frontend·E2E CI 모두 성공(1회차 실행). 7d76052(#175 PR #177)도 세 CI 모두 성공 | 7b0111a의 Backend CI 실패는 뒤 두 커밋에서 나지 않았다. 그 실패의 원인은 여전히 미확인이다 |
| 2026-12-16 19:13 무렵 | (#180 CH-W14) 동작 없는 시그니처만 둔 상태에서 `./gradlew :modules:chat:test --tests '*in.websocket*'`, `:modules:member:test --tests '*ClientIpResolverTest'` | RED: chat 166건 중 27건, member 18건 중 2건 실패(모두 단언 실패) | 기능이 없어 실패한 것을 확인했다 |
| 2026-12-16 19:15 무렵 | (#180 CH-W14, 구현 뒤) `./gradlew :modules:chat:test --tests '*in.websocket*' :modules:member:test --tests '*member.in.*'` | 성공(exit 0) | — |
| 2026-12-16 19:21 무렵 | (#180 CH-W14) `ChatConnectionSlotServerTest`(chat, 실제 Tomcat)와 app `*ChatConnectionLimit*`·`ChatWebSocketIntegrationTest`·`ModuleBoundaryTest`·`ClientIpTrustedProxyIntegrationTest` | 성공(exit 0). 서버 4건, app 8·34·15·5건 | 정상 연결은 응답 101 → 성립 → 종료 순서이고 종료 통지는 한 번, 400·429에서는 성립·종료 통지가 없다. **101 응답 전송이 실패하는 실제 장애 상황은 재현하지 않았다**(사용자 승인). 그때 쓰는 10초 반환은 `ChatConnectionLimiterTest`로만 확인했다 |
| 2026-12-16 19:23~19:28 | (#180 CH-W14) 변이 6개: 101 확인 제거, 종료 때 반환 안 함, 성립 때 예약 취소 안 함, decorator 미등록, 인가 뒤에 구독을 셈, 자리 검사와 증가 분리 | 모두 관련 테스트 실패(4·7·2·3·3·1건). 운영 코드 20개 파일의 해시로 원복 확인 | 앞선 첫 실행은 명령 오류로 테스트가 돌지 않아 근거로 쓰지 않았다 |
| 2026-12-16 19:29~19:38 | (#180 CH-W14, 리뷰 전) `./gradlew :modules:chat:test :modules:member:test :app:test --tests "com.yhs.livestreaming.chat.*" --tests "*rchitecture*" --tests "*Boundary*" --tests "*Isolation*" --tests "*SecurityChain*" --tests "*ClientIpTrustedProxy*" --tests "*RequestHeaderLimit*" --continue` | 성공(exit 0, BUILD SUCCESSFUL in 9m 13s). chat 494건, member 630건, app 213건 통과, 실패·건너뜀 0 | `:app:build`·E2E는 아직 미실행 |
| 2026-12-16 19:44~19:45 | (#180 CH-W14, S6 리뷰 반영) 통합 테스트의 구독 상한을 기본값이 아닌 5로 바꾸고, 설정 대신 상수 20을 넘기는 변이로 `ChatConnectionLimitIntegrationTest` 실행 | 변이에서 구독 상한 테스트 1건 실패, 원복 확인 | 앞의 테스트는 기본값만 써서 설정이 실제로 적용되는지 확인하지 못했다 |
| 2026-12-16 19:45~19:47 | (#180 CH-W14, S6 리뷰 반영 뒤) `./gradlew :modules:chat:test :app:test --tests '*ChatConnectionLimit*' --continue` | 성공(exit 0, BUILD SUCCESSFUL in 2m 20s). chat 495건, app 8건 통과, 실패·건너뜀 0 | 운영 코드는 바꾸지 않아 나머지 app 테스트는 다시 실행하지 않았다. `:app:build`·E2E는 아직 미실행 |
| 2026-12-16 19:56~20:09 | (#180 CH-W14, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 13m 26s). app 857건 통과, 실패·건너뜀 0 | 브랜치 기준(806fc13) 실행이며 main 38165d2(댓글 작성 API)와 합친 상태는 실행하지 않았다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 20:29~20:44 | (#180 CH-W14, main 38165d2 병합 커밋 67ead87, Push 전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 14m 30s). app 884건 통과, 실패·건너뜀 0 | 댓글 작성 API(#181)와 합친 상태다. clean·전체 build·E2E는 미실행 |
| 2026-12-16 21:02~21:05 | (#180 CH-W14, CodeRabbit 대응) 구독 상한 설정값 1의 기동 실패 테스트 추가, 수정 전 → 최솟값을 2로 바꾼 뒤 `./gradlew :modules:chat:test :app:test --tests '*ChatConnectionLimit*' --tests '*ChatWebSocketIntegrationTest' --continue` | RED: `ChatWebSocketPropertiesTest` 12건 중 1건 실패(1로 기동됨). 수정 뒤 성공(exit 0, BUILD SUCCESSFUL in 2m 57s). chat 496건, app 43건 통과, 실패·건너뜀 0 | 상한 2에서 로그인 연결이 채팅 Topic의 RECEIPT를 받는 것을 실제 서버로 확인했다(개인 오류 큐 등록은 다음 행). 화면(Frontend) 자체는 실행하지 않았다 |
| 2026-12-16 21:07~21:09 | (#180 CH-W14, CodeRabbit 대응 S6 리뷰 반영) 로그인 연결 테스트가 개인 오류 큐의 등록도 확인하게 보강. 설정 2를 실제 상한 1로 바꾸는 변이 → 원복 뒤 앞 행과 같은 명령 | 변이에서 로그인 연결·구독 상한 테스트 2건 실패, 원복 확인. 원복 뒤 성공(exit 0). chat 496건, app 43건 통과, 실패·건너뜀 0 | — |
| 2026-12-16 21:09~21:22 | (#180 CH-W14, CodeRabbit 대응, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 12m 34s). app 885건 통과, 실패·건너뜀 0 | main 38165d2를 병합한 브랜치 기준이다. CodeRabbit CLI·E2E·clean·전체 build는 미실행 |
| 2026-12-16 21:50 | (#184, CH-W14 이월) main GitHub Actions 결과 조회(공개 API) | 8c4e7af(#180 PR #183): Backend·Frontend·E2E CI 모두 성공(1회차) | Backend CI(실행 49798263042)는 처음 조회 때 실행 중이어서 같은 날 22:27 전에 다시 조회해 확인했다 |
| 2026-12-16 22:44 | (#186) main GitHub Actions 결과 조회(공개 API) | 0fd2062(#182 PR #185): Backend·Frontend·E2E CI 모두 성공(1회차) | CH-BE-11 브랜치의 기준 커밋이다 |
| 2026-12-16 밤 | (#186 CH-W12, 구현 전) 부하 판정 코드·`ModuleBoundaryTest`의 chat 경계 규칙 테스트를 동작 없는 상태에서 실행. 측정 환경 보호(`LoadEnvironmentTest`)도 같은 방식 | RED: 판정·경계 25건, 환경 보호 2건이 단언에서 실패. 구현 뒤 통과 | — |
| 2026-12-16 밤 | (#186 CH-W12) `ChatConcurrentUsersIntegrationTest` 첫 실행 | 실패: expected RECEIPT but was MESSAGE | 테스트 가정 오류. 등록과 RECEIPT 사이에 전파된 메시지가 먼저 올 수 있다([CH-D041](decisions.md#1-확정-결정)와 일치). 먼저 온 메시지를 실시간 수신에 넣도록 테스트만 고친 뒤 3회 연속 통과 |
| 2026-12-16 밤 | (#186 CH-W12) 운영 코드를 잠시 바꾼 변이 3개: 삭제 알림 중복, `after` 첫 메시지 누락, 삭제된 메시지 노출 | CH-T033이 첫째·셋째를, CH-T038이 둘째·셋째(단언 보강 뒤)를 검출 | 원본 해시로 원복 확인. 부하 도구도 전파 누락을 일부러 만든 짧은 실행(100연결·10건/s)에서 누락 300건을 정확히 셌다 |
| 2026-12-16 23:34~12-17 01:20 | (#186 CH-W12, CH-T034) `./gradlew :app:chatLoadTest`: 정합성(한도 0·1,024), 기준 부하 8회, 확대 3회, 최대 부하 비교 4회 | 기준 부하 8회 통과. 2,000연결·50건/s는 5회 중 3회 실패. 구독 경쟁에서 집계 오류(한도 0 포함)와 전달 오류(한도 1,024만) | 수치·조건·원인은 2장. 후속 CH-BE-14·CH-BE-15([CH-D061](decisions.md#1-확정-결정)) |
| 2026-12-17 01:29~01:35 | (#186 CH-W12) `./gradlew :modules:chat:test :app:test --tests 'com.yhs.livestreaming.chat.*' --tests '*architecture*' --tests 'chatload.*' --continue --rerun` | 성공(exit 0, BUILD SUCCESSFUL in 6m 11s). chat 496건, app 217건 통과, 실패·건너뜀 0 | CH-T004·T011·T016·T020·T022·T035·T036·T037·T046·T050·T051의 최종 몫과 CH-T033·T038 |
| 2026-12-17 01:40 무렵 | (#186 CH-W12, S6 리뷰 반영) 수신 0건의 지연 판정 테스트를 먼저 추가. 재시작 테스트는 개인 오류 큐를 구독하게 보강하고 같은 식별자에 다른 본문을 보내는 변이 | RED: `RunJudgeTest` 11건 중 1건 실패, 변이에서 `ChatServerRestartRecoveryTest` 실패 | 앞 테스트는 거부된 재전송도 통과시켰다. 원본 해시로 원복 확인 |
| 2026-12-17 01:45~01:52 | (#186 CH-W12, S6 리뷰 반영 뒤 도구 동작 확인) `./gradlew :app:chatLoadTest --args="--runs=100x10@0 --consistency=0 --seconds=5/15/3"` | 성공(exit 0). 회차마다 결과를 쓴다. 부하 실행 통과, 정합성 3회의 등록·해제 경쟁에서 집계 +61, +57, +35, 전달 오류 0 | 도구 확인용이라 2장 판정과 비교에는 넣지 않는다 |
| 2026-12-17 01:52~02:06 | (#186 CH-W12, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 14m 28s). 40 actionable tasks(5 실행·35 up-to-date). app 945건 통과, 실패·건너뜀 0 | WAR 2개에 부하 도구(`chatload`)와 Testcontainers가 없음을 확인. E2E·clean·전체 build는 미실행 |
| 2026-12-17 12:51~13:01 | (#186 CH-W12, CodeRabbit 대응, 수정 전) 부하 도구의 회귀 테스트(`ConsistencyRunTest`·`LoadRunTest`·`StompConnectionTest`·`RunJudgeTest`·`LoadEnvironmentTest`·`ServerProcessTest`·`ChatLoadMainTest`)를 기존 동작에서 실행 | RED: 누락·중복 상쇄, 이전 확인의 늦은 수신, 개인 오류 미집계, 마감 뒤 수신·오류, 구간 밖 SEND, 종료 중복 집계(20,000건 중 54건), 준비 실패 때 남는 소켓·프로세스 등이 모두 실패로 재현 | 수정 뒤 통과. 컨테이너 기동·중지 실패의 정리, HTTP 제한 시간, 표본 수집 종료, 잠금 히스토그램 고정은 회귀 테스트 없이 코드로만 확인 |
| 2026-12-17 13:05~13:08 | (#186 CH-W12, CodeRabbit 대응) `ChatConcurrentUsersIntegrationTest`에 입장 뒤 실시간 수신 단언 추가 → 중간 입장이 끝날 때까지 남은 전송을 멈추는 latch 추가 | 단언만 넣었을 때 실패(입장 뒤 수신 9건, 기준 20건). latch 뒤 `--rerun` 포함 3회 통과 | 이전 테스트는 중간 입장이 전송·삭제와 충분히 겹치지 않아도 통과했다 |
| 2026-12-17 13:08~13:20 | (#186 CH-W12, CH-T034, CodeRabbit 대응) 고친 도구로 `./gradlew :app:chatLoadTest --args="--runs=1000x20,50x10@0 --seconds=5/10/3 --consistency=0,1024"` | 성공(exit 0). 정합성 결과는 2.2절 재측정. 형식이 틀린 항목은 `ABORTED`로 남고 다음 실행이 이어졌으며, 50연결·10건/s의 짧은 동작 확인은 통과 | 기준 부하·확대·최대 부하는 다시 측정하지 않았다(2.1절 재판정) |
| 2026-12-17 13:30 무렵 | (#186 CH-W12, CodeRabbit 대응 S6 리뷰 반영) 업그레이드 중 실패하면 소켓이 닫히는지 테스트 추가. 중간 입장 테스트는 입장 뒤 보낸 메시지를 ID로 대조하게 바꾸고 실시간 수신 하나를 빼는 변이 | RED: `StompConnectionTest` 1건, 변이에서 `ChatConcurrentUsersIntegrationTest` 실패. 수정·원복 뒤 `chatload.*`·`ChatConcurrentUsersIntegrationTest`·`ChatServerRestartRecoveryTest` 통과 | — |
| 2026-12-17 13:41~13:46 | (#186 CH-W12, S6 반영 뒤 도구 확인) `./gradlew :app:chatLoadTest --args="--consistency=0"` | 성공(exit 0). 등록·해제 경쟁에서 집계 +65, +38, +54, 조합별 전달 오류·개인 오류·늦은 수신 0 | 최종 도구로 한도 0만 다시 확인했다 |
| 2026-12-17 13:46~14:04 | (#186 CH-W12, CodeRabbit 대응, Commit 직전) main 5bf2ee6(#188)을 합친 내용으로 `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 17m 25s). 40 actionable tasks 모두 실행. app 1,026건 통과, 실패·건너뜀 0 | 브랜치를 바꾸지 않고 임시 폴더에 만든 병합 결과로 실행. WAR 2개에 `chatload`와 Testcontainers가 없음. CodeRabbit CLI·E2E·clean·전체 build·기준 부하 재측정은 미실행 |
| 2026-12-17 14:30~14:50 | (#186 CH-W12, CodeRabbit 2차 대응) 부하 도구의 판정 시점·오류 구간·토큰 수명·환경 재사용·정리와 동시 사용자 테스트의 대조 보완. `chatload.*`, `ChatConcurrentUsersIntegrationTest`(3회 반복), `ChatServerRestartRecoveryTest`, `ChatSendFixturesTest` | RED: `chatload.*` 72건 중 13건 실패. 수정 뒤 통과. 작성자·본문·삭제 ID를 바꾼 변이 3개와 요청 취소를 뺀 변이 1개는 실패로 검출하고 원복 | 환경 표지가 사라지면 재사용하지 않는 테스트는 기존 코드에서도 통과했다. 재시작 테스트의 정리 실패와 기록 커서 전진 단언은 전용 테스트 없이 코드로 확인 |
| 2026-12-17 14:47~14:50 | (#186 CH-W12, CodeRabbit 2차 대응, 도구 동작 확인) `--runs=50x10@0,,50x10@0 --consistency=bad,,bad --seconds=5/10/3`, `--runs=50x10@0 --seconds=5/900/3` | 50x10 2회 PASS, 빈 항목과 잘못된 한도는 `ABORTED`. 900초 실행은 토큰 수명 부족(필요 918초, 남은 895초)으로 시작하지 않음 | 성능 근거로 쓰지 않는다. 2장의 측정은 다시 하지 않았다 |
| 2026-12-17 14:50~14:58 | (#186 CH-W12, CodeRabbit 2차 대응, S6 전) `:app:test`의 `com.yhs.livestreaming.chat.*`, `chatload.*`, 모듈 경계 테스트 | 264건 통과, 실패·건너뜀 0 | — |
| 2026-12-17 15:00~15:23 | (#186 CH-W12, CodeRabbit 2차 대응, S6 리뷰 반영, Commit 직전) `ChatConcurrentUsersIntegrationTest` 3회, `chatload.*`, `./gradlew :app:build` | 모두 통과. 빌드는 exit 0(BUILD SUCCESSFUL in 16m 43s), 40 actionable tasks 중 4개 실행·36개 up-to-date, app 1,038건 통과, 실패·건너뜀 0 | WAR 2개에 `chatload`와 Testcontainers가 없음. CodeRabbit CLI·E2E·clean·전체 build·부하와 구독 경쟁 재측정은 미실행 |
| 2026-12-17 16:42 이전 | (#186 CH-W12, CodeRabbit 3차 대응) `ServerProcessTest`, `ChatSendFixturesTest` | 6건 통과, 실패·건너뜀 0 | 거부 검사를 DB 삭제 뒤로 옮긴 변이를 기존 테스트는 놓쳤고 고친 테스트는 실패로 검출. 연결 없이 시간 초과된 상황도 제한 시간 안에 실패. 두 변이는 원복(`LoadEnvironment.java`는 앞뒤 SHA-256 일치) |
| 2026-12-17 16:43~17:01 | (#186 CH-W12, CodeRabbit 3차 대응, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 17m 53s). 40 actionable tasks 중 2개 실행·38개 up-to-date. app 1,038건 통과, 실패·건너뜀 0 | WAR 2개에 `chatload`와 Testcontainers가 없음. 부하 재측정·CodeRabbit CLI·E2E·clean·전체 build는 미실행 |
| 2026-12-17 17:00~18:10 | (#186 CH-W12, Backend CI 실패 조사) 60e9456(3회)·8a3361f(1회)의 `Build and test` 실패를 실제 `LoadEnvironment`로 재현. Docker 28.0.4에서 환경을 11번 만들고 닫은 뒤 컨테이너 48개를 띄운 상태(전체 테스트에서 `ChatServerRestartRecoveryTest` 직전과 비슷한 수) | 수정 전 3회 모두 실패(`failed to bind host port for 127.0.0.1 … address already in use`). 컨테이너가 없으면 3회 통과 | 유력한 원인: Redis를 127.0.0.1의 자동 포트로 열면 Docker 28.0.4가 다른 컨테이너가 모든 주소(0.0.0.0)로 쓰는 포트를 골라 기동에 실패한다. CI의 실제 Docker 버전과 최하위 오류 메시지는 확인하지 못했고, 실패한 테스트도 로그 1회분에서만 확인했다 |
| 2026-12-17 20:21~20:28 | (#186 CH-W12, Backend CI 실패 수정) `LoadEnvironment`의 Redis를 127.0.0.1:26379로 고정. `LoadEnvironmentTest`·`ServerProcessTest`·`ChatServerRestartRecoveryTest`(로컬 Docker 29.10.2)와, Docker 28.0.4에서 위와 같은 조건의 환경 기동 3회 | RED: 포트 확인 테스트가 자동 포트(13323)로 실패. 수정 뒤 로컬 12건 통과, 28.0.4에서 3회 모두 기동 | 포트 충돌을 완전히 막지는 않는다. 같은 PC에서 두 환경을 동시에 띄우거나 다른 프로그램이 26379를 쓰면 기동에 실패한다. 포트 범위(20000-29999) 지정은 Docker Desktop이 범위의 포트를 차례로 열어 엔진이 느려져 쓰지 않았다 |
| 2026-12-17 20:29~20:46 | (#186 CH-W12, Backend CI 실패 수정, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 17m 13s). 40 actionable tasks 중 2개 실행·38개 up-to-date. app 1,038건 통과, 실패·건너뜀 0 | WAR 2개에 `chatload`와 Testcontainers가 없음. 수정한 코드의 CI 결과는 아직 없다. 부하 재측정·CodeRabbit CLI·E2E·clean·전체 build는 미실행 |
| 2026-12-17 21:04 조회 | (#186 CH-W12, Backend CI 실패 수정 뒤) 9cc822e의 PR CI | Backend(50045927479)·Frontend(50045927439)·E2E(50045927561) 모두 1회차 성공 | — |
| 2026-12-17 21:05~21:15 | (#186 CH-W12, CodeRabbit 4차 대응) `ServerProcessTest`, `ChatSendFixturesTest` | 6건 통과, 실패·건너뜀 0 | 다른 연결의 실패와 제한 시간 뒤의 응답 전송을 기존 테스트는 통과시켰고, 마지막 연결의 준비가 시작되지 않으면 끝나지 않았다(확인용 60초 제한으로 중단). 고친 테스트는 셋 모두 실패로 검출. 변이는 원복(SHA-256 일치) |
| 2026-12-17 21:16~21:31 | (#186 CH-W12, CodeRabbit 4차 대응, S6 리뷰 반영, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 15m 13s). 40 actionable tasks 중 3개 실행·37개 up-to-date. app 1,038건 통과, 실패·건너뜀 0 | WAR 2개에 `chatload`와 Testcontainers가 없음. 부하 재측정·CodeRabbit CLI·E2E·clean·전체 build는 미실행 |
| 2026-12-17 22:03 | (#197, CH-W12 이월) main GitHub Actions 결과 조회(공개 API) | 4fd3a3f(#186 PR #189): Frontend(50056403202)·E2E(50056403243) CI 성공(1회차). Backend CI(50056403370)는 조회 때 실행 중이라 결과 미확인 | CH-BE-14 브랜치의 기준 커밋이다 |
| 2026-12-17 23:00 | (#197, CH-W12 이월) main Backend CI(50056403370) 재조회(공개 API) | 4fd3a3f: 성공(1회차) | 위 행의 미확인분. 이로써 4fd3a3f의 CI 세 개가 모두 성공이다 |
| 2026-12-17 23:00 | (#197) `:modules:chat:test`와 `:app:test --tests`(`com.yhs.livestreaming.chat.*`·`com.yhs.livestreaming.architecture.*`·`chatload.*`) | 성공. chat 524건, app 300건, 실패·건너뜀 0 | 새 통합 테스트 `ChatOutboundOverloadIntegrationTest` 5건 포함(신규 SEND 거부, 저장된 메시지의 재전송 거부, 최종 상한의 직접 전송, 느린 연결 종료, 전용 실행기). 구현 전에는 5건 모두 실패했고, 공용 실행기가 채널에 들어간 것을 기동 검증이 잡았다 |
| 2026-12-17 23:00 | (#197) 과부하 측정 도구 점검: `--runs=overload:60x40@0` 네 번, 작은 한도(`--outbound=3/4/128KB`·`3/4/4KB`) | 4회 모두 `PASS`. 신규 거부 0~2건, 직접 전송 4,940~5,112건, 누락·중복 0 | 도구 확인용이며 부하 측정 결과가 아니다. 연결 종료는 이 네 번에서 발동하지 않았다. 버퍼 1byte 점검 첫 실행은 `FAILED`(유지된 연결의 누락 864, 복구 뒤 누락 98)였다. 워밍업 중 끊긴 연결 2개를 도구가 유지된 연결로 센 결함이었고, 테스트로 재현해 고쳤다. 고친 뒤 네 번은 종료가 발동해 세션을 연결 번호와 맞추고 재연결·복구까지 됐으나, 워밍업부터 끊겨 판정은 `INVALID`였다. 60명이 60건/s를 보낸 점검은 1인당 10초 10건 제한에 걸려 `FAILED`였다 |
| 2026-12-17 23:04~23:36 | (#197 CH-W15) `:app:chatLoadTest` 7회(승인받은 순서: 1000x20, 과부하 2000x50, 2000x80, 1000x20, 2000x80, 2000x50, 1000x20. 캐시 한도 0) | 7회 모두 `PASS`(기준 3회 CH-D058, 과부하 4회 CH-D065) | 결과와 한계는 3장. 측정용 DB·Redis 컨테이너는 종료됨 |
| 2026-12-17 23:40~23:49 | (#197 CH-W15, S6 리뷰 중) `:modules:chat:test --rerun`과 `:app:test --rerun --tests`(`com.yhs.livestreaming.chat.*`·`com.yhs.livestreaming.architecture.*`·`chatload.*`) | 성공. chat 524건, app 300건, 실패·건너뜀 0 | 리뷰 반영 전 코드 |
| 2026-12-17 23:5x | (#197 CH-W15, S6 반영) `:app:test --tests`(`chatload.Overload*`·`chatload.ThreadDumpsTest`·`*ChatOutboundOverloadIntegrationTest`)와 도구 점검 `overload:60x40@0`(`--outbound=3/4/128KB`) | 성공. 도구 점검 `PASS`, `storedNotInAfterQuery` 0 | 판정 도구 결함을 새 테스트 5건으로 먼저 재현(5건 실패)한 뒤 고쳤다: `after` 조회 누락, 통지 없는 거부, 자원 표본 없음, 재연결 수, 덤프 쓰기 실패. 전체 회귀는 다시 돌리지 않았다 |
| 2026-12-17 23:56~2026-12-18 00:01 | (#197 CH-W15, S6 반영 뒤 별도 승인) `:app:chatLoadTest --args="--runs=overload:2000x80@0"` 1회 | `PASS`. `storedNotInAfterQuery` 0 | 첫 측정에서 남기지 못한 `after` 조회 대조를 고친 도구로 확인. 결과는 3.4절 |
| 2026-12-18 00:15~00:36 | (#197 CH-W15, 리뷰 반영 뒤 최종) `./gradlew :modules:chat:test --rerun :app:build` | 성공(exit 0). chat 524건, app 1,080건, 실패·건너뜀 0 | WAR에 부하 도구(`chatload`)가 들어가지 않음을 확인. 다른 모듈의 테스트, clean·전체 build는 실행하지 않았다. 이 뒤에는 문서만 바꿨다 |
| 2026-12-18 01:27~01:30 | (#197 CH-W15, CodeRabbit 대응, S6 반영 뒤) `:app:test --rerun --tests`(`chatload.*`·`*ChatOutboundOverloadIntegrationTest`) | 성공(exit 0). 122건, 실패·건너뜀 0 | 판정 도구 결함 세 가지와 리뷰에서 찾은 늦은 전달 집계를 테스트로 먼저 재현(8건 실패)한 뒤 고쳤다. 기존 측정에 미치는 영향은 3.5절 |
| 2026-12-18 01:30~01:47 | (#197 CH-W15, CodeRabbit 대응, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 17m 29s). app 1,088건, 실패·건너뜀 0 | WAR 2개에 `chatload` 없음. 운영 코드는 주석만 바뀌어 `:modules:chat:test`는 다시 실행하지 않았다. 고친 도구로 부하를 준 실행, 대규모 재측정, CodeRabbit CLI, E2E, clean·전체 build는 미실행. 이 뒤에는 문서만 바꿨다 |
| 2026-12-18 14:11~14:13 | (#197 CH-W15, CodeRabbit 2차 대응, S6 반영 뒤) `:app:test --rerun --tests`(`chatload.*`·`*ChatOutboundOverloadIntegrationTest`) | 성공(exit 0). 125건, 실패·건너뜀 0 | 복구 전송 간격과 복구 단계의 끊김 처리를 새 테스트로 먼저 재현(2건 실패)한 뒤 고쳤다. 근거 확정 뒤 끊긴 연결을 다시 찾는 테스트는 처음부터 통과했다(끊김 기록이 남는 경로). 연결 종료와 단계 전환이 겹치는 경쟁은 자동 테스트가 없다 |
| 2026-12-18 14:13~14:30 | (#197 CH-W15, CodeRabbit 2차 대응, Commit 직전) `./gradlew :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 16m 38s). app 1,091건, 실패·건너뜀 0 | WAR 2개에 `chatload` 없음. 운영 코드 변경 없음. 기존 측정은 회원 100명·끊김 0·방송 대사 꺼짐이라 영향이 없어 재측정하지 않았다. 고친 도구로 부하를 준 실행, CodeRabbit CLI, E2E, clean·전체 build는 미실행. 이 뒤에는 문서만 바꿨다 |
| 2026-12-18 16:12 | (#205 CH-W16, CH-T053 원인 재현 red, 수정 전 코드) `:modules:chat:test --tests "*SubscriptionRegistrationRaceTest"` | 기대한 실패(exit 1). 2건 모두 실패: 패턴 경로(래치) 실제 등록 false인데 등록 판정 true, 리터럴 경로(캐시 한도 0, 계속 조회하는 스레드) 0.49초 안에 해제가 끝난 뒤 시작한 판정이 "등록됨" 1회 | 판정은 당시 `BrokerSubscriptions`(캐시를 거치는 조회). 대조 기준은 Spring 세션 registry 원본. 패턴 경로는 같은 두 단계 구조의 결정적 재현일 뿐 채팅 경로의 원인 확정이 아니고, 리터럴 경로는 registry 수준의 비결정적 재현이다 |
| 2026-12-18 16:21~16:23 | (#205 CH-W16, 수정 뒤) `:modules:chat:test :app:compileLoadTestJava :app:test --tests`(`chat.*`·`architecture.*`·`chatload.*`) | 실패(exit 1). chat 541건 중 1건: 리터럴 경로 테스트의 "판정 대상 회차 > 0" 검사(85,841회 중 0회) | 결함이 아니라 테스트 설계 문제. 같은 세션의 추가·해제가 직렬화돼 "추가 뒤 해제가 판정 전에 끝나는" 좁은 틈이 생기지 않았다. 대상을 "해제가 추가 뒤에 처리돼 최종 등록이 없는 회차"로 바꾸고 해제를 기다린 뒤의 판정도 본다. app 테스트는 앞 태스크 실패로 실행되지 않았다 |
| 2026-12-18 16:23~16:32 | (#205 CH-W16, 테스트 수정 뒤) 같은 명령 + `--continue` | 성공(exit 0). chat 541건, app 318건, 실패·건너뜀 0. 부하 도구 컴파일 성공 | 실부하 측정(`:app:chatLoadTest`)은 별도 승인 뒤 실행(미실행) |
| 2026-12-18 16:35~17:00 사이(분 미기록) | (#205 CH-W16, 종료 뒤 늦은 SUBSCRIBE red, 수정 전 registry) `:modules:chat:test --tests "*RecordedSubscriptionRegistryTest"` | 기대한 실패(exit 1). 12건 중 1건: 종료 뒤 늦은 SUBSCRIBE가 등록됨(expected false but was true) | 표시 확인을 넣기 전 코드. 같이 쓴 진행 중 추가·세션 한정 테스트는 수정 전에도 통과(기존 동작 확인용) |
| 2026-12-18 17:00~17:20 사이(분 미기록) | (#205 CH-W16, 통합 red, 표시 인터셉터 등록만 임시로 뺀 코드) `:app:test --tests "*ChatSessionEndSubscriptionIntegrationTest"` | 기대한 실패(exit 1). 4건 모두 실패: 끝난 세션이 Spring 세션 registry에 남음 | 처음 형태에서는 정상 DISCONNECT·Topic 1건이 통과했다(연결이 닫히며 Spring이 보내는 두 번째 DISCONNECT가 우연히 정리). 두 DISCONNECT 처리를 모두 기다린 뒤 등록을 풀도록 강화하고 다시 실행한 결과다. 설정은 백업으로 되돌리고 복원을 확인했다 |
| 2026-12-18 ~17:29 종료 | (#205 CH-W16, 종료 표시 구현 뒤) `:modules:chat:test :app:compileLoadTestJava :app:test --tests`(`chat.*`·`architecture.*`·`chatload.*`) `--continue` | 성공(exit 0). chat 543건, app 322건, 실패·건너뜀 0. 부하 도구 컴파일 성공 | 실부하 측정은 별도 승인 뒤(미실행) |
| 2026-12-18 17:42:49~17:48:21 | (#205 CH-W16, CH-T053 최종 코드) `./gradlew :app:chatLoadTest --args="--consistency=0"` | 성공(exit 0). 독립 3회 모두 집계 오류 0, 등록된 구독의 누락·중복 0, 등록되지 않은 구독의 수신 0, 실패·늦은 수신 0 | 결과 4.1절. 원자료 `backend/app/build/chatload/20261218-174254-*`(Git 밖) |
| 2026-12-18 17:48:21~18:02:15 | (#205 CH-W16, CH-T053 최종 코드) `./gradlew :app:chatLoadTest --args="--runs=1000x20@0,overload:2000x80@0,1000x20@0"` | 성공(exit 0). 3회 모두 PASS | 결과 4.2절. 원자료 `backend/app/build/chatload/20261218-174824-*`(Git 밖). 측정 전 다른 세션의 E2E 종료를 사용자가 알려 준 뒤 시작했다. 측정 뒤 남은 측정 컨테이너 없음 |
| 2026-12-18 18:10:09~18:10:19 | (#205 CH-W16, S5, 주석만 바뀐 뒤) 17:29와 같은 범위 명령 | 성공(exit 0). 테스트 입력이 같아 Gradle이 테스트를 다시 실행하지 않았다(UP-TO-DATE, 직전 통과 결과 chat 543·app 322 유지) | 새로 실행한 테스트 없음 |
| 2026-12-18 18:10~18:21 사이(분 미기록) | (#205 CH-W16, S6 지적 반영: heartbeat 끊김 2건·다중 스레드 대조 1건 추가) `:modules:chat:test --tests "*RecordedSubscriptionRegistryTest" :app:test --tests "*ChatSessionEndSubscriptionIntegrationTest"` | 성공(exit 0). 13건, 6건 | |
| 2026-12-18 18:10~18:21 사이(분 미기록) | (#205 CH-W16, 통합 red, 표시 인터셉터 등록만 임시로 뺀 코드) `:app:test --tests "*ChatSessionEndSubscriptionIntegrationTest"` | 기대한 실패(exit 1). 6건 중 5건 실패(정상 DISCONNECT·비정상 종료 4건, heartbeat 끊김의 두 정리 뒤 1건) | heartbeat 끊김의 두 정리 사이 경우는 표시가 아니라 Spring의 두 번째 정리가 지우는 경로라 통과(예상대로). 설정은 백업과 바이트 단위로 같게 복원 |
| 2026-12-18 18:21:19~18:30:33 | (#205 CH-W16, S6 반영 뒤 S5) `:modules:chat:test :app:compileLoadTestJava :app:test --tests`(`chat.*`·`architecture.*`·`chatload.*`) `--continue` | 성공(exit 0). chat 544건, app 324건, 실패·건너뜀 0. 부하 도구 컴파일 성공 | S6 반영은 테스트 추가와 주석·문서 수정이며 운영 동작 변경 없음. 실부하는 다시 재지 않았다 |
| 2026-12-18 18:41:42~18:56:55 | (#205 CH-W16, Commit 직전) `./gradlew :app:build` | 성공(exit 0). app 1,098건, 실패·건너뜀 0 | WAR 2개에 `chatload` 없음. 기준은 이 브랜치 작업 트리(merge-base d241374). main의 6e0ea7e(#203)·9bbac45(#204)는 반영하지 않은 상태다. clean·전체 build, E2E는 미실행 |
| 2026-12-18 19:35 | (#205 CH-W16, CodeRabbit 대응: 종료 신호 선기록·브로커 스레드 실패 전달) `:app:test --tests "*ChatSessionEndProbesTest" --tests "*ChatSessionEndSubscriptionIntegrationTest"` | 실패(exit 1). 관찰 장치 검증 5건 중 1건: 시간 초과 경우에서 테스트 쪽 반환 대기(200ms)가 등록 쪽 해제 대기(200ms)보다 먼저 끝나 원인이 붙지 않음. 통합 6건 통과 | 테스트 도우미의 대기 시간 설계 문제. 반환 대기를 늘려 다시 실행 |
| 2026-12-18 19:35:57 | (#205 CH-W16, 같은 대응, 반환 대기 수정 뒤) 같은 명령 | 성공(exit 0). 관찰 장치 검증 5건, 통합 6건 | 시간 초과·작업 스레드 예외를 일부러 일으켜 테스트 스레드에서 실패하는 것을 확인. 지연 콜백은 "초기화 뒤 다른 세션 ID의 신호가 섞이지 않음"까지만 확인했고 실제 도착 시점은 재현하지 않았다 |
| 2026-12-18 19:36~19:37 사이(분 미기록) | (#205 CH-W16, 통합 red, 표시 인터셉터 등록만 임시로 뺀 코드) `:app:test --tests "*ChatSessionEndSubscriptionIntegrationTest"` | 기대한 실패(exit 1). 6건 중 5건 실패(18:10~18:21 행과 같음) | 관찰 장치를 바꾼 뒤에도 결함을 잡는지 확인. 설정은 백업과 바이트 단위로 같게 복원 |
| 2026-12-18 19:38:20~19:46:22 | (#205 CH-W16, CodeRabbit 대응 뒤 S5) `:modules:chat:test :app:compileLoadTestJava :app:test --tests`(`chat.*`·`architecture.*`·`chatload.*`) `--continue` | 성공(exit 0). chat 544건, app 329건, 실패·건너뜀 0. 부하 도구 컴파일 성공 | 운영 코드 변경 없음. 실부하 재측정·E2E는 사용자 결정으로 생략 |
| 2026-12-18 19:46~19:48 사이(분 미기록) | (#205 CH-W16, S6 반영: 본문 실패 시 브로커 쪽 실패 덧붙임·정리 훅 예외 기록·반환 대기 여유 5초·이름) 19:35와 같은 명령 | 성공(exit 0). 관찰 장치 검증 6건, 통합 6건 | |
| 2026-12-18 19:48:02~20:06:48 | (#205 CH-W16, CodeRabbit 대응 Commit 직전) `./gradlew :app:build` | 성공(exit 0). app 1,104건, 실패·건너뜀 0 | WAR 2개에 `chatload` 없음. main 미병합(merge-base d241374). clean·전체 build, E2E는 미실행 |
| 2026-12-18 21:56 | (#209 CH-FE-05, 이월) main 1641d17(#207) GitHub Actions(Backend·Frontend·E2E) 결과 확인 | **미확인**(이 PC에 `gh` 없음, 사용자 지시로 미확인 기록) | 이월 정리: CH-W16(#207)·CH-FE-08(#187)·FE-W32(#202) 완료 표시는 PROGRESS에 반영 |
| 2026-12-19 19:55~19:57 | (#209 CH-FE-05, CH-T012 사전 검증) 호스트 Caddy 방식([media-protocol](../streaming/media-protocol.md) 5.1.1) `DEVICE_CADDY_MODE=host SMOKE_MAILPIT_URL=… bash infrastructure/docker/streaming/smoke-device.sh` | 성공(exit 0). PASS 111 / FAIL 0 / SKIP 0. **HTTP Upgrade**: `/ws/chat`(이 출처 Origin) 101, Origin 없음 403(Spring), `/ws/chat/x`·`/ws`·`/ws/other`는 Spring 미전달. **STOMP CONNECT**: 비로그인 연결 CONNECTED | 설정 근거(같은 PC). Caddy v2.11.9 공식 zip을 같은 릴리스 `checksums.txt`의 SHA-512로 확인. env 파일·Caddy 데이터는 저장소 밖. Control API 호스트 포트는 Windows 예약 범위(9970-10069)를 피해 19997로 바꿈(`SMOKE_INTERNAL_PORTS`에 더함). 방화벽은 caddy.exe·TCP 8443·LocalSubnet·Private 규칙만 임시로 추가 |
| 2026-12-19 20:00~20:02 | (#209 CH-FE-05, CH-T012 사전 검증) PC 헤드리스 Chromium(Pixel 7 에뮬레이션)으로 LAN 출처에서 Android용 계정 로그인 → 채팅 전송 → PC 화면 자동 답장 수신 | 성공 2회, 실패 1회. 실패는 같은 계정을 30초 안에 다시 로그인해 `POST /api/v1/auth/login` 429(Caddy 접근 로그)였고 1분 뒤 다시 실행해 통과. 제품 결함 아님 | 실기기 아님(준비 확인). Caddy 재시작(CA 다운로드 on) 뒤 PC 화면 재연결도 이 확인으로 봄 |
| 2026-12-19 20:05~20:09 | (#209 CH-FE-05, CH-T012 실측, [CH-D068](decisions.md#1-확정-결정)) Android 실기기 Chrome: 루트 CA 설치 → `https://<LAN IP>:8443/broadcasts/<id>` 접속·로그인·OTP → 채팅 1건 전송 / PC Chromium: 같은 방송 화면에서 수신 시 자동 답장 | **통과**. Android → PC: Android 메시지가 PC 화면에 도착(20:09:25). PC → Android: PC 답장이 Android 화면에 보임(사용자 확인). Caddy 접근 로그에서 PC가 아닌 출발지·Android User-Agent로 `/ca/root.crt` 200, `/ws/chat` 101(2회), 로그인 200, OTP 확인 200 | 실측 근거(다른 기기). 주소 원문은 기록하지 않음. 정리: Caddy·MediaMTX·Backend·스텁 종료, 컨테이너 중지(Volume 유지), 방화벽 규칙 삭제 확인, 비밀 env 파일 삭제. 내부 CA 개인 키가 있는 Caddy 데이터 폴더는 사용자 승인 뒤 삭제(2026-12-19). Android 루트 CA 제거는 사용자가 완료를 알림(2026-12-19) |
| 2026-12-19 20:27:53~20:44:09 | (#209 CH-FE-05, Commit 직전) `./gradlew -p backend :app:build --no-daemon` | 성공(exit 0, BUILD SUCCESSFUL in 16m 14s) | Backend 코드 변경 없음(빌드 정책상 Commit 직전 필수). clean·전체 build 안 함 |
| 2026-12-24 11:18 | (#238 CH-W17, S3 RED, 수정 전 코드) `./gradlew :app:test --tests '*ChatOutboundOverloadIntegrationTest.errorIsSent*' --tests '*ChatOutboundOverloadIntegrationTest.connectionIsClosedWithout*'` | 기대한 RED 2건: 앞 전송이 진행 중일 때 ERROR를 보내기 전에 연결이 닫힘, 마감 전에 바로 닫힘 | 쓰기를 latch로 멈춰 결함을 매번 재현한다. 단위 테스트는 Spring 동작 그대로인 뼈대에서 41건 중 20건 RED |
| 2026-12-24 11:2x~11:3x | (#238 CH-W17, 구현 중) `:modules:chat:test`, 새 단위 테스트 반복 | 중간 실패 3건을 고친 뒤 통과: 재시도가 끝난 것으로 잘못 본 판정, 타이머와 마감 확인의 시계 차이, 100ms 예약이 취소 전에 실행됨 | 모두 테스트의 시간 판정 문제였다. 여유를 넓힌 뒤 CPU 부하 상태에서 3회 연속 통과 |
| 2026-12-24 11:37~11:46 | (#238 CH-W17, S5) `./gradlew --parallel --continue :modules:chat:cleanTest :modules:chat:test :app:cleanTest :app:test --tests 'com.yhs.livestreaming.chat.*' --tests '*ModuleBoundaryTest'` | 성공(exit 0). chat 597건, app 220건 통과, 실패·건너뜀 0 | 실제 Tomcat 측정: 막힌 연결 1건은 마감 뒤 72ms(앞선 실행 53ms), 동시 만료 40건은 4건씩 약 51ms 간격으로 끝나 11:2x 측정에서 모두 513ms, 종료 실행기가 막히면 마감 뒤 19.0초에 1006 |
| 2026-12-24 11:37~11:46 | (#238 CH-W17, 저장소 밖 복사본) 6d46910에 수정 코드를 넣고 구독 확인(RECEIPT) 전송을 최대 20ms 무작위로 늦춰 `ChatConnectionLimitIntegrationTest`의 구독 상한 테스트를 300회 반복 | 300회 통과. ERROR를 쓴 스레드는 outbound 285회·HTTP 15회(앞 전송과 겹친 경우가 285회) | 같은 클래스의 연결 상한 테스트 5건은 실험용 설정(IP당 1,000)이라 실패했고 판단에 쓰지 않았다. 원래 설정에서는 위 행처럼 통과 |
| 2026-12-24 11:53~12:01 | (#238 CH-W17, S6 반영 뒤 S5) 위 S5와 같은 명령 재실행 | 성공(exit 0, BUILD SUCCESSFUL in 7m 57s). chat 601건, app 220건 통과, 실패·건너뜀 0 | S6 반영: 닫히는 중인 연결의 새 메시지를 인가 검사 전에 버림, 쓰기 실패 뒤의 ERROR 요청은 바로 종료(두 테스트 RED → GREEN). 실제 Tomcat 측정: 막힌 연결 1건은 마감 뒤 65ms, 동시 만료 40건은 모두 514ms, 종료 실행기가 막히면 마감 뒤 19.0초에 1006. |
| 2026-12-24 12:11 | (#238 CH-W17, 저장소 밖 복사본, S6 반영 뒤·쓰기 `Error` 처리 수정 전 코드) 위 300회 반복 재실행 | 300회 통과. ERROR를 쓴 스레드는 outbound 294회·HTTP 6회 | 실험용 설정 때문에 실패한 연결 상한 테스트 5건은 위와 같고 판단에 쓰지 않았다 |
| 2026-12-24 12:10~12:35 | (#238 CH-W17, Commit 직전) `./gradlew --parallel :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 24m 46s, 41 actionable tasks: 4 실행·37 up-to-date). app 1,389건 통과, 실패·건너뜀 0 | 구현 대상 App build. 앞부분에 저장소 밖 300회 반복이 함께 돌았다. clean·전체 build는 하지 않았다 |
| 2026-12-24 12:3x | (#238 CH-W17, 재시도 소진 확인) `:modules:chat:test`의 새 테스트 3건 | 2건은 바로 통과(재시도 소진 뒤 막힌 쓰기가 끝나면 보내던 스레드가 닫음, 실제 Tomcat에서는 마감 뒤 19.0초에 1006). 1건 RED: 쓰기가 `Error`로 끝나면 실패로 기록하지 않아 재시도까지 소진되면 닫을 스레드가 없음 | `Error`도 실패로 기록하도록 고침 |
| 2026-12-24 12:39~12:43 | (#238 CH-W17, 위 수정 뒤) `./gradlew --parallel --continue :modules:chat:cleanTest :modules:chat:test :app:cleanTest :app:test --tests '*ChatOutboundOverloadIntegrationTest' --tests '*ChatConnectionLimitIntegrationTest' --tests '*ChatWebSocketIntegrationTest' --tests '*ModuleBoundaryTest'` | 성공(exit 0). chat 604건, app 74건 통과, 실패·건너뜀 0 | 저장소 밖 300회 반복은 이 수정 뒤 다시 하지 않았다(사용자 결정) |
| 2026-12-24 12:46~13:09 | (#238 CH-W17, 커밋 b1bbf2e의 코드, Commit 직전) `./gradlew --parallel --continue :modules:chat:cleanTest :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 22m 51s, 44 actionable tasks: 7 실행·37 up-to-date). chat 605건, app 1,389건 통과, 실패·건너뜀 0 | 직전에 종료 중 다른 `Error`가 원래 쓰기 `Error`를 덮는 경우를 고침(테스트 1건 RED → GREEN). clean·전체 build, 부하 측정은 하지 않았다 |
| 2026-12-24 13:3x | (#238 CH-W17, 코드 리뷰 반영) `:modules:chat:test`의 새 테스트를 수정 전 코드와 변이로 확인 | RED: 앞 프레임이 시간을 쓴 뒤 마감 후에 ERROR를 다 쓰면 1002로 닫힘. 종료 권리를 얻기 전에 마감을 확인하는 구현은 권리를 기다리는 동안 지난 마감을 놓침. 재시도 취소 확인을 없애면 새 취소 테스트가 실패 | 권리를 얻은 뒤 마감을 확인하도록 고침. 이전 재시도 취소 테스트는 첫 타이머를 500ms로 늦춰 재시도 전에 취소돼도 통과했다. ERROR 순서 통합 테스트는 서버의 거부 처리를 1.5초 늦추면 실패했다(저장소 밖 복사본) |
| 2026-12-24 13:36~13:45 | (#238 CH-W17, 위 수정 뒤) `./gradlew --parallel --continue :modules:chat:cleanTest :modules:chat:test :app:cleanTest :app:test --tests 'com.yhs.livestreaming.chat.*' --tests '*ModuleBoundaryTest'` | 성공(exit 0, BUILD SUCCESSFUL in 8m 53s). chat 609건, app 220건 통과, 실패·건너뜀 0 | 저장소 밖 300회 반복, 부하 측정, E2E는 다시 하지 않았다(사용자 결정) |
| 2026-12-24 14:02~14:26 | (#238 CH-W17, 자체 리뷰의 테스트 보강 뒤 최종 코드, Commit 직전) `./gradlew --parallel --continue :modules:chat:cleanTest :modules:chat:test :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 24m 8s, 44 actionable tasks: 4 실행·40 up-to-date). chat 610건, app 1,389건 통과, 실패·건너뜀 0 | 보강: 뒤늦은 마감 종료의 순서, 마감 테스트의 시간 여유(3초), 거부 뒤 요청의 도착 확인. clean·전체 build는 하지 않았다 |
| 2026-12-24 14:4x | (#238 CH-W17, 코드 리뷰 2차, 저장소 밖 복사본) SEND 처리를 2초 늦추고 `ChatOutboundOverloadIntegrationTest`의 마감 종료 테스트 비교 | SEND 전부터 재던 기존 테스트는 12.25초로 실패, 막힌 쓰기의 시작부터 재면 10.02초로 통과 | 테스트의 측정 시작을 막힌 쓰기의 시작으로 바꿈. 운영 코드와 판정 범위(9.9~11.5초)는 그대로 |
| 2026-12-24 14:44~15:06 | (#238 CH-W17, 위 테스트 수정 뒤, Commit 직전) `./gradlew --parallel :app:build` | 성공(exit 0, BUILD SUCCESSFUL in 21m 57s, 41 actionable tasks: 2 실행·39 up-to-date). app 1,389건(채팅·모듈 경계 220건 포함) 통과, 실패·건너뜀 0 | app 테스트 코드만 바뀌어 chat 모듈 테스트는 다시 실행하지 않았다. clean·전체 build는 하지 않았다 |
| 2026-12-25 22:30경 | (#257 CH-W13) 순서를 일부러 깨고 `./gradlew :modules:chat:test --tests '*ChatDonation*'`: ① 현재 시각을 후원 ID 조회보다 먼저 읽기 ② 전파를 커밋 전에 하기 | 의도한 실패: ① 3건 ② 4건 | CH-T030·CH-T031의 순서 검증이 결함을 잡는지 확인. 확인 뒤 원본으로 되돌리고 파일이 같음을 확인 |
| 2026-12-25 22:38~22:51 | (#257 CH-W13) `./gradlew :modules:chat:test --rerun :app:test --rerun --tests 'com.yhs.livestreaming.chat.*' --tests 'com.yhs.livestreaming.donation.*' --tests '*ModuleBoundaryTest' --tests '*OpenApi*'` | 통과(13분 16초): chat 646, app 430. 실패·건너뜀 0 | CH-T030·CH-T031·CH-T055·CH-T056. 화면(CH-T057)은 [frontend/chat regression-log](../frontend/chat/regression-log.md). 로컬 E2E·부하 측정·이전 버전 롤백 실측은 미실행 |
| 2026-12-25 22:59~23:03 | (#257 CH-W13, 자체 리뷰 반영 뒤) `./gradlew :modules:chat:test --rerun :app:test …` | chat 648건 통과. App은 새 테스트의 컴파일 오류로 **실행되지 않음** | Java 17에 없는 `List.reversed()`를 테스트에 썼다. 고친 뒤 다음 행 |
| 2026-12-25 23:06~23:07 | (#257 CH-W13, 자체 리뷰 반영 뒤) `./gradlew :app:test --rerun --tests 'com.yhs.livestreaming.chat.ChatDonation*' --tests '…ChatHistoryApi*' --tests '…ChatMessageDelete*' --tests '*ModuleBoundaryTest' --tests '*OpenApi*'` | 통과: app 131. 실패·건너뜀 0 | 후원자 ID 검사(수정 전 2건 실패 확인), 동시 전달의 대기 2건 확인, 후원이 섞인 양방향 커서(CH-T055 (4)) 추가 |
| 2026-12-25 23:38~23:59 | (#257 CH-W13, Commit 직전) `./gradlew :app:build` | 성공(21분 10초). app 150개 클래스 1,557건, 실패·건너뜀 0. 42 tasks(2 실행·40 up-to-date) | 뒤에는 이 기록만 추가. clean·전체 build와 로컬 E2E는 미실행 |
| 2026-12-26 00:04~00:07 | (#257 CH-W13, #254를 병합한 main bd62d32와 합친 사본) `:app:test --tests '*OpenApi*' --tests '*ModuleBoundaryTest' --tests '*ChatDonationIntegrationTest' --tests '*ChatHistoryApiIntegrationTest' --tests '*PublicDonationApiIntegrationTest' --tests '*DonationSummaryLimitIntegrationTest' --tests '*LiveStreamingApplicationTests'`. OpenAPI 스냅샷에서 FE 타입을 다시 생성해 비교 | 성공(3분 7초). app 17개 클래스 172건, 실패·건너뜀 0. FE 타입 일치 | 충돌은 donation 문서 3개뿐이고 코드는 자동으로 합쳐졌다. 합친 코드의 `:app:build`와 FE 테스트·타입 검사는 미실행(CI에서 확인) |
| 2026-12-26 00:46 | (#257 CH-W13, CodeRabbit 리뷰 대응) 구현 전 실패 확인(RED): `:modules:chat:test --tests '*ChatDonationServiceTest'` | 의도한 실패. 24건 중 3건(저장·커밋 실패와 잠금 초과의 로그 없음) | 구현 뒤 통과 |
| 2026-12-26 00:51~00:56 | (#257 CH-W13, CodeRabbit 리뷰 대응) `:modules:chat:test :app:test --tests '*ChatDonation*'` | 성공(4분 35초). chat 57개 클래스 649건, app 10건, 실패·건너뜀 0 | CH-T056. `:app:build`는 미실행 |
| 2026-12-26 01:03 | (#257 CH-W13, CH-D077) 구현 전 실패 확인(RED): `:app:test --tests '*ChatDonationIntegrationTest' --tests '*ChatOpenApi*' --tests '*ChatHistoryApi*'` | 의도한 실패. 43건 중 4건(`senderId`에 회원 ID가 나감, 명세가 null을 허용하지 않음) | 구현 뒤 통과 |
| 2026-12-26 01:15~01:27 | (#257 CH-W13, CodeRabbit 리뷰 대응 뒤) `:modules:chat:test :app:test --tests '*chat*' --tests '*OpenApi*' --tests '*ModuleBoundaryTest'` | 성공(12분 35초). chat 57개 클래스 649건, app 65개 클래스 461건, 실패·건너뜀 0 | CH-T055·CH-T056·CH-T058. #256 병합과 마이그레이션 번호 변경 전 코드 |
| 2026-12-26 01:29~01:53 | (#257 CH-W13, Commit 직전. CodeRabbit 리뷰 대응 코드와 #256을 병합한 main 709ffe5를 합친 사본, 마이그레이션 `V20261227_2`) `:modules:chat:test :app:build` | 성공(23분 31초). chat 57개 클래스 649건, app 154개 클래스 1,645건, 실패·건너뜀 0, war 생성 | 이 뒤 바뀐 파일은 문서뿐이다. 로컬 E2E는 미실행 |
| 2026-12-27 17:31~17:33 | (#279 RC-W10) 구현 전 실패 확인(RED): `:modules:chat:test` 4개 클래스(`ChatHistoryServiceTest`·`ChatMessageHistoryQueryTest`·`UtcInstantEditorTest`·`ChatHistoryFromConcurrencyTest`), `:app:test --tests '*ChatHistoryApiIntegrationTest' --tests '*ChatOpenApiIntegrationTest'` | 의도한 실패. chat 100건 중 58건, app 57건 중 25건 | 동작 없는 껍데기에서 실행. 17:34에 구현 뒤 같은 대상 통과 |
| 2026-12-27 17:36~17:56 | (#279 RC-W10) `CHAT_REPLAY_INDEX_MEASUREMENT=true`로 `ChatReplayStartIndexPlanTest` 3회(뒤의 2회가 최종 데이터), `ChatReplayStartIndexBuildTest`와 겹침 비교 2회 | 측정 완료 | CH-T061. 결과는 [5장](#5-시각-기준-조회-인덱스-측정-ch-t061-issue-279) |
| 2026-12-27 18:02 | (#279 RC-W10) 마이그레이션 추가 전 실패 확인(RED): `:modules:chat:test --tests '*ChatReplayStartMigrationTimeoutTest' --tests '*ChatReplayStartIndexTest'` | 의도한 실패. 3건 모두(55P03 없음, 이력 없음, 28,501행 읽음) | 마이그레이션 `V20261227_4` 추가 뒤 통과 |
| 2026-12-27 18:02~18:07 | (#279 RC-W10) `:modules:chat:test` | 성공(4분 21초). 713건, 실패 0, 건너뜀 3(측정 전용) | CH-T059·CH-T060·CH-T061 chat 몫 |
| 2026-12-27 18:09~18:10 | (#279 RC-W10) `:app:openApiSnapshot`, `npm run api:generate`, `npm run typecheck`, `npx vitest run generateApiTypes` | 성공. FE 테스트 4건 | 스냅샷과 생성 타입은 `from`과 관련 설명만 바뀜 |
| 2026-12-27 18:10~18:19 | (#279 RC-W10) `:app:test --tests '*chat*' --tests '*architecture*' --tests '*OpenApi*' --tests '*openapi*'` | 성공(9분 16초). 65개 클래스 487건, 실패·건너뜀 0 | CH-T059·CH-T060 app 몫, 모듈 경계. `:app:build`·E2E는 미실행 |
| 2026-12-27 18:25 | (#279 RC-W10, S6 리뷰 반영 뒤) `:modules:chat:test --tests '*ChatReplayStart*' --tests '*ChatMessageHistory*' --tests '*ChatHistory*'` | 성공. 71건, 실패 0, 건너뜀 3(측정 전용) | 마이그레이션·쿼리의 주석과 문서만 바뀜 |
| 2026-12-27 18:37~18:59 | (#279 RC-W10, Commit 직전) `./gradlew :app:build` | 성공(22분 20초). app 160개 클래스 1,718건, 실패·건너뜀 0. 42 tasks(6 실행·36 up-to-date) | 뒤에는 이 기록만 추가. 기준은 이 브랜치 작업 트리(5495ceb), main d320bf4 미병합. clean·전체 build·E2E·FE 전체 테스트는 미실행 |
| 2026-12-27 19:20 | (#279 RC-W10, CodeRabbit 리뷰 대응) `:app:test --tests '*ChatHistoryApiIntegrationTest'` | 성공(41초). 53건, 실패·건너뜀 0 | 테스트의 기준 날짜를 한 번만 읽게 바꿈. 자정을 넘기는 상황은 재현하지 않음 |
| 2026-12-27 20:04~20:28 | (#279 RC-W10, CodeRabbit 리뷰 대응) `CHAT_REPLAY_LOAD_MEASUREMENT=true`로 `:modules:chat:test --tests '*ChatReplayFromLoadTest'` 2회 | 측정 완료(11분, 11분 52초). 요청 오류 0. 1회차는 측정 도구의 문제로 판단에 쓰지 않음 | 결과는 [5.6절](#56-동시-from-조회의-영향). 운영 코드 변경 없음 |
| 2026-12-27 20:33~20:36 | (#279 RC-W10, CH-D083 구현 전) 새 테스트를 제한이 없는 코드로 실행 | 의도한 실패. 모듈 55건 중 6건, app 7건 중 4건 | 제한·기본값·503 명세가 없어서 실패 |
| 2026-12-27 20:38~20:39 | (#279 RC-W10) `:app:openApiSnapshot`, `npm run api:generate`, `npm run typecheck`, `npx vitest run generateApiTypes` | 성공. FE 테스트 4건 | 스냅샷과 생성 타입은 503 응답만 추가됨 |
| 2026-12-27 20:41 | (#279 RC-W10, CH-T062) 코드를 네 가지로 깨뜨려 실행: `@Transactional` 부착, 거부할 때도 허가 반환, 허가 반환 누락, 입력 검사를 허가 뒤로 | 네 가지 모두 의도한 테스트가 실패. 원래 코드는 통과 | 깨뜨린 코드는 되돌림 |
| 2026-12-27 20:43~20:45 | (#279 RC-W10) `CHAT_REPLAY_LOAD_MEASUREMENT=true`로 `:modules:chat:test --tests '*ChatReplayFromLoadTest.제한*'` | 측정 완료(2분 47초). 요청 오류 0 | 결과는 [5.6절](#56-동시-from-조회의-영향)의 "제한을 적용한 뒤" |
| 2026-12-27 20:46~21:00 | (#279 RC-W10, CH-D083 구현 뒤) `:modules:chat:test :app:test --tests '*chat*' --tests '*architecture*' --tests '*OpenApi*' --tests '*openapi*'` | 성공(13분 27초). 모듈 65개 클래스 725건(실패 0, 건너뜀 5는 측정 전용), app 66개 클래스 491건(실패·건너뜀 0) | CH-T062: `ChatHistoryServiceTest` 44건, `ChatHistoryPropertiesTest` 4건, `ChatHistoryFromLimitIntegrationTest` 4건, `ChatOpenApiIntegrationTest` 4건. 뒤에는 `ChatHistoryService` 클래스 주석과 문서만 바뀜 |
| 2026-12-27 21:01~21:23 | (#279 RC-W10, CodeRabbit 대응 Commit 직전) `./gradlew :app:build` | 성공(22분 23초). app 161개 클래스 1,722건, 실패·건너뜀 0. 42 tasks(5 실행·37 up-to-date) | 기준은 이 브랜치 작업 트리(4afa239, main d320bf4 병합됨). 뒤에는 문서만 바뀜. clean·전체 build·E2E·FE 전체 테스트는 미실행 |
| 2026-12-30 00:40~00:42 | (#289 CH-W18) 구현 전 실패 확인(RED): `:modules:chat:test --tests '*ChatPresenceTrackerTest'` | 의도한 실패. 조회 횟수 검사(조회 19,491번, 등록·해제 4,667번), 종료 처리가 없을 때 조회 스레드 종료 테스트 2건 | CH-T027. 구현 뒤 통과 |
| 2026-12-30 00:42~00:45 | (#289 CH-W18, 저장소 밖 재현 코드) 첫 호출이 겹치는 `MethodParameter.getParameterName()`을 `spring-core` 7.0.11과 7.0.12로 실행 | 7.0.11은 5회 모두 `null` 발생, 7.0.12는 5회 모두 0번 | 결과는 [6.1절](#61-첫-요청의-500-오류) |
| 2026-12-30 00:58~01:05 | (#289 CH-W18, Boot 4.1.4) `:app:test --tests '*ChatHistoryFromLimitIntegrationTest'` 10회 반복 | 10회 모두 성공. 4건씩, 실패·건너뜀 0 | CH-T062 |
| 2026-12-30 01:09 | (#289 CH-W18) 밀린 조회 수의 상한을 넣기 전 실패 확인(RED): `:modules:chat:test --tests '*ChatPresenceTrackerTest'` | 의도한 실패. 상한 검사(3회 중 3회), 조회가 실패하면 등록·해제가 끝나지 않는 경우 | 구현 뒤 24건 통과(3회) |
| 2026-12-30 01:12~01:18 | (#289 CH-W18, 저장소 밖) 최종 테스트 코드를 CPU 12·4·2·1개에서 100회씩 실행 | 400회 모두 통과 | 결과는 [6.2절](#62-접속자-수-동시성-테스트의-시간-초과) |
| 2026-12-30 01:18~01:19 | (#289 CH-W18) `ChatPresenceTracker`를 네 가지로 깨뜨려 실행: 등록 확인, 종료 표시, 종료 때 정리, 해제 때 등록 확인을 하나씩 제거 | 네 가지 모두 의도한 테스트가 실패. 동시성 테스트는 등록 확인·종료 때 정리를 잡고, 나머지 둘은 같은 클래스의 다른 테스트가 잡는다. 수정 전 테스트로도 결과가 같다 | 깨뜨린 코드는 되돌림(해시 일치) |
| 2026-12-30 01:19~01:23 | (#289 CH-W18, Boot 4.1.4) `:modules:chat:test` | 성공(3분 47초). 729건, 실패 0, 건너뜀 5(측정 전용) | `RecordedSubscriptionRegistryTest` 13건·`SubscriptionRegistrationRaceTest` 3건 포함 |
| 2026-12-30 01:25~01:31 | (#289 CH-W18, S5) `:modules:chat:test`와 `:app:test --tests`(`ChatHistoryFromLimit`·`ChatWebSocket`·`ChatPresence`·`ModuleBoundaryTest`) | 성공(5분 58초). chat 729건(실패 0, 건너뜀 5는 측정 전용), app 91건(실패·건너뜀 0) | S6 전 코드 |
| 2026-12-30 01:33~01:35 | (#289 CH-W18, S6 반영) `finish()`가 조회 스레드를 깨우지 않게 바꿔 `:modules:chat:test --tests '*ChatPresenceTrackerTest'` 3회 | 의도한 실패(3회 모두 2건). 원래 코드는 24건 통과 | 조회 스레드 종료 테스트가 대기 상태를 확실히 만든 뒤 검사하게 고침 |
| 2026-12-30 01:35~01:39 | (#289 CH-W18, S6 반영 뒤 S5) `:modules:chat:test` | 성공(4분 2초). 729건, 실패 0, 건너뜀 5(측정 전용) | |
| 2026-12-30 01:39~02:09 | (#289 CH-W18, Commit 직전, Boot 4.1.4) 8개 모듈의 `:modules:<모듈>:test`와 `:app:build`(win64 FFmpeg) | 성공(29분 55초, 59 actionable tasks: 19 실행·40 up-to-date). 모듈 4,337건(실패 0, 건너뜀 10: chat 측정 전용 5, recording 5), app 1,734건(실패·건너뜀 0), 실행 WAR 생성 | chat 모듈은 바로 위 결과를 재사용했다(UP-TO-DATE). 이름에 인증·보안이 들어간 56개 클래스 774건 통과. 실행 WAR에 Framework 7.0.12, Security 7.1.4, Tomcat 11.0.30, 드라이버 42.7.15가 들어 있다. clean·전체 build·E2E·CI는 미실행 |
| 2026-12-30 (재측정 02:56~03:02, 앞선 비교는 분 미기록) | (#289 CH-W18, 저장소 밖) 결함을 넣은 registry 두 가지로 `SubscriptionRegistrationRaceTest`의 조회 방식 비교, 정한 방식의 최종 테스트 코드 확인 | 최종 코드는 CPU 4·2개에서 결함마다 20/20회 실패(의도한 실패), 정상 코드는 40회 모두 통과 | CH-T053. 결과는 [6.3절](#63-구독-등록-경쟁-테스트의-조회-상한) |
| 2026-12-30 03:03~03:07 | (#289 CH-W18, 6.3절 수정 뒤 Commit 직전, Boot 4.1.4) `:modules:chat:test`와 `:app:build` | 성공. chat 729건(실패 0, 건너뜀 5는 측정 전용). `:app:build`는 app 입력이 바뀌지 않아 `:app:test`·`:app:bootWar`가 up-to-date이고, app 1,734건과 WAR는 위 01:39~02:09 실행의 결과다 | 이 뒤에는 이 기록만 추가 |

## 2. 부하 측정 결과 (CH-T034, Issue #186)

판정 기준은 [CH-D057](decisions.md#1-확정-결정)~[CH-D059](decisions.md#1-확정-결정), 도구와 실행 방법은 [module.md](module.md) 2장 "부하 측정 도구"다. 결과는 아래 환경의 비교값이며 운영 성능을 보장하지 않는다.

- 환경: 로컬 PC 한 대(i7-9750H 6코어 12스레드, 16GB, Windows 10), 서버 JVM 힙 1GB, 도구 힙 2GB, PostgreSQL 17·Redis 7.4 컨테이너. 워밍업 60초, 본 측정 180초, 수집 10초.
- 무효 기준(측정 전에 정함): 본 측정 중 무관한 프로세스가 평균 1코어 이상이거나 한 표본(약 10초)에서 3코어 이상, 여유 메모리 300MB 미만, 표본 간격 30초 초과. **무효인 실행은 없었다.** 이 표본은 부하 도구가 아니라 측정 때만 돌린 별도 감시 스크립트(저장소 밖)로 모았다.

### 2.1 부하 (2026-12-16 23:47~12-17 01:20)

기준 부하 1,000연결·20건/s는 한도 `0→1024→1024→0→1024→0→0→1024` 순서로 8회 측정했고 모두 통과했다. 8회 모두 저장·전달의 누락과 중복, 오류, 연결 끊김이 각 0건이고 전달 처리량은 20,000/s였다.

| 조회 캐시 한도 | p95 ms (실행 순) | p95 중앙값 | p99 ms (실행 순) | p99 중앙값 | 서버 CPU 코어 (실행 순) |
| --- | --- | --- | --- | --- | --- |
| 0 | 27.5, 27.8, 28.5, 27.4 | 27.65 | 39.0, 38.2, 38.1, 38.3 | 38.25 | 0.73, 0.72, 0.71, 0.70 |
| 1,024 | 28.1, 27.5, 27.4, 26.6 | 27.45 | 38.4, 37.6, 36.5, 36.8 | 37.2 | 0.74, 0.69, 0.67, 0.69 |

중앙값 차이는 p95 0.2ms, p99 1.05ms, CPU 0.025코어다. 한도별 4회라 차이가 없다고 단정하지 않는다.

- p50(실행 순): 한도 0은 14.0, 13.9, 14.1, 13.8ms(중앙값 13.95), 한도 1,024는 13.8, 13.6, 13.5, 13.6ms(중앙값 13.6). 차이 0.35ms.
- Advisory Lock 획득 호출 소요 시간(실행 순 p95 / p99 ms): 한도 0은 2.9/4.4, 2.9/4.2, 2.9/4.4, 2.8/4.2, 한도 1,024는 3.0/4.5, 2.9/4.2, 2.9/3.7, 2.8/4.0. p50은 8회 모두 1.7ms.
- 1초 단위: 전송은 매초 20건, 수신은 18,464~21,536건이었다(수신 범위는 본 측정 첫 1초를 뺀 값, 아래도 같다).

확대 부하와 최대 부하 비교(모두 실행한 순서):

| 연결×건/s | 한도 | 판정 | 전달/s | p95 / p99 ms | 저장 누락 | 전파 누락(저장 기준) | 끊김 | GC 합계 | outbound 최대 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1,000×50 | 0 | 통과 | 49,999 | 18.0 / 23.0 | 0 | 0 | 0 | 0.2초 | 893 |
| 2,000×20 | 0 | 통과 | 40,000 | 26.0 / 38.5 | 0 | 0 | 0 | 0.2초 | 1,783 |
| 2,000×50 | 0 | 통과 | 99,996 | 78.6 / 130.7 | 0 | 0 | 0 | 0.6초 | 10,607 |
| 2,000×50 | 0 | 통과 | 99,991 | 52.3 / 77.9 | 0 | 0 | 0 | 0.5초 | 6,504 |
| 2,000×50 | 1,024 | **실패** | 0 | 값 없음 | 8,886 | 228,000 | 108 | 160.9초 | 1,898,689 |
| 2,000×50 | 1,024 | **실패** | 0 | (182,161 / 182,161) | 8,951 | 50,293 | 1,626 | 160.5초 | 1,904,750 |
| 2,000×50 | 0 | **실패** | 46,776 | (13,980 / 104,955) | 3,722 | 2,011,599 | 98 | 81.9초 | 1,894,608 |

- 1초 단위(통과한 실행): 1,000×50은 전송 50, 수신 49,000~51,000. 2,000×20은 전송 20, 수신 38,000~42,000. 2,000×50 두 실행은 전송 49~51, 수신 88,650~110,463과 92,179~108,138.
- Advisory Lock 획득 호출 소요 시간(p95 / p99 ms): 1,000×50은 1.8/2.2, 2,000×20은 2.1/3.2, 통과한 2,000×50 두 실행은 5.4/19.8과 3.8/12.2. 실패한 실행은 9,574~14,661/32,215~46,894(한도 1,024), 846/1,963(한도 0).
- 통과한 실행은 부하마다 1~2회뿐이다. 안정적인 처리 용량으로 해석하지 않는다([CH-D060](decisions.md#1-확정-결정) (5)).
- 실패한 실행의 지연은 받은 것만으로 계산돼 비교값으로 쓰지 않는다(괄호). 첫 실패 실행은 대상 메시지를 하나도 받지 못해 값이 없다. 전파 누락에는 수집 시간이 끝날 때 대기열에 남은 것과 연결이 끊겨 못 받은 것이 섞여 있다.
- 마지막 실행에서는 브라우저가 함께 돌아 무관한 프로세스가 평균 0.71코어, 최대 1.49코어를 썼다. 무효 기준에는 들지 않아 유효로 둔다.
- 본 측정 전 짧은 시험(2,000×50, 한도 0, 워밍업 10초·측정 20초)은 전달 66,875/s로 목표에 미달했다. 판정에는 쓰지 않는다.

**재판정(2026-12-17, CodeRabbit 대응).** 위 실행을 한 도구에는 세 가지 결함이 있었다: 전송 시각을 실제 시작이 아니라 호출 때 기록, 수집 마감 뒤의 수신도 기록, 판정과 CSV가 값을 따로 읽음. 남아 있는 원자료로 다시 확인했다.

- 통과한 12회(기준 8회, 확대 3회, 최대 부하 비교 1회)는 **통과가 유지된다**. 다시 측정하지 않았다.
  - 수집 마감 뒤의 수신은 12회 모두 0건이다(`per-second.csv`의 마지막 칸이 마감 뒤 수신을 모두 담는다).
  - 모든 SEND는 본 측정 구간 안에 실제로 시작됐다. 기준 8회는 모든 수신이 180초 안에 끝났다. 나머지는 구간 뒤의 수신이 0~1,657건으로 메시지 하나의 대상 연결 수보다 적고 누락·중복이 없으므로, 어느 메시지든 구간 안에 받은 연결이 있다.
  - 기록한 지연은 실제 시작보다 이르거나 같은 시각부터 잰 값이라 실제 지연보다 작지 않다. 지연 목표 충족은 그대로다.
  - 오류·끊김은 마감 뒤에 읽은 값이 0이므로 마감 때도 0이다. 잠금 호출 수가 대상 SEND 수와 같아 워밍업 호출이 섞이지 않았다.
- 실패한 3회는 실패가 유지된다(세 번 모두 전달 처리량이 목표의 99%에 못 미친다). 다만 저장·전파 누락과 끊김 **건수는 정확한 값이 아니라 참고값이다.** 한도 0의 실패 실행은 마감 뒤 수신 24,103건이 섞여 전파 누락이 그만큼까지 적게 세졌을 수 있고,
  전송이 밀린 실행은 구간 안에 시작하지 못한 SEND도 대상에 들어갔을 수 있다. 그래서 [CH-D060](decisions.md#1-확정-결정) (4)의 "저장·전파 누락"이 구간 안에 시작한 SEND에서 얼마나 생겼는지는 이 원자료로 확정하지 못한다.
  실패 판정, 한도 0 유지, 원인·캐시 영향 미확정이라는 결론은 이 건수에 기대지 않는다.
- 2차 리뷰에서 찾은 도구 결함도 위 판정을 바꾸지 않는다. 다시 측정하지 않았다.
  - 처리 중인 수신을 기다리지 않고 판정: 통과한 12회는 마지막 수신이 마감보다 약 9초 이상 앞서고, 판정 뒤에 쓴 `per-second.csv`의 합계가 저장 기준 예상 전달량과 같아 판정에서 빠진 수신이 없다.
  - 오류를 도착 시각으로만 구분: 12회는 워밍업과 본 측정 오류가 모두 0건이다. 실패한 3회의 오류는 ERROR 프레임이고 개인 오류는 없다.
  - 토큰 수명·표본 한도: 12회는 서버 시작부터 측정 종료까지 약 250초이고 표본은 최대 257개다(토큰 15분, 표본 3,600개).
  - 잠금 통계: 12회는 전달이 끝난 뒤에 읽었다. 실패한 3회의 잠금 값은 참고값이다.

### 2.2 구독 경쟁 때의 집계와 전달 (2026-12-16 23:34~23:44, 재측정 2026-12-17 13:09~13:20)

첫 측정은 구독마다 받은 총수로만 전달을 대조해 누락과 중복이 상쇄될 수 있었고, 개인 오류 큐도 구독하지 않았다. 재측정은 확인용 메시지와 구독의 조합마다 대조하고 개인 오류를 실패로 센다. 경우마다 연결 300개, 한도마다 3회다. 구독 ID 재사용은 거부된 두 번째 구독의 방송만 대조했고, 먼저 등록된 구독이 남아 있는 방송의 집계·전달은 대조하지 않았다. 메시지를 계속 보내는 중에 구독·해제했고, 경쟁 직후, 30초 이상 지난 뒤, 연결 종료 뒤에 브로커의 실제 등록과 대조했다.

첫 측정:

| 경우 | 한도 | 집계 오류(API − 실제 등록 연결) | 등록된 구독의 누락·중복 | 등록되지 않은 구독의 수신 |
| --- | --- | --- | --- | --- |
| 정상 순서(확인 뒤 해제·재구독) | 0 / 1,024 | 0 / 0 | 0 / 0 | 0 / 0 |
| 쓰고 있는 구독 ID 재사용(브로커가 거부) | 0 | 0 | 해당 없음(등록 0건) | 0 |
| 쓰고 있는 구독 ID 재사용(브로커가 거부) | 1,024 | 0 | 해당 없음(등록 0건) | 거부된 구독 300개(3회 모두) |
| 등록과 해제가 경쟁 | 0 | +73, +85, +90(실제 155, 153, 187) | 0 | 0 |
| 등록과 해제가 경쟁 | 1,024 | +124, +128, +156(실제 147, 145, 128) | 0 | 구독 606, 756, 830개 |

경쟁 직후의 오류는 30초 이상 지난 뒤에도 같은 값으로 남았고, 그 연결이 끝난 뒤에는 모두 0이었다.

재측정(정상 순서와 구독 ID 재사용은 첫 측정과 같은 결과):

| 경우 | 한도 | 집계 오류(API − 실제 등록 연결) | 등록된 구독의 누락·중복(조합별) | 등록되지 않은 구독의 수신 |
| --- | --- | --- | --- | --- |
| 등록과 해제가 경쟁 | 0 | +71, +63, +99(실제 151, 163, 157) | 0 | 0 |
| 등록과 해제가 경쟁 | 1,024 | +132, +115, +117(실제 142, 163, 146) | 0 | 구독 859, 717, 715개 |

두 한도 모두 개인 오류·연결 실패와 수집이 끝난 뒤의 늦은 수신은 0건이었다. 30초 이상 지난 뒤와 연결 종료 뒤의 결과도 첫 측정과 같다. [CH-D060](decisions.md#1-확정-결정)의 판단 근거는 바뀌지 않는다.

### 2.3 최대 부하 실패의 원인

- 확인한 것: outbound 대기열이 먼저 늘고, 약 190만 건에서 1GB 힙이 가득 찼다. 이어 GC가 본 측정 시간의 46~89%를 차지하면서 처리가 멈추고 저장 잠금 대기 초과, Redis 시간 초과, `AUTH_SESSION_STORE_UNAVAILABLE`,
  연결 끊김이 나타났다. 한도 1,024의 두 실행은 워밍업에서 이미 밀렸고, 한도 0의 실행은 본 측정 약 50초부터 밀렸다.
- 확인하지 못한 것: 처음 처리가 밀리기 시작한 원인과 조회 캐시의 영향. 한도 0에서도 실패했고, 통과한 실행도 PC CPU가 평균 75%여서 서버의 한계와 PC의 한계를 가르지 못했다.

## 3. outbound 과부하 보호 측정 결과 (CH-T052, Issue #197)

2026-12-17 23:04~23:36에 2장과 같은 PC·힙·시간(워밍업 60초, 본 측정 180초)으로 7회를 이어서 측정했다. 조회 캐시 한도는 0, 보호 설정은 운영 기본값(거부 기준 50,000, 최종 상한 100,000, 버퍼 128KB)이다.
기준 부하는 [CH-D058](decisions.md#1-확정-결정), 과부하는 [CH-D065](decisions.md#1-확정-결정)로 판정했고 **7회 모두 통과했다.** 한 PC의 값이며 운영 처리 용량을 보장하지 않는다.

### 3.1 기준 부하 (1,000연결·20건/s)

| 순서 | p50 / p95 / p99 / 최대 ms | 서버 CPU 코어 | outbound 최대 | 활성 스레드 최대(in / out) |
| --- | --- | --- | --- | --- |
| 1 | 14.2 / 29.3 / 40.9 / 60.8 | 0.74 | 870 | 3 / 9 |
| 4 | 14.3 / 30.6 / 43.7 / 71.6 | 0.70 | 830 | 1 / 8 |
| 7 | 14.5 / 29.1 / 38.5 / 67.6 | 0.67 | 897 | 1 / 8 |

3회 모두 전달 20,000/s, 누락·중복·오류·끊김 0, 보호 장치 발동 0이다. 2.1절의 한도 0 결과(p95 27.4~28.5ms, p99 38.1~39.0ms)보다 p95가 0.6~3.2ms 높다. 지연 목표 안이지만 횟수가 적고 실행 시각이 달라, 이 변경 때문인지는 가르지 못했다.

### 3.2 과부하 (2,000연결)

| 순서 | 건/s | 전체 SEND | 신규 / 재전송 | 신규 저장 | 거부(신규 / 재전송) | 전달(예상 = 실제) | p50 / p95 / p99 / 최대 ms |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 2 | 50 | 9,000 | 8,555 / 445 | 8,555 | 0 / 0 | 17,110,000 | 18.2 / 63.2 / 89.2 / 402 |
| 3 | 80 | 14,400 | 13,685 / 715 | 9,488 | 4,197 / 228 | 18,976,000 | 850 / 1,528 / 1,916 / 2,839 |
| 5 | 80 | 14,400 | 13,685 / 715 | 11,297 | 2,388 / 152 | 22,594,000 | 448 / 723 / 916 / 1,616 |
| 6 | 50 | 9,000 | 8,555 / 445 | 8,555 | 0 / 0 | 17,110,000 | 19.9 / 82.1 / 181.0 / 310 |

| 순서 | 대기열 최대(in / out) | 활성 스레드 최대(in / out) | 힙 최대 | GC 합계 | 대기열 비우기 | 스레드 덤프 |
| --- | --- | --- | --- | --- | --- | --- |
| 2 | 12 / 3,985 | 3 / 12 | 867MB | 0.5초 | 1초 | 없음 |
| 3 | 878 / 78,804 | 24 / 24 | 873MB | 4.2초 | 2초 | 5번, 109ms |
| 5 | 248 / 67,152 | 24 / 17 | 854MB | 6.1초 | 1초 | 5번, 69ms |
| 6 | 12 / 18,168 | 6 / 13 | 878MB | 0.5초 | 1초 | 1번, 6ms |

- 4회 모두 저장된 메시지의 누락·중복, 거부한 메시지의 저장, 예상 밖 오류, 잠금 대기 초과, 연결 끊김이 0건이다. 거부 수는 서버가 센 과부하 거부 수와 같다(4,425, 2,540). 부하 뒤 새 메시지 20건을 2,000연결이 모두 한 번씩 받았다.
- **이 4회에서 확인하지 못한 것**: 저장된 메시지가 모두 `after` 조회에 나오는지. 도구가 조회는 했지만 결과를 끊긴 연결이 있을 때만 판정에 썼고, 끊긴 연결이 없어 어디에도 남지 않았다(코드 리뷰에서 발견). 이후 도구가 저장된 행 전체를 대조하고 건수를 `storedNotInAfterQuery`로 남기도록 고쳤다. 고친 도구로 다시 잰 결과는 3.4절이다.
- 발동한 보호 장치: 80건/s 두 실행의 **SEND 거부뿐이다.** 50건/s 두 실행은 아무것도 발동하지 않아 보호의 근거로 쓰지 않는다([CH-D065](decisions.md#1-확정-결정) (6)). 최종 상한의 직접 전송과 느린 연결 종료는 네 번 모두 발동하지 않았고, 끊긴 연결이 없어 부하 뒤 재연결도 일어나지 않았다. 직접 전송, 버퍼 한도 종료, 재연결의 근거는 결정적 통합 테스트다. 전송 시간 10초 종료는 값이 적용된 것만 테스트로 확인했고 실제로 끊기는 것은 확인하지 않았다.
- 거부 기준 50,000을 넘어 78,804까지 늘었다. 거부는 새 SEND만 막고 이미 받은 메시지의 전달은 계속 쌓이기 때문이며, 거부 기준이 엄격한 상한이 아니라는 결정과 맞다. 최종 상한은 넘지 않았다.

### 3.3 처음 밀린 원인 조사

- 확인한 것
  - 80건/s에서 본 측정 구간의 PC CPU는 평균 99.4~99.9%였다(50건/s는 72.7~75.6%). 서버는 4.1~4.6코어, 도구는 2.8~3.1코어를 썼다.
  - 80건/s의 덤프 10번에서 outbound 스레드 240개(24개 × 10번) 가운데 183개가 대기열에서 다음 작업을 꺼내는 잠금을, 6개가 작업을 끝낸 뒤 실행기의 잠금을 기다렸다. 이때 대기열에는 15,106~66,495건이 있었으므로 할 일이 없어 쉰 것이 아니다. 실행 중이던 스레드는 대부분 소켓 쓰기를 하고 있었다.
  - inbound도 순간적으로 밀렸다. 80건/s 첫 실행에서 활성 스레드가 최대(24)인 표본이 161개 가운데 54개, 둘째 실행은 175개 가운데 5개였다. 덤프에서 일하던 inbound 스레드는 주로 Redis 전송 제한 응답, PostgreSQL 응답, DB 커넥션 반납에 있었다. 두 실행 모두 대기열이 다시 비었고 복구에 실패하지 않아 [CH-D065](decisions.md#1-확정-결정) (4)의 실패가 아니다.
- **미확정**: 처음 밀리기 시작한 원인. CPU 포화와 대기열 잠금 경합이 함께 보였지만 어느 쪽이 먼저인지, 서버와 도구를 다른 PC에 두어도 같은지는 이 자료로 가르지 못한다. 덤프는 대기열이 10,000을 넘은 뒤에만 남으므로 밀리기 전의 모습은 없다.
- 측정의 한계: 80건/s에서 1초 표본의 간격이 최대 1.7초까지 벌어졌다. 덤프가 서버를 잠깐 멈춰 지연과 대기열에 영향을 줬을 수 있다. 2장과 달리 무관한 프로세스의 CPU를 감시하는 스크립트는 돌리지 않아, 다른 프로그램의 영향이 없었다고 확인하지 못한다.

### 3.4 고친 도구로 재측정 (2026-12-17 23:56~12-18 00:01)

같은 환경과 설정으로 2,000연결·80건/s 과부하를 한 번 더 쟀고 통과했다. 목적은 3.2절에서 확인하지 못한 `after` 조회 대조다.

- 전체 SEND 14,400(신규 13,685, 재전송 715). 신규 저장 10,303, 거부는 신규 3,382·재전송 190이고 합계가 서버의 과부하 거부 수 3,572와 같다.
- **저장된 10,303건이 모두 `after` 조회에 나왔다**(`storedNotInAfterQuery` 0). 예상·실제 전달 20,606,000건, 누락·중복·끊김·예상 밖 오류 0, 부하 뒤 새 메시지 20건도 모든 연결이 한 번씩 받았다.
- 지연 p50 465ms, p95 672ms, p99 846ms, 최대 1,391ms. 대기열 최대는 inbound 65, outbound 59,183, 활성 스레드 최대 24 / 17, 힙 최대 878MB, GC 6.1초, 대기열 비우기 2초. PC CPU 평균 99.5%.
- 발동한 보호 장치는 이번에도 SEND 거부뿐이다. 스레드 덤프는 워밍업 중 1번(283ms), 본 측정 중 4번(37ms)이다.

### 3.5 CodeRabbit 리뷰 뒤 다시 확인한 범위 (2026-12-18)

판정 도구의 결함 세 가지를 고쳤다: 발신자가 하나라도 끊기면 통지 누락을 보지 않던 것, 시작하지 못한 SEND를 보낸 것으로 세던 것, 저장에 실패한 스레드 덤프에 간격·횟수 제한이 걸리지 않던 것. **부하는 다시 재지 않았고**, 과부하 5회(3.2절 4회, 3.4절 1회)의 원자료로 영향을 확인했다.

- 5회 모두 끊긴 연결과 건너뛴 SEND가 0이고, 서버의 거부 수와 통지 수가 같다(0, 4,425, 2,540, 0, 3,572). 신규 SEND는 모두 저장이나 거부가 확인돼 시작하지 못한 것이 없다. 저장에 실패한 덤프는 0건이다.
- **증명하지 못한 것**: 재전송의 실제 시작 여부를 따로 기록하지 않았다. 회원의 마지막 자리가 재전송이었던 실행당 최대 4건은 실제로 시작했는지 원자료로 증명할 수 없다. 끊김과 전송 오류가 없었고 신규 SEND의 저장·거부·전달 집계에는 영향이 없지만, 위 표의 재전송 수는 최대 4건 많을 수 있다.
- 복구 확인의 범위는 [module.md](module.md) 2장의 한계를 따른다. 5회 모두 끊긴 연결이 없어 부하 뒤 재연결은 일어나지 않았다.

## 4. 접속자 수 집계 정합성과 최종 부하 회귀 (CH-T053, Issue #205)

최종 코드(등록 기록 판정 [CH-D066](decisions.md#1-확정-결정), 종료 뒤 늦은 SUBSCRIBE 미등록 [CH-D067](decisions.md#1-확정-결정))로 2026-12-18 17:42~18:02에 측정했다. 환경·시간 설정은 2장·3장과 같다(같은 PC, 서버 힙 1GB, 워밍업 60초·본 측정 180초·수집 10초, 조회 캐시 한도 0, 보호 설정 운영 기본값). **실패한 실행은 없다.** 한 PC의 값이며 운영 성능을 보장하지 않는다.

- 2장의 무관한 프로세스 감시 스크립트(저장소 밖)는 이번에 돌리지 않았다. 측정 직전 다른 세션의 E2E(Java·Node 프로세스, `yhs-e2e-*` 컨테이너)가 끝난 것을 확인했고, 남은 것은 Gradle 데몬·IDE 컴파일러와 다른 Worktree의 짧은 `tsc --noEmit`이었다. 도구가 기록한 PC CPU 최대는 아래 표에 있다.

### 4.1 구독 경쟁 때의 집계와 전달 (`--consistency=0`, 17:42~17:48)

회차마다 DB·Redis를 초기화하고 서버 프로세스를 새로 띄운 독립 3회다(경우마다 연결 300개). 2.2절과 같은 세 경우를 경쟁 직후(`settled`), 20초 전체 갱신 뒤(`later`), 연결 종료 뒤(`closed`)에 대조했다.

| 경우 | 회차 | 집계 오류(API − 실제 등록 연결), settled / later / closed | 실제 등록 연결(구독) | 등록된 구독의 누락·중복 | 등록되지 않은 구독의 수신 |
| --- | --- | --- | --- | --- | --- |
| 정상 순서 | 1·2·3 | 0 / 0 / 0 (3회 모두) | 150(150) | 0 | 0 |
| 구독 ID 재사용(브로커가 거부) | 1·2·3 | 0 / 0 / 0 (3회 모두) | 0 | 해당 없음(등록 0건) | 0 |
| 등록과 해제가 경쟁 | 1 | 0 / 0 / 0 | 153(221) | 0 | 0 |
| 등록과 해제가 경쟁 | 2 | 0 / 0 / 0 | 145(191) | 0 | 0 |
| 등록과 해제가 경쟁 | 3 | 0 / 0 / 0 | 178(241) | 0 | 0 |

누적 열(CSV 정의상 회차를 거치며 쌓이는 값)과 회차별 증가분:

| 열 | 1회 뒤 누적 | 2회 뒤 누적 | 3회 뒤 누적 | 회차별 증가분(1 / 2 / 3) |
| --- | --- | --- | --- | --- |
| `failures`(연결 실패·개인 오류 큐 오류) | 0 | 0 | 0 | 0 / 0 / 0 |
| `lateProbes`(수집 마감 뒤 받은 확인용 메시지) | 0 | 0 | 0 | 0 / 0 / 0 |

CH-BE-11(2.2절 재측정, 한도 0)과 비교:

| 경우 | CH-BE-11 집계 오류(3회) | CH-BE-15 집계 오류(3회) | 등록되지 않은 구독의 수신 |
| --- | --- | --- | --- |
| 등록과 해제가 경쟁 | +71, +63, +99 (30초 뒤에도 같은 값, 연결 종료 뒤 0) | 0, 0, 0 (settled·later·closed 모두) | 두 측정 모두 0 |
| 정상 순서, 구독 ID 재사용 | 0 | 0 | 두 측정 모두 0 |

이 측정에서 CH-T053 (1)·(2)의 위반은 0건이다(집계 오류 0, 거부된 재사용 ID 구독과 해제된 구독이 받은 메시지 0건). 메시지 전달의 조회 캐시 한계([CH-D049](decisions.md#1-확정-결정) (3) ①)는 이 측정에서 나타나지 않았다는 뜻이며, 없어졌다는 증명은 아니다.

### 4.2 기준 부하와 과부하 (17:48~18:02, 실행 순서 1→2→3)

기준 부하(1,000연결·20건/s, [CH-D058](decisions.md#1-확정-결정)):

| 순서 | 판정 | p50 / p95 / p99 / 최대 ms | 전달/s | 누락·중복·오류·끊김 | 서버 CPU 코어 | outbound 최대 | 잠금 p95 / p99 ms | PC CPU 최대 |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | 통과 | 12.6 / 17.9 / 22.5 / 43.6 | 20,000 | 0 | 0.57 | 704 | 1.8 / 2.2 | 68% |
| 3 | 통과 | 12.3 / 17.1 / 21.4 / 55.6 | 20,000 | 0 | 0.55 | 855 | 1.8 / 2.1 | 50% |

과부하(2,000연결·80건/s, [CH-D065](decisions.md#1-확정-결정)):

| 순서 | 판정 | 전체 SEND(신규 / 재전송) | 신규 저장 | 거부(신규 / 재전송) | 전달(예상 = 실제) | p50 / p95 / p99 / 최대 ms | 끊김·누락·중복 | `storedNotInAfterQuery` |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 2 | 통과 | 14,400 (13,685 / 715) | 10,693 | 2,992 / 187 | 21,386,000 | 440 / 626 / 817 / 1,451 | 0 | 0 |

- 과부하: 서버 과부하 거부 수 3,179 = 신규 2,992 + 재전송 187. 대기열 최대 inbound 347, outbound 74,645, 활성 스레드 최대 24 / 18, 힙 최대 878MB, GC 6.1초, 대기열 비우기 1초, 스레드 덤프 5번(46ms), PC CPU 최대 100%. 발동한 보호 장치는 SEND 거부뿐이다(직접 전송·느린 연결 종료 없음, 끊김 없어 재연결 없음).
- CH-T053 (3)은 이 측정에서 충족됐다(기준 부하 2회 통과, CH-T052 보호 유지).

CH-BE-11·CH-BE-14와 비교(같은 PC·설정, 한도 0):

| 측정 | 기준 부하 p95 ms | 기준 부하 p99 ms | 기준 부하 서버 CPU 코어 | 과부하 2,000×80 p95 / p99 ms | 과부하 신규 저장 / 거부 합계 |
| --- | --- | --- | --- | --- | --- |
| CH-BE-11(2.1절, 4회) | 27.5, 27.8, 28.5, 27.4 | 39.0, 38.2, 38.1, 38.3 | 0.70~0.73 | 측정 안 함(보호 장치 전) | — |
| CH-BE-14(3.1·3.2·3.4절) | 29.3, 30.6, 29.1 | 40.9, 43.7, 38.5 | 0.67~0.74 | 1,528/1,916, 723/916, 672/846 | 9,488/4,425, 11,297/2,540, 10,303/3,572 |
| CH-BE-15(이 절) | 17.9, 17.1 | 22.5, 21.4 | 0.55~0.57 | 626/817 | 10,693/3,179 |

- 기준 부하 p95가 이전보다 약 10ms 낮고 서버 CPU도 약 0.15코어 낮다. 이번 변경 전에는 접속 집계가 구독 알림마다 브로커 조회를 거쳤고 이번에 등록 기록 조회로 바뀌었지만, 측정 횟수(2회)가 적고 실행 시각이 달라 **이 차이가 이번 변경 때문인지는 확인하지 않았다.**
- 과부하 값은 이전 세 번의 범위 안이거나 그와 비슷하다. 과부하는 PC CPU가 100%에 닿아 PC 한계가 섞인 값이다(2.3절, 3.4절과 같다).

## 5. 시각 기준 조회 인덱스 측정 (CH-T061, Issue #279)

2026-12-27, 일회용 컨테이너 `postgres:17-alpine`(17.12, `shared_buffers` 128MB, `maintenance_work_mem` 64MB, 병렬 유지보수 작업자 2), 로컬 PC. 결정은 [CH-D082](decisions.md#1-확정-결정)다. 도구는 `ChatReplayStartIndexPlanTest`·`ChatReplayStartIndexBuildTest`이고 환경변수 `CHAT_REPLAY_INDEX_MEASUREMENT=true`일 때만 실행된다.

- 후보 가: `(broadcast_id, created_at, id) WHERE deleted_at IS NULL`
- 후보 나: `(broadcast_id, id) INCLUDE (created_at) WHERE deleted_at IS NULL`

### 5.1 후보 비교

50만 건(한 방송 10만 건, 나머지 400개 방송), 20건 중 1건은 논리 삭제. 변형마다 같은 데이터를 다시 넣고 `VACUUM (ANALYZE)`·`CHECKPOINT`·워밍업 3회 뒤 5회 잰 중앙값이다. 시간은 시작 위치 SQL과 메시지 SQL의 합(ms)이다. 전체를 두 번 측정했고 `/`로 나눠 적었다.

| 조건 | 가: 없음 → 있음 → 없음 | 나: 없음 → 있음 → 없음 |
| --- | --- | --- |
| 초반 5% | 1.4 → 1.3 → 1.3 / 1.4 → 1.0 → 1.3 | 1.3 → 0.4 → 1.3 / 1.3 → 0.5 → 1.1 |
| 중간 50% | 10.9 → 14.9 → 12.9 / 11.0 → 11.4 → 11.4 | 11.1 → 3.6 → 11.1 / 11.7 → 3.5 → 11.0 |
| 후반 95% | 20.7 → 22.8 → 26.0 / 21.1 → 22.2 → 20.2 | 30.5 → 6.8 → 21.2 / 22.6 → 6.5 → 21.6 |
| 마지막 이후(빈 결과) | 22.5 → 28.1 → 23.3 / 22.4 → 21.3 → 25.1 | 22.8 → 7.2 → 22.9 / 21.6 → 6.6 → 22.7 |
| 작은 방송 50% | 0.5 → 0.3 → 0.9 / 0.4 → 0.3 → 0.5 | 0.3 → 0.1 → 0.4 / 0.3 → 0.2 → 0.6 |
| 동일 시각 1,000건 | 17.4 → 18.4 → 18.9 / 19.0 → 17.8 → 16.3 | 17.3 → 5.7 → 17.5 / 17.8 → 5.3 → 17.8 |
| INSERT 2만 건(1,000건/트랜잭션) | 3,746 → 3,823 → 3,729 / 3,666 → 3,844 → 3,756 | 3,786 → 3,838 → 3,882 / 3,678 → 3,784 → 3,733 |

- 시작 위치 SQL의 Buffers(마지막 이후): 없음 7,432, 가 7,432, 나 472. 필터로 제거한 행은 없음·가 100,000, 나 95,000이다. 나는 Index Only Scan이고 `VACUUM` 직후 Heap Fetches는 0이다. 표의 여섯 조건에서 Sort는 가의 작은 방송에서만 나왔다.
- 크기: 후보는 각각 18MB, 기존 `(broadcast_id, id)`는 19MB, 테이블 69MB, 전체 인덱스는 68MB에서 86MB가 된다.
- 판단: 나는 채택 기준을 모두 만족했다. 가는 큰 방송에서 기존 인덱스가 선택돼 Buffers가 줄지 않았다.
- 앞서 다른 데이터로 한 번 더 쟀다. 큰 방송이 테이블의 마지막 시각까지 이어져 "마지막 이후"가 0.1ms 미만으로 나왔고, 이미 끝난 방송을 나타내지 못해 데이터를 고쳤다. 그 측정에서도 나만 기준을 만족했다.

새로 저장한 데이터(통계와 `VACUUM`이 따라오기 전의 방송 3만 건):

| 조건 | 가: 없음 → 있음 → 없음 | 나: 없음 → 있음 → 없음 |
| --- | --- | --- |
| 최근 방송 중간 | 11.8 → 6.1 → 8.2 / 8.9 → 5.6 → 10.8 | 8.7 → 7.0 → 8.5 / 8.5 → 7.2 → 8.4 |
| 최근 방송 후반 95% | 2.0 → 1.2 → 1.2 / 1.2 → 1.1 → 1.6 | 1.1 → 1.1 → 1.2 / 1.6 → 1.2 → 1.2 |

- 최근 방송 중간에서는 가의 값이 더 낮았다. 채택 기준인 가장 느린 조건(큰 방송)에서는 효과가 없어 판단은 바뀌지 않는다.
- **신규 데이터에서는 나의 개선이 제한된다.** 두 조건 모두 Index Only Scan이 아니라 Sort가 있는 다른 계획이 선택됐다. 위 표의 약 70% 개선은 `VACUUM`과 통계 갱신이 끝난 데이터의 값이다. `VACUUM` 정책이나 DB 설정은 바꾸지 않는다.

### 5.2 기존 `(broadcast_id, id)` 인덱스와의 겹침

| 조회 | 기존만 | 둘 다 있을 때 고른 인덱스 | 기존을 뺐을 때 |
| --- | --- | --- | --- |
| 최신·`before` | 0.1ms 이하 | 새 인덱스, 0.1ms 이하 | 새 인덱스, 0.1ms 이하 |
| `after` | 0.06ms | 새 인덱스, 0.05~0.07ms | **24~25ms**(47,500행을 읽고 정렬) |
| `from` 시작 위치 | 10~11ms | 새 인덱스, 3.5~3.6ms | 새 인덱스, 3.4~3.6ms |
| 삭제 포함 방송 전체(앱에는 없는 비교용 SQL) | 13ms | 기존 인덱스, 13~15ms | 기본 키, 66~72ms |

- 두 인덱스는 키 `(broadcast_id, id)`가 같다. 새 인덱스에는 삭제된 메시지가 없고 `created_at`이 더 있다. 지금 앱의 기록 조회 네 가지는 모두 `deleted_at IS NULL`이라 새 인덱스도 쓸 수 있다.
- 기존 인덱스를 뺀 `after`에서는 예상 행 수가 1에서 25로 바뀌며 Bitmap Scan과 정렬이 선택됐다. 예상 행 수가 달라진 원인은 확인하지 않았다.
- 논리 삭제: 새 인덱스의 조건 열이 `deleted_at`이라 HOT 갱신이 되지 않는다. 같은 27,500건 갱신에서 HOT은 15,174건에서 0건이 됐고, 5,000건 묶음의 중앙값은 110ms에서 183ms가 됐다(묶음 5개). 앞서 워밍업과 반복 없이 5,000건을 한 번만 갱신했을 때는 134ms에서 1,133ms(HOT 86건에서 0건)였다. 한 번뿐인 값이라 대표값으로 쓰지 않았지만 비용이 더 클 수 있다. 차이의 원인은 확인하지 않았다.

### 5.3 생성 시간

기존 50만 건에 이어 같은 테이블을 100만·200만 건으로 늘리며 크기마다 5회 만들었다. 전체를 두 번 측정했다.

| 메시지 수(테이블, 인덱스) | 중앙값 ms | 개별 ms |
| --- | --- | --- |
| 50만(69MB, 18MB) | 201 / 193 | 228, 201, 196, 195, 221 / 193, 221, 186, 189, 201 |
| 100만(137MB, 37MB) | 644 / 401 | 1942, 1491, 644, 605, 437 / 7086, 385, 407, 401, 370 |
| 200만(275MB, 74MB) | 887 / 1,082 | 2148, 9237, 887, 813, 820 / 1077, 1327, 1082, 3721, 866 |

- 중앙값은 1초 안팎이지만 최댓값은 9.2초다. 튀는 원인은 확인하지 않았다.

### 5.4 생성 잠금과 채팅 저장

200만 건, 채팅 저장은 `append`와 기본 한도 2초([CH-D021](decisions.md#1-확정-결정)). 모든 경우에 조회는 막히지 않았다.

앞선 저장이 끝나지 않아 **인덱스 생성이 기다리는** 경우(두 번 모두 같은 결과):

| 생성의 `lock_timeout` | 생성 | 그 뒤에 온 저장 |
| --- | --- | --- |
| 없음 | 앞선 저장이 끝날 때까지 대기 | 약 2초 뒤 실패(55P03) |
| 500ms | 0.5초 뒤 실패(55P03) | 0.5초 기다린 뒤 성공 |
| 1초 | 1초 뒤 실패(55P03) | 1초 기다린 뒤 성공 |
| 3초 | 3초 뒤 실패(55P03) | 2초 뒤 실패(55P03) |

**인덱스 생성 때문에 저장이 기다리는** 경우:

| 생성 시간 | 저장 |
| --- | --- |
| 0.92, 0.95, 1.02초 | 0.86, 0.94, 1.01초 기다린 뒤 성공 |
| 4.5, 5.4, 6.5초 | 2초 뒤 실패(55P03) |

- 한도 2초는 잠금마다 따로 센다. 생성 뒤 커밋을 일부러 4초 늦춰(`pg_sleep`) 테이블 잠금을 길게 쥔 시험에서, 같은 방송의 다음 저장은 방송 잠금 2초와 테이블 잠금 2초를 차례로 기다려 약 4초 뒤 실패했다.

### 5.5 한계

- 로컬 PC에서 다른 부하 없이 잰 값이고 데이터가 메모리에 있다. 운영 서버에서는 다를 수 있다.
- INSERT는 한 연결에서 1,000건씩 묶어 저장한 값이다. 메시지마다 커밋하고 동시에 저장하는 실제 전송의 처리량이 아니다.
- 신규 데이터의 제한은 5.1절에 있다.

### 5.6 동시 `from` 조회의 영향

2026-12-27, CodeRabbit 지적 대응. 도구는 `ChatReplayFromLoadTest`이고 환경변수 `CHAT_REPLAY_LOAD_MEASUREMENT=true`일 때만 실행된다. 5.1절과 같은 50만 건에 채택한 인덱스를 두고, 운영과 같은 저장소 코드와 HikariCP 기본값(최대 10)으로 쟀다. PC는 논리 프로세서 12개다.

- 기존 요청: 최신 조회·`after` 조회·저장을 종류마다 초당 50건씩 정해진 시각에 보냈다. 앞 요청이 늦어도 다음 요청을 미루지 않았고 모든 단계에서 같다.
- `from`: 정한 수만큼의 작업자가 쉬지 않고 되풀이했다. 방송 10만 건의 후반 95%와 빈 결과를 따로 쟀다.
- 단계마다 준비 3초·측정 10초, 순서를 바꿔 3회. 아래는 두 조건·3회(6번)의 범위다.
- 판정 기준(측정 전에 정함): 같은 회차의 0개보다 p95가 2배 이상이면서 10ms 이상 늘면 기준 충족, 3회 중 2회 이상이면 반복 저하, 1회면 이상치.

| `from` 동시 수 | 최신 p95 ms | `after` p95 ms | 저장 p95 ms | 기준 충족(후반·빈 결과, 각 3회 중 최신/`after`/저장) | `from` 처리량 |
| --- | --- | --- | --- | --- | --- |
| 0 | 2.9~8.4 | 3.0~9.2 | 4.6~19.7 | — | — |
| 2 | 2.4~8.4 | 2.5~8.2 | 3.4~16.2 | 0/0/0, 0/0/0 | 116~191/s |
| 4 | 3.0~5.5 | 3.2~5.9 | 4.8~9.5 | 0/0/0, 0/0/0 | 250~325/s |
| 10 | 13.1~23.8 | 13.3~24.3 | 16.0~28.5 | 3/2/2, 3/2/3 | 368~484/s |
| 20 | 66.0~164.9 | 72.1~156.3 | 64.4~146.4 | 3/3/3, 3/3/3 | 355~478/s |
| 40 | 192.2~442.4 | 187.9~446.5 | 187.3~455.2 | 3/3/3, 3/3/3 | 397~487/s |

| `from` 동시 수 | 풀 Active 중앙값 | 풀 Pending 중앙값 / p95 | 기존 요청의 커넥션 획득 p95 ms | DB CPU | PC CPU |
| --- | --- | --- | --- | --- | --- |
| 0 | 0 | 0 / 0 | 0.2 이하 | 0.1~0.2코어 | 16~63% |
| 2 | 2 | 0 / 0 | 0.2 이하 | 1.8~2.0코어 | 36~79% |
| 4 | 4 | 0 / 0 | 0.1 이하 | 3.7~3.8코어 | 55~73% |
| 10 | 10 | 0~1 / 2~4 | 9.2~17.3 | 7.5~8.6코어 | 93~97% |
| 20 | 10 | 14~19 / 17~33 | 58.5~162.0 | 7.4~8.5코어 | 93~97% |
| 40 | 10 | 44~57 / 50~77 | 182.9~450.7 | 7.7~8.5코어 | 92~96% |

- 처리량: 기존 요청은 모든 단계에서 측정 구간(10초) 완료가 종류마다 495~504건(초당 약 50건)이고 오류는 0이다. 늦어졌을 뿐 처리하지 못한 요청은 없다.
- 병목: 10개부터 풀이 가득 차 기존 요청이 커넥션을 기다린다. 20개부터는 p95의 대부분이 이 대기다. 동시에 DB와 PC의 CPU도 거의 찼다. DB의 잠금 대기는 없었고 IO 등 다른 대기는 중앙값·p95가 0이다.
- 새 데이터(`VACUUM`·통계 전의 방송 3만 건, 중간 50%, 0·10·20개만):

| `from` 동시 수 | 최신 p95 ms | `after` p95 ms | 저장 p95 ms | 기준 충족 | `from` 처리량 |
| --- | --- | --- | --- | --- | --- |
| 0 | 2.9~3.4 | 3.3~3.5 | 4.1~6.7 | — | — |
| 10 | 18.1~29.7 | 17.0~27.9 | 23.0~44.1 | 3/3/3 | 569~660/s |
| 20 | 52.0~128.6 | 57.7~127.7 | 56.9~123.4 | 3/3/3 | 474~733/s |

- 먼저 한 1회차는 판단에 쓰지 않았다. 지연을 정해진 시각부터 재어 Windows 타이머 간격(약 16ms)이 섞였고(0개의 p50이 약 10ms), 데이터 준비 직후의 IO 대기로 0개의 p95가 0.5~1.7초인 회차가 둘 있었다. 1회차에서도 2·4개는 영향이 없었고 20·40개는 후반·빈 결과·새 데이터 모두 3회 중 2회 이상 기준을 넘었다. 10개는 기준을 반복해서 넘지 않았다(빈 결과 1회, 새 데이터의 저장 1회).
- 한계: HTTP·방송 상태·닉네임 조회가 없고 부하 발생기와 DB가 같은 PC를 쓴다. `from` 작업자는 쉬지 않으므로 같은 수의 시청자보다 훨씬 큰 부하다. 측정 중 다른 작업의 유휴 컨테이너 1개(CPU 0.00%)와 데스크톱 프로그램이 실행 중이었고, 첫 회차들의 PC CPU가 더 높았다. 운영 처리량이 아니라 상대적인 영향만 본다.

제한을 적용한 뒤([CH-D083](decisions.md#1-확정-결정)): 운영 서비스 `ChatHistoryService`에 기본 제한 4를 두고 후반 95%, `from` 작업자 20개만 다시 쟀다. 거부된 작업자는 200ms 쉰 뒤 다시 요청한다. 같은 실행 안에서 0개, 20개(제한 없음), 20개(제한 4)를 순서를 바꿔 3회 비교했다. 값은 1·2·3회차 순서다.

| 단계 | 최신 p95 ms | `after` p95 ms | 저장 p95 ms | 기존 요청의 커넥션 획득 p95 ms | Pending 중앙값 / p95 | `from` 허용 / 거부(10초) | DB CPU |
| --- | --- | --- | --- | --- | --- | --- | --- |
| 0개 | 4.2, 4.2, 4.0 | 4.2, 4.2, 4.1 | 6.6, 6.2, 5.9 | 0.1 이하 | 0 / 0 | — | 0.1코어 |
| 20개, 제한 없음 | 91.1, 78.9, 79.8 | 83.5, 89.5, 81.0 | 82.5, 101.0, 79.7 | 70.5~92.8 | 15 / 21~22 | 4000, 3908, 4218 / 0 | 7.6~7.8코어 |
| 20개, 제한 4 | 11.5, 3.4, 3.4 | 12.2, 3.8, 3.5 | 18.3, 5.7, 5.3 | 0.1 이하 | 0 / 0 | 2004, 2826, 2815 / 784, 784, 784 | 3.5~3.6코어 |

- 제한 4에서 기존 요청은 측정 구간에 종류마다 499~501건을 처리했고 오류는 0이다. 허용된 `from`의 p95는 19.7~34.1ms다.
- 1회차의 저장(18.3ms)은 위 판정 기준을 한 번 넘었다. 3회 중 1회라 이상치로 분류한다. 이때도 커넥션 대기는 없었고 PC CPU가 88%로 다른 회차(61~62%)보다 높았다. 원인은 확인하지 않았다.
- 거부 횟수는 재시도 간격 200ms로 정해지는 값이라 실제 화면의 거부 비율이 아니다. 방송과 닉네임은 고정값이다. 후원의 제한과 함께 가득 차는 경우와 CPU가 적은 서버는 재지 않았다. 측정 중 다른 작업의 컨테이너 5개가 실행 중이었다(측정 전후 CPU 0.5% 이하).

## 6. 채팅 테스트 불안정 조사 (CH-W18, Issue #289)

서로 다른 테스트에서 난 원인이 다른 문제 두 가지(6.1절, 6.2절)와, 6.2절과 같은 조회 방식을 쓰던 테스트의 예방 수정(6.3절)이다.

### 6.1 첫 요청의 500 오류

- 증상: `:app:build`에서 `ChatHistoryFromLimitIntegrationTest`의 동시 요청 중 하나가 200·503이 아니라 500이었다(2026-12-29, [recording regression-log](../recording/regression-log.md)).
- 원인(확인): Spring Framework 7.0.11의 `MethodParameter.getParameterName()`은 여러 스레드가 처음 함께 부르면 `null`을 돌려줄 수 있다. 이름을 적지 않은 `@PathVariable`·`@RequestParam`에서 `IllegalArgumentException`이 되어 500이 나간다. 서버가 뜬 뒤 그 API의 첫 요청들이 겹칠 때만 생기고, 채팅만의 문제가 아니다.
- 해결: Spring Boot 4.1.3 → 4.1.4(Framework 7.0.12, [spring-framework#37754](https://github.com/spring-projects/spring-framework/issues/37754)).

| `spring-core` | 반복(12스레드) | `null` |
| --- | --- | --- |
| 7.0.11 | 2만 회씩 2번, 3만 회씩 3번 | 54, 54, 82, 73, 84번 |
| 7.0.12 | 같음 | 모두 0번 |

- app의 런타임·테스트 의존성을 업그레이드 전후로 비교했다. 추가·제거는 없고 버전만 바뀌었다.

| 의존성 | 전 → 후 | 이 프로젝트에 닿는 변경 |
| --- | --- | --- |
| Spring Boot | 4.1.3 → 4.1.4 | gRPC reflection 기본값이 꺼짐으로 바뀌었지만 gRPC를 쓰지 않는다. 나머지는 버그 수정이다 |
| Spring Framework | 7.0.11 → 7.0.12 | 위 경합 수정. 구독 registry·Simple Broker·`DefaultUserDestinationResolver`는 라이선스 주석만 다르다 |
| Spring Security | 7.1.3 → 7.1.4 | 인증·인가의 기본 동작을 바꾼 항목은 릴리스 글에 없다 |
| Spring Data | 2026.0.3 → 2026.0.4 | Data JPA는 의존성 갱신뿐이다 |
| Hibernate | 7.4.15 → 7.4.18 | 버그 수정 6건. `@Size`·`@Length`가 여러 개일 때 컬럼 길이, `json_value`, 무한 반복 쿼리 |
| Tomcat | 11.0.27 → 11.0.30 | 비동기·업그레이드·HTTP/2 처리와 WebSocket 압축 메시지·오류 정리 수정 |
| Jackson | 3.1.8 → 3.1.9 | 잘못된 UTF-8 거부 등 파서 수정 |
| PostgreSQL 드라이버 | 42.7.14 → 42.7.15 | 보안 수정. 잘못된 `ssl` 값을 거부하지만 이 프로젝트는 `ssl` 값을 쓰지 않는다 |
| Netty | 4.2.20 → 4.2.22 | 보안 수정 여러 건. Redis 클라이언트(Lettuce)의 전송 계층으로만 쓴다 |
| Micrometer, Reactor Core, Log4j API | 1.17.3 → 1.17.4, 3.8.9 → 3.8.10, 2.25.5 → 2.25.6 | 이 프로젝트에 닿는 변경을 찾지 못했다. Log4j는 직렬화 형식이 바뀌었지만 `log4j-api`를 SLF4J로 넘기는 용도로만 들어 있다 |

### 6.2 접속자 수 동시성 테스트의 시간 초과

- 증상: CI의 `:modules:chat:test`에서 `ChatPresenceTrackerTest`의 동시성 테스트가 60초 제한을 넘었다(2026-12-29, 726건 중 1건).
- 원인(**유력한 가설, 확정 아님**): 조회 스레드가 쉬지 않고 조회하면서 같은 잠금을 거의 독점해 등록·해제가 잠금을 얻지 못했다(잠금 기아). 로컬에서 등록·해제가 이 잠금을 기다리는 것과 실행 시간이 크게 흔들리는 것은 확인했지만, 60초를 넘는 경우는 재현하지 못했다(최대 10.57초).
- 해결: 등록이나 해제가 시작될 때마다 조회를 한 번만 한다. 조회가 6번 밀리면 등록·해제가 기다린다. 이 상한이 없으면 CPU 2개에서 300회 중 겹친 조회가 2번뿐인 회차가 있었다. 60초 제한은 그대로다.
- CI에서 같은 시간 초과가 다시 나면 이 가설이 틀렸거나 부족한 것이므로 다시 조사한다.

| 방식 | CPU | 실행 | 시간 평균 / 최대 | 겹친 조회 평균 / 최소 |
| --- | --- | --- | --- | --- |
| 수정 전 | 12개 | 20회 | 4.11초 / 10.57초 | 78,523 / 13,582 |
| 수정 전 | 4개 | 20회 | 1.25초 / 4.55초 | 67,263 / 5,692 |
| 수정 뒤 | 12개 | 100회 | 0.93초 / 1.92초 | 4,636 / 4,422 |
| 수정 뒤 | 4개 | 100회 | 0.92초 / 1.92초 | 4,574 / 4,170 |
| 수정 뒤 | 2개 | 100회 | 1.13초 / 2.64초 | 4,194 / 2,483 |
| 수정 뒤 | 1개 | 100회 | 0.81초 / 2.61초 | 162 / 15 |

- 겹친 조회는 조회하는 동안 등록이나 해제가 하나라도 진행 중이던 조회다. 횟수는 줄었지만 CPU 4개 이상에서는 한 회차의 등록·해제 4,667번에 거의 한 번씩 겹친다. CPU가 적으면 줄고, 테스트가 보장하는 것은 회차마다 한 번 이상 겹치는 것이다. 수정 전 값은 같은 작업을 옮긴 측정 코드로 쟀고, 개인 오류 큐 등록 1,000번은 등록·해제로 세지 않았다.

### 6.3 구독 등록 경쟁 테스트의 조회 상한

- 대상: `SubscriptionRegistrationRaceTest`의 리터럴 경로 테스트. 6.2절과 같이 한 스레드가 쉬지 않고 조회해 등록·해제가 오래 밀릴 수 있었다. 이 테스트가 실패한 기록은 없다.
- 이 테스트는 등록과 해제를 동시에 시작하고, 등록의 두 단계 사이가 조회와의 잠금 경쟁으로 벌어질 때 결함을 찾는다. 그래서 조회 수를 줄이면 검출력도 준다.
- 결함을 넣은 registry로 비교했다. "수정 전"은 세션 잠금 없이 캐시를 거쳐 판정하는 코드(CH-D066 전의 구조)다. 한 실행은 3초이고, 값은 틀린 판정 수의 평균과 최소다.

| 조회 방식 | CPU | 검출한 실행 | 틀린 판정 평균 / 최소 | 가장 오래 걸린 회차 |
| --- | --- | --- | --- | --- |
| 쉬지 않음(기존) | 12개 | 12/12 | 4.9 / 2 | 8ms |
| 쉬지 않음(기존), 재측정 | 12개 | 29/30 | 4.2 / 0 | 15ms |
| 등록·해제마다 1번(6.2절 방식) | 12개 | **0/6** | 0 / 0 | 12ms |
| 회차당 300번 | 12개 | 12/12 | 4.5 / 2 | 9ms |
| 회차당 30,000번(적용), 재측정 | 12개 | 29/30 | 4.2 / 0 | 8ms |
| 쉬지 않음(기존) | 4개 | 15/15 | 15.1 / 6 | 16ms |
| 쉬지 않음(기존) | 4개 | 20/20 | 6.5 / 2 | 35ms |
| 쉬지 않음(기존), 재측정 | 4개 | 30/30 | 9.9 / 1 | 32ms |
| 회차당 300번 | 4개 | 14/15 | 5.0 / 0 | 9ms |
| 회차당 30,000번(적용) | 4개 | 20/20 | 9.8 / 3 | 15ms |
| 회차당 30,000번(적용), 재측정 | 4개 | 30/30 | 6.7 / 2 | 27ms |
| 쉬지 않음(기존) | 2개 | 20/20 | 50.4 / 7 | 288ms |
| 회차당 300번 | 2개 | 14/15 | 3.2 / 0 | 40ms |
| 회차당 10,000번 | 2개 | 20/20 | 26.1 / 6 | 37ms |
| 회차당 30,000번(적용) | 2개 | 20/20 | 64.8 / 2 | 96ms |

- 세션 잠금만 뺀 결함(판정은 기록으로 함)은 등록·해제마다 1번이나 회차당 300번에서도 모든 실행이 잡았다.
- 적용: `Semaphore`로 회차마다 30,000번까지만 조회한다. 등록과 해제의 동시 시작(`CyclicBarrier`)은 그대로다. 한 실행에서 등록·해제와 겹친 조회는 CPU 2개에서 평균 약 85만 번(기존 약 90만 번)이다.
- `ChatPresenceTrackerTest`와는 필요한 조회량이 반대라 공통 도우미로 묶지 않았다.
- "재측정"은 두 방식을 15회씩 두 번 번갈아 실행한 값이다. 검출한 실행의 비율은 같다. 같은 방식도 실행 묶음에 따라 평균이 두 배 넘게 달라져(4개 CPU의 기존 방식 6.5~15.1) 평균으로 두 방식의 우열을 말할 수 없다.
- 30,000번을 고른 이유: 10,000번도 20/20이었지만 2개 CPU의 틀린 판정 평균이 기존(50.4)보다 낮았고(26.1), 30,000번은 비슷했다(64.8). 대신 가장 오래 걸린 회차는 더 길다(96ms, 기존 288ms).
- 한계: 결정적인 재현이 아니다. 기존 방식과 적용 방식 모두 12개 CPU에서 30회 중 1회는 결함을 놓쳤다. 실행마다 검출 횟수가 크게 다르고, 2개 CPU의 최소 검출은 기존 7번, 적용 뒤 2번이다.
