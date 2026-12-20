# global — module

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

- 패키지: 도메인 모듈의 `in·app·domain·out` 대신 기능별 패키지를 쓴다. global은 업무 규칙이 없는 공통 기반이라서다.

| 패키지 | 내용 | 결정 |
| --- | --- | --- |
| `error` | `ErrorCode`(오류 코드 계약), `CommonErrorCode`, `BusinessException`, `GlobalExceptionHandler`(ProblemDetail + code + errors[]) | G-D003 |
| `security` | `GlobalSecurityConfig`(stateless 기본 체인, CSRF·Access 쿠키 필터 등록), `PublicEndpoint`·`PublicEndpointContributor`(모듈별 공개 경로), 401·403 처리기(MVC 예외 처리기로 위임) | G-D004, G-D005, G-D011, G-D014 |
| `security.csrf` | `CsrfConfig`(쿠키 저장소), `SpaCsrfTokenRequestHandler`(6.5 문서 구성), `CsrfTokenController`(`GET /api/v1/auth/csrf`), `CsrfTokenRenewer`(공개 API) | G-D014 |
| `security.jwt` | `JwtProperties`, `JwtConfig`, `JwtAccessTokenService`, `AccessTokenIssuer`(공개 API)·`AccessTokenVerifier`, `AccessTokenRoles`, `AccessTokenAuthenticationFilter`, `IssuedAccessToken`, `AccessTokenClaims` | MB-D012, G-D006, G-D007 |
| `auth` | `AuthenticatedMember`, `AccessTokenExpiry`(인증 결과 details, 검증한 토큰 만료 시각만, G-D023), `@CurrentMember`와 리졸버, `LoginSessionVerifier`(포트)·`LoginSessionStatus`·`LoginSessionStoreUnavailableException`, `AuthCookieNames`(Access 쿠키 이름만. member 경로에 묶인 Refresh·Challenge 쿠키는 member가 정의) | G-D006, G-D007, MB-D013 |
| `openapi` | 공통 `OpenAPI`(보안 스킴 `accessTokenCookie`·`csrfHeader`), `ProblemDetail` 오류 스키마(`OpenApiCustomizer`), 문서가 켜졌을 때만 문서 경로 공개 | G-D008, G-D012, MB-D013, G-D014 |
| `persistence` | `GlobalJpaConfig`(`@EnableJpaAuditing`), `BaseTimeEntity`(`created_at`·`updated_at` TIMESTAMPTZ를 감사 기능으로 채움) | G-D010 |
| `time` | `TimeConfig`(`Clock`, 다른 Bean이 없을 때 UTC 시스템 시계) | — |
| `scheduling` | `GlobalSchedulingConfig`(`@EnableScheduling`, 앱 전체 한 번. 각 작업의 자동 실행 여부는 모듈 설정. 공용 `taskScheduler`를 Boot `ThreadPoolTaskSchedulerBuilder`로 직접 등록: STOMP 브로커의 `messageBrokerTaskScheduler`가 있으면 Boot 자동 구성이 공용 스케줄러를 만들지 않기 때문, CH-BE-03) | G-D016 |

