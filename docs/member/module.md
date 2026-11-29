# member — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

- 계층 패키지(`in`·`app`·`domain`·`out`)를 쓴다([backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)). `app`은 포트(`MemberRepository`)로만 `out`을 쓴다.
- 회원가입(MB-W01~W04)은 2장 As-Is와 같다.
- Google 로그인(MB-W11, Issue #21): OAuth 전용 보안 체인에서 Google OIDC(Code+PKCE)를 1차 인증으로만 처리하고 기존 이메일 OTP·로그인 완료로 잇는다. 정책은 [MB-D023](decisions.md#1-확정-결정)~[MB-D025](decisions.md#1-확정-결정). 구현은 2장 "Google 로그인".
- Refresh·로그아웃(MB-W09~W10, Issue #17): Refresh 쿠키 → 해시 조회 → 재사용 탐지 → 회원 재확인 → 같은 sid로 Rotation, 로그아웃은 Access sid·Refresh 해시로 찾은 세션 폐기. 정책은 [MB-D020](decisions.md#1-확정-결정)~[MB-D022](decisions.md#1-확정-결정). 구현은 2장 "Refresh·로그아웃".
- 로그인·OTP·토큰(MB-W05~W08, Issue #13): 1차 인증 → OTP Challenge·이메일 OTP → 로그인 세션·토큰 쿠키 발급. 정책은 [MB-D011](decisions.md#1-확정-결정)~[MB-D019](decisions.md#1-확정-결정), CSRF는 [G-D014](../policy.md#3-공통-결정-이력). 클래스·Redis 키·설정 설계는 구현 계획에서 정하고 구현 뒤 2장 As-Is에 적는다.
- `LoginSessionVerifier`(global 포트, G-D006·G-D007)는 member가 Redis 로그인 세션으로 구현한다.
- 비밀번호 변경·재설정과 회원별 세션 색인(MB-W17, Issue #36): 정책은 [MB-D032](decisions.md#1-확정-결정)~[MB-D035](decisions.md#1-확정-결정). 변경·재설정은 트랜잭션 안에서 조건부 해시 UPDATE → Redis 자격 Lua 1회 → 커밋/롤백, LOCAL 로그인 완료는 회원 행 배타 잠금 + 자격 지문 비교 뒤 세션 저장. 이 두 경로는 아래 "로그인·OTP"의 "트랜잭션은 두지 않는다" 원칙의 예외다(Redis 호출 동안 DB 연결을 잡음). 재설정 메일은 member 전용 실행기에서 보낸다. 구현은 2장 "비밀번호 변경·재설정 (BE-09)".
- 관리자 회원 관리·모든 기기 로그아웃(MB-W18, Issue #39): 정책은 [MB-D036](decisions.md#1-확정-결정)~[MB-D040](decisions.md#1-확정-결정), 경로 인가는 [G-D017](../policy.md#3-공통-결정-이력).
  - 관리 변경 잠금 순서: `SET LOCAL lock_timeout` → `pg_advisory_xact_lock(고정 키)` → 요청 관리자·대상 회원 행 id 오름차순 `FOR UPDATE` → 검사 → 회원 UPDATE·감사 이력 INSERT·flush → Redis Lua 1회 → 커밋/롤백. 고정 키는 member가 소유하는 상수 하나이고(값은 2장 "관리자 회원 관리") 다른 기능은 쓰지 않는다. 로그인 완료·비밀번호 변경·재설정은 회원 행 하나만 잠그고 advisory lock을 잡지 않는다. GOOGLE 활성화·이메일 갱신은 기존 OAuth 연결 행 → 회원 행 순서를 유지한다. 순서를 맞춰도 시스템 전체의 교착이 없다고 보장하지 않으므로 교착 감지(`40P01`)도 처리한다.
  - Redis: 정지·역할 변경·해제·모든 기기 로그아웃의 정리 범위(MB-D038·D039)는 MB-D035 ⑤의 Lua 작성 원칙(쓰기 전 확인, 폐기·삭제 먼저)을 따른다. `member_auth_revoke.lua` 하나가 네 범위를 처리한다(`credential_change.lua`는 바꾸지 않음, 2장).
  - 감사 이력 테이블 `member_admin_actions`는 Flyway `V20261129_1`로 더했다(5장). `ADMIN` 역할은 `members.role`에 CHECK가 없어 스키마 변경이 없다. API는 6장.
- 재로그인 이전 세션 폐기(MB-W19, Issue #43): 정책은 [MB-D041](decisions.md#1-확정-결정). OTP 확인 → 로그인 완료(잠금 트랜잭션 커밋) → 요청의 Access 주체·Refresh 쿠키로 찾은 이전 sid를 소유 회원 확인 뒤 best-effort 폐기(새 sid 제외, sid별 독립, 실패는 WARN) → 쿠키·CSRF 갱신. 구현은 2장 "재로그인 이전 세션 폐기 (BE-11)".
- 비밀번호 재해시: `Pbkdf2PasswordHasher.needsRehash()`가 반복 횟수·키 ID 변경을 판정한다. 실제 재해시는 로그인 성공 시점(BE-03)에 한다([MB-D006](decisions.md#1-확정-결정)).
- OpenAPI cookie 보안 스킴(`__Host-yhs_at`, [MB-D013](decisions.md#1-확정-결정))은 MB-W05에서 정의한다([docs/global/module.md](../global/module.md) 1장).

## 2. As-Is

2026-11-29, 브랜치 `feature/39-member-admin-status-role` 기준(회원가입은 #10, 로그인·OTP·토큰은 #13, Refresh·로그아웃은 #17, Google 로그인은 #21, 비밀번호 변경·재설정·세션 색인은 #36, 관리자 회원 관리·모든 기기 로그아웃은 #39).

- 빌드: [modules/member/build.gradle.kts](../../backend/modules/member/build.gradle.kts) — global, springdoc(Spec 어노테이션), `spring-boot-starter-data-redis`, `spring-boot-starter-mail`, `spring-boot-starter-security-oauth2-client`(Google OIDC). 테스트: data-jpa-test, data-redis-test, Testcontainers PostgreSQL·Redis(GenericContainer)·Mailpit·JUnit, Flyway, PostgreSQL 드라이버.
- 패키지와 클래스

| 패키지 | 클래스 | 내용 |
| --- | --- | --- |
| `domain` | `Member`, `AccountType`, `AccountStatus`, `MemberRole`(USER·ADMIN, MB-D036), `OAuthAccount`, `MemberAdminAction`·`AdminActionType`(감사 이력, 추가만, MB-D037) | `Member.registerLocal()`은 LOCAL·PENDING·이메일 미확인·USER, `registerGoogle()`은 GOOGLE·PENDING·이메일 미확인·USER(username·비밀번호 없음)로 만든다([MB-D003](decisions.md#1-확정-결정), [MB-D025](decisions.md#1-확정-결정)). `OAuthAccount`는 `member_oauth_accounts` 연결 행 |
| `app` | `SignupService`, `SignupCommand`, `SignupResult`, `MemberRepository`(포트), `MemberErrorCode` | 사전 중복 검사 → 유출 비밀번호 검사 → 비밀번호 해시 → 저장. HIBP 호출과 해시는 트랜잭션 밖. 중복은 409(`MEMBER_USERNAME_DUPLICATE`·`MEMBER_EMAIL_DUPLICATE`), 유출은 400 `MEMBER_PASSWORD_BREACHED`, 확인 불가는 503 `MEMBER_PASSWORD_CHECK_UNAVAILABLE`([MB-D010](decisions.md#1-확정-결정)) |
| `app.password` | `MemberPasswordProperties`, `MemberPasswordConfig`, `PasswordHasher`(계약)·`Pbkdf2PasswordHasher`, `PasswordNormalization`(NFC 한 곳), `PasswordPolicy`, `PasswordViolation`, `BreachedPasswordChecker`(포트) | 해시·정책(길이·문맥 단어)·유출 검사 계약([MB-D004~D007](decisions.md#1-확정-결정), [MB-D010](decisions.md#1-확정-결정)) |
| `app.login` | `LoginService`, `LoginCompletionService`, `CompletedLogin`, `RefreshService`, `LogoutService`, `LogoutAllService`(모든 기기 로그아웃, MB-D039), `MemberLoginConfig` | 1차 인증, OTP 성공 뒤 상태 재확인·활성화·세션 발급(아래 "로그인·OTP"), Refresh·로그아웃(아래 "Refresh·로그아웃") |
| `app.otp` | `OtpService`, `LoginChallenge`, `OtpChallengeStarter`, `OtpCodes`, `MemberOtpProperties`, `OtpChallengeStore`(포트), `OtpMailSender`(포트), `MemberLookup`, `NewOtpChallenge`, `OtpChallengeSnapshot`, `OtpStoreResult`, `OtpResent` | OTP 발급·재발송·검증, 발송 실패 보상([MB-D015](decisions.md#1-확정-결정)·[MB-D016](decisions.md#1-확정-결정)) |
| `app.oauth` | `GoogleLoginService`, `GoogleIdentity`, `GoogleNickname`, `GoogleAccountRepository`(포트), `GoogleLinkConflictException`, `OAuthStateStore`(포트), `OAuthFailure`, `OAuthLoginException` | Google 1차 인증 뒤 GOOGLE 회원 확인·자동 가입·재생성과 OTP 시작(아래 "Google 로그인") |
| `app.limit` | `MemberLimitProperties`, `RequestRateLimiter`(포트), `LoginAttemptLimiter`(포트), `RateLimitScope` | 제한 수치·포트([MB-D017](decisions.md#1-확정-결정)·[MB-D018](decisions.md#1-확정-결정)·[MB-D027](decisions.md#1-확정-결정)) |
| `app.credential` | `PasswordChangeService`, `PasswordResetService`, `NewPasswordCheck`, `NewPasswordRejectedException`, `CredentialChangeStore`(포트), `PasswordChangeAttemptLimiter`(포트), `PasswordResetTokenStore`(포트), `PasswordResetMailSender`(포트), `PasswordResetDispatcher`(포트), `MemberPasswordResetProperties`, `MemberCredentialConfig` | 비밀번호 변경·재설정([MB-D033](decisions.md#1-확정-결정)~[MB-D035](decisions.md#1-확정-결정)). 아래 "비밀번호 변경·재설정 (BE-09)" |
| `app.session` | `LoginSessionStore`(포트: create·findRefresh·rotate·revoke), `MemberAuthStateRevoker`(포트: 회원 단위 정리 DISABLE·ENABLE·ROLE·LOGOUT_ALL, MB-D038·D039), `NewLoginSession`, `RefreshTokenRecord`, `RefreshRotation`, `RandomTokens`, `MemberAccessTokenRoles` | 세션·Refresh 저장·교체·폐기 계약, 256비트 난수·SHA-256, JWT `role` 허용 값 |
| `app.profile` | `MemberProfileService`, `MemberProfile`, `MemberQueryService`(공개 인터페이스 구현, package-private) | 내 정보 조회·닉네임 수정과 매 요청 상태 재확인([MB-D028](decisions.md#1-확정-결정)), 다른 모듈용 회원 조회 구현([MB-D029](decisions.md#1-확정-결정)) |
| `app.cleanup` | `PendingMemberCleanupService`, `ExpiredPendingMemberStore`(포트), `MemberCleanupProperties`, `MemberCleanupConfig`, `CleanupResult` | 만료 PENDING 정리 배치([MB-D030](decisions.md#1-확정-결정)) |
| `app.admin` | `AdminMemberChangeService`, `AdminMemberQueryService`, `AdminMemberChangeRepository`·`AdminMemberQueryRepository`(포트), `AdminMemberView`, `AdminMemberSearch`·`AdminMemberCriteria`·`AdminMemberPage`, `MemberAdminProperties`, `MemberAdminConfig` | 관리자 상태·역할 변경과 조회(MB-D036~D038). 아래 "관리자 회원 관리" |
| `app.api` | `MemberQueryApi`, `MemberSummary`, `MemberAccountStatus` | 다른 모듈이 참조할 수 있는 유일한 member 패키지([G-D015](../policy.md#3-공통-결정-이력)) |
| `app.password` | `DummyPasswordHash` | 없는 username·GOOGLE 로그인의 같은 비용 비교 |
| `out` | `MemberJpaRepository`(+ `JpaSpecificationExecutor`, 관리 변경용 `set_config`·advisory lock·조건부 상태·역할 UPDATE), `AdminMemberChangeRepositoryAdapter`, `AdminMemberQueryRepositoryAdapter`, `MemberAdminActionJpaRepository`, `MemberRepositoryAdapter`, `OAuthAccountJpaRepository`, `GoogleAccountRepositoryAdapter`(트랜잭션 직접, provider·sub UNIQUE 충돌만 동시 가입으로 변환), `HibpPwnedPasswordsClient`, `HibpProperties`, `HibpClientConfig` | HIBP: 아래 "유출 비밀번호 검사". 저장: `saveAndFlush`로 즉시 INSERT하고, `uk_members_username`·`ux_members_local_email` 위반만 409로 바꾼다. 그 밖의 제약 위반은 제약 이름·SQLState만 WARN으로 남기고 원인 없는 `IllegalStateException`(500)으로 던진다(DB 상세에 든 개인정보를 응답·로그에 싣지 않으려고). 로그인용 `findByUsername`·`findById`, 조건부 UPDATE 2개(재해시: 기존 해시 조건, 활성화: PENDING·`created_at > now-24h` 조건, 둘 다 짧은 트랜잭션 하나) |
| `out.redis` | `RedisLoginSessionStore`(+`LoginSessionVerifier` 구현), `RedisMemberAuthStateRevoker`, `RedisOtpChallengeStore`, `RedisOAuthStateStore`, `RedisLoginAttemptLimiter`, `RedisRequestRateLimiter`, `RedisCredentialChangeStore`, `RedisPasswordChangeAttemptLimiter`, `RedisPasswordResetTokenStore`, `RedisLuaScripts`, `RedisKeys` | 아래 "Redis 키·Lua". Redis 오류는 인증 흐름 503 `AUTH_SESSION_STORE_UNAVAILABLE`, 요청 제한 503 `COMMON_RATE_LIMIT_UNAVAILABLE` |
| `out.mail` | `SmtpOtpMailSender`, `SmtpPasswordResetMailSender`, `MemberOtpMailProperties`, `MemberMailConfig`, `OtpDeliveryException` | SMTP 발송(OTP는 동기, 재설정 링크는 실행기에서), 실패는 원인·주소·OTP·링크 없는 예외 |
| `in` | `ApiV1AdminMemberController`·`ApiV1AdminMemberSpec`(관리자 회원 API, `dto/AdminMemberResponse`·`AdminMemberPageResponse`·`AdminStatusChangeRequest`·`AdminRoleChangeRequest`), `ApiV1AuthController`, `ApiV1AuthSpec`, `ApiV1MemberController`·`ApiV1MemberSpec`(내 정보·비밀번호 변경·모든 기기 로그아웃, `dto/MemberProfileResponse`·`NicknameUpdateRequest`·`PasswordChangeRequest`), `dto/PasswordResetRequest`·`PasswordResetConfirmRequest`, `NewPasswordProblems`(새 비밀번호 정책 위반 → 400 `errors[]`, 두 컨트롤러의 `@ExceptionHandler`), `AuthCookieWriter`, `MemberAuthCookies`(Refresh·Challenge 쿠키 이름·Refresh Path), `ClientIp`, `dto/SignupRequest`·`SignupResponse`·`LoginRequest`·`OtpVerifyRequest`·`OtpRequiredResponse`·`LoginSuccessResponse`, `ValidSignupPassword`, `SignupPasswordValidator`, `MemberPublicEndpoints`, Google: `MemberOAuthSecurityConfig`, `MemberOAuthProperties`, `OAuthCookieAuthorizationRequestRepository`, `GoogleLoginSuccessHandler`, `GoogleLoginFailureHandler`, `OAuthRateLimitFilter`, `OAuthRedirects` | 가입·로그인·OTP·Refresh·로그아웃 API. IP 제한은 가입·로그인·OTP·Refresh에서 서비스보다 먼저 건다(로그아웃은 IP 제한 없음, MB-D022). 쿠키 발급·삭제는 `AuthCookieWriter` 한 곳(HttpOnly·Secure·Strict·Domain 없음, Max-Age = 만료까지 남은 초 올림). 공개 경로(Access 인증 없이 호출, 모두 CSRF 필요): signup·login·otp/verify·otp/resend·refresh·logout·password-reset·password-reset/confirm |

- 비밀번호 해시 포맷: `pbkdf2-sha256$v1$nfc$i=<반복 횟수>$k=<키 ID>$<Salt Base64>$<해시 Base64>`. Salt 16바이트(SecureRandom), PBKDF2 출력 256비트, 최종 HMAC-SHA256(pepper) 256비트, Base64는 패딩 없음. 검증은 `MessageDigest.isEqual`(일정 시간). 포맷 오류·키 ID 불일치는 불일치로 처리한다.
- 비밀번호 정책([MB-D026](decisions.md#1-확정-결정)): NFC 뒤 code point 10~30자(가입 검증기에서만 검사하고 로그인은 길이를 보지 않아 이전 15~64자 비밀번호도 로그인 가능). 문맥 단어 판정은 "소문자 → 글자·숫자만 → 끝 숫자 제거"한 핵심어가 username·서비스 이름(`yhslivestreaming`·`yhslive`·`livestreaming`·`yhs`)의 핵심어와 같으면(뒤집은 경우 포함) 거부한다. 끝 숫자는 code point 단위로 뗀다. 또 글자·숫자만 남긴 값(끝 숫자를 떼기 전)이 username과 같거나 뒤집어 같으면 거부한다(숫자·밑줄만인 username 대비). 대소문자는 구분하지 않는다.
- 설정: `member.password.pepper-key`·`pepper-key-id`(환경변수 `MEMBER_PASSWORD_PEPPER_KEY`·`_KEY_ID`, 기본값 없음), `iterations`(기본 600,000), `member.password.hibp.base-url`·`connect-timeout`·`read-timeout`(기본값은 `HibpProperties`, 정책 수치는 MB-D010). 키가 없거나 Base64가 아니거나 256비트가 아니면 기동에 실패한다.
- 입력 정규화: username은 ASCII(`[A-Za-z0-9_]`)일 때만 소문자로 바꾼다(비ASCII가 소문자 변환으로 ASCII가 되는 우회 방지). 닉네임은 앞뒤 공백을 떼고 code point 2~20자, Unicode Cc·Cf(제어·서식 문자) 금지. 이메일은 앞뒤 공백 제거·소문자.
- 로그: `logging.level.org.hibernate.orm.jdbc.error: OFF`(app `application.yml`). Hibernate 7이 SQL 오류 상세(`Key (email)=(...)`)를 남기는 카테고리다. 예외는 그대로 전파된다.
- 비밀번호 원문 보호: `SignupRequest`·`SignupCommand`·`MemberPasswordProperties`의 `toString()`은 비밀번호·키를 가린다. 오류 응답은 필드와 고정 문구만 내보낸다.
- 테스트: 단위(인프라 없음, HIBP는 JDK `HttpServer` 스텁, 로그인·OTP 서비스는 대역), 영속성(Testcontainers PostgreSQL + Flyway, `@DataJpaTest`), Redis 어댑터(Testcontainers Redis 싱글턴 + `@DataRedisTest`), SMTP 어댑터(Testcontainers Mailpit, 연결 거부·응답 없는 소켓), app 통합(`SignupApiIntegrationTest`, `SignupOpenApiIntegrationTest`, `LoginApiIntegrationTest`, `RedisUnavailableIntegrationTest`, `AuthStoreFailureIntegrationTest`, `AuthOpenApiIntegrationTest`. CSRF는 실제 발급 토큰(`testsupport.RealCsrf`)을 쓴다. HIBP는 `StubBreachedPasswordChecker`, 메일은 `CapturingOtpMailSender` 대역). 실제 HIBP·Gmail은 부르지 않는다. 건수는 [test-spec.md](test-spec.md) 2장.

### 로그인·OTP (BE-03)

- 결정: [MB-D011](decisions.md#1-확정-결정)~[MB-D019](decisions.md#1-확정-결정), CSRF [G-D014](../policy.md#3-공통-결정-이력). 트랜잭션은 두지 않는다(해시·Redis·메일 동안 DB 연결을 잡지 않음). DB 쓰기는 조건부 UPDATE 2개뿐이다. 예외: LOCAL·GOOGLE 로그인 완료의 세션 저장 단계와 비밀번호 변경·재설정은 회원 행 잠금 트랜잭션 안에서 Redis를 부른다([MB-D035](decisions.md#1-확정-결정), [MB-D040](decisions.md#1-확정-결정), 아래 "비밀번호 변경·재설정 (BE-09)"·"관리자 회원 관리·모든 기기 로그아웃 (BE-10)").
- 1차 인증(`LoginService`): 차단 확인(차단 중이면 비밀번호 검증 없음) → username 조회(LOCAL·해시 있음만) → 비밀번호 비교(없으면 `DummyPasswordHash`) → 불일치·PENDING 만료면 실패 기록(10번째부터 429) → DISABLED 403(초기화·OTP 없음) → 실패 카운터 초기화(그 사이 차단이 생겼으면 429) → 재해시 → OTP 시작.
- 재해시(MB-D006 세부): 비밀번호 원문은 1차 인증 요청 안에만 있으므로 1차 인증 성공(일치 + 로그인 가능 상태 확인) 뒤에 한다. `needsRehash`일 때 트랜잭션 밖에서 해시하고 기존 해시를 조건으로 UPDATE한다. 실패하면 기존 해시를 두고 로그인을 계속하며 회원 ID·예외 종류만 WARN으로 남긴다.
- OTP(`OtpService`): 4자리, HMAC(`challengeId:version:code`, OTP 키)만 저장. 새 로그인은 `otp_issue.lua`(60초·시간당 5·24시간 20·실패 합산 10 검사 → 카운터 증가 → 이전 Challenge 삭제 → 새 Challenge·포인터). 재발송은 현재 version을 읽어 version+1 HMAC을 만들고 `otp_resend.lua`가 같은 version일 때만 반영한다(최근에 보냈거나 보내려 한 4자리 지문 최대 2개(`sentDigest`·`prevSentDigest`)와 같은 숫자는 다시 뽑음. 지문은 version에 묶이지 않은 HMAC(`challengeId:code`)이고 검증에는 쓰지 않으며, 실패한 메일도 전달됐을 수 있어 지우지 않는다). 검증은 현재 version으로 HMAC을 만들어 `otp_verify.lua`가 같은 version일 때만 비교한다(다르면 실패로 세지 않고 401 `AUTH_OTP_EXPIRED` "새 인증 번호 발송" 안내).
- 발송 성공 확인: 새로 저장한 OTP는 `confirmed=0`이라 검증할 수 없고, SMTP 발송이 성공한 뒤 `otp_confirm_delivered.lua`가 같은 version일 때만 `confirmed=1`로 바꾼다. 확인 반영이 안 되면(version 변경) 503, Redis 장애면 503이며 그 OTP는 끝까지 쓸 수 없다. 그래서 SMTP 타임아웃(실제로는 전달됐을 수 있음)과 보상 실패가 겹쳐도 발송 결과를 모르는 OTP로 로그인할 수 없다.
- 메일 발송 실패: 저장 뒤 동기 발송이 실패하면 `otp_delivery_failed.lua`가 같은 version일 때만 보상한다(로그인: Challenge·포인터 삭제, 재발송: 그 OTP 무효). 카운터·60초는 되돌리지 않는다. 보상이 저장소 장애로 실패해도 응답은 503 `MEMBER_OTP_DELIVERY_UNAVAILABLE`이다(남는 상태: 쿠키 없는 Challenge 또는 받지 못한 OTP, 둘 다 쓸 수 없음). 재발송 경합에서 진 요청의 `Retry-After`는 설정한 발급 간격이다.
- 로그인 완료(`LoginCompletionService`): Challenge 소비 뒤 회원 재조회(없음·PENDING 만료 401, DISABLED 403) → 잠금 밖에서 따로 커밋하는 단계: LOCAL은 자격 지문 확인(Challenge `credFp` = 현재 해시의 SHA-256, 다르거나 없으면 401) 뒤 PENDING이면 조건부 활성화(0행이면 재조회해 ACTIVE일 때만 계속). GOOGLE은 수신 주소가 없으면 401이고, PENDING이면 활성화와 이메일 갱신(1행이면 이 단계 끝, 0행이면 재조회해 ACTIVE일 때만 계속), ACTIVE이고 회원 이메일이 수신 주소와 다르면 이메일 갱신(0행이면 재조회해 DISABLED 403, 그 밖은 401)이며 쓰기는 OAuth 연결 행 → 회원 행 순서다 → LOCAL·GOOGLE 모두 `withLockedMember`(`SELECT … FOR UPDATE`)로 다시 읽어 재확인(LOCAL: LOCAL·ACTIVE·지문, GOOGLE: GOOGLE·ACTIVE·회원 이메일 = Challenge 수신 주소, 지문 비교 없음. 없음·PENDING 만료·조건 불일치 401, DISABLED 403, [MB-D040](decisions.md#1-확정-결정) ①) → Session ID·Refresh 생성 → 잠금 안에서 읽은 role로 Access 서명 → 새 sid를 보상 대상으로 기록 → `session_create.lua`(충돌이면 새 값으로 1회 더) → 커밋 → 이전 세션 폐기(MB-D041, 아래 "재로그인 이전 세션 폐기 (BE-11)") → 쿠키·CSRF 갱신. 잠금 트랜잭션이 예외로 끝나면 새 세션을 보상 폐기한다(MB-D040 ③, 세부는 아래 "관리자 회원 관리·모든 기기 로그아웃 (BE-10)"). Challenge 쿠키는 OTP 확인 직후(완료 처리 전) 지운다. 그래서 완료 처리가 401·403·503으로 끝나도 쓸모없는 Challenge 쿠키가 남지 않는다. Redis 어댑터의 만료 판단은 주입한 `Clock`을 쓴다. 중간 실패 때 남는 상태: Challenge 소비됨(다시 로그인), 활성화와 GOOGLE 이메일 갱신은 OTP로 이메일 소유가 확인된 뒤라 유지, 응답 전송 실패 시 세션은 클라이언트가 모르는 채 7일 TTL로 사라짐.
- 오류 코드: `AUTH_LOGIN_FAILED`(401), `AUTH_LOGIN_TEMPORARILY_BLOCKED`(429), `MEMBER_ACCOUNT_DISABLED`(403), `AUTH_OTP_MISMATCH`·`AUTH_OTP_EXPIRED`·`AUTH_OTP_CHALLENGE_INVALID`(401), `AUTH_OTP_RATE_LIMITED`(429), `MEMBER_OTP_DELIVERY_UNAVAILABLE`(503). 429는 모두 `Retry-After`.
- 클라이언트 IP: `getRemoteAddr()`만(MB-D018, MB-U06).
- 설정: `member.otp.hmac-key`·`hmac-key-id`(환경변수 `MEMBER_OTP_HMAC_KEY`·`_ID`, 기본값 없음), `member.otp.mail.from`(`MEMBER_OTP_MAIL_FROM`), `member.limits.*`(`MemberLimitProperties`, 기본값 = 정책 값. 범위별로 일부만 설정하면 비운 필드만 그 범위의 기본값으로 채운다: IP 고정 창은 `max`·`window`, `login-failure`는 `max-failures`·`counter-ttl`·`block`, `otp-issue`는 `interval`·`hourly-max`·`daily-max`·`daily-failure-max`·`attempts-per-otp`. 설정한 횟수가 1 미만이거나 기간이 1ms 미만(0·음수 포함, Redis에는 밀리초로 넘어간다)이면 기동 실패. 필드 사이 관계는 검사하지 않는다, Issue #46), `spring.mail.*`(호스트·계정은 환경변수, SMTP 인증·STARTTLS 플래그는 기본값 없는 `MEMBER_SMTP_AUTH`·`MEMBER_SMTP_STARTTLS`). 메일 health는 끈다(app `application.yml`).

### Refresh·로그아웃 (BE-04)

- 결정: [MB-D020](decisions.md#1-확정-결정)~[MB-D022](decisions.md#1-확정-결정). API: `POST /api/v1/auth/refresh`·`POST /api/v1/auth/logout`(공개 경로, CSRF 필요, `MemberPublicEndpoints`).
- Refresh(`RefreshService`, `app.login`): IP 제한(`RateLimitScope.REFRESH`, 기본 10분 120회, `member.limits.refresh`) → 쿠키 값 형식(43자 Base64url) → `findRefresh`(해시 키 → 세션, 회원 일치 확인) → USED면 DB 조회 전에 `revoke` + 401 + WARN(값 없음) → 회원 재조회(DB 장애는 그대로 전파해 500 `COMMON_INTERNAL_ERROR`, 아무것도 바꾸지 않음) → 없음·PENDING 401, DISABLED 403(둘 다 `revoke`) → DB role로 Access 서명(만료 ≤ 세션 절대 만료. 서명 직전 만료를 다시 확인하고, 그 사이 만료돼 발급기가 거부해도 401 `AUTH_REFRESH_INVALID`) → `refresh_rotate.lua`(충돌이면 새 난수로 1회 더, 다시 충돌하면 `IllegalStateException` 500). 조회 결과는 참고용이고 최종 판단은 Lua다.
- 컨트롤러: 401 `AUTH_REFRESH_INVALID`·403 `MEMBER_ACCOUNT_DISABLED`일 때만 Access·Refresh 쿠키를 지우고 예외를 다시 던진다. 성공 때 CSRF 토큰은 건드리지 않는다.
- 로그아웃(`LogoutService`): Access sid는 `@AuthenticationPrincipal AuthenticatedMember`(global 필터가 JWT 전체 검증 + 세션 소유자 확인을 통과시킨 경우만), Refresh는 `findRefresh`(USED 포함). sid를 모아 `revoke`(소유 회원 확인). 성공하면 Access·Refresh·Challenge 쿠키 삭제 + `CsrfTokenRenewer`. 저장소 장애는 예외(503)로 끝나 쿠키·CSRF가 남는다. 필터 단계의 세션 확인 장애도 503이다.
- global 변경: CSRF 세션 인증 전략을 `NullAuthenticatedSessionStrategy`로 바꿨다. 기본 전략이 인증된 POST마다 `XSRF-TOKEN`을 지워 MB-D020·D022를 깨뜨렸다([docs/global/module.md](../global/module.md) 2장, GL-T018).

### Google 로그인 (BE-05)

- 결정: [MB-D023](decisions.md#1-확정-결정)~[MB-D025](decisions.md#1-확정-결정). 경로: 시작 `GET /api/v1/auth/oauth2/authorization/google`, 콜백 `GET /api/v1/auth/oauth2/code/google`(Spring Security 필터가 처리하므로 Swagger 문서에는 없다).
- 보안 체인(`MemberOAuthSecurityConfig`): global 체인보다 먼저(`@Order(HIGHEST_PRECEDENCE + 100)`), 위 두 GET 경로만 `securityMatcher`로 맡는다(그 밖의 OAuth 하위 경로·메서드는 global 체인에서 401). STATELESS, `NullSecurityContextRepository`, RequestCache·httpBasic·formLogin·logout 끔, CSRF 끔(GET 이동만, 로그인 CSRF는 state + 쿠키 묶음), 보안 헤더는 Spring 기본값(global과 같음). `oauth2Login`: PKCE(S256) 강제(`OAuth2AuthorizationRequestCustomizers.withPkce()`), nonce는 Spring 기본, AuthorizedClient 저장 없음(`NoStoreAuthorizedClientRepository`), Token Endpoint 호출은 연결 3초·읽기 5초 제한(`RestClientAuthorizationCodeTokenResponseClient`), UserInfo 호출 없음(ID Token 값만). global 코드는 바꾸지 않았다.
- 등록: `ClientRegistration` "google"은 `MemberOAuthProperties`에서 만든다(Client ID·Secret, Redirect URI = 공개 Base URL + 콜백 경로, scope openid·email·profile, 엔드포인트 기본값 Google, 테스트만 가짜 공급자). 기동할 때 Google에 접속하지 않는다.
- 임시 상태(`OAuthCookieAuthorizationRequestRepository` + `RedisOAuthStateStore`): 시작 때 256비트 id를 `__Host-yhs_oauth`(Lax, 10분)로 주고 `auth:oauth:{sha256(id)}` HASH에 인증 요청 필드(state, nonce·PKCE verifier 등 `ap.*`·`at.*`)를 저장한다(TTL 10분, Java 직렬화 없음, 설계에서 말한 JSON 대신 HASH 필드). 콜백의 `removeAuthorizationRequest`가 쿠키 id와 state가 맞을 때만 `oauth_take.lua`로 원자 소비한다. 다르면(늦은 콜백) 지우지 않는다. 소비했을 때만 처리기가 쿠키를 지운다. 저장 실패면 시작 리다이렉트 전략이 Google 대신 실패 화면으로 보낸다.
- 경합 보장 범위: 콜백 요청 시점의 브라우저 쿠키 기준이다. 이미 처리 중인 이전 콜백의 지연된 쿠키 삭제가 새 시작의 쿠키를 지우면 새 콜백은 `oauth_failed`이고 다시 시작하면 된다. OTP Challenge 쿠키도 마지막 응답의 것이 남으며, 검증은 그 Challenge의 회원으로만 끝난다(다른 회원으로 인증되지 않음, 기존 로그인 세션 폐기 없음).
- 성공(`GoogleLoginSuccessHandler` → `GoogleLoginService`): claim `email_verified` 확인 → sub로 회원 확인·자동 가입(`GoogleAccountRepositoryAdapter.create`, 충돌이면 다시 조회)·만료 PENDING 재생성(`replaceExpiredPending`) → DISABLED 거부 → 이번 Google 이메일로 `OtpChallengeStarter.startForLogin(member, email)` → `__Host-yhs_otp` 발급, OTP 화면 302. 인증 쿠키·로그인 세션·CSRF 갱신 없음, SecurityContext 비움.
- 실패(`GoogleLoginFailureHandler`, 성공 처리기의 예외 변환): 오류 코드는 MB-D024의 6개. OAuth 오류 코드 `server_error`·저장소 장애, 원인 체인의 IOException·`ResourceAccessException`·`HttpServerErrorException`·Nimbus `KeySourceException`은 `temporarily_unavailable`, 그 밖의 OAuth 실패는 `oauth_failed`. 로그는 사유 코드·OAuth 오류 코드·예외 종류만 남긴다.
- IP 제한(`OAuthRateLimitFilter`, 체인 안에 `new`로 한 번 등록): 시작은 `oauth-start`(기본 10분 30회), 콜백은 `login` 범위(LOCAL과 공유). 시작 여부는 보안 체인과 같은 `PathPatternRequestMatcher`로 판별한다(context path 제외·디코딩 경로). `OAuth2AuthorizationRequestRedirectFilter` 앞이라 임시 상태 저장·토큰 교환 전에 막는다.
- OTP 연계: Challenge에 수신 주소(`deliveryEmail`)를 저장하고 재발송도 그 주소로 보낸다. `OtpService.verify`는 `VerifiedOtp(memberId, deliveryEmail)`를 돌려주고, `LoginCompletionService`는 GOOGLE이면 PENDING 활성화와 함께(`activatePending`) 또는 ACTIVE면 바뀐 경우에만(`updateActiveEmail`) 회원·연결 행 이메일을 같은 트랜잭션으로 갱신한다(연결 행 → 회원 행 순서로, 만료 PENDING 교체의 삭제 순서와 같게 잠가 경계 경합에서 교착하지 않음. 둘 중 하나라도 1행이 아니면 전체 롤백). 갱신 뒤 세션 저장이 실패하면 LOCAL과 같이 DB 변경은 남고 인증 쿠키는 없다(다시 로그인). 수신 주소가 없는 이전 Challenge는 찾지 못한 것으로 본다.
- 설정: 환경변수 `GOOGLE_CLIENT_ID`·`GOOGLE_CLIENT_SECRET`·`MEMBER_OAUTH_PUBLIC_BASE_URL`(app `application.yml`, 없거나 비면 기동 실패, https 출처만이고 http는 loopback 호스트만, 포트는 생략 또는 1~65535), Google 엔드포인트(`member.oauth.google.authorization-uri`·`token-uri`·`jwk-set-uri`, 기본 Google 값)는 https만(http는 loopback만), `member.oauth.otp-redirect`(기본 `/login/otp`)·`failure-redirect`(기본 `/login`)는 같은 출처 경로만, `member.limits.oauth-start`.

### Redis 키·Lua

username·IP는 SHA-256 hex로 키에 쓴다. 원문이 키 목록에 남지 않게 하려는 것이며 입력 공간이 작아 사전 대입으로 되돌릴 수 있으므로 익명화로 보지 않는다. `otp_issue.lua`는 이전 Challenge 키를 포인터에서 읽어 지우므로 단일 Redis(클러스터 아님)를 전제한다.

| 키 | 자료형 | 내용 | TTL |
| --- | --- | --- | --- |
| `auth:session:{sid}` | HASH | memberId, refreshHash(현재 Refresh 해시), expiresAt(ms), fmt(형식 표지 `2`, 없으면 검증·Refresh에서 없는 세션, MB-D032) | 절대 만료(PEXPIREAT, 7일, Rotation으로 연장 없음) |
| `auth:member:{id}:sessions` | SET | 회원별 세션 색인(sid, MB-D032). 생성·전체 폐기 때 죽은 sid를 뺀다 | 가장 늦은 세션 절대 만료(늘리기만 함, 정리로 빈 SET이 지워져도 정리 전 만료 이상) |
| `auth:pwreset:{sha256(token)}` | HASH | memberId(재설정 토큰, MB-D034) | 30분 |
| `auth:pwreset:member:{id}:current` | STRING | 현재 재설정 토큰 해시 | 30분 |
| `auth:pwreset:member:{id}:last-issued`·`issue:1h`·`issue:24h` | STRING·카운터 | 재설정 발급 간격·발급 수 | 60초·1시간·24시간 |
| `auth:pwchange:fail:{id}`·`auth:pwchange:block:{id}` | 카운터·STRING | 비밀번호 변경 실패·차단(MB-D033) | 마지막 실패 + 24시간·15분 |
| `auth:refresh:{sha256(refresh)}` | HASH | sid, memberId, expiresAt. 세션의 현재 해시와 다르면 USED(별도 상태 값 없음) | 같은 절대 만료(이전 해시 키도 만료까지 남음) |
| `auth:otp:challenge:{challengeId}` | HASH | memberId, version, otpHmac(무효면 빈 값), keyId, attempts, otpExpiresAt, challengeExpiresAt, confirmed(발송 성공 확인 0/1), sentDigest·prevSentDigest(최근 숫자 지문 2개), deliveryEmail(수신 주소) | Challenge 절대 10분 |
| `auth:oauth:{sha256(쿠키 난수)}` | HASH | state, authorizationUri, clientId, redirectUri, scopes, authorizationRequestUri, `ap.*`(인가 요청 파라미터), `at.*`(nonce·code_verifier 등 속성) | 10분 |
| `auth:otp:member:{id}:current` | STRING | 현재 challengeId | Challenge 만료까지 |
| `auth:otp:member:{id}:last-issued` | STRING | 60초 발급 간격 | 60초 |
| `auth:otp:member:{id}:issue:1h`·`issue:24h` | 카운터 | 발급 수(새 로그인 + 재발송) | 첫 증가부터 1시간·24시간 |
| `auth:otp:member:{id}:fail:24h` | 카운터 | OTP 검증 실패 합산 | 첫 증가부터 24시간 |
| `auth:login:fail:{sha256(username)}` | 카운터 | 연속 실패 | 마지막 실패 + 24시간 |
| `auth:login:block:{sha256(username)}` | STRING | 차단 | 15분(연장 없음) |
| `ratelimit:{signup\|login\|otp\|refresh\|oauth-start\|password-reset\|password-reset-confirm}:{sha256(ip)}` | 카운터 | IP 요청 수(Google 콜백은 login) | 첫 요청부터 10분(가입 20회, MB-D027, 재설정 요청·확정 각 20회, MB-D034) |

| Lua(`src/main/resources/redis/member`) | 원자 처리 범위 |
| --- | --- |
| `session_create` | 두 키가 모두 없고 색인 키가 SET이거나 없을 때만 쓴다(자료형 오류 -2는 저장 실패). 쓰기는 죽은 sid 정리(세션 키 없음·HASH 아님·다른 회원·`fmt` 없음, SREM만) → 색인 SADD(TTL은 정리 전 만료와 새 만료 중 늦은 값 이상) → 세션 HSET(`fmt=2`) → Refresh 순서라 중간에 멈춰도 색인에 없는 세션이 생기지 않는다. 정리는 색인 크기만큼 조회한다(O(N)). 결과를 확인하지 못하면(예외·null) 인증 쿠키를 주지 않는다 |
| `refresh_rotate` | 첫 쓰기 전에 이전 키 자료형·sid·memberId, 세션 자료형·회원·절대 만료(조회 값과 같고 지나지 않음)·현재 해시, 새 키 충돌을 모두 확인. USED면 세션과 (같은 sid인) 현재 Refresh 키 삭제. 쓰기는 새 Refresh 키(HSET + PEXPIREAT = 세션 만료) → 세션 `refreshHash` 순서라 중간에 멈춰도 새 토큰은 쓰이지 않는다. 세션이 없으면 만들지 않는다. `fmt=2`가 없는 세션은 무효. 재사용 폐기 뒤 색인에서 뺀다 |
| `session_revoke` | 세션 회원이 같을 때만 세션 삭제 + 현재 Refresh 키(같은 sid일 때만) 삭제 → 색인에서 뺌. 없으면 0, 다른 회원이면 아무것도 지우지 않음 |
| `credential_change` | 비밀번호 변경·재설정(MB-D035 ①⑤). 색인·OTP 포인터·재설정 포인터 자료형, 변경이면 남길 세션의 존재·소유·`fmt`, 재설정이면 토큰의 회원·현재 포인터 일치를 첫 쓰기 전에 확인(실패하면 -1·-3·-2, 아무것도 쓰지 않음). 쓰기는 색인의 같은 회원 세션·현재 Refresh 폐기(남길 sid 제외) → 색인 정리 → OTP 포인터·Challenge 삭제 → 재설정 토큰 삭제(재설정은 이것이 소비) 순서 |
| `member_auth_revoke` | 회원 단위 정리(MB-D038·D039, MB-D035 ⑤). 작업 종류(DISABLE·ENABLE·ROLE·LOGOUT_ALL)·색인·OTP 포인터·재설정 포인터 자료형을 쓰기 전에 확인(아니면 -2, 아무것도 쓰지 않음). 범위에 따라 세션 폐기(그 회원 세션일 때만, 현재 Refresh 키도) → 색인 삭제 → OTP Challenge(그 회원 것일 때만)·포인터 삭제 → 재설정 토큰(그 회원 것일 때만)·포인터 삭제. USED Refresh 기록은 남긴다(절대 만료까지, 세션이 없어 쓸 수 없음) |
| `password_reset_issue` | 자료형·새 키 충돌·60초 간격·1시간 5·24시간 20을 쓰기 전에 확인(제한이면 0). 카운터 증가 → 간격 → 이전 토큰 삭제 → 새 토큰(30분) → 포인터 |
| `oauth_save` / `oauth_take` | 임시 상태 저장(DEL·HSET·PEXPIRE) / state가 같을 때만 HGETALL(+소비면 DEL), 자료형이 다르면 없음 |
| `rate_limit` | INCR → 첫 값이면 PEXPIRE, TTL 없는 키 보정, 초과면 남은 ms |
| `login_fail` / `login_success` | 차단 중이면 세지 않음 / 차단 키 생성 + 카운터 삭제 / 성공 시 차단 확인 뒤 카운터 삭제 |
| `otp_issue` / `otp_resend` / `otp_verify` / `otp_confirm_delivered` / `otp_delivery_failed` | 위 "로그인·OTP" 참조. 새 OTP는 발송 확인 전 검증 불가 |

### 유출 비밀번호 검사 (HIBP)

- 결정: [MB-D010](decisions.md#1-확정-결정). 로컬 유출 목록은 두지 않는다(SecLists xato-net·Probable-Wordlists는 재배포 권한을 확인하지 못했다, 2026-11-26 조사).
- 구현: `HibpPwnedPasswordsClient`가 JDK `java.net.http.HttpClient`로 MB-D010의 요청·판정·로그 규칙을 따른다. 요청 경로는 `{base-url}/range/{앞 5자}`, 고정 User-Agent `yhs-live-streaming-backend`, 리다이렉트는 따르지 않는다(3xx도 확인 불가).
- 시간 제한 구현: 연결 제한은 `HttpClient.connectTimeout`, 응답 제한은 `HttpRequest.timeout`(응답 헤더까지), 본문까지 포함한 전체 상한은 연결 + 응답이다.
- 요청 생성 실패(잘못된 `base-url` 등)도 확인 불가로 처리하고 예외를 밖으로 내보내지 않는다(예외 메시지에 URL이 들어갈 수 있다).
- Spring `RestClient`를 쓰지 않는 이유: I/O 예외 메시지에 요청 URL(앞 5자 포함)이 들어간다. JDK HttpClient 내부 로그(`jdk.httpclient.HttpClient.log`, `jdk.internal.httpclient.debug`)는 요청 URI를 출력하므로 운영에서 켜지 않는다.
- 운영 조건: 서버에서 `api.pwnedpasswords.com:443`으로 나가는 통신이 허용돼야 한다. 막히면 가입이 503이다.

### 비밀번호 변경·재설정 (BE-09)

- 결정: [MB-D032](decisions.md#1-확정-결정)~[MB-D035](decisions.md#1-확정-결정). API는 6장 표.
- 변경(`PasswordChangeService`): 회원 재조회(없음·PENDING 401, DISABLED 403, 둘 다 요청 세션 폐기 + 컨트롤러가 인증 쿠키 삭제, MB-D028과 같은 처리) → GOOGLE·해시 없음 400 `MEMBER_PASSWORD_CHANGE_NOT_ALLOWED` → 변경 실패 차단 확인(429) → 현재 비밀번호 비교(틀리면 회원 단위 카운터 증가, 400 또는 10번째 429) → 성공 기록 → `NewPasswordCheck`(정책 위반은 `NewPasswordRejectedException` → 400 `errors[]` field=`newPassword`, 유출 400, HIBP 장애 503) → 새 해시 → `withLockedMember`: 잠근 행 해시가 확인 때와 같고 조건부 UPDATE가 1행일 때만(아니면 409) `credential_change`(change, 요청 sid 유지, 없으면 401로 롤백) → 커밋. Redis 장애·결과 미확인은 예외로 롤백(503). 요청 세션의 쿠키·CSRF는 그대로다.
- 재설정 요청: 컨트롤러가 IP 제한 뒤 `PasswordResetService.submit` → `PasswordResetDispatcher`(member 전용 `ThreadPoolTaskExecutor`, 스레드 1~2·큐 100). 실행기에서 `request`: 이메일 정규화(strip·소문자) → `findLocalByEmail` → ACTIVE·해시 있음만 → 256비트 토큰 → `password_reset_issue`(제한이면 메일 없음) → `SmtpPasswordResetMailSender`. 넘기기 거부·DB·Redis·SMTP 실패는 WARN(예외 종류만)이고 응답은 항상 202다.
- 재설정 확정(`confirm`): 토큰 형식(43자 Base64url) → 해시로 현재 토큰의 회원 조회 → 회원이 ACTIVE LOCAL이 아니면 토큰 폐기 후 400 → `NewPasswordCheck`(실패해도 토큰 유지) → `withLockedMember`: 잠근 행이 ACTIVE LOCAL이고 해시가 같고 UPDATE 1행일 때만 `credential_change`(reset, 토큰 원자 소비 + 모든 세션 폐기) → 커밋 → 로그인 실패 카운터·차단 삭제(실패는 WARN). 토큰 오류는 모두 400 `MEMBER_PASSWORD_RESET_TOKEN_INVALID`.
- 링크: `MemberPasswordResetProperties`(`member.password-reset.link-base-url` = `MEMBER_PASSWORD_RESET_LINK_BASE_URL`, 기본값 없음, 경로 없는 https 출처·http는 loopback만, 포트는 생략 또는 1~65535, 아니면 기동 실패) → `{출처}/password-reset#token={토큰}`.
- 색인 크기 추정(기본값 기준, 고정 상한 아님): 세션은 OTP 발급 하나당 많아야 하나다. 기본 24시간 고정 창 20회에서 7일 세션 수명은 고정 창 최대 8개에 걸치므로 활성 세션은 대략 160 이하로 추정된다(설정 `member.limits.otp-issue`를 바꾸면 달라진다). 색인 크기는 마지막 정리 시점의 활성 세션 수를 넘지 않는다.
- 제한: `member.limits.password-reset`·`password-reset-confirm`(IP 10분 20회), `password-reset-issue`(60초·5·20, 비운 필드만 기본값, 최대값 1 미만·간격 1ms 미만은 기동 실패), 변경 실패는 `loginFailure` 수치를 같이 쓴다(키는 회원 ID 기준 `auth:pwchange:*`).
- 로그: 이메일·토큰·토큰 해시·예외 메시지를 남기지 않는다(단위 테스트가 출력 캡처로 확인).
- 테스트: Redis 어댑터(`RedisLoginSessionIndexTest`, `RedisCredentialChangeStoreTest`, `RedisPasswordResetTokenStoreTest`, `RedisPasswordChangeAttemptLimiterTest`), 영속성(`CredentialLockPersistenceTest`: 잠금 대기·0행·롤백), 단위(`PasswordChangeServiceTest`, `PasswordResetServiceTest`, `LoginCompletionServiceTest`, `LoginServiceTest`), app 통합(`PasswordChangeApiIntegrationTest`, `PasswordResetApiIntegrationTest`, OpenAPI). 통합 테스트는 재설정 작업을 같은 스레드에서 돌린다(`CapturingPasswordResetMailSenderConfiguration`).

### 관리자 회원 관리·모든 기기 로그아웃 (BE-10)

- 결정: [MB-D036](decisions.md#1-확정-결정)~[MB-D040](decisions.md#1-확정-결정), 경로 인가 [G-D017](../policy.md#3-공통-결정-이력). API는 6장 표.
- 관리 변경(`AdminMemberChangeService` + `AdminMemberChangeRepositoryAdapter`): 한 `TransactionTemplate` 트랜잭션(같은 EntityManager·JDBC 연결)에서 `select set_config('lock_timeout', '<ms>ms', true)` → `pg_advisory_xact_lock(ADMIN_CHANGE_LOCK_KEY)` → 요청 관리자·대상 행 id 오름차순 `SELECT … FOR UPDATE`(같은 회원이면 한 번) → 요청자 ACTIVE·ADMIN 재확인(403 `AUTH_ACCESS_DENIED`) → 대상 없음 404 → 자기 정지·강등 409 → 전이 409 → 마지막 ACTIVE ADMIN 409 → 조건부 상태·역할 UPDATE(영속성 컨텍스트 비움) → 감사 이력 `saveAndFlush` → `member_auth_revoke` Lua → 커밋. 고정 키 `ADMIN_CHANGE_LOCK_KEY = 0x6D656D5F61646D00`(ASCII "mem_adm" + 0)는 member 소유이고 다른 기능은 쓰지 않는다. 잠금 조회가 새 트랜잭션의 첫 엔티티 조회라 영속성 컨텍스트의 이전 값이 쓰이지 않는다(대기 중 강등된 요청자가 403이 되는 영속성 테스트로 확인). 실제 PostgreSQL에서 lock_timeout·advisory lock이 같은 연결에 걸리고 트랜잭션이 끝나면 풀리는 것을 확인했다.
- 오류 시점: Redis 호출 전의 `PessimisticLockingFailureException`(55P03 잠금 대기 초과·40P01 교착)만 409 `MEMBER_ADMIN_CHANGE_CONFLICT`이고 자동 재시도는 없다. Redis 실패·결과 미확인은 롤백 뒤 503(예외 그대로). Redis 호출 뒤의 DB 실패·커밋 결과 미확인은 500(Redis에서 이미 폐기된 세션은 되돌리지 않는다). 잠금 순서를 맞춰도 시스템 전체에서 교착이 없다고 보장하지 않는다.
- 마지막 ACTIVE ADMIN 보호: 요청자가 잠금 안에서 ACTIVE ADMIN으로 다시 확인되고 자기 자신 변경이 막히므로, 정상 데이터에서는 "대상을 빼면 0명"이 되지 않는다. 보호 검사는 그 전제가 깨진 데이터(DB 직접 수정 등)에 대한 심층 방어다. 동시 상호 정지·강등은 advisory lock으로 직렬화돼 뒤쪽 요청이 403이 된다(Testcontainers로 확인).
- 조회(`AdminMemberQueryService` + `AdminMemberQueryRepositoryAdapter`): 서비스가 page(0 이상, page×size ≤ int 최댓값)·size(1~100, 기본 20)·검색어(앞뒤 공백 제거·소문자 뒤 2자 이상, username 최대 20자·email 최대 255자, 빈 값은 조건 없음)를 검증해 400 `COMMON_INVALID_INPUT`. 해석할 수 없는 enum 값은 프레임워크 오류라 global 계약대로 400 `COMMON_BAD_REQUEST`다. 어댑터는 JPA Specification(AND)·`like '<이스케이프>%' escape '\'`·`PageRequest`(id 내림차순)를 쓴다.
- 검색 인덱스(두지 않음, [MB-D043](decisions.md#1-확정-결정), 재검토 조건은 [PROGRESS](PROGRESS.md#2-차단-요소)): 기존 `uk_members_username`·`ux_members_local_email`은 기본 연산자 클래스라 collation `en_US.utf8`에서 `LIKE '접두%'`에 쓰이지 않는다. Issue #46 측정(PostgreSQL 17.12, 1,000·10,000·50,000행, 실제 `search` 실행 SQL, 조건마다 3회 중앙값, 재현 정보는 [regression-log](regression-log.md)): 인덱스 없이 접두 검색 목록·COUNT는 Seq Scan(50,000행 중앙값 3.6~7.1ms, 공유 버퍼 804). 후보 `varchar_pattern_ops` 인덱스가 있으면 username 접두는 목록·COUNT 모두 Index Scan(50,000행 0.06~0.36ms, 버퍼 3~148), email은 6자 접두 목록(0.06ms)과 2자 접두 COUNT(0.29ms)에서 쓰이고 2자 접두 목록은 인덱스 유무와 관계없이 PK 역방향 스캔(0.7~0.9ms)이었다. 후보 인덱스 크기(50,000행, 테이블 6,432kB): username 1,312kB, email 2,456kB. 필터 없는 목록은 PK 역방향 Index Scan, COUNT는 항상 Seq Scan이다. 정렬·페이지는 PK 역방향 인덱스를 쓴다.
- 모든 기기 로그아웃(`LogoutAllService`): `member_auth_revoke`(LOGOUT_ALL) 한 번 → 컨트롤러가 쿠키 삭제·CSRF 재생성 → 204. 503이면 쿠키·CSRF 유지.
- 로그인 완료(MB-D040): GOOGLE도 활성화·이메일 갱신(연결 행 → 회원 행, 별도 커밋) 뒤 `withLockedMember`에서 GOOGLE·ACTIVE·이메일 = 수신 주소를 다시 확인하고 잠금 안에서 읽은 role로 토큰을 만든다. 커밋 실패 보상: 새 sid를 `session_create` 호출 **전에** 보상 대상으로 기록하고, 잠금 트랜잭션이 예외로 끝나면(저장 결과 미확인·커밋 실패·커밋 결과 미확인) 그 sid를 `session_revoke`(소유 회원 확인)로 폐기한다. 명시적 충돌(COLLISION)은 대상에서 빼 기존 세션을 지우지 않는다. 보상 실패는 WARN(sid·토큰 미기록)이고 처음 예외를 그대로 던진다(쿠키 미발급). 남는 위험: 결과를 확인하지 못한 Redis 명령이 보상 폐기보다 늦게 실행되면 쿠키 없는 세션이 절대 만료까지 남을 수 있다(토큰은 응답으로 나가지 않아 쓸 수 없다).
- 로그: 이메일·검색어·사유·sid·토큰을 남기지 않는다(DTO·조건 객체 `toString`에서도 뺀다). 현재 설정에 SQL bind 로그·Tomcat access log는 없다. 운영 access log 처리는 PROGRESS 차단 요소.
- 테스트: Redis(`RedisMemberAuthStateRevokerTest`), 영속성(`AdminMemberLockPersistenceTest`: 같은 연결·잠금 대기 초과 409·동시 상호 정지/강등·대기 중 강등 403·Redis 실패 롤백, `AdminMemberSearchPersistenceTest`, `LoginCompletionAdminRacePersistenceTest`: LOCAL·GOOGLE 로그인 완료와 정지·역할 변경의 양방향 경합), 단위(`AdminMemberChangeServiceTest`, `AdminMemberQueryServiceTest`, `MemberAdminPropertiesTest`, `LogoutAllServiceTest`, `LoginCompletionServiceTest`), 통합(`AdminMemberApiIntegrationTest`, `LogoutAllApiIntegrationTest`, `SecurityChainIntegrationTest` GL-T021, `MemberOpenApiIntegrationTest` MB-T099).

### 재로그인 이전 세션 폐기 (BE-11)

- 결정: [MB-D041](decisions.md#1-확정-결정)(대상·시점·실패 처리·잔존 위험의 원본). 이 절은 구현 위치만 적는다.
- `ApiV1AuthController.verifyOtp`: `@AuthenticationPrincipal`(Access 필터가 인증한 주체, 없으면 null)과 Refresh 쿠키 원문을 `PreviousSession`으로 묶어 `LoginCompletionService.complete(verified, previous)`에 넘긴다. 쿠키·CSRF 쓰기 순서는 그대로다.
- `LoginCompletionService.completeLocked`: `withLockedMember`(`TransactionTemplate`, 전파 REQUIRED)가 정상 반환한 뒤 `PreviousSessionRevoker.revokeQuietly(previous, 새 sid)`를 부른다. 새 sid는 `issueSession`이 돌려주는 `IssuedSession`에서 받는다. 컨트롤러·서비스에 `@Transactional`이 없고 OSIV가 꺼져 있어(`spring.jpa.open-in-view=false`) 정상 반환이 곧 커밋이다. 주의: 호출 경로에 바깥 트랜잭션을 더하면 커밋 전에 폐기하게 되므로 더하지 않는다(`LoginCompletionAdminRacePersistenceTest`가 행 잠금 해제·활성 트랜잭션 없음으로 확인).
- `PreviousSessionRevoker`(`app.login`, 예외를 던지지 않음, `MemberLoginConfig` Bean으로 `LoginCompletionService`에 생성자 주입): 대상 찾기는 `LogoutService`와 같은 규칙이고, 폐기는 기존 `LoginSessionStore.revoke`(`session_revoke.lua`)를 sid마다 try/catch로 1회 부른다. Lua·Redis 키·쿠키·응답 계약은 바꾸지 않았다. Redis 호출은 재로그인 한 번에 최대 `findRefresh` 1회 + `revoke` 2회 늘어난다.
- 테스트: 단위(`PreviousSessionRevokerTest`, `LoginCompletionServiceTest`), 영속성(`LoginCompletionAdminRacePersistenceTest`), Redis(`RedisLoginSessionRotationTest`), 통합(`PreviousSessionRevokeIntegrationTest`, `GoogleOAuthLoginIntegrationTest`). ID 대응은 test-spec MB-T100~MB-T105.

### 내 정보 (BE-07)

- 조회(`MemberProfileService.getMyProfile`): global 체인의 Access 쿠키·세션 검증 뒤 DB에서 회원을 다시 읽는다. 없음·PENDING이면 `LoginSessionStore.revoke(sid, memberId)` 후 401 `AUTH_UNAUTHENTICATED`, DISABLED면 같은 폐기 후 403 `MEMBER_ACCOUNT_DISABLED`. 폐기 중 Redis 장애는 503([MB-D019](decisions.md#1-확정-결정)).
- 닉네임 수정(`changeNickname`): 포트 `MemberRepository.updateNicknameOfActive`(어댑터는 ACTIVE 조건 UPDATE 한 문장) → 0행이면 위 상태 확인(세션 폐기·예외), 그 사이 다시 ACTIVE면 한 번 더 시도(또 0행이면 상태를 다시 확인해 정지·삭제면 세션 폐기·403/401, 여전히 ACTIVE면 `IllegalStateException`) → 다시 읽어 응답. UPDATE가 반영된 뒤에는 바로 정지돼도 바뀐 정보를 200으로 돌려준다(커밋한 변경을 403으로 알리지 않음). 닉네임 형식은 `NicknameUpdateRequest`(앞뒤 공백 제거, 2~20자, Cc·Cf 금지)가 검증한다.
- 컨트롤러(`ApiV1MemberController`): 401(회원 없음)·403(DISABLED)일 때만 `AuthCookieWriter.clearTokens`. 공개 경로가 아니라 global 체인이 인증을 요구한다.
- OpenAPI(`MemberOpenApiConfig`, `OperationCustomizer`): `ApiV1MemberController` operation의 보안 요구사항이 여러 개면 하나로 합친다(배열 원소는 OR, 원소 안의 스킴은 AND라서 PATCH는 "Access 쿠키 그리고 CSRF 헤더").

### 만료 PENDING 정리 (BE-08)

- 배치(`PendingMemberCleanupService`): 실행 시작 때 앱 Clock으로 기준 시각(지금 - 24시간)을 한 번 정하고, LOCAL → GOOGLE 순서로 `ExpiredPendingMemberStore`를 배치 크기만큼 반복 호출한다. 메서드에는 트랜잭션이 없고 배치마다 어댑터가 자기 트랜잭션을 연다. 끝 판정은 "고른 대상 수 < 배치 크기"이고(지운 수로 판정하지 않음), 커서는 고른 대상의 마지막 ID로 나아간다(OFFSET 없음, 0행이어도 끝남). 커서가 나아가지 않으면(저장소 이상) 그 유형을 멈춰 무한 반복을 막는다. 배치가 실패하면 그 유형은 멈추고 커밋된 수만 결과에 남는다. 로그: 모두 성공이면 INFO `local·google·elapsedMs·completed=true`, 일부 실패면 같은 요약을 WARN으로 남기고 배치 실패 WARN에는 유형·커밋된 수·예외 클래스 이름만 남긴다.
- 어댑터(`ExpiredPendingMemberStoreAdapter`, `TransactionTemplate`): `findExpiredPendingIds`(유형·PENDING·`created_at <= 기준`·`id > 커서` ORDER BY id, `Limit`) → LOCAL은 `deleteExpiredPendingIn`(같은 조건 재확인). GOOGLE은 그 시점 조건을 만족하는 회원 ID → `deleteLinksOf`(연결 행 먼저, MB-D025) → `deleteExpiredPendingIn` → 대상 중 남은 회원이 있으면 배치 롤백(연결 행만 지워진 상태를 커밋하지 않음). 회원당 연결 행 수는 스키마로 보장되지 않아 회원 ID 기준으로 본다. 다른 트랜잭션이 먼저 지운 회원은 정상으로 본다.
- 스케줄러(`in.PendingMemberCleanupScheduler`, `SchedulingConfigurer`): 검증된 `MemberCleanupProperties.interval`로 `FixedDelayTask`(고정 지연·첫 지연 = interval)를 등록한다. `member.cleanup.enabled=false`면 빈이 없다(테스트 프로필). 실패는 WARN 뒤 삼킨다. 스케줄링 활성화는 global `GlobalSchedulingConfig`(G-D016).
- 설정(`MemberCleanupProperties`): `enabled` 기본 true, `interval` 기본 1시간(0 이하면 기동 실패), `batch-size` 기본 500(1~10,000).
- LOCAL 가입 시 즉시 회수: `SignupService`가 기준 시각 하나로 `isUsernameTaken`·`isLocalEmailTaken`(만료 LOCAL PENDING은 세지 않음) → HIBP·해시(트랜잭션 밖) → `saveReclaimingExpired`(한 트랜잭션: `deleteExpiredLocalHolders` 조건부 삭제 → `saveAndFlush`). 실패하면 삭제도 롤백되고, 예외 변환은 롤백 뒤 `save`와 같은 규칙(username·LOCAL 이메일 UNIQUE만 409, 그 밖은 상세 없는 서버 오류).
- 동시성: 활성화(만료 전만)와 정리(만료 후만)는 조건이 겹치지 않는다. 배치·재생성·활성화·이메일 갱신은 모두 연결 행 → 회원 행 순서다. 다중 인스턴스 중복 실행 방지는 두지 않는다(G-D016).
- Redis: 정리·회수는 Redis를 쓰지 않는다. 남는 OTP Challenge(회원 ID 기준, 10분)·로그인 실패 카운터와 차단 키(`sha256(username)` 기준)는 TTL에 맡긴다. 새 회원은 새 ID(IDENTITY, 재사용 없음)라 이전 Challenge로 인증할 수 없고, 같은 username의 실패 카운터는 MB-D017("없는 username에도 같은 규칙")대로 이어진다.
- 인덱스: 정리 조회는 `members`를 조건으로 훑고, GOOGLE 연결 행 삭제·FK 확인은 `member_oauth_accounts.member_id` 인덱스 `ix_member_oauth_accounts_member_id`를 쓴다([MB-D043](decisions.md#1-확정-결정), Flyway `V20261129_2`). 도입 근거(Issue #46 측정, 조건마다 3회 중앙값): 회원 행 삭제(LOCAL·GOOGLE 모두)마다 FK `fk_member_oauth_accounts_member` 확인이 연결 테이블을 조회한다. 500건 배치 FK 확인 시간은 인덱스 없이 10,000행 25.5~39.0ms, 50,000행(연결 10,000행) 261.8~295.1ms였고, 인덱스가 있으면 10,000행 13.0~13.3ms, 50,000행 27.8~32.9ms였다(배치 DELETE 전체는 50,000행 316~359ms → 75~91ms). 1,000행에서는 차이가 잡음 수준이었다. `updateEmail`은 Seq Scan(50,000행 0.61ms, 버퍼 135)에서 Index Scan(0.08ms, 버퍼 17)으로, `deleteLinksOf`도 Index Scan으로 바뀐다. 인덱스 크기는 1,000·10,000·50,000행에서 16·64·240kB(연결 테이블 24·200·992kB)다. `deleteLink`는 기존 UNIQUE(provider, provider_user_id)를 쓴다(10,000행 이상).

## 3. 공개 API

- `com.yhs.livestreaming.member.app.api.MemberQueryApi`(Spring Bean, 구현은 `app.profile.MemberQueryService`, 읽기 전용 트랜잭션, [MB-D029](decisions.md#1-확정-결정)·[MB-D042](decisions.md#1-확정-결정)):
  - `findById(long)` → `Optional<MemberSummary>`
  - `findAllByIds(Collection<Long>)` → `List<MemberSummary>`: 최대 `MAX_BATCH_SIZE`(100)개(중복 포함, 넘으면 `IllegalArgumentException`), 빈 목록이면 조회 없이 빈 결과, 없는 ID는 빠지고 같은 ID는 한 번, 순서 보장 없음
  - `isActive(long)`: ACTIVE일 때만 참
- `MemberSummary(memberId, nickname, role, accountStatus)`: role은 문자열(`AuthenticatedMember.role`과 같은 값, G-D006), accountStatus는 공개 enum `MemberAccountStatus`(PENDING·ACTIVE·DISABLED). email·username은 없다.
- 다른 모듈은 이 패키지만 참조한다. `app` 모듈 테스트 `ModuleBoundaryTest`(ArchUnit)가 검사한다([G-D015](../policy.md#3-공통-결정-이력)).

## 4. 다른 모듈 의존

- global: `ErrorCode`·`BusinessException`·`TooManyRequestsException`(오류), `PublicEndpointContributor`(공개 경로), `BaseTimeEntity`·`GlobalJpaConfig`(JPA 공통), OpenAPI `ProblemDetail` 스키마, `AccessTokenIssuer`·`AccessTokenRoles`(JWT), `LoginSessionVerifier`·`LoginSessionStoreUnavailableException`·`AuthCookieNames`(인증 계약), `CsrfTokenRenewer`(CSRF 갱신), `Clock`.

## 5. 데이터 모델

- 원본: Flyway `modules/member/src/main/resources/db/migration/V20261126_1__member_create_members.sql`, `V20261129_1__member_admin_actions.sql`(감사 이력, #39), `V20261129_2__member_oauth_accounts_member_id_index.sql`(연결 행 `member_id` 인덱스, #46). 버전 번호는 날짜형(`V<yyyymmdd>_<순번>`)으로 모듈 사이 충돌을 피한다.

| 테이블 | 컬럼(타입, NULL) | 제약 |
| --- | --- | --- |
| `members` | `id` BIGINT IDENTITY PK, `username` VARCHAR(50) NULL, `password_hash` VARCHAR(255) NULL, `email` VARCHAR(255) NOT NULL, `email_verified` BOOLEAN NOT NULL, `nickname` VARCHAR(50) NOT NULL, `role` VARCHAR(20) NOT NULL, `account_type` VARCHAR(20) NOT NULL, `account_status` VARCHAR(20) NOT NULL, `created_at`·`updated_at` TIMESTAMPTZ NOT NULL | UNIQUE `uk_members_username`(username). CHECK `ck_members_account_type`(LOCAL·GOOGLE), `ck_members_account_status`(PENDING·ACTIVE·DISABLED), `ck_members_local_credentials`(LOCAL이면 username·password_hash 필수). 부분 유니크 인덱스 `ux_members_local_email`(email, `account_type='LOCAL'`) |
| `member_admin_actions` | `id` BIGINT IDENTITY PK, `target_member_id` BIGINT NOT NULL, `actor_member_id` BIGINT NOT NULL, `action` VARCHAR(20) NOT NULL, `before_value` VARCHAR(20) NOT NULL, `after_value` VARCHAR(20) NOT NULL, `reason` VARCHAR(200) NOT NULL, `created_at` TIMESTAMPTZ NOT NULL | FK `fk_member_admin_actions_target`·`fk_member_admin_actions_actor`(→ members), CHECK `ck_member_admin_actions_action`(STATUS_CHANGE·ROLE_CHANGE), INDEX `ix_member_admin_actions_target`(target_member_id, id DESC). 추가만 한다(MB-D037 ⑤) |
| `member_oauth_accounts` | `id` BIGINT IDENTITY PK, `member_id` BIGINT NOT NULL, `provider` VARCHAR(30) NOT NULL, `provider_user_id` VARCHAR(255) NOT NULL, `email` VARCHAR(255) NULL, `created_at` TIMESTAMPTZ NOT NULL | FK `fk_member_oauth_accounts_member`, UNIQUE `uk_member_oauth_accounts_provider_user`(provider, provider_user_id), INDEX `ix_member_oauth_accounts_member_id`(member_id, [MB-D043](decisions.md#1-확정-결정)) |

- 명세와 다른 점: 명세 3.2는 `member_oauth_accounts.member_id`의 NULL 허용 여부를 적지 않았다. 연결 행은 반드시 회원에 속하므로 NOT NULL로 두었다. 엔티티는 `OAuthAccount`(BE-05, Issue #21)이고 스키마 변경은 없었다.

## 6. REST API

| Method | 경로 | 접근 | 성공 | 오류 |
| --- | --- | --- | --- | --- |
| POST | `/api/v1/auth/signup` | 공개(CSRF) | 201 `SignupResponse(memberId, accountStatus=PENDING)`, 토큰 없음 | 400 `COMMON_INVALID_INPUT` + `errors[]`, 400 `MEMBER_PASSWORD_BREACHED`(`errors[]` 없음), 403 `AUTH_CSRF_INVALID`, 409 `MEMBER_USERNAME_DUPLICATE`·`MEMBER_EMAIL_DUPLICATE`, 429 `COMMON_TOO_MANY_REQUESTS`, 503 `MEMBER_PASSWORD_CHECK_UNAVAILABLE`(`errors[]` 없음, [MB-D010](decisions.md#1-확정-결정))·`COMMON_RATE_LIMIT_UNAVAILABLE` |
| POST | `/api/v1/auth/login` | 공개(CSRF) | 200 `OtpRequiredResponse(status=OTP_REQUIRED, otpExpiresAt)` + `__Host-yhs_otp` | 400 `COMMON_INVALID_INPUT`, 401 `AUTH_LOGIN_FAILED`, 403 `MEMBER_ACCOUNT_DISABLED`·`AUTH_CSRF_INVALID`, 429 `AUTH_LOGIN_TEMPORARILY_BLOCKED`·`AUTH_OTP_RATE_LIMITED`·`COMMON_TOO_MANY_REQUESTS`, 503 `MEMBER_OTP_DELIVERY_UNAVAILABLE`·`AUTH_SESSION_STORE_UNAVAILABLE`·`COMMON_RATE_LIMIT_UNAVAILABLE` |
| POST | `/api/v1/auth/otp/resend` | 공개(CSRF, Challenge 쿠키) | 200 `OtpRequiredResponse` | 401 `AUTH_OTP_CHALLENGE_INVALID`, 403 `AUTH_CSRF_INVALID`, 429 `AUTH_OTP_RATE_LIMITED`·`COMMON_TOO_MANY_REQUESTS`, 503 |
| POST | `/api/v1/auth/otp/verify` | 공개(CSRF, Challenge 쿠키) | 200 `LoginSuccessResponse(memberId, role, accessTokenExpiresAt)` + `__Host-yhs_at`·`__Secure-yhs_rt`·새 `XSRF-TOKEN`, Challenge 쿠키 삭제 | 400 `COMMON_INVALID_INPUT`, 401 `AUTH_OTP_MISMATCH`·`AUTH_OTP_EXPIRED`·`AUTH_OTP_CHALLENGE_INVALID`·`AUTH_LOGIN_FAILED`, 403 `MEMBER_ACCOUNT_DISABLED`·`AUTH_CSRF_INVALID`, 429 `AUTH_OTP_RATE_LIMITED`·`COMMON_TOO_MANY_REQUESTS`, 503(인증 쿠키 없음) |
| POST | `/api/v1/auth/refresh` | 공개(CSRF, Refresh 쿠키, IP 제한) | 200 `LoginSuccessResponse` + 새 `__Host-yhs_at`·`__Secure-yhs_rt`(CSRF 토큰은 그대로) | 401 `AUTH_REFRESH_INVALID`·403 `MEMBER_ACCOUNT_DISABLED`(둘 다 Access·Refresh 쿠키 삭제), 403 `AUTH_CSRF_INVALID`, 429 `COMMON_TOO_MANY_REQUESTS`, 500 `COMMON_INTERNAL_ERROR`(회원 조회 장애), 503 `COMMON_RATE_LIMIT_UNAVAILABLE`(IP 제한 단계)·`AUTH_SESSION_STORE_UNAVAILABLE`(세션 저장소 단계). 401·403(회원 상태) 외에는 쿠키 유지 |
| GET | `/api/v1/auth/oauth2/authorization/google` | 공개(OAuth 체인, IP 제한) | 302 Google 인가 + `__Host-yhs_oauth`(Lax) | 302 `/login?error=rate_limited`·`temporarily_unavailable` |
| GET | `/api/v1/auth/oauth2/code/google` | 공개(OAuth 체인, state+쿠키, IP 제한=login) | 302 OTP 화면 + `__Host-yhs_otp`, `__Host-yhs_oauth` 삭제(인증 쿠키 없음) | 302 `/login?error=` oauth_failed·oauth_email_unverified·account_disabled·rate_limited·otp_delivery_failed·temporarily_unavailable |
| GET | `/api/v1/members/me` | 인증(Access 쿠키) | 200 `MemberProfileResponse(memberId, accountType, username(GOOGLE null), email, emailVerified, nickname, role, accountStatus)` | 401 `AUTH_UNAUTHENTICATED`(인증 없음·세션 없음, 또는 회원 없음·PENDING이면 세션 폐기+인증 쿠키 삭제), 403 `MEMBER_ACCOUNT_DISABLED`(세션 폐기+인증 쿠키 삭제), 503 `AUTH_SESSION_STORE_UNAVAILABLE` |
| PATCH | `/api/v1/members/me` | 인증(Access 쿠키, CSRF) | 200 `MemberProfileResponse`(닉네임만 수정, ACTIVE 조건 UPDATE) | 400 `COMMON_INVALID_INPUT`+`errors[]`(닉네임 MB-D008), 401·403·503은 GET과 같음, 403 `AUTH_CSRF_INVALID` |
| PUT | `/api/v1/members/me/password` | 인증(Access 쿠키, CSRF) | 204(쿠키·CSRF 그대로, 같은 회원의 다른 세션 폐기) | 400 `MEMBER_CURRENT_PASSWORD_MISMATCH`·`COMMON_INVALID_INPUT`+`errors[]`(newPassword)·`MEMBER_PASSWORD_BREACHED`·`MEMBER_PASSWORD_CHANGE_NOT_ALLOWED`, 401 `AUTH_UNAUTHENTICATED`, 403 `MEMBER_ACCOUNT_DISABLED`·`AUTH_CSRF_INVALID`, 409 `MEMBER_PASSWORD_CHANGE_CONFLICT`, 429 `MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED`, 503 `AUTH_SESSION_STORE_UNAVAILABLE`·`MEMBER_PASSWORD_CHECK_UNAVAILABLE` |
| POST | `/api/v1/auth/password-reset` | 공개(CSRF, IP 제한) | 202(본문 없음, 계정 유무와 무관) | 400 `COMMON_INVALID_INPUT`(이메일 형식), 403 `AUTH_CSRF_INVALID`, 429 `COMMON_TOO_MANY_REQUESTS`, 503 `COMMON_RATE_LIMIT_UNAVAILABLE` |
| POST | `/api/v1/auth/password-reset/confirm` | 공개(CSRF, IP 제한) | 204(모든 세션 폐기, 자동 로그인 없음) | 400 `MEMBER_PASSWORD_RESET_TOKEN_INVALID`·`COMMON_INVALID_INPUT`+`errors[]`(newPassword)·`MEMBER_PASSWORD_BREACHED`, 403 `AUTH_CSRF_INVALID`, 429 `COMMON_TOO_MANY_REQUESTS`, 500 `COMMON_INTERNAL_ERROR`, 503 `AUTH_SESSION_STORE_UNAVAILABLE`·`COMMON_RATE_LIMIT_UNAVAILABLE`·`MEMBER_PASSWORD_CHECK_UNAVAILABLE` |
| POST | `/api/v1/auth/logout` | 공개(CSRF, IP 제한 없음) | 204 + Access·Refresh·Challenge 쿠키 삭제 + 새 `XSRF-TOKEN` | 403 `AUTH_CSRF_INVALID`, 503 `AUTH_SESSION_STORE_UNAVAILABLE`(쿠키·CSRF 유지) |

| POST | `/api/v1/members/me/sessions/revoke-all` | 인증(Access 쿠키, CSRF) | 204 + Access·Refresh·Challenge 쿠키 삭제 + 새 `XSRF-TOKEN`(현재 포함 전체 세션·OTP Challenge 폐기, 재설정 토큰 유지) | 401 `AUTH_UNAUTHENTICATED`, 403 `AUTH_CSRF_INVALID`, 503 `AUTH_SESSION_STORE_UNAVAILABLE`(쿠키·CSRF 유지) |
| GET | `/api/v1/admin/members` | ADMIN(Access 쿠키) | 200 `AdminMemberPageResponse`(items·page·size·totalElements·totalPages, memberId 내림차순), `no-store` | 400 `COMMON_INVALID_INPUT`(page·size·검색어)·`COMMON_BAD_REQUEST`(enum 해석 불가), 401, 403 `AUTH_ACCESS_DENIED`, 503 |
| GET | `/api/v1/admin/members/{memberId}` | ADMIN(Access 쿠키) | 200 `AdminMemberResponse`, `no-store` | 401, 403 `AUTH_ACCESS_DENIED`, 404 `MEMBER_NOT_FOUND`, 503 |
| PUT | `/api/v1/admin/members/{memberId}/status` | ADMIN(Access 쿠키, CSRF) | 200 `AdminMemberResponse`(변경 후), `no-store` | 400 `COMMON_INVALID_INPUT`(status·reason)·`COMMON_BAD_REQUEST`(본문 해석 불가), 401, 403 `AUTH_CSRF_INVALID`·`AUTH_ACCESS_DENIED`, 404 `MEMBER_NOT_FOUND`, 409 `MEMBER_ADMIN_TRANSITION_NOT_ALLOWED`·`MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN`·`MEMBER_LAST_ADMIN_PROTECTED`·`MEMBER_ADMIN_CHANGE_CONFLICT`, 500 `COMMON_INTERNAL_ERROR`, 503 `AUTH_SESSION_STORE_UNAVAILABLE` |
| PUT | `/api/v1/admin/members/{memberId}/role` | ADMIN(Access 쿠키, CSRF) | 200 `AdminMemberResponse`(변경 후), `no-store` | status와 같음 |

- `GET /api/v1/auth/csrf`(CSRF 토큰 초기 발급)는 global이 제공한다([docs/global/module.md](../global/module.md)).
- 요청·응답·오류 스키마의 원본은 `ApiV1AuthSpec`(Swagger)이고, 실제 응답과의 일치는 `SignupOpenApiIntegrationTest`·`AuthOpenApiIntegrationTest`·`SignupApiIntegrationTest`·`LoginApiIntegrationTest`로 확인한다.
