# member — regression-log

실제로 실행한 테스트 결과만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 실행 기록

| 일시 (KST) | 명령 | 결과 | 비고 |
| --- | --- | --- | --- |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test --continue` (구현 전, RED 확인) | member 37건 중 34 실패, app 28건 중 9 실패 | member는 기능 없음, 영속성 테스트는 "Schema validation: missing table [members]"(의도). app은 회원가입 엔드포인트가 없어 401(의도). 기존 app 테스트 19건은 Testcontainers 적용 상태로 통과 |
| 2026-11-26 | 같은 명령 (구현 후) | 성공(exit 0). global 26, member 37, app 28건 통과 | |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --tests com.yhs.livestreaming.member.out.MemberRepositoryAdapterTest` (기타 제약 위반 테스트 추가) | 성공, 8건 통과 | VARCHAR(255) 초과는 `DataIntegrityViolationException`으로 남고 409로 바뀌지 않음 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test :app:test --continue` (S6 지적 회귀 테스트 추가, 수정 전 RED) | member 1 실패, app 5 실패 | 어댑터 예외 메시지에 이메일, 닉네임 Cc·Cf·이모지 길이, Kelvin 기호 username, 동시 가입 로그에 이메일. 1건(비밀번호 정책 로그 검사)은 다른 실패 테스트의 요청 본문 출력 때문 |
| 2026-11-26 | 같은 명령 (수정 1차) | member 38건 통과, app 31건 중 1 실패 | `SqlExceptionHelper` 로거를 껐지만 Hibernate 7은 `org.hibernate.orm.jdbc.error` 카테고리로 남겨 이메일이 로그에 남음 |
| 2026-11-26 | 같은 명령 (로거 이름 수정 뒤) | 성공(exit 0). member 38건, app 31건(member 12건 포함) 통과 | member는 증분 빌드로 UP-TO-DATE(직전 실행에서 통과) |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --rerun :app:test --continue` (S5 재검증) | 성공(exit 0). member 38건 다시 실행·통과, app UP-TO-DATE(직전 통과) | |
| 2026-11-26 | `.\gradlew.bat :app:build` (Commit 직전) | 성공(exit 0). WAR 2개(실행 가능·plain), `WEB-INF/lib`에 member·global JAR 포함. `:app:test` UP-TO-DATE | ⑤ 실행 전 사용자 중단(커밋 없음), HIBP 연동 추가로 이어짐 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test :app:test --continue` (HIBP 테스트 작성 후, 구현 전 RED) | 컴파일 실패 | `BreachedPasswordChecker`·`HibpPwnedPasswordsClient`·`MemberErrorCode.PASSWORD_*`·3인자 `SignupService` 없음, `PasswordPolicy` 1인자 생성자(의도) |
| 2026-11-26 | 같은 명령 (HIBP 구현·로컬 차단 목록 제거 후) | 성공(exit 0). member 50건(단위 42, 영속성 8), app 33건(member 14) 통과 | 실제 HIBP 호출 없음(스텁·대역) |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (S5) | 성공(exit 0) | 결과 XML에 `api.pwnedpasswords.com`·`/range/` 없음 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --tests "*HibpPwnedPasswordsClientTest" :app:test --tests "*SignupApiIntegrationTest" --continue` (S6 지적 회귀 테스트, 수정 전 RED) | member 16건 중 1 실패 | `invalidBaseUrlIsUnavailableWithoutLeak`: 요청 생성의 `IllegalArgumentException`이 밖으로 나감(의도) |
| 2026-11-26 | `.\gradlew.bat :modules:member:test :app:test --continue` (S6 수정 후) | 성공(exit 0). member 54건(단위 46, 영속성 8), app 33건(member 14) 통과 | |
| 2026-11-26 | `.\gradlew.bat :app:build` (Commit 직전, HIBP 반영) | 성공(exit 0). WAR 2개, `WEB-INF/lib`에 member·global JAR 포함, 차단 목록 리소스 없음. `:app:test` UP-TO-DATE(직전 통과) | |
| 2026-11-26 | (실행 기록 아님) | 위 결과로 커밋 `b24c0c2`, Push | |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --tests "*PasswordPolicyTest" --tests "*HibpPwnedPasswordsClientTest" --continue` (CodeRabbit 지적 회귀 테스트, 수정 전 RED) | 29건 중 2 실패 | `rejectsPasswordEqualToDigitsOnlyUsername`, `stripsTrailingDigitsByCodePoint`(지적 재현). 리다이렉트·본문 정지 테스트는 통과(회귀 감시용) |
| 2026-11-26 | `.\gradlew.bat :modules:member:test :app:test --continue` (CodeRabbit 반영 후) | 성공(exit 0). member 58건(단위 50, 영속성 8), app 33건 통과 | |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --tests "*PasswordPolicyTest" --tests "*HibpPwnedPasswordsClientTest" --continue` (재리뷰 지적 회귀 테스트, 수정 전 RED) | 30건 중 1 실패 | `rejectsReversedOrDecoratedDigitsOnlyUsername`. 본문 정지 테스트(하한 1,000ms·`timeout` 로그)는 통과 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test :app:test --continue` (재리뷰 반영 후) | 성공(exit 0). member 59건(단위 51, 영속성 8), app 33건 통과 | 결과 XML에 실제 HIBP 호출 흔적 없음 |
| 2026-11-26 | `.\gradlew.bat :app:build` (Commit 직전, CodeRabbit 반영) | 성공(exit 0). `:app:test` UP-TO-DATE(직전 통과) | |
| 2026-11-26 | (#13 BE-03) Redis·서비스·SMTP·통합 테스트를 단계마다 먼저 작성해 실행(RED) | 컴파일 실패 또는 실패(의도): 포트·어댑터·서비스·엔드포인트 없음. `LoginApiIntegrationTest` 18건은 구성 미연결로 컨텍스트 실패 | 의도하지 않은 실패 3건은 아래 비고 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --tests "*out.redis*"` (1차) | 42건 중 27 실패 | `@Container` 컨테이너가 클래스마다 재시작되는데 테스트 컨텍스트는 캐시돼 이전 포트로 연결 실패 → JVM 싱글턴 컨테이너로 바꾼 뒤 통과 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test` (구현 후 1차) | global 54·member 141 통과, app 69건 중 17 실패 | 가입 테스트가 같은 IP로 6회 이상 가입(새 IP 제한), 메일 health(SMTP 127.0.0.1:9)로 health 503, `LoginApiIntegrationTest`의 spring-security-test `csrf()`가 공유 컨텍스트의 CSRF 저장소를 바꿔 `CsrfIntegrationTest` 실패 → 요청별 IP, 메일 health 끔, 실제 `/csrf` 토큰 사용 |
| 2026-11-26 | `.\gradlew.bat :app:test` (수정 후) | 성공(exit 0). app 69건 통과 | |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S5) | 성공(exit 0). global 54, member 145(단위 89, 영속성 11, Redis 42, SMTP 3), app 69(member 쪽 37) 통과, 건너뜀 0 | Docker(PostgreSQL·Redis·Mailpit 컨테이너) 사용. 실제 HIBP·Gmail 호출 없음 |
| 2026-11-26 | `.\gradlew.bat :modules:member:compileTestJava :app:compileTestJava` (S6 지적 회귀 테스트를 먼저 수정) | 컴파일 실패 36건(의도) | 숫자 지문·보상 실패·설정 간격·Clock 주입·쿠키 이름 이동이 없음 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S6 반영 후 S5) | 성공(exit 0). global 54, member 150(단위 91, 영속성 11, Redis 45, SMTP 3), app 69 통과, 건너뜀 0 | |
| 2026-11-26 | `.\gradlew.bat :modules:member:compileTestJava` (S6·S10 후 추가 확인: 발송 미확인 OTP 검증·실패 메일 숫자 재사용 회귀 테스트 먼저) | 컴파일 실패 10건(의도) | `confirmDelivered`·`recentDigests` 없음. 코드 확인으로 결함 재현: 재발송 OTP가 저장 즉시 검증 가능, 실패 메일 숫자의 지문을 복원으로 지움 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test :app:test --continue` (수정 후) | 성공(exit 0). member 157(단위 95, 영속성 11, Redis 48, SMTP 3), app 69 통과 | |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun :app:build --continue` (⑤ 직전 최종 S5 + Commit 직전 App build) | 성공(exit 0). global 54, member 157, app 69 통과, 건너뜀 0. WAR 2개(실행 가능·plain), `WEB-INF/lib`에 member·global JAR, `spring-security-oauth2-jose-7.1.3`·`nimbus-jose-jwt-10.9.1`·`spring-data-redis-4.1.3`·`angus-mail-2.0.5` 포함 | clean·전체 build 미실행(빌드 정책) |
| 2026-11-26 | (#13 Phase 5, CodeRabbit) `.\gradlew.bat :modules:member:test --tests "*MemberLimitPropertiesTest" --tests "*OtpServiceTest"` (지적 회귀 테스트 먼저) | 2건 실패(의도) | `max`만 설정하면 `window=null`, 태국 숫자 로케일에서 OTP가 `๐๐๔๒` |
| 2026-11-26 | `.\gradlew.bat :modules:member:test` / `:app:test --continue` (CodeRabbit 반영 후) | 성공(exit 0). member 161, app 72 통과 | 테스트 보강: 쿠키 Max-Age 범위, 응답 JSON 필드 단위 비노출, 메일 실패 원문 비노출, 소진 안내, 동시 OTP 확인, 부분 저장소 장애, 실제 CSRF 토큰, PEXPIRETIME, 연결 팩터리 정리 |
| 2026-11-26 | (Phase 5 S6 재리뷰·Q2) `.\gradlew.bat :modules:member:test --tests "*MemberLimitPropertiesTest"` (빠진 max 회귀 테스트 먼저) | 2건 실패(의도) | 기간만 설정하면 `max=0`, `max=0`이 기동됨 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test --tests "*MemberLimitPropertiesTest" --tests "*RedisRequestRateLimiterTest"` (수정 후) | 성공. 5건, 7건 통과 | 재리뷰 수정(테스트 카운터 원자화·초기화, 동시성 테스트 타임아웃, 테스트 이름)은 직전 전체 재실행에서 통과 |
| 2026-11-26 | (수동 확인) 개발 브라우저 `__Host-`·Secure 쿠키 동작 | 미실행 | MB-D013 확인 항목. 자동 테스트와 별도로 기록한다 |
| 2026-11-26 | (#17 BE-04) `.\gradlew.bat :modules:member:compileTestJava` (테스트 먼저) | 컴파일 실패(의도) | `RefreshRotation`·`RefreshTokenRecord`·`RotateResult`·`RevokeResult`·`findRefresh`·`revoke`·`RefreshService`·`LogoutService` 없음 |
| 2026-11-26 | `.\gradlew.bat :modules:member:test` (타입·껍데기만 추가) | 202건 중 39 실패(의도) | 새 테스트 39건이 `UnsupportedOperationException`·기본값 없음으로 실패, 기존 163건 통과 |
| 2026-11-26 | 같은 명령 (Lua·저장소·서비스 구현 후) | 성공(exit 0). member 202건 통과 | |
| 2026-11-26 | `.\gradlew.bat :app:test --tests "*RefreshLogoutApiIntegrationTest" --tests "*AuthOpenApiIntegrationTest" --tests "*AuthStoreFailureIntegrationTest"` (컨트롤러 전) | 28건 중 24 실패(의도) | 엔드포인트 없음 |
| 2026-11-26 | 같은 명령 (컨트롤러·Spec 구현 후) | 28건 중 5 실패(의도 아님) | S4 진단: 인증된 POST마다 `XSRF-TOKEN` 삭제 쿠키(global 결함, [global regression-log](../global/regression-log.md)), 테스트 구성 2건 |
| 2026-11-26 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test` (global 수정·테스트 보정 후) | 성공(exit 0). global 54, member 202, app 98 통과 | |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S5) | 성공(exit 0). global 54, member 202, app 98 통과 | |
| 2026-11-26 | (S6 반영) `.\gradlew.bat :modules:member:test --tests "*RedisLoginSessionRotationTest"` (모르는 Lua 결과 코드 테스트 먼저) | 1차 통과(잘못된 통과: varargs 스텁 불일치로 null 경로) → 기본 응답 Mock으로 고친 뒤 1 실패(의도) | "Expecting code to raise a throwable" |
| 2026-11-26 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S6 반영 후 S5) | 성공(exit 0). global 54, member 203, app 99 통과 | API 동시 Refresh 테스트는 구현 뒤 작성(test-after) |
| 2026-11-27 | `.\gradlew.bat :app:build` (Commit 직전) | 성공(exit 0). WAR 2개(실행 가능 78.7MB·plain 66.4MB), `:app:test` UP-TO-DATE(직전 --rerun 통과) | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S10 뒤 최종 S5) + `:app:build` | 성공(exit 0). global 54, member 203, app 99 통과, build exit 0 | |
| 2026-11-27 | (#17 Phase 5, CodeRabbit 8건) `.\gradlew.bat :modules:member:test --tests "*RefreshServiceTest" --tests "*RedisLoginSessionRotationTest" :app:test --tests "*RefreshLogoutApiIntegrationTest"` (회귀 테스트 먼저) | member 31건 중 2 실패(의도) | 회원 조회 중 세션 만료가 401이 아님, 하위 32비트가 1인 Lua 결과 코드를 ROTATED로 해석. 고아 키·5분 남은 세션 Max-Age 테스트는 통과(회귀 감시) |
| 2026-11-27 | 같은 명령 (수정 후) | 성공. RefreshServiceTest 13, RedisLoginSessionRotationTest 18, RefreshLogoutApiIntegrationTest 21 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S5) | 성공(exit 0). global 54, member 204, app 100 통과 | |
| 2026-11-27 | (S6 재리뷰 반영) `.\gradlew.bat :modules:member:test --tests "*RefreshServiceTest"` (발급 순간 만료·다른 발급 거부 테스트 2건, test-after) | 성공. 15건 통과. 변이 확인: catch 분기를 끄면 `issuerRejectingBecauseTheSessionJustEndedIsRefreshInvalid` 실패, 되돌린 뒤 통과 | 변이 표시(`[MUTATION-tmp]`) 0건 확인 |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (S5) | 성공(exit 0). global 54, member 206, app 100 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (Phase 5 S10 뒤 최종 S5) + `:app:build` | 성공(exit 0). global 54, member 206, app 100 통과, build exit 0(WAR 2개) | MB-D020 서술 보완(Q1=a) 반영 뒤 |
| 2026-11-27 | (#21 BE-05 단계 A) `.\gradlew.bat :modules:member:compileTestJava` (OTP 수신 주소 테스트 먼저) | 컴파일 실패(의도) | `startForLogin(member, email)`·`VerifiedOtp`·`deliveryEmail` 없음 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*OtpServiceTest" --tests "*RedisOtpChallengeStoreTest" --tests "*LoginServiceTest" --tests "*LoginCompletionServiceTest"` (구현 후) | 성공 | |
| 2026-11-27 | (단계 B) `:modules:member:compileTestJava` → `:modules:member:test --tests "*GoogleAccountRepositoryAdapterTest" --tests "*MemberRepositoryAdapterTest"` | 컴파일 실패(의도) → 성공(11건, PostgreSQL 동시 가입·재생성·활성화 경합 포함) | |
| 2026-11-27 | (단계 C) `:modules:member:compileTestJava` → `:modules:member:test` | 컴파일 실패(의도) → 성공(member 240건) | |
| 2026-11-27 | (단계 D) `:modules:member:compileTestJava` | 컴파일 실패(의도) | `RedisOAuthStateStore`·`MemberOAuthProperties`·`OAUTH_START` 없음 |
| 2026-11-27 | `:modules:member:test` (구현 후) | 성공(member 252건) | |
| 2026-11-27 | `:app:test --tests "*GoogleOAuthLoginIntegrationTest"` | 1차 컴파일 실패(nimbus-jose-jwt 버전 미관리 → `spring-security-oauth2-jose` 테스트 의존으로 바꿈), 2차 28건 중 18 실패(의도 아님) | S4: 콜백 URL을 문자열로 넘겨 MockMvc가 state의 `%3D`를 다시 인코딩(테스트 구성 문제, 제품 결함 아님) → 파라미터로 전달 |
| 2026-11-27 | 같은 명령 (테스트 수정 후) | 성공(28건) | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test --continue` | 성공(exit 0). global 54, member 252, app 128 통과 | 기존 LOCAL·Refresh·로그아웃 회귀 포함 |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#21 S5) | 성공(exit 0). global 54, member 252, app 128 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberOAuthPropertiesTest" --tests "*GoogleLoginFailureHandlerTest" --tests "*OAuthCookieAuthorizationRequestRepositoryTest" --tests "*GoogleAccountRepositoryAdapterTest"` (#21 S6 반영 RED) | 실패(의도). 새 테스트 4건 실패: loopback 밖 http 허용, 형식 틀린 쿠키로 저장소 조회, 연결 행 없이 활성화 1행, 콜백 error 원문 로그 | S6 지적 반영 전 |
| 2026-11-27 | 같은 명령 (#21 S6 반영 GREEN) | 성공(exit 0) | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#21 S6 반영 뒤 S5) | 성공(exit 0). global 54, member 257, app 128 통과 | app `application.yml` 환경변수 빈 기본값 제거 포함 |
| 2026-11-27 | `.\gradlew.bat :app:build` (#21 Commit 직전) | 성공(exit 0). WAR 2개 생성 | 테스트는 직전 실행 결과 재사용(증분) |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#21 S10·S7 뒤 최종 S5) + `:app:build` | 성공(exit 0). global 54, member 257, app 128 통과, build exit 0 | 코드 변경 없음(S10 0건) |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberOAuthPropertiesTest" --tests "*OAuthRateLimitFilterTest" --tests "*GoogleAccountRepositoryAdapterTest" --continue` (#21 CodeRabbit 반영 RED) | 실패(의도). 3건: Google 엔드포인트 http 허용, context path가 있으면 시작을 LOGIN으로 셈, 만료 경계 활성화·재생성 동시 실행에서 PostgreSQL 교착(`CannotAcquireLockException`) | 커밋 9c02e7e 기준 |
| 2026-11-27 | 같은 명령 + `:app:test --tests "*GoogleOAuthLoginIntegrationTest"` (#21 CodeRabbit 반영 GREEN) | 성공(exit 0) | 통합 테스트 2건 보강(SMTP 복구 뒤 재로그인, OTP 회원 격리)은 test-after |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#21 CodeRabbit 반영 뒤 S5) | 성공(exit 0). global 54, member 261, app 128 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*OAuthRateLimitFilterTest" --tests "*MemberOAuthPropertiesTest" --continue` (#21 S6 재리뷰 반영 RED) | 실패(의도). 1건: 퍼센트 인코딩된 시작 경로를 LOGIN 범위로 셈 | 대문자 host·[::1]·host 없음 사례는 처음부터 통과(test-after) |
| 2026-11-27 | 같은 명령 + `:app:test --tests "*GoogleOAuthLoginIntegrationTest"` (#21 S6 재리뷰 반영 GREEN) | 성공(exit 0) | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#21 S6 재리뷰 반영 뒤 S5) | 성공(exit 0). global 54, member 262, app 128 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#21 Phase 5 S10 뒤 최종 S5) + `:app:build` | 성공(exit 0). global 54, member 262, app 128 통과, build exit 0 | S10 0건, 코드 변경 없음 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*PasswordPolicyTest" --tests "*MemberLimitPropertiesTest" --tests "*RedisRequestRateLimiterTest" :app:test --tests "*SignupApiIntegrationTest" --tests "*LoginApiIntegrationTest" --continue` (#24 테스트 작성 후, 구현 전 RED) | 실패(의도). member 28건 중 12 실패(길이 10·30, 가입 20/10분), app 34건 중 3 실패 | 의도하지 않은 실패 1건: `secretsNeverAppearInLogsOrBodies` — 앞서 실패한 가입 제한 테스트의 MockMvc 실패 출력(요청 본문의 테스트 비밀번호)이 클래스 단위 출력 캡처에 남음(S4, 제품 결함 아님) |
| 2026-11-27 | `.\gradlew.bat :app:test --tests "*LoginApiIntegrationTest.secretsNeverAppearInLogsOrBodies"` (S4 단독 실행) | 성공(exit 0) | 단독으로는 통과 → 연쇄 실패 확인 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test :app:test --continue` (#24 구현 후 GREEN) | 성공(exit 0). member 264, app 130 통과 | `secretsNeverAppearInLogsOrBodies` 함께 통과(S4 가설 확인). MB-T054(40·64자 이전 비밀번호 회원 로그인·OTP) 포함 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#24 S5) | 성공(exit 0). member 264, app 130 통과 | global은 변경 없어 실행 안 함 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#24 S6 반영 뒤 S5: PROGRESS 안건 축약, Swagger 429 문구, 테스트 이름) | 성공(exit 0). member 264, app 130 통과 | |
| 2026-11-27 | `.\gradlew.bat :app:build` (#24 Commit 직전) | 성공(exit 0). WAR 2개(실행 가능·plain), `:app:test` UP-TO-DATE(직전 --rerun 통과) | S7 미실행(사용자 지시) |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#24 S10 뒤 최종 S5) | 성공(exit 0). member 264, app 130 통과 | S10 0건, 코드 변경 없음 |
| 2026-11-27 | `.\gradlew.bat :modules:member:compileTestJava :app:compileTestJava --continue` (#27 테스트 작성 후, 구현 전 RED 1) | 실패(의도). 컴파일 오류: `member.app.api`·`MemberProfileService` 등 없음 | |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberProfileServiceTest" --tests "*MemberQueryServiceTest" --tests "*MemberRepositoryAdapterTest" :app:test --tests "*MemberProfileApiIntegrationTest" --tests "*MemberOpenApiIntegrationTest" --tests "*ModuleBoundaryTest" --continue` (#27 껍데기 뒤 RED 2) | 실패(의도). member 25건 중 13 실패(기능 없음), app은 기존 `AuthStoreFailureIntegrationTest` 대역이 새 포트 메서드를 구현하지 않아 컴파일 실패 → 대역에 위임 메서드 추가 | |
| 2026-11-27 | 같은 app 명령 (대역 보완 뒤 RED 2) | 실패(의도). app 13건 중 8 실패(엔드포인트 없음) | 통과 5건: 미인증 401·CSRF 403(기존 보안 체인), `ModuleBoundaryTest` 3(현재 위반 없음, 위반 대상은 잡음) |
| 2026-11-27 | `.\gradlew.bat :modules:member:test :app:test --continue` (#27 구현 후 GREEN) | 성공(exit 0). member 278, app 143 통과 | MB-T055~T060, GL-T019 포함 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#27 S5) | 성공(exit 0). member 278, app 143 통과 | global은 코드 변경 없어 실행 안 함(ArchUnit은 app 테스트) |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberProfileServiceTest" --tests "*MemberQueryServiceTest" --continue` (#27 S6 지적 회귀 테스트, 수정 전 RED) | 실패(의도). 15건 중 1 실패(`committedNicknameChangeIsReturnedEvenIfDisabledRightAfter`: 반영된 닉네임 변경 뒤 정지되면 403) | 재시도·상태 매핑 테스트는 기존 동작을 고정하는 테스트라 통과 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#27 S6 반영 뒤 S5) | 성공(exit 0). member 281, app 147 통과 | 추가: PENDING·GOOGLE 닉네임·Redis 장애 503 통합, ArchUnit 클래스 로드 확인 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberRepositoryAdapterTest" :app:test --tests "*ModuleBoundaryTest" --tests "*MemberProfileApiIntegrationTest" --tests "*AuthStoreFailureIntegrationTest" --continue` (#27 검증 공백 6건 회귀 감시 테스트, 사용자 Q1=a) | 성공(exit 0) | 테스트 전용(제품 코드 변경 없음). 이미 맞는 동작을 고정하므로 처음부터 통과(RED 없음). ①② ArchUnit은 위반 대상으로 규칙이 실제로 잡는지 확인 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#27 S5) | 성공(exit 0). member 281, app 152 통과 | |
| 2026-11-27 | `.\gradlew.bat :app:build` (#27 Commit 직전) | 성공(exit 0). WAR 2개(실행 가능·plain), `:app:test` UP-TO-DATE(직전 --rerun 통과) | S7 5/5 완료 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberProfileServiceTest" :app:test --tests "*MemberOpenApiIntegrationTest" --continue` (#27 CodeRabbit 반영, 수정 전 RED) | 실패(의도). member 10건 중 1 실패(재시도 직전 정지 → 500), app 1건 실패(PATCH 보안 요구사항 원소 2개) | 테스트 대역 `forcedUpdateRows` 보정(0만 강제, 성공은 실제 경로)과 재시도 닉네임 단언 추가 포함 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*MemberProfileServiceTest" :app:test --tests "*MemberOpenApiIntegrationTest" --tests "*AuthOpenApiIntegrationTest" --tests "*SignupOpenApiIntegrationTest" --continue` (수정 뒤 GREEN) | 성공(exit 0) | 기존 인증 API Spec 영향 없음 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#27 Phase 5 S5) | 성공(exit 0). member 282, app 152 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#27 Phase 5 S6 재리뷰 반영 뒤 S5: 재시도 401 테스트, GET CSRF 없음 단언, Spec 주석) | 성공(exit 0). member 283, app 152 통과 | |
| 2026-11-27 | `.\gradlew.bat :app:build` (#27 Phase 5 Commit 직전) | 성공(exit 0). WAR 2개, `:app:test` UP-TO-DATE(직전 --rerun 통과) | S10 0건, S7 미실행(사용자 Q1=a, PASS 아님) |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --rerun :app:test --rerun --continue` (#27 Phase 5 S10 뒤 최종 S5) | 성공(exit 0). member 283, app 152 통과 | S10 0건, 코드 변경 없음 |
| 2026-11-27 | `.\gradlew.bat :modules:global:compileTestJava :modules:member:compileTestJava --continue` (#30 테스트 작성 후, 구현 전 RED 1) | 실패(의도). 컴파일 오류: `GlobalSchedulingConfig`·`app.cleanup`·새 포트 메서드 없음 | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --tests "*GlobalSchedulingConfigTest" :modules:member:test --tests "*PendingMemberCleanupServiceTest" --tests "*MemberCleanupPropertiesTest" --tests "*PendingMemberCleanupSchedulerTest" --tests "*SignupServiceTest" --tests "*ExpiredPendingCleanupPersistenceTest" --tests "*MemberRepositoryAdapterTest" :app:test --tests "*PendingCleanupIntegrationTest" --continue` (#30 껍데기 뒤 RED 2) | 실패(의도). global 1/1, member 44건 중 26, app 5/5 실패(기능 없음) | |
| 2026-11-27 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test --continue` (#30 구현 후 1차) | 실패. member 310건 중 1(`batchAndGoogleRecreationLeaveNoOrphansOrDuplicates`) | S4: 배치가 대상을 고른 뒤 Google 재생성이 같은 만료 회원을 먼저 지우고 커밋 → 배치의 삭제 수가 대상보다 작아 정상 경합을 충돌로 오판(데이터 손상 없음). 판정을 "연결 행을 지운 대상 회원이 남아 있으면 롤백"으로 고침 |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*ExpiredPendingCleanupPersistenceTest" --rerun` 3회 (S4 수정 뒤) | 성공(exit 0) 3회 | 테스트마다 경합 5회 반복 |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#30 S5) | 성공(exit 0). global 55, member 310, app 157 통과 | |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*PendingMemberCleanupServiceTest"` (#30 S6 지적 회귀 테스트, 수정 전 RED) | 실패(의도). 6건 중 2(부분 실패 요약이 WARN이 아님, 커서 정체 시 무한 반복 방지 없음) | |
| 2026-11-27 | `.\gradlew.bat :modules:member:test --tests "*PendingMemberCleanupServiceTest" --tests "*PendingMemberCleanupSchedulerTest" --tests "*ExpiredPendingCleanupPersistenceTest"` (S6 반영 뒤) | 성공(exit 0) | 추가: 실제 DB 여러 배치 정리, GOOGLE 롤백 분기(대역 저장소로 회원 삭제 0행), 경계값 활성화 경합. 스케줄러는 검증된 interval로 등록 |
| 2026-11-27 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#30 S6 반영 뒤 S5) | 성공(exit 0). global 55, member 313, app 157 통과 | |
| 2026-11-28 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#30 S10·S7 뒤 최종 S5) | 성공(exit 0). global 55, member 313, app 157 통과(실패·오류·건너뜀 0) | |
| 2026-11-28 | `.\gradlew.bat :app:build` (#30 Commit 직전) | 성공(exit 0) | |
| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*RedisLoginSessionIndexTest"` (#36 단계 A, 테스트 먼저) | 실패(의도). 6건 중 5(색인 없음·형식 표지 검사 없음). 재사용 탐지 1건은 사전 조건 단언을 더한 뒤 재실행 | |
| 2026-11-29 | `.\gradlew.bat :modules:member:test` (#36 단계 A 구현 뒤) | 성공. member 319 통과 | 기존 키 목록 단언 1건에 색인 키 추가(예상한 변경) |
| 2026-11-29 | `.\gradlew.bat :modules:member:compileTestJava` (#36 단계 B·C·D, 테스트 먼저) | 컴파일 실패(의도): 자격 지문·잠금 메서드, 자격 처리 포트·서비스·Lua, 재설정 포트·서비스 없음 | |
| 2026-11-29 | `.\gradlew.bat :modules:member:test` (#36 단계 B·C·D 구현 뒤) | 성공. member 330 → 355(테스트 데이터 오류 2건 수정 뒤) → 377 통과 | 수정: 문맥 단어 예시(`tester01tester01`은 정책상 문맥 단어 아님 → `yhslivestreaming2026`), Redis 실패 테스트의 잘못된 단언(현재 비밀번호가 맞으면 실패 카운터 초기화가 정상) |
| 2026-11-29 | `.\gradlew.bat :app:test --tests "*PasswordChangeApiIntegrationTest" ...` (#36 변경 API) | 성공. 6건 | TDD 이탈: 이 통합 테스트는 먼저 썼지만 컨트롤러를 붙이기 전에 RED로 실행하지 않았다 |
| 2026-11-29 | `.\gradlew.bat :app:test --tests "*PasswordResetApiIntegrationTest"` (#36 재설정 API, 컨트롤러 전) | 실패(의도). 7건 모두(공개 경로 없음 401, 링크 없음) | 컨트롤러 추가 뒤 7건 성공 |
| 2026-11-29 | `.\gradlew.bat :app:test --tests "*OpenApiIntegrationTest"` (#36 MB-T082) | 성공 | TDD 이탈: Swagger Spec을 쓴 뒤 작성해 RED를 거치지 않았다 |
| 2026-11-29 | `.\gradlew.bat :modules:member:test :app:test` (#36 전체) | 실패(의도하지 않음). app 172 중 1: `AuthStoreFailureIntegrationTest.sessionCreationFailureIsServiceUnavailableWithoutAuthCookies`(세션 저장 실패 뒤 PENDING으로 되돌아감) | S4: LOCAL 로그인 완료 전체를 행 잠금 트랜잭션으로 감싸 활성화가 함께 롤백. 사용자 결정(Q1=a)으로 활성화를 잠금 밖 별도 커밋, MB-D035 ③ 정정. 기존 기대값(ACTIVE)은 바꾸지 않고 `email_verified` 단언만 더함 |
| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*LoginCompletionServiceTest"` (#36 S4 회귀 테스트, 수정 전) | 실패(의도). 2건(활성화가 잠금 안에서 일어남, 활성화 뒤 재설정을 잡지 못함) | 수정 뒤 성공, `AuthStoreFailureIntegrationTest` 8건 성공 |
| 2026-11-29 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#36 S5) | 성공(exit 0). global 55, member 380, app 172 통과(실패·오류·건너뜀 0) | |
| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*PasswordResetServiceTest"` (#36 S6 지적 회귀 테스트, 수정 전) | 실패(의도). 1건(회원 단위 제한 때 WARN 로그 없음) | 수정 뒤 성공 |
| 2026-11-29 | `.\gradlew.bat :modules:member:test :app:test` (#36 S6 반영 중) | 컴파일 실패 1회: `OtpChallengeSnapshot` List 8인자 생성자를 지웠으나 기존 테스트 2곳이 사용(이번 변경 전의 기본 생성자) → 되돌린 뒤 member 380·app 172 성공 | |
| 2026-11-29 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#36 S6 반영 뒤 S5) | 성공(exit 0). global 55, member 380, app 172 통과 | |
| 2026-11-29 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (#36 S10·S7 뒤 최종 S5) | 성공(exit 0). global 55, member 380, app 172 통과(실패·오류·건너뜀 0) | |
| 2026-11-29 | `.\gradlew.bat :app:build` (#36 Commit 직전) | 성공(exit 0) | |
| 2026-11-29 | GitHub Actions `E2E CI / e2e-run`·`e2e-ci` (PR #37, 커밋 03feb01) | 실패. Start Backend에서 "Backend 프로세스가 기동 중 종료됐다", 이어서 Gate 실패 | 가장 유력한 원인: 워크플로 env에 `MEMBER_PASSWORD_RESET_LINK_BASE_URL` 없음(기본값 없는 필수 값). Backend 예외 원문은 미확인. 성공 여부는 Push 뒤 확인 |
| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*MemberPasswordResetPropertiesTest" --tests "*MemberLimitPropertiesTest" --tests "*RedisLoginSessionIndexTest"` (PR #37 대응, 테스트 먼저) | 실패(의도). 6건: 포트 70000·65536·0 통과, 부분 설정 시 `interval=null`·`dailyMax=0`, 최대값 0 허용, 생성 때 죽은 sid 잔존(3건) | |
| 2026-11-29 | `.\gradlew.bat :modules:member:test` (PR #37 구현 뒤) | 실패 1 → 성공. `pruningDoesNotShortenTheIndexExpiry`: 정리로 빈 SET이 지워져 TTL이 새 세션 만료로 줄어듦 → 정리 전 만료를 기억해 늦은 값 유지로 수정 뒤 member 386 통과 | |
| 2026-11-29 | `.\gradlew.bat :app:test --tests "*PasswordChangeApiIntegrationTest" --tests "*PasswordResetApiIntegrationTest"` (PR #37 지적 5·6 단언 보강) | 성공. 6·7건 | 현재 구현에서 바로 통과(RED 없음, 검증 범위만 넓힘) |
| 2026-11-29 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (PR #37 대응 S5) | 성공(exit 0). global 55, member 386, app 172 통과 | |
| 2026-11-29 | `.\gradlew.bat :modules:global:test --rerun :modules:member:test --rerun :app:test --rerun --continue` (PR #37 S6 반영 뒤 S5, S10 뒤 최종 S5 각 1회) | 성공(exit 0). 두 번 모두 global 55, member 386, app 172 통과(실패·오류·건너뜀 0) | S6 반영: 재설정 통합 테스트의 쿠키 배열을 `Browser` record로 |
| 2026-11-29 | `.\gradlew.bat :app:build` (PR #37 대응 Commit 직전) | 성공(exit 0) | |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*RedisMemberAuthStateRevokerTest"` (#39 단계 C, 구현 전 RED) | 8건 중 8 실패(단언 실패) | 정리 포트 껍데기. 구현 뒤 같은 명령 + `*RedisCredentialChangeStoreTest` 성공(각 8건) |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*AdminMemberChangeServiceTest"` (단계 D, RED) | 14건 중 14 실패(`UnsupportedOperationException`·단언) | 첫 실행은 Java 21 API(`getFirst`·`removeLast`) 컴파일 오류 → 테스트 수정 뒤 RED. 구현 뒤 14건 통과 |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*AdminMemberLockPersistenceTest"` (단계 D, RED) | 8건 중 8 실패 | 어댑터 껍데기. Flyway `V20261129_1`은 validate 통과. 구현 뒤 8건 통과(같은 연결·lock_timeout 409·동시 상호 정지/강등·대기 중 강등 403·Redis 실패 롤백) |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*AdminMemberQueryServiceTest"` / `"*AdminMemberSearchPersistenceTest"` (단계 E, RED) | 8건 중 8 실패 / 6건 중 6 실패 | 구현 뒤 8·6건 통과(첫 GREEN 시도는 Java 문자 리터럴 오류로 컴파일 실패 → 수정) |
| 2026-11-29 | 임시 `TmpExplainProbeTest`(50,000행 EXPLAIN, 실행 뒤 파일 삭제) | 실행됨 | username·email 접두 LIKE는 Seq Scan, `ORDER BY id DESC LIMIT/OFFSET`은 PK 역방향 Index Scan. collation `en_US.utf8`. 인덱스는 추가하지 않음(승인 대기) |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*LoginCompletionServiceTest"` (단계 H, RED) | 30건 중 6 실패 | GOOGLE 잠금·role·커밋 보상 미구현. 구현 뒤 30건 + `*GoogleLoginServiceTest` 8건 통과 |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*MemberAdminPropertiesTest"` / `"*LogoutAllServiceTest"` (RED) | 3건 중 2 실패 / 2건 중 2 실패 | 구현 뒤 3·2건 통과 |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*LoginCompletionAdminRacePersistenceTest"` (구현 뒤 작성) | 6건 통과 | 변이(GOOGLE 완료에서 잠금 제거) 뒤 같은 명령: GOOGLE 경합 4건 실패 확인 → 파일 백업으로 되돌림 |
| 2026-11-29 | `./gradlew :app:test --tests "*AdminMemberApiIntegrationTest"` (단계 F, RED) | 13건 중 13 실패(404 등) | 구현 뒤 13건 중 2 실패: 해석할 수 없는 enum 값이 `COMMON_BAD_REQUEST`(global 계약) → 테스트 기대값을 global 계약에 맞춤 → 13건 통과 |
| 2026-11-29 | `./gradlew :app:test --tests "*LogoutAllApiIntegrationTest"` (단계 G, RED) | 4건 중 2 실패(404) | 구현 뒤 4건 통과 |
| 2026-11-29 | `./gradlew :app:test --tests "*MemberOpenApiIntegrationTest"` (MB-T099, 구현 뒤 작성) | 3건 통과 | 변이(OpenAPI 보정에서 관리자 컨트롤러 제외) 뒤 1 실패 확인 → 되돌림 |
| 2026-11-29 17:49 | `./gradlew :modules:global:test :modules:member:test :app:test --rerun --continue` (S5 전 전체 재실행) | 성공(exit 0). global 55, member 450, app 194 통과 | 실패·건너뜀 0 |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*MemberAdminPropertiesTest" --tests "*AdminMemberChangeServiceTest"` (S6 수용 지적의 회귀 테스트, 수정 전 RED) | 18건 중 2 실패 | `500us` 설정이 기동됨(0ms=무기한 대기), Redis 뒤 reload. 수정 뒤 같은 테스트 + `*LoginCompletionServiceTest`·`*AdminMemberLockPersistenceTest` 통과(3·15·30·8건) |
| 2026-11-29 18:09 | `./gradlew :modules:global:test :modules:member:test :app:test --rerun --continue` (S6 반영 뒤 S5) | 성공(exit 0). global 55, member 451, app 194 통과 | 실패·건너뜀 0 |

| 2026-11-29 | `./gradlew :modules:member:test --tests "*PreviousSessionRevokerTest"` (#43 S3, 빈 골격 상태 RED) | 13건 중 9 실패 | 폐기 없음·WARN 없음·toString 토큰 노출(기대한 실패). 부정 테스트 4건은 골격에서도 통과. 구현 뒤 13건 통과 |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*LoginCompletionServiceTest"` (#43 MB-T102 RED, 시그니처만 바꾼 상태) | 1 실패 | 성공 경로에서 이전 세션 미폐기(기대한 실패). 구현 뒤 `*LoginCompletionServiceTest`·`*PreviousSessionRevokerTest` 통과 |
| 2026-11-29 | `./gradlew :app:test --tests "*PreviousSessionRevokeIntegrationTest" --tests "*GoogleOAuthLoginIntegrationTest.googleReLogin*"` (#43 컨트롤러 연결 전 RED) | 7건 중 6 실패 | 이전 Access 200·이전 세션 키 남음(기대한 실패). 연결 뒤 같은 클래스 + `*GoogleOAuthLoginIntegrationTest`·`*OpenApi*` 통과(6·29·12건) |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*LoginCompletionAdminRacePersistenceTest"` (#43 보완 조건 1, 구현 뒤 작성) | 성공(7건) | 변경 검사: 폐기를 잠금 트랜잭션 안으로 옮기면 이 테스트와 `LoginCompletionServiceTest` 2건이 실패(40건 중 3), 원복 뒤 통과 |
| 2026-11-29 | `./gradlew :modules:member:test --tests "*RedisLoginSessionRotationTest"` (#43 보완 조건 3, 기존 MB-T041 단언 추가) | 성공(18건) | MEMBER_MISMATCH 때 Refresh 키·색인 유지 |
| 2026-11-29 | `./gradlew :modules:global:test :modules:member:test :app:test` (#43 증분) | 성공(exit 0). global 55, member 468, app 201 통과 | 실패·건너뜀 0. 실제 브라우저 응답 도착 순서는 미검증(MB-D041 ⑥) |

| 2026-11-29 | `./gradlew :modules:global:test :modules:member:test :app:test --rerun --continue` (#43 S6 반영·생성자 주입 뒤, S7 뒤 최종 S5) | 성공(exit 0). global 55, member 468, app 202 통과 | 실패·건너뜀 0. app +1은 OTP 오류 통합 테스트(구현 뒤 작성) |
| 2026-11-29 | `./gradlew :app:build` (#43 Commit 전) | 성공(exit 0) | WAR 2개 생성 |

| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*MemberLimitPropertiesTest" --tests "*MemberOAuthPropertiesTest"` (#46 S3, 구현 전 RED) | 24건 중 7 실패 | 기대한 이유: `login-failure`·`otp-issue` 부분 설정이 0·null로 바인딩, 범위 밖 횟수·1ms 미만 기간·범위 밖 포트에서 기동 성공. 통과 2건(전체 생략·전체 정상값)은 기존 동작 확인 |
| 2026-11-29 | 같은 명령 (#46 구현 뒤) | 성공(exit 0), 24건 통과 | MB-T106~MB-T109 |
| 2026-11-29 | `.\gradlew.bat :modules:member:test` (#46 증분) | 성공(exit 0), member 477건 통과 | 실패·건너뜀 0 |
| 2026-11-29 | 임시 `TmpIndexExplainProbeTest`(#46 인덱스 측정, 실행 뒤 파일 삭제) | 실행됨(exit 0) | Testcontainers PostgreSQL 17.12, collation `en_US.utf8`, 1,000·10,000·50,000행(LOCAL 80%·GOOGLE 20%·만료 PENDING 4%). 실제 Repository 호출의 실행 SQL을 auto_explain(log_analyze·log_buffers·log_triggers)으로 수집, 데이터·인덱스 생성 뒤 ANALYZE, `enable_seqscan` 미변경, 후보 인덱스는 하나씩 만들고 지움. 결과 요약은 [module.md](module.md) 2장. 측정 시점에는 인덱스를 추가하지 않음(별도 승인 뒤 MB-D043) |
| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*ExpiredPendingCleanupPersistenceTest.oauthAccountsHaveAMemberIdIndex*"` (#46 MB-T110, 마이그레이션 전 RED) | 1건 실패 | 기대한 이유: `ix_member_oauth_accounts_member_id` 없음 |
| 2026-11-29 | `.\gradlew.bat :modules:member:test --tests "*ExpiredPendingCleanupPersistenceTest"` (#46 `V20261129_2` 추가 뒤) | 성공(exit 0) | MB-T110과 기존 정리 배치·동시성 테스트 |
| 2026-11-29 23:07 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test --rerun --continue` (#46 S5) | 성공(exit 0). global 55, member 478, app 202 통과 | 실패·건너뜀 0. member +10은 MB-T106~MB-T110 |
| 2026-11-29 | MB-T110 미도입 단언 변이 확인(#46 S6 수용: 인덱스 이름 대신 정의의 `_pattern_ops` 검사): 임시 마이그레이션으로 `members (username varchar_pattern_ops)` 추가 뒤 실행 → 삭제 | 기대대로 1건 실패, 임시 파일 삭제 | 이름에 pattern이 없는 인덱스도 잡음 |
| 2026-11-29 23:13 | `.\gradlew.bat :modules:member:test --rerun` (#46 S6 반영 뒤 S5) | 성공(exit 0). member 478 통과 | 실패·건너뜀 0 |
| 2026-11-29 23:29 | `.\gradlew.bat :app:build` (#46 Commit 전) | 성공(exit 0) | WAR 2개 생성 |
| 2026-11-29 | 임시 `TmpIndexExplainProbeTest` 보완 측정(#46 ⑤ 조건, 실행 뒤 파일 삭제) | 실행됨(exit 0) | 재현 정보: 이미지 `postgres:17-alpine`(PostgreSQL 17.12, collation `en_US.utf8`), Flyway 적용 스키마에서 `ix_member_oauth_accounts_member_id`를 지운 상태를 기준, Hikari 풀 1개. 규모마다 `DELETE`·`VACUUM FULL` 뒤 `members`를 `generate_series(1, N)`으로 생성(N=1,000·10,000·50,000; `g % 5 = 0`은 GOOGLE·username·password_hash NULL, 나머지 LOCAL; username `substr(md5('u'||g),1,12)`, email `substr(md5('e'||g),1,14)||'@example.com'`; `g % 50`이 0·1이면 PENDING·생성 2일 전, 나머지 ACTIVE), GOOGLE 회원마다 연결 행 1개(`sub-<id>`). 후보 인덱스(username·email `varchar_pattern_ops`, `member_oauth_accounts(member_id)`)를 하나씩 만들고 `pg_relation_size` 기록, 두 테이블 ANALYZE 뒤 auto_explain(log_min_duration 0, log_analyze·log_buffers·log_triggers·log_timing)으로 같은 쿼리 묶음을 3회 실행해 중앙값을 냄. 쿼리: `AdminMemberQueryRepositoryAdapter.search`(필터 없음 page 0·100, username·email 접두 2자·6자, 자동 COUNT), `OAuthAccountJpaRepository.updateEmail`·`deleteLink`, `ExpiredPendingMemberStoreAdapter.deleteExpiredGoogle`·`deleteExpiredLocal`(500건, 롤백). `enable_seqscan` 미변경. 결과 요약은 [module.md](module.md) 2장. 결론은 첫 측정과 같음(MB-D043) |

| 2026-11-30 | `.\gradlew.bat :modules:member:test --tests "*WithdrawalPersistenceTest" --tests "*MemberQueryServiceTest"` (#49 S3, 골격 상태 RED) | 영속성 5건 실패, 공개 상태 매핑은 컴파일 실패 | 기대한 이유: 어댑터 구현 전, `switch`가 WITHDRAWN을 다루지 않음(의도한 컴파일 안전장치) |
| 2026-11-30 | 같은 명령 (#49 V20261130_1·어댑터 구현 뒤) | 성공 | MB-T111·MB-T112 |
| 2026-11-30 | `--tests "*WithdrawalMigrationTest"` (#49 MB-T113, 구현 뒤 작성) | 성공. 변이(마이그레이션에 `UPDATE … WHERE email LIKE '%@withdrawn.invalid'` 추가)에서 실패 확인 뒤 원복 | 기존 행 불변 |
| 2026-11-30 | `--tests "*RedisMemberAuthStateRevokerTest"` (#49 MB-T114) | RED 2건(WITHDRAW 없음, 정지·전체 로그아웃이 탈퇴 OTP 유지) → GREEN 12건. 자료형 검사 테스트는 변이(검사 제거)에서 실패 확인 뒤 원복 | |
| 2026-11-30 | `--tests "*RedisWithdrawalOtpStoreTest"` (#49 MB-T115) | RED 10건(구현 전) → GREEN 10건 | 로그인 OTP와 간격·발급 수·24시간 실패 공유 |
| 2026-11-30 | `--tests "*MemberProfileServiceTest" --tests "*RefreshServiceTest" --tests "*PasswordChangeServiceTest"` (#49 MB-T116) | RED 3건(WITHDRAWN 통과) → GREEN | 기존 경로 결함 수정 |
| 2026-11-30 | `--tests "*WithdrawalServiceTest"` (#49 MB-T117~MB-T120) | RED 17건(구현 전) → GREEN 17건 | |
| 2026-11-30 | `--tests "*SmtpWithdrawalOtpMailSenderTest"` (#49 MB-T120, Mailpit) | RED 2건 → GREEN 2건 | |
| 2026-11-30 | `.\gradlew.bat :app:test --tests "*WithdrawalApiIntegrationTest"` (#49 MB-T121·MB-T122) | RED 8건(404, 경로 없음; 인증·CSRF 1건은 보안 체인으로 통과) → GREEN 9건 | |
| 2026-11-30 | `--tests "*GoogleOAuthLoginIntegrationTest"` (#49 MB-T123, 구현 뒤 작성) | 성공 32건. 변이(검증 Lua의 sid 비교 제거)에서 세션 묶음 테스트 실패 확인 뒤 원복 | |
| 2026-11-30 | `--tests "*WithdrawalConcurrencyPersistenceTest"` (#49 MB-T124, 구현 뒤 작성) | 성공 4건. 변이: 잠금 순서를 회원 행 → 연결 행으로 바꾸면 `deadlock detected`, advisory lock을 빼면 동시 탈퇴·대기 테스트 실패. 확인 뒤 원복 | |
| 2026-11-30 | `--tests "*GoogleLoginServiceTest" --tests "*PasswordResetServiceTest" --tests "*ReservedEmailsTest"`, `:app:test --tests "*SignupApiIntegrationTest"` (#49 MB-T125) | RED 3건(가입 201, Google 통과, 재설정 토큰 발급) → GREEN | |
| 2026-11-30 | `--tests "*MemberOAuthPropertiesTest"` (#49 MB-T126) | RED 1건(포트 0 기동) → GREEN 8건 | |
| 2026-11-30 | `:app:test --tests "*MemberOpenApiIntegrationTest"` (#49 MB-T127, 구현 뒤 작성) | 성공 | |
| 2026-11-30 | 임시 `TmpActorIndexProbeTest`(#49 actor 인덱스 측정, 실행 뒤 파일 삭제) | 실행됨(exit 0) | 재현 정보: `postgres:17-alpine`(PostgreSQL 17.12, collation `en_US.utf8`), Hikari 풀 1개. 규모마다 `DELETE`·`VACUUM FULL` 뒤 회원을 BE-12 측정과 같은 식으로 생성(앞 5명은 ACTIVE ADMIN), GOOGLE 연결 행, 감사 이력은 회원 수만큼(행위자 ADMIN 5명 순환, 대상 ACTIVE USER). `ix_member_admin_actions_actor` 없음·있음 각각 `pg_relation_size` 기록, 세 테이블 ANALYZE 뒤 auto_explain(log_analyze·log_buffers·log_triggers)으로 `ExpiredPendingMemberStoreAdapter.deleteExpiredLocal`·`deleteExpiredGoogle`(500건, 롤백)을 3회 실행해 중앙값. 결과 요약은 [module.md](module.md) 2장. 측정 뒤 별도 승인으로 도입(MB-D047) |
| 2026-11-30 | `--tests "*ExpiredPendingCleanupPersistenceTest" --tests "*WithdrawalMigrationTest"` (#49 MB-T128) | RED 1건(인덱스 없음) → V20261130_2 뒤 성공 | |
| 2026-11-30 19:53 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test --rerun --continue` (#49 S5) | 성공(exit 0). global 55, member 530, app 216 통과 | 실패·건너뜀 0. member +52, app +14 |
| 2026-11-30 | `:app:test --tests "*WithdrawalApiIntegrationTest"` (#49 S6 수용: 관리자 상태 API의 WITHDRAWN 요청 409, 실제 PostgreSQL·Redis 동시 탈퇴, 구현 뒤 작성) | 성공 11건 | MB-T122·MB-T124 보강 |
| 2026-11-30 20:07 | `.\gradlew.bat :modules:global:test :modules:member:test :app:test --rerun --continue` (#49 S6 반영 뒤 S5) | 성공(exit 0). global 55, member 530, app 218 통과 | 실패·건너뜀 0 |
| 2026-11-30 | `.\gradlew.bat :app:build` (#49 Commit 전, 20:07 뒤 코드 변경 없음·문서만 변경) | 성공(exit 0) | WAR 2개 생성, `:app:test`는 UP-TO-DATE(20:07 결과 재사용) |
| 2026-12-01 | `.\gradlew.bat :modules:member:test --tests "*LogoutAllServiceTest" --tests "*WithdrawalServiceTest"` (#59 MB-T129~MB-T131 단위) | 컴파일 RED(시그니처 없음) → 검사 없는 시그니처로 RED 4건(불일치인데 예외 없음) → GREEN | `WithdrawalConcurrencyPersistenceTest` 호출부 2곳 시그니처만 맞춤 |
| 2026-12-01 | `.\gradlew.bat :app:test --tests "*LogoutAllApiIntegrationTest" --tests "*WithdrawalApiIntegrationTest" --tests "*GoogleOAuthLoginIntegrationTest"` (#59 MB-T129~MB-T132) | RED 6건(본문 무시로 불일치 204·400 아님) → Controller·DTO 뒤 RED 2건(`"expectedMemberId":"<id>"` 문자열이 Long으로 강제 변환돼 204, 실제 폐기·탈퇴 진행) → DTO `@JsonCreator` 엄격 정수 처리 뒤 GREEN | `@JsonFormat(lenient=FALSE)`는 문자열 강제 변환을 막지 못함(시도 뒤 제거). Content-Type·본문 없는 요청도 400 `COMMON_BAD_REQUEST` 확인 |
| 2026-12-01 | `:app:test --tests "*MemberOpenApiIntegrationTest"` (#59 MB-T132 Swagger, Spec 작성 뒤 작성) | 성공 5건 | RED를 거치지 않음 |
| 2026-12-01 | `.\gradlew.bat :modules:member:test :app:test` (#59, 증분·clean 없음) | 성공(exit 0). member 534, app 226 통과 | 실패·건너뜀 0. member +4, app +8 |
| 2026-12-01 19:29 | `.\gradlew.bat :modules:member:test :app:test` (#59 S6 반영 뒤 S5, 증분·clean 없음) | 성공(exit 0). member 534, app 227 통과 | 실패·건너뜀 0. S6 수용: 탈퇴·탈퇴 OTP의 401·403 순서와 본문 없는 요청 400 테스트 추가(구현 뒤 작성, RED 없음). 재실행 시 UP-TO-DATE 확인 |
| 2026-12-01 19:38 | `.\gradlew.bat :app:build` (#59 Commit 전, 19:29 뒤 코드 변경 없음·문서만 변경) | 성공(exit 0) | WAR 생성, `:app:test`는 UP-TO-DATE(19:29 결과 재사용) |
| 2026-12-02 | PR #61 CI(run 46629164332, 46678764046) `GoogleOAuthLoginIntegrationTest` 614행 실패, 227건 중 1건 | 로컬 재현 실패(같은 JVM 20회 통과) | CI 보고서·로그는 인증 필요(gh 없음, API 403)로 미확보 |
| 2026-12-02 | 임시 진단 테스트(실제 Redis, 커밋 안 함·삭제): 1ms TTL 키 생성 직후 `RedisSnapshot` 300회 | 첫 스냅숏에 키 포함 283회, 5ms 뒤 스냅숏과 다름 283회. 만료 대기 뒤 스냅숏은 0회·0회 | 원인: 이 클래스의 OTP 발급 간격 1ms 설정으로 생기는 `last-issued`(PX 1)가 스냅숏 시점에 따라 포함됨(시간 의존 테스트 결함, 제품 코드 무관) |
| 2026-12-02 | `:app:test --tests "*GoogleOAuthLoginIntegrationTest"` (#59 PR #61 수정: 스냅숏 전 1ms 간격 키 만료 대기, Assertion·비교 범위 유지) | 성공 33건 | 로컬에서는 실패를 재현하지 못해 실제 이음매의 RED는 CI 실패 2회와 진단 루프로 대신함 |
| 2026-12-02 00:46 | `.\gradlew.bat :app:build` (#59 PR #61 수정 Commit 전, clean 없음) | 성공(exit 0). app 227 통과 | 실패·오류 0 |
| 2026-12-06 15:48 | (broadcast BC-W12 #90, S3 RED) `./gradlew :modules:member:test --tests '*MemberStatusLockPersistenceTest'` | 실패(의도). 컴파일 오류: `MemberStatusLockApi`·`MemberStatusLockService` 없음 | |
| 2026-12-06 15:49 | 공개 계약·구현·전용 포트·어댑터 뒤 같은 명령 (GREEN) | 성공 6건(MB-T133~T135) | 처음 시도한 `MemberRepository` 메서드 추가는 기존 테스트 대역 5개 컴파일 오류로 되돌리고 전용 포트로 바꿈 |
| 2026-12-06 15:50 | 변이 확인(커밋 안 함, 원복 해시 일치): 성공 경로 `lock_timeout` 복원 제거 | 실패 1건 `restoresTheCallerLockTimeoutAfterASuccessfulLock`(expected 1234ms, was 300ms) | MB-T134 (1) 검출력 |
| 2026-12-06 16:1x | `./gradlew :modules:member:test :modules:broadcast:test` (증분) | 성공(exit 0). member 540 통과, 실패·오류·건너뜀 0 | app 관련 통합은 broadcast regression-log |
| 2026-12-06 18:2x | (S6 Q2 조건) `MemberStatusLockPersistenceTest`에 실제 55P03 원인 체인·가장 깊은 원인 검증 추가 뒤 같은 클래스 | 성공 6건. 체인 `CannotAcquireLockException` → `org.hibernate.exception.LockTimeoutException` → `org.postgresql.util.PSQLException`(55P03), `NestedExceptionUtils.getMostSpecificCause`가 SQLException | 40P01·40001 실제 재현은 하지 않음(바이트코드로 같은 Spring 예외 확인, broadcast 단위 테스트로 전파 검증) |
| 2026-12-06 18:51~18:57 | (S5) `./gradlew :modules:member:test …`(broadcast regression-log 같은 시각 행) | 성공(exit 0). member 540 통과, 실패·오류·건너뜀 0 | |
| 2026-12-06 19:38~19:44 | (broadcast #90 ⑤, main #89 병합 뒤) `./gradlew :modules:member:test …`(broadcast regression-log 같은 시각 행) | 성공(exit 0). member 540 통과, 실패·오류·건너뜀 0 | 19:33 첫 실행에서도 member 540 통과(broadcast 테스트 컴파일 실패로 전체 exit 1) |
| 2026-12-06 20:30~20:39 | (broadcast #90 CodeRabbit 1차 R2) `MemberStatusLockPersistenceTest` 제한 시간 실행 반영 뒤 단독 실행·변이 확인·S5(broadcast regression-log 같은 시각 행) | 성공(exit 0). 단독 6건, S5 member 540 통과. 변이(`lock_timeout` 설정 제거)는 10.6s 시간 제한 실패로 확인 뒤 원복 | |
| 2026-12-06 21:01~21:08 | (broadcast #90, main #93 병합 뒤) `./gradlew :modules:member:test …`(broadcast regression-log 같은 시각 행) | 성공(exit 0). member 540 통과, 실패·오류·건너뜀 0 | |
| 2026-12-13 20:0x | (#140 MB-W23 S3 RED) 판정기 골격(파싱 없음·항상 직전 홉)에서 `./gradlew :modules:member:test --tests "*ClientAddressTest" --tests "*MemberClientIpPropertiesTest" --tests "*ClientIpResolverTest" --tests "*OAuthRateLimitFilterTest" --tests "*RedisRequestRateLimiterTest"` | 실패(의도한 RED): 새 테스트 전부가 기능 없음 때문에 실패(파싱 빈 결과·판정 불일치) | 컴파일 오류(컨트롤러 필드 줄바꿈) 1회는 수정 뒤 재실행 |
| 2026-12-13 20:1x | (#140 GREEN) 같은 명령 | 성공(exit 0). ClientAddressTest 42·ClientIpResolverTest 16·MemberClientIpPropertiesTest 27·OAuthRateLimitFilterTest 4·RedisRequestRateLimiterTest 10, 실패 0 | MB-T136~T141 단위 몫. 환경변수 바인딩(`MEMBER_CLIENTIP_TRUSTEDPROXIES`)·mapped CIDR 접두사 변환·10번째 경계 포함 |
| 2026-12-13 20:1x | (#140) `./gradlew :app:test --tests "*ClientIpTrustedProxyIntegrationTest" --tests "*RequestHeaderLimitIntegrationTest" --tests "*LoginApiIntegrationTest" --tests "*RefreshLogoutApiIntegrationTest"` | 성공(exit 0). 5·3·20·21건, 실패 0 | MB-T142(실제 상한 Boot 기본 8KB, 넘으면 400·카운터 변화 없음), MB-T143(7개 API 범위·Google 시작·콜백), MB-T028 기본 빈 목록. 구현 뒤 작성이라 변이로 검출력 확인: 판정기가 항상 직전 홉을 반환하게 바꾸면 MB-T143 신뢰 경로 3건 실패(원복 확인) |
| 2026-12-13 20:1x | (#140) `./gradlew :modules:member:test` | 성공(exit 0). member 628건, 실패·오류 0 | 증분 |
| 2026-12-13 20:2x~21:0x | (#140 실측) 실기기 호스트 Caddy 방식에서 Spring(신뢰 대역 `127.0.0.1/32,::1/128`, 환경변수) 경유 요청 제한 키 확인 | 성공. 결과는 streaming regression-log 같은 시각 행(ST-T058~T060) | Spring 기동 로그에 적용 목록 INFO `[127.0.0.1/32, ::1/128]` |
| 2026-12-13 21:0x | (#140 S5, 문서 반영 뒤) `./gradlew :modules:member:test :app:test --tests "*ClientIpTrustedProxyIntegrationTest" --tests "*RequestHeaderLimitIntegrationTest" --tests "*LoginApiIntegrationTest" --tests "*RefreshLogoutApiIntegrationTest" --tests "*GoogleOAuthLoginIntegrationTest" --tests "*SignupApiIntegrationTest" --tests "*PasswordResetApiIntegrationTest"`, 스크립트 `bash -n`, `git diff --check origin/main`, diff의 LAN IP·비밀값·사설 대역 grep | 성공(exit 0). member 628·app 104건 실패·오류·건너뜀 0. `bash -n` 2개 통과, 공백 오류 없음, LAN IP·비밀값·사설 대역 0건 | 증분 |
| 2026-12-13 21:1x | (#140 S6 반영: README 4장 표 행, `IpLiterals.ipv4OfMapped` 추출, 필드 `clientIpResolver`) `./gradlew :modules:member:test :app:test --tests "*ClientIpTrustedProxyIntegrationTest" --tests "*LoginApiIntegrationTest" --tests "*GoogleOAuthLoginIntegrationTest"` | 성공(exit 0). member 628·app 58건 실패 0 | 동작 변경 없는 정리 |
| 2026-12-13 21:15~21:25 | (#140 S5 재검증, 커밋 직전) `./gradlew :app:build`, `bash -n` 2개, `git diff --check`, diff의 LAN IP·비밀값·사설 대역·개인 키 grep | 성공(exit 0, 9분 7초). app 58클래스 686건·member 62클래스 628건 실패·오류·건너뜀 0. 나머지 검사 통과·노출 0건 | |
| 2026-12-13 22:1x~22:3x | (#140 CodeRabbit S8 R1·R6·S6 P1) `./gradlew :modules:member:test --tests "*ClientIpResolverTest" :app:test --tests "*ClientIpTrustedProxyIntegrationTest"`, R6 변이(OTP 재발송 `acquire` 주석 처리 → 실행 → 원복) | 성공(exit 0). ResolverTest 16·TrustedProxy 5건 실패 0. 변이 실행은 exit 1, 두 테스트 `expected "2" but was "1"`. 원복 뒤 SHA-256 일치 | R6 단언의 결함 검출 확인. 변이는 작업 트리에만, 커밋 안 함 |
| 2026-12-13 22:28~22:4x | (#140 S8·S6 반영 뒤 S5, 커밋 직전) `./gradlew :app:build`, `./gradlew :modules:member:test`, `bash -n` 2개, `git diff --check`, diff의 LAN IP·비밀값·개인 키 grep | 성공(exit 0, :app:build 8분 40초). app 58클래스 686건·member 62클래스 628건 실패·오류·건너뜀 0. 나머지 검사 통과·노출 0건 | `:app:build`는 member 테스트를 다시 돌리지 않아 member는 따로 실행 |
| 2026-12-16 19:13~19:15 | (chat #180, MB-T144) `./gradlew :modules:member:test --tests '*ClientIpResolverTest'`, 구현 뒤 `--tests '*member.in.*'` | RED: 18건 중 2건 실패(공개 계약이 아직 값을 내지 않음). 구현 뒤 성공(exit 0) | — |
| 2026-12-16 19:29~19:38 | (chat #180, MB-T144) `./gradlew :modules:member:test`와 app `*ClientIpTrustedProxy*`·`*RequestHeaderLimit*`·`*Boundary*`(chat과 함께 실행) | 성공(exit 0). member 630건 통과, 실패·건너뜀 0 | 전체 명령과 app 건수는 [chat regression-log](../chat/regression-log.md) 같은 시각 행 |
- 미실행: 로컬 전체 `./gradlew clean build`(빌드 정책상 실행하지 않음).