- OpenAPI 보안 스킴: BE-01에서는 정의하지 않았고 BE-03(MB-W05)에서 cookie 방식 `accessTokenCookie`(`__Host-yhs_at`, [MB-D013](../member/decisions.md#1-확정-결정))와 CSRF 헤더 `csrfHeader`(`X-XSRF-TOKEN`)를 정의했다. Bearer 스킴은 넣지 않는다(Issue #8 범위 변경, 2026-11-26 사용자 결정).

## 2. As-Is

2026-11-26, 브랜치 `feature/13-member-login-otp` 기준(공통 기반 #8, JPA 공통 #10, CSRF·JWT #13).

- 산출물: `:app:build`가 만든 WAR 2개(실행 가능, plain)의 `WEB-INF/lib`에 `yhs-live-streaming-global-0.0.1-SNAPSHOT.jar`가 들어간다(2026-11-26 확인).
- 빌드: [modules/global/build.gradle.kts](../../backend/modules/global/build.gradle.kts) — `yhs.domain-module-conventions`, `api`로 `spring-boot-starter-webmvc`·`-security`·`-validation`·`-data-jpa`, `implementation`으로 springdoc 3.1.1·`spring-security-oauth2-jose`(Nimbus). `app`이 `implementation(project(":modules:global"))`로 조립한다.
- 빌드 검사: `yhs.java-conventions`가 실행·테스트 클래스패스의 Boot·Framework 모듈 버전이 하나인지 검사한다(G-D012, GL-T011). 의존성 해석 시점(`afterResolve`)에 실패하므로 IDE의 Gradle 동기화도 같은 메시지로 실패한다.
- 검증 오류: `@Valid @RequestBody`(MethodArgumentNotValid), `@RequestParam`·`@PathVariable` 제약(HandlerMethodValidation), `@Validated` 빈의 메서드 인자 위반(ConstraintViolation, 경로에 PARAMETER 노드)을 400 `COMMON_INVALID_INPUT` + `errors[]`로 응답한다. 반환값 위반(컨트롤러 반환값의 `HandlerMethodValidationException.isForReturnValue()`, `@Validated` 빈의 반환값)·객체(엔티티 저장 직전 등) 검증 위반은 서버 쪽 문제라 500 `COMMON_INTERNAL_ERROR`다. 객체 수준(클래스 제약) 오류는 아직 `errors[]`에 넣지 않는다(클래스 제약을 쓰는 코드가 없음).
- 설정: `app/src/main/resources/application.yml` — `springdoc.api-docs.enabled`·`swagger-ui.enabled` = `${SPRINGDOC_ENABLED:false}`, `spring.autoconfigure.exclude`로 Boot 기본 계정(`UserDetailsServiceAutoConfiguration`) 제외(G-D013).
- 코드: 1장 표의 클래스가 모두 있다. `LoginSessionVerifier` 구현은 member `RedisLoginSessionStore`다.
- CSRF(G-D014): `CookieCsrfTokenRepository.withHttpOnlyFalse()`(Path=/, cookieCustomizer로 Secure·SameSite=Strict, Domain 미지정) + `SpaCsrfTokenRequestHandler`(응답에 노출하는 토큰은 XOR로 가리고, `X-XSRF-TOKEN` 헤더는 쿠키 원문과 비교). 6.5 문서 예시의 "매 요청 지연 토큰 로드"는 넣지 않았다: 초기 토큰은 `GET /api/v1/auth/csrf`로만 발급한다(BE-03 3라운드 Q4). 무시 경로가 없어 공개 POST도 보호된다. 거부는 403 `AUTH_CSRF_INVALID`. `CsrfTokenRenewer`는 같은 이름·Path의 새 쿠키 하나로 덮어쓴다(삭제 쿠키를 따로 보내지 않음). CSRF 설정의 세션 인증 전략은 `NullAuthenticatedSessionStrategy`다(Issue #17): 기본 `CsrfAuthenticationStrategy`가 Access 쿠키로 인증된 상태 변경 요청마다 `XSRF-TOKEN` 삭제 쿠키를 보내던 것을 막는다. CSRF 토큰 갱신은 로그인 최종 성공·로그아웃에서 `CsrfTokenRenewer`로만 한다(GL-T018, MB-D020, MB-D022). MockMvc의 `Set-Cookie` 문자열은 Servlet `Cookie` 속성(SameSite)을 쓰지 않아, 테스트는 `Cookie` 객체 속성으로 확인한다.
- Access Token(MB-D012): `JwtAccessTokenService`가 `NimbusJwtEncoder`(kid가 있는 `OctetSequenceKey`)·`NimbusJwtDecoder.withSecretKey(...).macAlgorithm(HS256)`로 발급·검증한다. 검증기는 `JwtTimestampValidator(Duration.ZERO)` + `JwtIssuerValidator` + 필수 Claim 검사(`kid`·`aud`·`exp` 미래·`sid`·`role`·`sub`). Spring `Jwt` 빌더가 `iat`가 없으면 `exp-1초`로 채우므로 `iat` 존재는 토큰 원문(`SignedJWT`)으로 확인한다. 실패 이유는 밖으로 내보내지 않는다.
- Access 쿠키 필터: `AccessTokenAuthenticationFilter`를 `GlobalSecurityConfig`가 `new`로 `AnonymousAuthenticationFilter` 앞에 한 번 등록한다(Bean이 아니라 서블릿 필터로 중복 등록되지 않음). 세션 저장소 예외는 `HandlerExceptionResolver`로 넘겨 503 ProblemDetail로 응답하고 체인을 멈춘다. 단 공개 경로면 인증 주체 없이 계속한다(G-D018). 인증에 성공하면 Authentication details에 `AccessTokenExpiry(claims.expiresAt())`를 넣는다(G-D023, 토큰 값·다른 클레임은 넣지 않음. 사용처 chat WebSocket SEND 재검증 CH-D016). 공개 경로 판정은 `permitAll`과 같은 `OrRequestMatcher`(`PathPatternRequestMatcher`, 메서드 포함)를 `GlobalSecurityConfig`가 만들어 필터에 넘긴다.
- 오류 코드: `COMMON_INVALID_INPUT`(400 검증), `COMMON_INTERNAL_ERROR`(500), `AUTH_UNAUTHENTICATED`(401), `AUTH_ACCESS_DENIED`(403), `AUTH_CSRF_INVALID`(403), `COMMON_TOO_MANY_REQUESTS`(429, `TooManyRequestsException`이면 `Retry-After` 초 올림·최소 1), `AUTH_SESSION_STORE_UNAVAILABLE`(503), `COMMON_RATE_LIMIT_UNAVAILABLE`(503). 프레임워크가 만든 오류는 `COMMON_<HTTP 상태 이름>`(예: `COMMON_NOT_FOUND`, `COMMON_BAD_REQUEST`).
- 설정: `auth.jwt.key`·`key-id`(환경변수 `AUTH_JWT_KEY`·`AUTH_JWT_KEY_ID`, 기본값 없음, 256비트·키 ID 형식이 아니면 기동 실패).
- JPA 공통(GL-W06, Issue #10): global이 `spring-boot-starter-data-jpa`를 `api`로 내놓는다. 감사 기능 동작은 member 영속성 테스트(MB-T010)가 확인한다.
- 관리 화면(JSP, BC-W05 Issue #71 작업 트리, [G-D021](../policy.md#3-공통-결정-이력)): `security.manage` 패키지 — `ManagePaths`(`/manage/**` PathPattern 매처,
  `/management`·`/manage-other` 제외), `ManageResult`(PRG 결과 코드 허용 목록), `ManageExceptionResolver`(`/manage/**`만 처리: 미인증은 GET·HEAD 302 /
  그 밖 303 `/login?from=…`, 403·404·500·503(세션 저장소 장애)은 실제 상태 코드로 `error/manage-error.jsp` forward. 다른 경로는 null을 돌려 기존
  `GlobalExceptionHandler`가 처리), `ManageWebConfig`(`extendHandlerExceptionResolvers`로 그 처리기를 맨 앞에 둠). `GlobalSecurityConfig`는 FORWARD 디스패치
  이면서 `/WEB-INF/views/**`인 요청만 허용한다(내장 Tomcat은 forward에도 인가를 다시 적용. 클라이언트 직접 요청은 기존 규칙). 그래서 View의 인가는
  원래 요청 경로의 규칙이 정한다: 공개 경로의 Controller가 JSP View를 돌려주면 그 JSP도 인증 없이 렌더링된다. `SpaCsrfTokenRequestHandler`는
  폼 `_csrf`의 XOR 해제 결과가 올바른 UTF-8이 아니면(Spring이 `IllegalArgumentException`) 토큰 없음으로 보고 403이 되게 한다(`SpaCsrfTokenRequestHandlerTest`).
- 관리 화면 컨테이너 오류(BC-W13 Issue #78 작업 트리, [G-D022](../policy.md#3-공통-결정-이력)): `security.manage.ManageErrorDispatchMatcher`는
  ERROR 디스패치이면서 `jakarta.servlet.error.request_uri`에서 context path를 세그먼트 경계로 뗀 값이 `ManagePaths.matchesPath`인 요청 중
  ① 최초 진입(실제 대상 `/error`, `matchesEntry`) 또는 ② 처리 중 내부 렌더링(유효한 처리 표지 + 실제 대상이 `ManageExceptionResolver.ERROR_VIEW`
  하나, G-D022 (5))에 일치한다. 내장 Tomcat에서 ERROR 디스패치 안의 forward는 디스패치 종류가 ERROR로 보이므로 ②가 있어야 오류 JSP를 그린다.
  `ManageErrorPageFilter`는 최초 진입에만 처리 표지(비공개 고정 객체, 같은 객체인지로 비교해 이름만 같은 속성은 무효)를 붙이고 `try/finally`로
  처리 뒤 지운 다음, 원래 상태 코드(4xx·5xx가 아니면 500)로 `ManageExceptionResolver.render`를 써서 오류 JSP forward한다. 다음 처리로 넘기지 않고,
  ②는 그대로 넘긴다. commit된 응답은 로그만, 처리 중 재진입은 다시 그리지 않고, forward 실패는 다시 던지지 않는다. `GlobalSecurityConfig`는 같은
  매처 인스턴스로 permitAll하고 필터를 `AuthorizationFilter` 뒤에 한 번만 등록한다(Bean 아님). 오류 View 경로와 내부 렌더링 조건은 `security.manage`
  안에 있고 `GlobalSecurityConfig`는 View를 모른다(`ERROR_VIEW`는 패키지 내부, JSP forward 규칙은 FORWARD + `/WEB-INF/views/**`만). `render`는
  `RuntimeException`도 잡는다. 테스트: global `ManageErrorDispatchMatcherTest`(내부 렌더링 허용·표지 없음·위조 표지·다른 대상·관리 밖 URI·비 ERROR
  불허)·`ManageErrorPageFilterTest`(표지 유효 범위·내부 렌더링 통과·재진입), app `ManageErrorDispatchIntegrationTest`(RANDOM_PORT, ERROR 디스패치
  기록 필터로 실제 디스패치 확인).
- 모듈 공통화(RF-02, Issue #217): `paging.PageArgs`는 broadcast·comment·member(관리자 목록)가 따로 두던 페이지 인자 검증을 합친 것이다.
  범위 밖 detail은 셋 모두 "페이지 번호는 0 이상, 크기는 1~{max}이고 번호×크기는 2147483647 이하여야 합니다."다(관리자 목록만 문구가
  바뀌었다). `error.ProblemResponses`는 `GlobalExceptionHandler`와 모듈의 지역 처리기 5곳(broadcast·comment 409, comment 본문 거부,
  member 새 비밀번호 거부, chat 타입 오류)이 같이 쓴다. 응답 필드·값·순서와 `application/problem+json`은 바꾸기 전과 같다.
- 테스트: global 단위 테스트(외부 인프라 없음)와 app 통합 테스트. 건수는 [test-spec.md](test-spec.md) 2장이 원본이다. BE-02부터 app 통합 테스트는 Testcontainers PostgreSQL을 쓰므로 Docker가 필요하다(`testsupport.AppIntegrationTest`). 통합 테스트 전용 엔드포인트는 스캔 범위 밖 패키지 `testsupport`에 있다.

## 3. 공개 API

다른 모듈이 쓰는 타입이다. 이 밖의 클래스는 내부 구현이다.

| 타입 | 쓰는 방법 |
| --- | --- |
| `error.ErrorCode` | 모듈 오류 코드를 이 인터페이스의 enum으로 정의한다(`status()`, `code()`) |
| `error.BusinessException` | `throw new BusinessException(errorCode, detail)` → 해당 상태의 ProblemDetail. detail에 민감 정보 금지 |
| `error.CommonErrorCode` | 모듈이 같이 쓰는 공통 코드(`INVALID_INPUT`·`INTERNAL_ERROR`·`TOO_MANY_REQUESTS` 등, G-D003). 모듈 고유 오류는 모듈 enum으로 둔다 |
| `error.ProblemResponses` | 모듈의 지역 `@ExceptionHandler`가 오류 응답을 만들 때 쓴다. `of(errorCode, detail)` → 상태·detail·`code`, `invalidInput(errors)` → 400 `COMMON_INVALID_INPUT` + `errors[]`(`field`·`message`). global 처리기와 같은 형식이다(RF-02 F04) |
| `paging.PageArgs` | `PageArgs.of(page, size, defaultSize, maxSize)` → 검증한 0 기준 페이지 번호·크기. 없으면 0·기본 크기, 범위 밖(번호 < 0, 크기 1~max 밖, 번호×크기 > `Integer.MAX_VALUE`)은 400 `COMMON_INVALID_INPUT`. 기본·최대 크기는 모듈이 정한다(RF-02 F02) |
| `security.PublicEndpointContributor` / `PublicEndpoint` | 인증 없이 열 경로를 Bean으로 등록한다. 등록하지 않은 경로는 인증 필요 |
| `auth.AuthenticatedMember` / `@CurrentMember` | 컨트롤러 인자 `@CurrentMember AuthenticatedMember member`. 인증 주체가 없으면 401 |
| `auth.LoginSessionVerifier` / `LoginSessionStatus` | member가 구현한다. 결과는 `ACTIVE`만 통과다. 계약은 인터페이스 Javadoc과 G-D007 |
| `auth.LoginSessionStoreUnavailableException` | member가 인증에 쓰는 Redis 저장소(세션·OTP·요청 제한·OAuth state 등)의 장애를 던지면 503(공개 경로는 G-D018). 메시지는 응답에 쓰지 않는다 |
| `auth.AccessTokenExpiry` | 인증 결과 details. 검증한 Access Token 만료 시각만 담는다. 값이 없거나 타입이 다르면 쓰는 쪽이 실패로 처리한다(G-D023) |
| `openapi.OpenApiConfig.PROBLEM_DETAIL_SCHEMA` / `ACCESS_TOKEN_COOKIE_SCHEME` / `CSRF_HEADER_SCHEME` | API Spec의 오류 응답 스키마 이름과 보안 스킴 이름(Access 쿠키, CSRF 헤더) |
| `security.manage.ManagePaths` | 관리 화면(JSP) 경로 상수 `HOME`(`/manage`)과 `/manage/**` 판정. 관리 화면 Controller의 `@GetMapping` 경로에 쓴다([G-D021](../policy.md#3-공통-결정-이력)) |
| `security.manage.ManageResult` | PRG 결과 코드 허용 목록. `fromCode(쿼리 값)`이 비어 있지 않을 때만 화면에 결과 문구를 보인다([BC-D035](../broadcast/decisions.md#1-확정-결정)) |
| `persistence.BaseTimeEntity` | 엔티티가 상속하면 `created_at`·`updated_at`이 자동으로 채워진다. 테이블에 두 컬럼(TIMESTAMPTZ NOT NULL)을 둔다 |
| `error.TooManyRequestsException` | `throw new TooManyRequestsException(errorCode, detail, retryAfter)` → 429 + `Retry-After` |
| `auth.AuthCookieNames` | Access Token 쿠키 이름(`__Host-yhs_at`) |
| `security.jwt.AccessTokenIssuer` | `issue(memberId, role, sessionId, sessionExpiresAt)` → `IssuedAccessToken(value, expiresAt)`(`toString()`은 값을 가린다). 만료는 15분과 세션 절대 만료 중 이른 쪽 |
| `security.jwt.AccessTokenRoles` | `role` Claim 허용 값을 Bean으로 넘긴다(member가 `MemberRole`로 제공) |
| `security.csrf.CsrfTokenRenewer` | 인증 상태가 바뀐 응답에서 `renew(request, response)`로 새 `XSRF-TOKEN`을 준다 |

## 4. 다른 모듈 의존

- 없음. global은 도메인 모듈에 의존하지 않는다. 도메인 모듈이 global에 의존한다.

## 5. 데이터 모델

- 해당 없음 (영속 데이터 없음)
