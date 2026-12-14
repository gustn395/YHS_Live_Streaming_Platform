# global — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --continue` (구현 전, RED 확인) | global 20건 중 19 실패, app 17건 전부 실패 | global은 기능 없음으로 실패(의도). app은 컨텍스트 로드 실패(의도 아님) → 원인: springdoc 3.2.1이 Boot 4.2.0 모듈을 끌어옴(G-D012), 테스트 컨트롤러 중복 등록 |
| 2026-11-26 | `.\gradlew.bat :app:test --tests com.yhs.livestreaming.LiveStreamingApplicationTests` (버전 검사 추가, springdoc 3.2.1) | 실패(의도) | GL-T011: "Spring 버전 불일치(testRuntimeClasspath)" — Boot 4.2.0 모듈 10개, Framework 7.1.0/7.0.11 |
| 2026-11-26 | 같은 명령 (springdoc 3.1.1) | 성공, 3건 통과 | 중복 관측 convention 빈 사라짐 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --continue` (구현 후) | 성공. global 20건, app 18건 전부 통과 | `GlobalExceptionHandlerTest` 9, `CurrentMemberArgumentResolverTest` 5, `AuthenticatedMemberTest` 4, `SecurityErrorHandlersTest` 2, `SecurityChainIntegrationTest` 11, `LiveStreamingApplicationTests` 3, `OpenApiEnabledIntegrationTest` 2, `OpenApiDisabledByDefaultIntegrationTest` 2. 테스트 로그에 생성 비밀번호 0건 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --rerun-tasks --continue` (S5 검증) | 성공(exit 0), 38건 통과 | 비밀 값 패턴 grep 0건 |
| 2026-11-26 | 같은 명령, 리뷰(S6) 지적 확인용 테스트 4건 추가 후 (수정 전) | global 23건 중 2 실패(의도) | `@RequestParam` 제약 → `COMMON_BAD_REQUEST`(errors 없음), `ConstraintViolationException` → 500. `text/html` Accept 테스트 2건은 수정 없이 통과(지적 기각) |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --continue` (수정 후) | 성공(exit 0), 42건 통과(global 23, app 19) | |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --tests com.yhs.livestreaming.global.error.GlobalExceptionHandlerTest` (반환값·객체 검증 위반 테스트 추가, 수정 전) | 14건 중 2 실패(의도) | 반환값 위반·객체 검증 위반이 500이 아니라 400 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --continue` (수정 후) | 성공(exit 0), 44건 통과(global 25, app 19) | |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --rerun-tasks --continue` (⑤ 전 최종 검증) | 성공(exit 0), 44건 통과 | 비밀 값 패턴 grep 0건. 보안 리뷰(S10) 취약점 0건 |
| 2026-11-26 | `.\gradlew.bat :app:build` (Commit 직전 App build) | 성공(exit 0) | `:app:test` UP-TO-DATE(직전 `--rerun-tasks` 실행 결과 재사용, app 19건 통과), `bootWar`·`war` 새로 생성. WAR 2개 모두 `WEB-INF/lib`에 global 포함 모듈 jar 8개 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --tests com.yhs.livestreaming.global.error.GlobalExceptionHandlerTest` (CodeRabbit 지적 확인용 테스트 추가, 수정 전) | 15건 중 1 실패(의도) | 컨트롤러 반환값 `@NotBlank` 위반이 500이 아니라 400 → 지적 재현 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :app:test --continue` (수정 후) | 성공(exit 0), 45건 통과(global 26, app 19) | |
| 2026-11-26 | (#13) `.\gradlew.bat :modules:global:test --tests "*GlobalExceptionHandlerTest"`, `:app:test --tests "*CsrfIntegrationTest"`, `:modules:global:test --tests "*security.jwt*"` (테스트 먼저, RED) | 컴파일 실패 또는 실패(의도) | 429·CSRF 코드, `/csrf`·CSRF 활성화, JWT 발급·검증·필터 없음. CSRF 쿠키 속성은 MockMvc `Set-Cookie` 문자열에 SameSite가 없어 `Cookie` 속성으로 단언을 바꿈 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --tests "*security.jwt*"` (구현 1차) | 19건 중 2 실패 | HS512 서명에 256비트 키(테스트 구성 문제), `iat` 누락 토큰 통과(원인: Spring `Jwt` 빌더가 `iat`를 `exp-1초`로 채움 → 토큰 원문으로 확인) |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S5) | 성공(exit 0). global 54, app 69(global 쪽 32: `SecurityChainIntegrationTest` 11, `CsrfIntegrationTest` 9, `AccessTokenCookieIntegrationTest` 5, `LiveStreamingApplicationTests` 3, OpenAPI 4) 통과 | member는 member regression-log |
| 2026-11-26 | (#17) `.\gradlew.bat :app:test --tests "*RefreshLogoutApiIntegrationTest" --tests "*AuthStoreFailureIntegrationTest" ...` (Refresh·로그아웃 구현 후) | 28건 중 5 실패(의도 아님) | 로그아웃 성공·503 응답에 `XSRF-TOKEN` 삭제 쿠키. S4 진단: 프로브로 인증된 GET은 무관, 인증된 POST(XSRF 쿠키 포함)마다 삭제 쿠키 확인 → 원인: stateless 체인의 기본 `CsrfAuthenticationStrategy`(BE-03부터 있던 결함). 나머지 2건은 테스트 구성(CSRF 쿠키 없이 보낸 요청, 같은 값 Access로 `Set.of` 중복) |
| 2026-11-26 | `.\gradlew.bat :app:test --tests "*AccessTokenCookieIntegrationTest" --tests "*RefreshLogoutApiIntegrationTest" --tests "*AuthStoreFailureIntegrationTest"` (GL-T018 회귀 테스트 추가, 수정 전) | 32건 중 4 실패(의도) | GL-T018, Refresh(유효 Access 동반) CSRF 유지, 로그아웃 성공·장애 CSRF |
| 2026-11-26 | 같은 범위 + `CsrfIntegrationTest`·`LoginApiIntegrationTest` (`NullAuthenticatedSessionStrategy` 적용 후) | 성공(exit 0) | 디버그 프로브 제거(`[DEBUG-s4c1]` 0건) |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test` | 성공(exit 0). global 54, member 202, app 98 통과 | app 중 global 쪽 33(`AccessTokenCookieIntegrationTest` 6) |
| 2026-11-29 | `./gradlew :app:test --tests "*SecurityChainIntegrationTest"` (GL-T021, #39, 구현 전 RED) | 15건 중 1 실패 | USER가 `/api/v1/admin/**`에서 200. URL 규칙 추가 뒤 15건 + `*ModuleBoundaryTest` 7건 통과 |
| 2026-11-29 17:49 | `./gradlew :modules:global:test :modules:member:test :app:test --rerun --continue` | 성공(exit 0). global 55, member 450, app 194 통과 | |
| 2026-11-29 18:09 | `./gradlew :modules:global:test :modules:member:test :app:test --rerun --continue` (S6 반영 뒤) | 성공(exit 0). global 55, member 451, app 194 통과 | |

- 미실행: 로컬 전체 `./gradlew clean build`(빌드 정책상 실행하지 않음, CI가 실행), 실행 가능한 WAR 기동·외부 Tomcat 배포 확인.
| 2026-12-02 | `.\gradlew.bat :app:test --tests "com.yhs.livestreaming.member.RedisUnavailableIntegrationTest"` (G-D018 RED) | 8건 중 1 실패(의도): 장애+유효 토큰 공개 상세 503 | 나머지 3건 신규(토큰 없음 200·생성 503·/me 503)는 기존 동작 |
| 2026-12-02 | `.\gradlew.bat :modules:global:test --tests "*AccessTokenAuthenticationFilterTest"` (G-D018 RED) | 컴파일 실패(의도): 공개 경로 매처 생성자 없음 | |
| 2026-12-02 | `.\gradlew.bat :modules:global:test --rerun`, `:app:test --tests RedisUnavailable·security.*·broadcast.*·architecture.*` (G-D018 GREEN) | 성공(exit 0). global 56, app 64 통과 | GL-T013·GL-T022 |
| 2026-12-02 | `.\gradlew.bat :modules:global:test :app:build` (G-D018, S10 지적 0 뒤 S5·Commit 직전, clean 없음) | 성공(exit 0). global 56, app 250 통과(실패 0) | |
| 2026-12-14 18:2x~18:3x | (#149 CH-W04) `./gradlew :modules:global:test --tests …AccessTokenExpiryTest --tests …AccessTokenAuthenticationFilterTest` → `:modules:global:test` | RED(details 없음) → GREEN. global 120 통과 | GL-T023 |
| 2026-12-14 19:1x~19:18 | (#149 CH-W04, 스케줄러 회귀 S4 뒤) `./gradlew :modules:global:test --tests …GlobalSchedulingConfigTest` | RED 3건(의도: `taskScheduler` 없음, 작업 스레드 `MessageBroker-1`, 키 불일치; 처음 1건은 테스트 오류 `getPoolSize()`=현재 스레드 수라 core pool size로 고침) → GREEN 5/5 | GL-T024 |
| 2026-12-14 19:19~19:20 | (#149 CH-W04) `./gradlew :app:test --tests …BroadcastMaintenanceIsolationIntegrationTest`(단언 수정 뒤) / global 수정만 HEAD로 되돌려 같은 명령 / 복원 | 통과 1/1 → 되돌림 상태 RED(`taskScheduler` 없음) → 복원(`cmp` 일치) | GL-T024 app 쪽. 이 테스트를 먼저 바꿔 RED를 본 것이 아니라 수정 뒤 되돌려 확인 |
