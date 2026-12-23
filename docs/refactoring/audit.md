# refactoring — audit

기존 5개 모듈과 Frontend의 코드·문서 실사 발견 항목(`RF-F##`)을 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 분류 기준

[RF-D011](decisions.md#1-확정-결정) (2)를 따른다. 발견 항목마다 근거(파일·위치), 담당 Issue(RF-02~RF-08), 분류를 적는다.

| 분류 | 뜻 | 함께 적을 것 |
| --- | --- | --- |
| 결함 | 현재 정책·계약 위반이 재현이나 근거로 확인됐다. 심각하면 순서와 관계없이 먼저 처리한다([RF-D001](decisions.md#1-확정-결정) (6)) | 위반한 정책·계약 ID, 재현·근거 |
| 개선 | 근거가 확인돼 담당 Issue에서 고친다 | 완료 기준 |
| 측정 후 판단 | 기준선·전후 측정으로 개선 여부를 정한다 | 판단에 쓸 기준선 지표([regression-log.md](regression-log.md)) |
| 유지 | 지금 구현이 적절해 바꾸지 않는다 | 유지 근거 |

공통화 후보는 강제로 공통화하지 않는다([RF-D005](decisions.md#1-확정-결정)).

## 2. 발견 항목

2026-12-19 기준(`origin/main` ff19ecc) RF-01 실사 결과다. 결함으로 확인된 항목은 없다(정책·계약 위반을 재현이나 근거로 확인한 것 0건).
"확인 수준"은 근거를 코드·문서에서 직접 확인했으면 `확인`, 코드만 읽고 동작·비용을 재현하지 않았으면 `추정`이다. 판단 지표의 기준선은
[regression-log.md](regression-log.md) 2장이다. "측정 후 판단" 항목의 지표 가운데 기준선에 값이 없는 것
(표에 "담당 Issue에서 먼저 측정"으로 표시)은 [RF-D011](decisions.md#1-확정-결정) (3)의 기준선 대상 밖이므로, 담당 Issue가 변경 전에 같은 조건으로
먼저 잰다.

경로 줄임: `BE/<module>/`는 `backend/modules/<module>/src/main/java/com/yhs/livestreaming/<module>/`, `FE/`는 `frontend/src/`,
`ArchTest`는 `backend/app/src/test/java/com/yhs/livestreaming/architecture/ModuleBoundaryTest.java`다.

### 2.1 RF-02 BE 모듈 경계·Global 공통화

| ID | 항목 | 근거 | 분류 | 완료 기준·판단 지표·유지 근거 | 확인 수준 |
| --- | --- | --- | --- | --- | --- |
| RF-F01 | ArchUnit 규칙이 일부 모듈에만 있다. 공개 API 규칙은 member·broadcast·chat만, 계층 규칙은 `broadcast.in`만 있다(streaming·comment 공개 API, `in → app → domain`·`app ↛ out` 없음). 현재 위반은 없다 | `ArchTest` `ONLY_MEMBER_PUBLIC_API`·`ONLY_BROADCAST_PUBLIC_API`·`ONLY_CHAT_PUBLIC_API`·`BROADCAST_ENTRY_USES_APP_LAYER` | 개선 | 모든 모듈에 공개 API·계층 규칙 적용(RF-W02). `in`이 `domain` Enum을 직접 참조하는 것(예: `BE/member/in/dto/AdminMemberResponse.java`, BC-D072 (5)가 허용한 broadcast DTO)의 허용 여부를 규칙에 명시 | 확인 |
| RF-F02 | 페이지 인자 검증 `PageArgs`가 같은 코드로 두 번, 관리자 회원 목록에 같은 검사가 한 번 더 있다 | `BE/broadcast/app/BroadcastService.java` `PageArgs`, `BE/comment/app/CommentListService.java` `PageArgs`, `BE/member/app/admin/AdminMemberQueryService.java` | 개선 | 기술적 인자 검증만 공통화하고 한도·기본값은 모듈 상수로 둔다. 또는 유지 근거 기록([RF-D005](decisions.md#1-확정-결정)) | 확인 |
| RF-F03 | 페이지 응답 record가 같은 모양(items·page·size·totalElements·totalPages)으로 4개다 | `PublicBroadcastPageResponse`, `MyBroadcastPageResponse`, `CommentPageResponse`, `AdminMemberPageResponse` | 개선 | 공통화하면 OpenAPI 스키마 이름이 바뀐다. RF-W05 스냅샷은 RF-W02 병합 뒤([RF-D002](decisions.md#1-확정-결정)). `@Schema` 설명 유지 방식 결정 | 확인 |
| RF-F04 | 모듈이 ProblemDetail을 직접 조립한다(`forStatusAndDetail` + `setProperty("code")`). 낙관적 잠금 409 변환은 broadcast·comment에 같은 코드로 있다 | `BE/broadcast/in/ApiV1BroadcastController.java`, `BE/comment/in/ApiV1CommentController.java`, `BE/comment/in/CommentContentProblems.java`, `BE/member/in/NewPasswordProblems.java`, `BE/chat/in/ApiV1ChatController.java` | 개선 | global 공개 팩토리 후보. 오류 코드 의미는 모듈에 남긴다 | 확인 |
| RF-F05 | Redis Lua 스크립트 로더 3줄이 member·chat에 따로 있다 | `BE/member/out/redis/RedisLuaScripts.java`, `BE/chat/out/RedisChatPresenceStore.java`, `BE/chat/out/RedisChatSendRateLimiter.java` | 유지 | 책임이 작고 스크립트 경로는 모듈 소유라 공통화하면 결합만 는다([RF-D005](decisions.md#1-확정-결정) (1)) | 확인 |
| RF-F06 | Redis 키 접두어가 모듈별 이름공간이 아닌 것이 있다(member 요청 제한 `ratelimit:`). 다른 키는 `auth:*`·`chat:*`로 나뉜다 | `BE/member/out/redis/RedisKeys.java` `ratelimit:` | 개선 | 키 접두어 정리 또는 유지 근거([RF-D005](decisions.md#1-확정-결정) (3)). 바꾸면 운영 키 이전 영향 검토 | 확인 |
| RF-F07 | global 세션 저장소 예외를 member의 모든 Redis 장애(OTP·요청 제한·OAuth state)에 쓴다. 이름과 쓰임이 다르다 | `LoginSessionStoreUnavailableException` 사용처(`BE/member/out/redis/RedisOtpChallengeStore.java` 등) | 개선 | 503 매핑([G-D018](../policy.md#3-공통-결정-이력))은 유지 | 확인 |
| RF-F08 | 시작 실행기(`ApplicationReadyEvent` + 전용 단일 스레드 스케줄러)가 3벌이고 종료 대기 설정이 다르다(broadcast만 `setAwaitTerminationSeconds` 없음) | `BE/broadcast/in/BroadcastReconciliationRunner.java`, `BE/streaming/in/StreamReconciliationRunner.java`, `BE/chat/in/ChatRetentionCleanupRunner.java` | 개선 | 공통화 또는 유지 근거. 종료 대기 차이의 영향은 추정이므로 테스트로 확인. Clock은 모두 global `TimeConfig`라 유지 | 차이는 확인, 영향은 추정 |
| RF-F09 | SecurityFilterChain 순서가 흩어진 숫자다(`HIGHEST_PRECEDENCE + 100`, `+ 110`) | `BE/member/in/MemberOAuthSecurityConfig.java`, `BE/streaming/in/MediaMtxAuthSecurityConfig.java` | 개선 | global 순서 상수 후보. 체인 순서·인가 결과가 바뀌지 않는 회귀 테스트 | 확인 |
| RF-F10 | 클라이언트 IP 판정의 공개 계약(`ClientIpApi`)을 member `in` 어댑터가 구현하고 chat이 쓴다 | `BE/member/app/api/ClientIpApi.java`, `BE/member/in/ClientIpResolver.java` | 개선 | [MB-D053](../member/decisions.md#1-확정-결정) ④ 결정(global 이동 또는 member 유지와 근거, RF-W02). 결정: member 유지([MB-D054](../member/decisions.md#1-확정-결정), 2026-12-20). 처리 결과는 아래 "RF-02 처리 결과" | 확인 |
| RF-F11 | global `module.md` 3장 공개 API 표에 다른 모듈이 쓰는 `CommonErrorCode`(import 23개 파일)·`LoginSessionStoreUnavailableException`(20개 파일) 등이 없다. member `module.md`의 `app.api` 칸에 `MemberStatusLockApi`가 없다 | `docs/global/module.md` 3장, `docs/member/module.md` 패키지 표 `app.api` 행 | 개선 | 공개 API 표 갱신(RF-W02 완료 기준) | 확인 |
| RF-F12 | 자동 종료·대사 주석과 BC-D064 (4)가 공용 스케줄러를 "Spring Boot 자동 구성"이라고 적지만, 실제로는 global이 `taskScheduler`를 직접 등록한다 | `BE/broadcast/in/BroadcastAutoEndScheduler.java`, `BE/global/scheduling/GlobalSchedulingConfig.java` | 개선 | 주석 정정. 결정 본문은 바꾸지 않고 상태·정정 기록([docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)) | 확인 |
| RF-F13 | 코드 주석이 끝난 작업을 앞으로 할 일처럼 적는다("CH-BE-04가 처리·검증한다") | `BE/chat/app/ChatMessageRepository.java` 클래스 주석 | 개선 | 문구 정리(RF-W08에서 함께 해도 된다) | 확인 |
| RF-F14 | streaming 내부에 UUID 정규화 함수가 3벌이다(반환형이 다름) | `BE/streaming/app/PublishAuthorizationService.java`, `PublishSignalService.java`, `StreamStartService.java` `canonicalUuid` | 개선 | 모듈 내부 정리(global 대상 아님) | 확인 |
| RF-F15 | 실패 추적 클래스 두 개 | `BE/broadcast/app/MaintenanceFailureTracker.java`(대상별 백오프·포기), `BE/streaming/app/RepeatedFailureLog.java`(로그 양 제한) | 유지 | 책임이 달라 실제 중복이 아니다([RF-D005](decisions.md#1-확정-결정) (1)) | 확인 |
| RF-F16 | comment `app` 포트가 Spring Data `Page`를 드러낸다(broadcast도 같다) | `BE/comment/app/CommentRepository.java` | 유지 | 두 모듈이 같은 방식이고 바꿔도 이득이 작다 | 추정 |

**RF-02 처리 결과**(Issue #217, 2026-12-20). 유형: 경계 강화·공통화·모듈 내부 개선·문서 정비·유지. 테스트 ID와 실행 결과는 각 test-spec과
[regression-log.md](regression-log.md) 1장이다.

| ID | 유형 | 처리 |
| --- | --- | --- |
| RF-F01 | 경계 강화 | streaming·comment 공개 API 규칙(chat 규칙은 이미 `chat.app.api` 기준이라 그대로 둔다), 모든 모듈의 계층 방향 규칙([G-D025](../policy.md#3-공통-결정-이력)), `in`의 영속 저장소 Port 참조 금지(책임으로 판정: 구현체가 `out`에서 DB에 접근하는 Port 11개), `comment.in`의 상태 변경 금지를 더했다. 기존 broadcast 규칙과 fixture는 그대로 둔다(GL-T019). 한계: DB가 아닌 저장소(Redis)에 있는 업무 상태 Port(`LoginSessionStore`·`OtpChallengeStore` 등)는 영속 Port 판정에 들지 않아 `in`이 직접 써도 잡지 못한다. 2026-12-20 기준 그런 사용은 0건이고, 사용이 생기면 검사 확대를 검토한다([G-D025](../policy.md#3-공통-결정-이력) (2)와 같은 방식, S7 뒤 사용자 Q1=a) |
| RF-F02 | 공통화 | global `paging.PageArgs`로 합쳤다. broadcast·comment 응답은 그대로이고 관리자 회원 목록 detail 문구만 같은 문구로 바뀌었다(GL-T025) |
| RF-F03 | 유지 | API 계약(OpenAPI 스키마 이름·필드)을 바꾸지 않으려고 페이지 응답 record 4개를 그대로 둔다. RF-W05 스냅샷 기준은 바뀌지 않는다 |
| RF-F04 | 공통화 | global `error.ProblemResponses`를 공개하고 지역 처리기 5곳과 global 처리기가 쓴다. 응답 필드·값·순서는 바꾸기 전과 같다(GL-T026) |
| RF-F05 | 유지 | 분류 때 판단 그대로(책임이 작고 스크립트 경로가 모듈 소유) |
| RF-F06 | 유지 | 운영 Redis 키(`ratelimit:`)를 바꾸지 않는다. 바꾸면 운영 키 이전이 필요하고 얻는 것은 이름 정리뿐이다 |
| RF-F07 | 문서 정비 | 예외 이름은 503 매핑 계약 때문에 유지하고, Javadoc과 global 공개 API 표에 실제 쓰임(member 인증용 Redis 저장소 전체)을 적었다 |
| RF-F08 | 모듈 내부 개선 | broadcast 대사 실행기에 종료 대기 5초를 더했다(streaming·chat과 같음, BC-T069) |
| RF-F09 | 경계 강화 | 순서 숫자는 각 모듈에 두고, 체인 순서·대표 경로 매칭 회귀 테스트를 더했다(GL-T027). global 순서 상수는 두지 않는다 |
| RF-F10 | 유지 | member에 둔다([MB-D054](../member/decisions.md#1-확정-결정)) |
| RF-F11 | 문서 정비 | global `module.md` 3장에 빠진 공개 타입(`CommonErrorCode`·`LoginSessionStoreUnavailableException`·`LoginSessionStatus`·`AccessTokenExpiry`·OpenAPI 스킴 상수, 새 `ProblemResponses`·`PageArgs`)과 member `app.api`의 `MemberStatusLockApi`를 적고, 병합 전 표기를 고쳤다 |
| RF-F12 | 문서 정비 | 자동 종료·대사 주석(broadcast·streaming)과 BC-T069를 고치고 BC-D064 사실 정정을 broadcast `decisions.md` 3장에 적었다(결정 본문 유지) |
| RF-F13 | 문서 정비 | 주석을 현재 동작(저장소 구현이 충돌 예외로 바꾸고 롤백 대상, CH-D022 (3))으로 고쳤다. RF-W08로 넘기지 않았다 |
| RF-F14 | 모듈 내부 개선 | streaming `app.ConnectionIds` 하나로 합쳤다. 허용·거부 조건과 정규화 결과는 같다(ST-T061) |
| RF-F15 | 유지 | 분류 때 판단 그대로(책임이 다르다) |
| RF-F16 | 유지 | 분류 때 판단 그대로 |

### 2.2 RF-03 Member·Broadcast 정합성·보안

| ID | 항목 | 근거 | 분류 | 완료 기준·판단 지표·유지 근거 | 확인 수준 |
| --- | --- | --- | --- | --- | --- |
| RF-F17 | 예상 회원 확인(G-U03)은 logout-all·탈퇴·댓글 작성에만 있다. 닉네임·비밀번호 변경, 방송 생성·수정·송출에는 없다. 오류 코드 `MEMBER_EXPECTED_MEMBER_MISMATCH`와 엄격 파싱이 member·comment에 따로 있다 | `BE/member/in/ApiV1MemberController.java`, `BE/member/app/ExpectedMemberCheck.java`, `BE/comment/app/CommentCreateService.java`, `BE/comment/app/CommentErrorCode.java` | 개선 | [G-U03](../policy.md#4-공통-미결) 결정과 적용 범위. comment의 중복은 [CM-D024](../comment/decisions.md#1-확정-결정) (3)이 의도한 것이라 결정에 따라 정리. 결정: [G-D026](../policy.md#3-공통-결정-이력)(방송 생성·닉네임 변경 확대, 검증 코드는 모듈별 유지, 오류 코드 의미·409 공통), 처리 결과는 RF-W03에서 기록 | 확인 |
| RF-F18 | 회원 ACTIVE 재확인 기준이 진입점마다 다르다: member refresh·프로필·비밀번호 변경은 같은 판정을 복제, broadcast 생성은 공유 잠금 + ACTIVE([BC-D068](../broadcast/decisions.md#1-확정-결정)), 수정·삭제는 소유자만, comment 쓰기는 ACTIVE, chat SEND는 세션·토큰만([CH-D016](../chat/decisions.md#1-확정-결정)), chat 삭제는 상태를 보지 않는다 | `BE/member/app/login/RefreshService.java`, `BE/member/app/profile/MemberProfileService.java`, `BE/broadcast/app/BroadcastService.java`, `BE/comment/app/CommentChangeService.java`, `BE/chat/app/ChatDeleteService.java` | 개선 | 기준 정리와 차이마다 유지·변경 판정(RF-W03 완료 기준). 모두 문서화된 결정이라 현재는 위반이 아니다 | 확인 |
| RF-F19 | 소유권 판정이 broadcast 안에서 두 방식(403 예외, 결과 Enum)이고 streaming은 소유자 아님·회원 비활성을 모두 403으로 바꾼다 | `BE/broadcast/app/BroadcastService.java` `ownedBroadcast`, `BE/broadcast/app/BroadcastLifecycleService.java`, `BE/streaming/app/StreamStartService.java` | 개선 | 기준 문서화. 코드 통합은 선택 | 확인 |
| RF-F20 | 중복 READY 생성에 멱등 장치가 없다 | `BE/broadcast/app/BroadcastService.java` `create` | 유지 | [BC-D012](../broadcast/decisions.md#1-확정-결정)가 잔여 위험으로 허용. RF-W03에서 재판정 | 확인 |
| RF-F21 | 상태 전이 경쟁(종료·재연결·자동 종료)은 `@Version`, 전이별 트랜잭션, 마감 재확인, DB CHECK로 막는다 | `BE/broadcast/domain/Broadcast.java`, `BE/broadcast/app/BroadcastLifecycleService.java`, 마이그레이션 `V20261201_1` | 유지 | 회귀 테스트(`BroadcastLifecycleConcurrencyIntegrationTest`) 유지 | 확인 |
| RF-F22 | Refresh와 계정 정지가 겹칠 때: 회원 조회는 잠금 없이 하고, 회전 Lua가 세션 존재·관계·만료를 다시 확인해 정지로 지운 세션을 되살리지 않는다 | `BE/member/app/login/RefreshService.java`, `refresh_rotate.lua` | 개선 | RF-W03에서 경합 검증(정지와 refresh 동시 요청)으로 판정한다. 결함으로 확정하거나 코드 변경을 강제하지 않으며, 지금 구현(Lua 회전의 세션 재확인)이 적절하면 유지 결정으로 완료한다([RF-D015](decisions.md#1-확정-결정) (3)) | 추정 |
| RF-F23 | OTP 발급·확인·재발송 경합과 로그인 완료 흐름은 이번 실사에서 깊이 보지 않았다 | `otp_verify`·`otp_issue`·`otp_resend` Lua, `BE/member/app/login/LoginCompletionService.java` | 개선 | RF-W03에서 경합 검증(발급·확인·재발송 동시 요청, 로그인 완료 순서)으로 판정한다. 결함으로 확정하거나 코드 변경을 강제하지 않으며, 지금 구현이 적절하면 유지 결정으로 완료한다([RF-D015](decisions.md#1-확정-결정) (3)) | 추정 |

**RF-03 처리 결과**(Issue #219, 2026-12-20). 유형: 정책 적용·유지(기준 문서화)·회귀 확인·경합 검증. 테스트 ID와 실행 결과는 각
test-spec과 [regression-log.md](regression-log.md) 1장이다.

| ID | 유형 | 처리 |
| --- | --- | --- |
| RF-F17 | 정책 적용 | [G-D026](../policy.md#3-공통-결정-이력)에 따라 닉네임 변경([MB-D055](../member/decisions.md#1-확정-결정))과 방송 생성 REST·관리 화면([BC-D077](../broadcast/decisions.md#1-확정-결정))에 예상 memberId 검증을 더했다. 검증 코드는 모듈별(broadcast `app.ExpectedMemberCheck`·`BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH`)이고 comment의 지역 엄격 파싱도 그대로 둔다. 코드 문자열·409는 GL-T028이 묶고 사용자 문구는 묶지 않는다(G-D026 (5)에 요구 없음). MB-T145, BC-T079·T080 |
| RF-F18 | 유지(기준 문서화) | 진입점별 기준: ① member Refresh·내 정보·닉네임·비밀번호 변경은 각 서비스가 상태를 다시 읽고 ACTIVE가 아니면 그 세션을 폐기한다 ② 방송 생성만 회원 행 공유 잠금 + ACTIVE([BC-D068](../broadcast/decisions.md#1-확정-결정)): 새 자원을 만드는 진입점이라 정지·탈퇴와 직렬화한다 ③ 방송 수정·삭제는 소유자만 본다 ④ comment 쓰기는 ACTIVE ⑤ chat SEND는 세션·토큰([CH-D016](../chat/decisions.md#1-확정-결정)) ⑥ chat 삭제는 상태를 보지 않는다. 공통 바탕: 정지·탈퇴는 세션을 폐기하고([MB-D038](../member/decisions.md#1-확정-결정)·MB-D045) Access 요청은 매번 세션을 확인하므로 정지 뒤 요청은 인증 단계에서 끊긴다. 진입점별 차이는 폐기와 요청이 겹치는 짧은 구간만 다르고 모두 결정 문서에 있어 코드를 바꾸지 않는다 |
| RF-F19 | 유지(기준 문서화) | 기준: broadcast 자기 화면·REST 변경(수정·삭제·관리 화면 조회)은 서비스가 403 예외를 던진다(`ownedBroadcast`). 송출 수명주기(`BroadcastLifecycleService`)는 streaming이 부르는 공개 API라 결과 Enum(`NOT_OWNER` 등)을 돌려주고 응답 변환은 호출 모듈이 한다. streaming은 소유자 아님·회원 비활성을 같은 403으로 합쳐 송출 권한 여부만 알린다. 호출자와 응답 책임이 달라 코드를 합치지 않는다 |
| RF-F20 | 유지 | [BC-D012](../broadcast/decisions.md#1-확정-결정) 그대로. REST를 직접 부르거나 네트워크가 요청을 재시도하면 중복 READY 방송이 생길 수 있다. BC-D012는 이를 잔여 위험으로 받아들였다(금전 거래가 아니고 READY 방송은 삭제할 수 있으며, 멱등 키는 Redis 저장·만료·폼 키 전달 비용이 든다). RF-03에서도 이 근거가 그대로 성립한다. REST 생성은 1차 클라이언트(Frontend)가 부르지 않고(관리 화면 폼과 운영 점검 스크립트만), 관리 화면은 중복 클릭 방지(BC-D040)·PRG(BC-D039)가 있으며 남은 READY는 사용자가 지울 수 있다. 예상 memberId 검증은 다른 회원 이름으로 생기는 것만 막고 중복 생성은 다루지 않는다(BC-D077 (4)) |
| RF-F21 | 회귀 확인 | `BroadcastLifecycleConcurrencyIntegrationTest` 23건을 RF-03 작업 트리에서 다시 돌려 통과. 코드 변경 없음 |
| RF-F22 | 유지(경합 검증) | 회전은 세션(sid)을 새로 만들지 않고 현재 Refresh 해시만 바꾼다. 관리자 정지는 회원 행 잠금 트랜잭션 안에서 커밋 전에 Redis를 정리하고(`AdminMemberChangeService`), 정리 Lua는 세션과 그 세션의 현재 Refresh 키를 지운다. 두 Lua가 각각 원자적이므로 순서는 두 가지이고 둘 다 정지 뒤 쓸 수 있는 세션·Refresh가 남지 않는다(MB-T146, 실제 Redis). 결함 없음, 코드 변경 없음 |
| RF-F23 | 유지(경합 검증) | 로그인 완료와 정지·역할 변경은 두 순서 모두 기존 MB-T097(`LoginCompletionAdminRacePersistenceTest`, 제한 시간 있는 대기·실행기 정리)이 확인한다. 재발송이 먼저인 확인은 기존 version 경합 테스트가 확인한다. 빠져 있던 같은 OTP의 동시 소비(성공 1번, 실패로 세지 않음)와 확인 뒤 재발송(되살아나지 않음)을 MB-T147로 더했다. OTP 발급 중 정지: 정지 정리는 OTP 포인터·Challenge를 지우고(MB-T086), 정리 뒤 발급이 Challenge를 남겨도 로그인 완료가 회원 행 잠금 안에서 상태를 다시 확인해 403으로 막는다(MB-T030 `memberDisabledWhileWaitingForOtpGetsNoTokens`, MB-T097). 최종 차단은 Challenge 유무와 상관없으므로 테스트를 더하지 않았다. 결함 없음, 코드 변경 없음 |

### 2.3 RF-04 BE 성능·리소스

| ID | 항목 | 근거 | 분류 | 완료 기준·판단 지표·유지 근거 | 확인 수준 |
| --- | --- | --- | --- | --- | --- |
| RF-F24 | 공개 목록 정렬(`case status, startedAt desc, id desc`)과 인덱스(`status, created_at DESC`)가 맞지 않아 정렬이 따로 돈다 | `BE/broadcast/out/BroadcastJpaRepository.java` `PUBLIC_ORDER`, 마이그레이션 `V20261201_1` `ix_broadcasts_status_created_at`, [broadcast regression-log](../broadcast/regression-log.md)의 EXPLAIN 기록 | 개선(RF-W04 판정) | 목록 첫·깊은 페이지 p95, EXPLAIN 시간·버퍼. 판정: 공개 목록 정렬 인덱스 `ix_broadcasts_public_order` 채택([RF-D025](decisions.md#1-확정-결정) (3), 수치는 [regression-log](regression-log.md) 5장) | 확인 |
| RF-F25 | 공개 목록·검색이 요청마다 COUNT와 OFFSET을 쓴다 | `BroadcastJpaRepository` `findPublic` countQuery, `BE/broadcast/out/BroadcastRepositoryAdapter.java` | 유지(RF-W04 판정) | 요청당 SQL 수(목록 3건: 목록·COUNT·닉네임), 깊은 페이지 p95. 판정: COUNT·OFFSET 계약은 그대로 두고([RF-D022](decisions.md#1-확정-결정) (5)), 비용은 RF-F24 인덱스로 줄었다(일반 목록 COUNT E2 -22~-41%, 깊은 페이지 API p50 -45%, [RF-D025](decisions.md#1-확정-결정) (3)) | 확인 |
| RF-F26 | 제목 검색 `ilike '%..%'`에 맞는 인덱스가 없다 | `BroadcastJpaRepository` `TITLE_ILIKE` | 유지(RF-W04 판정) | 검색 p95. 판정: 지금은 pg_trgm을 도입하지 않는다(근거·한계·재검토 조건은 [RF-D025](decisions.md#1-확정-결정) (8), 다른 사용 목적은 [RF-U03](decisions.md#2-미결)) | 확인 |
| RF-F27 | Hikari 풀 설정이 없어 기본값(최대 10)을 쓴다 | `backend/app/src/main/resources/application.yml`에 `spring.datasource.hikari.*` 없음 | 유지(RF-W04 판정) | `hikaricp.connections.pending`·획득 시간·사용 시간. 판정: 기본값 10 유지, 설정 파일에 적지 않음([RF-D025](decisions.md#1-확정-결정) (5)) | 확인 |
| RF-F28 | 공용 스케줄러 풀 크기가 기본값(1)이다. 쓰는 작업은 자동 종료·회원 정리·채팅 접속 갱신이다 | `BE/global/scheduling/GlobalSchedulingConfig.java`, `spring.task.scheduling.pool.size` 없음 | 개선(RF-W04 판정) | 자동 종료 지연(종료 시각 − 마감), 작업 실행 시간. 바꾸면 동시 실행 안전성 검증([RF-D006](decisions.md#1-확정-결정) (3)). 판정: `spring.task.scheduling.pool.size: 2` 채택, 동시 실행 안전성은 GL-T029와 기존 스케줄러 통합 테스트로 확인([RF-D025](decisions.md#1-확정-결정) (4)) | 확인(측정) |
| RF-F29 | Refresh 한 번에 Redis 명령이 여러 번 나간다(요청 제한, Refresh·세션 조회 HMGET, 회전 Lua) | `BE/member/out/redis/RedisLoginSessionStore.java` `findRefresh`·`rotate`, 요청 제한 | 유지(RF-W04 판정) | Refresh p50/p95, 요청당 Redis 명령 수(기준선 약 15회, HMGET 5회). 판정: 클라이언트 명령 5회(HMGET 3, EVALSHA 2)와 Lua 내부 10회이고 같은 요청 안의 중복 조회는 없다. 줄일 수 있는 왕복 1회의 효과는 2% 이하로 추정해 바꾸지 않는다([RF-D025](decisions.md#1-확정-결정) (6)) | 확인 |
| RF-F30 | 인증 요청마다 세션 확인 Redis 조회 1회 | `BE/global/security/jwt/AccessTokenAuthenticationFilter.java` `verify` | 유지 | 즉시 폐기 정책([G-D007](../policy.md#3-공통-결정-이력), [MB-D032](../member/decisions.md#1-확정-결정))에 필요. RF-W04 확인: 운영 코드 변경 없음, 근거 그대로([RF-D025](decisions.md#1-확정-결정) (7)) | 확인 |
| RF-F31 | 대기 회원 정리 쿼리(type·status·created_at + `id > afterId order by id`)에 맞는 인덱스가 없다 | `BE/member/out/MemberJpaRepository.java` `findExpiredPendingIds`, member 마이그레이션(이메일 UNIQUE만) | 유지(RF-W04 판정) | 1만·5만 행 EXPLAIN 스캔 행 수, 배치 실행 시간. 판정: 후보 인덱스는 효과가 범위 안에 묻히고(M1 -5%, M2 -16%, M3 +4%) 플래너가 거의 쓰지 않아 기각([RF-D025](decisions.md#1-확정-결정) (6)) | 확인(측정) |
| RF-F32 | 관리자 회원 목록의 COUNT·OFFSET과 접두 검색 | `BE/member/out/AdminMemberQueryRepositoryAdapter.java` | 유지 | [MB-D043](../member/decisions.md#1-확정-결정) ②가 5만 행에서 측정했고 저빈도 관리자 API다. 재검토 조건에 걸릴 때만 다시 잰다. 재측정이 필요한 변경 여부 확인은 RF-W04([RF-D022](decisions.md#1-확정-결정) (2)). 확인 결과: 재측정이 필요한 변경 없음([RF-D025](decisions.md#1-확정-결정) (7)) | 확인 |
| RF-F33 | 공개 목록 닉네임 조회는 페이지당 IN 1회다 | `BE/broadcast/app/BroadcastService.java`, `BE/member/app/profile/MemberQueryService.java` `findAllByIds` | 유지 | N+1 아님(상한 100). RF-W04 확인: 운영 코드 변경 없음, 근거 그대로([RF-D025](decisions.md#1-확정-결정) (7)) | 확인 |

### 2.4 RF-05·RF-06 FE 공통 계층·Query

| ID | 항목 | 근거 | 분류 | 완료 기준·판단 지표·유지 근거 | 확인 수준 |
| --- | --- | --- | --- | --- | --- |
| RF-F34 | 응답 검증 helper(`isPositiveId`·`isCount`·`instant`)와 페이지 응답 파서가 feature마다 있다 | `FE/features/broadcast/broadcastApi.ts`, `FE/features/comment/commentApi.ts`, `FE/features/chat/chatApi.ts` 등 | 개선 | 기술적 검사만 shared로. 계약 판단(예상 ID 비교, 상태별 필수 시각)은 모듈에 둔다(RF-W05) | 확인 |
| RF-F35 | 인증·공통 오류 코드 문자열이 여러 곳에 따로 있다(`MEMBER_ACCOUNT_DISABLED` 5곳, `COMMON_RATE_LIMIT_UNAVAILABLE` 2곳). shared 상수가 있는데 문자열을 쓰는 곳이 있다 | `FE/features/auth/refreshCoordinator.ts`, `FE/features/password/passwordOutcome.ts`, `FE/shared/api/authErrorCodes.ts` | 개선 | 여러 feature가 쓰는 인증·공통 코드만 shared로. 업무 코드는 모듈에 둔다 | 확인 |
| RF-F36 | 오류 + "다시 시도" UI가 약 9곳에 따로 있고 포커스·busy 처리가 다르다 | `FE/app/pages/BroadcastListPage.tsx`, `BroadcastDetailPage.tsx`, `StudioPage.tsx`, `FE/features/comment/CommentSection.tsx` 등 | 개선 | 얇은 Error·재시도 컴포넌트(ref·busy 선택 인자) | 확인 |
| RF-F37 | Loading·Empty 문구와 페이지 이동 UI | 목록(URL 페이지)과 댓글(상태 페이지, [CM-D014](../comment/decisions.md#1-확정-결정) (4)) | 유지 | 문구가 화면마다 다르고 페이지 계산 규칙도 다르다 | 확인 |
| RF-F38 | feature끼리 import 규칙이 없다(features → app만 막음). password가 signup CSS를, streaming이 broadcast 컴포넌트·상수를, StudioPage가 목록 페이지 CSS를 import한다 | `frontend/eslint.config.js` `src/features/**` 규칙, `FE/features/password/PasswordChangeForm.tsx`, `FE/features/streaming/StudioParts.tsx` | 개선 | 허용 방향을 정해 ESLint 규칙과 테스트. 공용 CSS·컴포넌트는 shared/ui 이동 검토 | 확인 |
| RF-F39 | `isBroadcastNotFound`를 다른 feature 4곳이 쓴다 | `FE/features/broadcast/broadcastApi.ts`와 streaming·chat·comment hook | 유지 | broadcast 업무 오류라 소유 모듈에 둔다([RF-D005](decisions.md#1-확정-결정) (1)) | 확인 |
| RF-F40 | 시청자 수·채팅 접속자 수 polling은 숨김 탭 처리(abort / 진행 중 요청 유지)와 실패 표시가 다르다 | `FE/features/streaming/useViewerCount.ts`, `FE/features/chat/useChatConnectionCount.ts` | 유지 | [FE-D134](../frontend/streaming/decisions.md#1-확정-결정)·FE-D135와 [FE-D171](../frontend/chat/decisions.md#1-확정-결정) (5)("범용 polling 추상화를 만들지 않는다")가 정했다. 바꾸려면 그 결정부터 변경([RF-D008](decisions.md#1-확정-결정)) | 확인 |
| RF-F41 | 손으로 쓴 REST 계약 타입 약 22개(API 파일 11개) | `FE/features/*/*Api.ts` | 개선 | OpenAPI 생성 타입 도입, 런타임 파서 유지([RF-D009](decisions.md#1-확정-결정) (2)). 파서가 생성 타입보다 좁게 보는 부분은 입력 타입으로만 쓴다 | 확인 |
| RF-F42 | REST 기록 조회와 STOMP 메시지가 `ChatMessage` 형식을 같이 쓴다 | `FE/features/chat/chatApi.ts`, `chatTopic.ts` | 유지 | STOMP 계약은 chat 소유라 생성 타입으로 바꾸지 않는다([RF-D009](decisions.md#1-확정-결정) (5)) | 확인 |
| RF-F43 | `signal` 전달 조건식이 API 파일에 반복된다(streamingApi만 `withSignal` helper) | `FE/features/*/*Api.ts` | 개선 | 작은 정리. RF-W05에서 선택 | 확인 |
| RF-F44 | RF-06 이전 대상: 방송 목록(페이지 안 조회 로직), 방송 상세 polling hook, 댓글 목록, 댓글 쓰기 | `FE/app/pages/BroadcastListPage.tsx`, `FE/features/broadcast/useBroadcastDetail.ts`, `FE/features/comment/useCommentList.ts`, `useCommentWrites.ts` | 개선 | [FE-D198](../frontend/decisions.md#1-확정-결정) 대상. 상세 hook의 조율 규칙(실패 뒤 자동 조회 중단, 재연결 마감 대기, 숨김 탭 polling 유지 등)은 Query 기본 동작만으로 표현하기 어렵다. QueryClient 기본값에서 `retry`·`refetchOnWindowFocus`·`refetchOnReconnect`를 끄고, 상세 조율 규칙은 Hook에 남긴다([RF-D023](decisions.md#1-확정-결정) (2)·(3)). 기준선 요청 수는 regression-log | 확인(설계 방향은 추정) |
| RF-F45 | 늦은 응답 폐기(인증 세대 비교, abort + identity 비교), 쓰기 요청은 signal을 넘기지 않음 | `FE/shared/api/apiClient.ts`, `FE/features/comment/useCommentWrites.ts` | 유지 | RF-W06 회귀 대상 | 확인 |

**RF-05 처리 결과**(Issue #221, 2026-12-20). 실행 결과는 [regression-log.md](regression-log.md) 1장이다. RF-F44·RF-F45는 RF-W06 범위다.

| ID | 유형 | 처리 |
| --- | --- | --- |
| RF-F34 | 공통화 | `shared/api/responseGuards`(`isPositiveId`·`isCount`·`instantText`·`parsePageEnvelope`)로 합쳤다. 허용·거부 조건과 오류 문구는 바꾸기 전과 같고, 상태 검사는 각 feature에 남긴다. 페이지 봉투의 요청 페이지 비교는 응답 모양 검사라 shared에 두고, 예상 ID·상태 판단은 모듈에 둔다 |
| RF-F35 | 공통화 | `MEMBER_ACCOUNT_DISABLED`·`COMMON_RATE_LIMIT_UNAVAILABLE`을 `shared/api/authErrorCodes`에 두고 문자열을 상수로 바꿨다. 한 feature만 쓰는 코드(`COMMON_INVALID_INPUT`)와 문구 표의 키는 그대로 둔다. `MEMBER_ACCOUNT_DISABLED`는 member 업무 코드지만 FE에 member 소유 feature가 하나로 정해져 있지 않고 6개 feature가 인증 흐름에서 쓰므로 인증 코드로 본다. 판정식은 입력 모양(`ApiFailure`·폼 실패 분류)이 달라 각 feature에 둔다 |
| RF-F36 | 공통화 | `shared/ui/RetryableError`(role=alert, busy 중 재시도 무시, 포커스 대상 ref)로 목록·댓글·상세·스튜디오·인증 확인·내 정보·비밀번호 변경·탈퇴 화면을 바꿨다 |
| RF-F37 | 유지 | 분류 때 판단 그대로 |
| RF-F38 | 경계 강화 | [FE-D201](../frontend/decisions.md#1-확정-결정): feature 공개 진입점(`index.ts`) 6개, 진입점 위반·우회(상대 경로·`features/` 경로)는 ESLint 규칙과 그 규칙 테스트, 순환(간접 포함)은 import 그래프 테스트(`featureCycles.test.ts`)가 잡는다. ESLint에는 순환 규칙을 두지 않는다(플러그인 추가 없이 테스트로 검증). signup CSS는 `shared/ui/MemberForm.module.css`로 옮겼다 |
| RF-F39 | 유지 | broadcast 공개 진입점으로만 쓴다 |
| RF-F40 | 유지 | 분류 때 판단 그대로 |
| RF-F41 | 개선 | OpenAPI 스냅샷([RF-D020](decisions.md#1-확정-결정))과 생성 타입. 계약과 같은 응답 모델은 생성 타입 별칭, 좁힌 모델은 대입 가능 검사, 요청 본문 12곳은 `satisfies`. Parser는 그대로다. 대조 중 응답 스키마의 required·nullable 누락을 찾아 BE 어노테이션으로 보정했다([RF-D021](decisions.md#1-확정-결정)) |
| RF-F42 | 유지 | `ChatMessage`·`ChatHistoryPage`는 손으로 쓴 타입으로 두고 REST 계약과 같은지만 타입 검사로 본다 |
| RF-F43 | 공통화 | `shared/api/requestOptions.withSignal`로 12개 API 파일을 바꿨다 |

**RF-06 처리 결과**(Issue #226, 2026-12-21, PR 리뷰 반영 2026-12-22). RF-F44: 네 곳 모두 응답을 TanStack Query 캐시 하나로 옮겼다. 방송 목록은 `useQuery`, 상세·댓글은 Hook이 정한 때에만
`fetchQuery`로 조회하고 화면은 자동 조회 없는 구독으로 읽는다. 상세 조율 규칙(polling·마감 확인·실패 뒤 멈춤)은 Hook에 남겼다([RF-D023](decisions.md#1-확정-결정) (2)).
RF-F45: 유지. 늦은 응답 폐기는 Hook의 차례 표시와 Query 취소로 하고(화면을 떠난 뒤 끝난 댓글 쓰기는 본문을 쓰지 않고 다시 조회하게 한다, [RF-D027](decisions.md#1-확정-결정)), 쓰기 요청은 계속 signal을 넘기지 않으며 Mutation을 쓰지 않았다. 설계는
[FE broadcast module 1.1](../frontend/broadcast/module.md#11-서버-상태-캐시-rf-06)·[FE comment module 1.5](../frontend/comment/module.md#15-서버-상태-캐시-rf-06), 실행 결과는 [regression-log.md](regression-log.md) 1장이다.

### 2.5 RF-07 Streaming

| ID | 항목 | 근거 | 분류 | 완료 기준·판단 지표·유지 근거 | 확인 수준 |
| --- | --- | --- | --- | --- | --- |
| RF-F46 | 스튜디오 트랙·wake lock 리스너를 해제하지 않는다. stream identity 비교로 오동작은 막혀 있다 | `FE/features/streaming/studioSession.ts`, `cameraStudioSession.ts`, `microphone.ts`, `wakeLock.ts`(`release` 리스너) | 개선(RF-W07 처리) | stop·release할 때 해제. 정책 위반 근거는 없어 결함이 아니다. 처리: 자원 하나마다 `AbortController`로 리스너를 묶어 그 자원을 놓을 때 뗀다(FE-T093·FE-T096 (7), [regression-log](regression-log.md) 1장 RF-07) | 확인 |
| RF-F47 | 스튜디오 세션을 `useState` 초기값으로 만들고 effect 정리에서 release한 뒤 StrictMode 재마운트에서 같은 객체를 다시 쓴다(지금은 release 뒤 재사용 가능) | `FE/features/streaming/PcStudio.tsx`, `CameraStudio.tsx` | 개선(RF-W07 처리) | 재사용을 명시·테스트하거나 effect 생성 방식으로 통일. StudioPage 간헐 실패와의 관련은 확인하지 못했다. 기준: [RF-D026](decisions.md#1-확정-결정) (3). 처리: `useState` 생성·재사용 구조를 유지하고 재사용 계약을 테스트로 검증(`studioStrictMode.test.tsx` 등). StudioPage 간헐 실패는 RF-06 반영 상태에서 미재현(해결 단정 아님, [regression-log](regression-log.md) 1장 RF-07) | 추정 |
| RF-F48 | 종료 API가 연결이 있는 모든 세션을 동기로 끊는다(재시도 1회, 타임아웃 1초 + 2초) | `BE/streaming/app/StreamStopService.java`, `BE/streaming/out/MediaMtxProperties.java` | 유지(RF-W07 판정) | 재연결 횟수별 종료 p95([ST-D037](../streaming/decisions.md#1-확정-결정) (1) 정책 유지) (담당 Issue에서 먼저 측정). 기준: [RF-D026](decisions.md#1-확정-결정) (4)·(6). 판정: 구조 유지(대역 측정). FE 시간 초과 때 `mediaStopped=false` 안내를 못 받는 남은 위험·재검토 조건은 [RF-D028](decisions.md#1-확정-결정) (1) | 확인 |
| RF-F49 | `stream_sessions`의 connection_id·broadcast_id 조회에 일반 인덱스가 없다(유효 세션 부분 UNIQUE와 credential_hash UNIQUE만) | 마이그레이션 `V20261207_1`, `BE/streaming/out/StreamSessionJpaRepository.java` | 개선(RF-W07 판정) | Hook 처리 시간, 대사 주기 시간 (담당 Issue에서 먼저 측정). 기준: [RF-D026](decisions.md#1-확정-결정) (5)·(6). 판정: `connection_id` 인덱스 채택([ST-D058](../streaming/decisions.md#1-확정-결정), 근거·한계 [RF-D028](decisions.md#1-확정-결정) (2)), `broadcast_id` 후보 유지(미채택)·부분 id 후보 기각([RF-D028](decisions.md#1-확정-결정) (3)) | 확인 |
| RF-F50 | WHIP/WHEP 멱등 종료, Hook↔방송 상태 보상, 대사 보정, 시청자 수 캐시(상한·단일 집계) | `StreamStopService`, `PublishSignalService`, `StreamReconciliationService`, `ViewerCountCache` | 유지 | RF-W07 회귀만. 결과: WHIP/WHEP·방송 종료 멱등, Hook↔방송 상태 보상, 대사 보정, 시청자 수 캐시 회귀 통과([regression-log](regression-log.md) 1장 RF-07) | 확인 |

### 2.6 RF-08 Chat·Comment

| ID | 항목 | 근거 | 분류 | 완료 기준·판단 지표·유지 근거 | 확인 수준 |
| --- | --- | --- | --- | --- | --- |
| RF-F51 | SEND 한 번에 방송 Advisory Lock을 두 번 얻는다(서비스와 저장 어댑터). 그때마다 `set_config(lock_timeout)`과 잠금 SQL이 나간다 | `BE/chat/app/ChatSendService.java` `lockBroadcast`, `BE/chat/out/ChatMessageRepositoryAdapter.java` `append` | 유지(RF-W08 판정) | SEND당 SQL 수, SEND p95. 잠금·멱등 순서([CH-D007](../chat/decisions.md#1-확정-결정)·CH-D008·CH-D021)를 약화하지 않는 조건 (SEND당 SQL 수는 담당 Issue에서 먼저 측정). 판정: 잠금 상태 추적을 도입하지 않고 두 번 얻는 구조 유지. 근거·재검토 조건 [RF-D030](decisions.md#1-확정-결정) (1) | 확인 |
| RF-F52 | 채팅 SEND·기록·삭제·구독과 댓글이 방송 상태 확인에 방송 엔티티 전체를 읽는다 | `BE/broadcast/app/BroadcastLifecycleService.java` `findStatus` 호출처 | 유지(RF-W08 판정) | 요청당 SQL·읽는 열, SEND p95. 요청당 SQL·읽는 열 측정과 기존 공개 API 내부 projection 검토는 RF-W04, 구현 여부 판단과 구현·호출처 변경은 RF-W08([RF-D022](decisions.md#1-확정-결정) (1)). RF-W04 측정·검토 결과는 [RF-D025](decisions.md#1-확정-결정) (7)·[regression-log](regression-log.md) 5장. 판정: 예상 이득이 작아 projection 미채택(직접 비교하지 않음) [RF-D030](decisions.md#1-확정-결정) (4) | 확인 |
| RF-F53 | SEND 커밋 뒤 닉네임 조회가 회원 엔티티 전체를 읽는다 | `BE/chat/app/ChatSendService.java`, `BE/member/app/profile/MemberQueryService.java` | 유지(RF-W08 판정) | SEND 전파 지연, Hikari 대기. projection은 가능하나 캐시는 닉네임 최신성([CH-D009](../chat/decisions.md#1-확정-결정), [RF-D006](decisions.md#1-확정-결정) (2)) 때문에 쓰지 않는다 (전파 지연은 담당 Issue에서 먼저 측정). 판정: 예상 이득이 작아 projection 미채택(직접 비교하지 않음) [RF-D030](decisions.md#1-확정-결정) (4) | 확인 |
| RF-F54 | SEND마다 세션 확인과 전송 제한 Lua를 따로 호출한다 | `BE/chat/in/websocket/ChatSendAuthenticationCheck.java`, `BE/chat/out/RedisChatSendRateLimiter.java` | 유지 | [CH-D016](../chat/decisions.md#1-확정-결정)·CH-D025와 Redis 원자성에 필요 | 확인 |
| RF-F55 | Simple Broker 조회 캐시 한도를 0으로 둔다(메시지마다 구독 조회) | `BE/chat/in/websocket/ChatWebSocketConfig.java` `setCacheLimit(0)` | 유지 | 다시 재지 않는다([RF-D029](decisions.md#1-확정-결정) (5)). 한도 0과 1,024를 비교해 0 유지로 정한 [CH-D060](../chat/decisions.md#1-확정-결정)이 근거다. 의도한 결정([CH-D049](../chat/decisions.md#1-확정-결정)·CH-D066)이며, 거부된 구독에 메시지가 가지 않는 보안 회귀 검증을 유지한다 | 확인 |
| RF-F56 | SUBSCRIBE마다 방송 상태를 DB에서 조회한다 | `BE/chat/in/websocket/ChatMessageAuthorizationManager.java` | 유지(RF-W08 판정) | 재연결 폭주 때 SUBSCRIBE p95와 Hikari active (담당 Issue에서 먼저 측정). 판정: 동시 구독 p95가 기준 안이라 유지 [RF-D030](decisions.md#1-확정-결정) (5). 전체 재연결의 잔여 위험은 (6) | 추정 |
| RF-F57 | 접속자 수 주기 갱신이 방송마다 상태를 따로 조회하고, 실행기가 전용 단일 스레드다 | `BE/chat/app/ChatPresenceSynchronizer.java` | 유지(RF-W08 판정) | 갱신 주기당 SQL 수 대 방송 수(공용 Scheduler Pool 판단은 RF-W04에서 끝남: 스레드 2개 채택, [RF-D025](decisions.md#1-확정-결정) (4). Chat 처리 로직은 RF-W08, [RF-D022](decisions.md#1-확정-결정) (1)) (담당 Issue에서 먼저 측정). 판정: 구조 유지, 기준을 넘은 회차가 있어 재검토 조건을 남김 [RF-D030](decisions.md#1-확정-결정) (5) | 확인 |
| RF-F58 | 채팅 이력 인덱스는 `(broadcast_id, id)`이고 `deleted_at`·`created_at` 조건은 행을 읽어 거른다(커서 방식이라 OFFSET 문제는 없다) | 마이그레이션 `V20261213_1`, `BE/chat/out/ChatMessageJpaRepository.java` | 개선(RF-W08 판정) | 채팅 이력 p50/p95, 삭제 비율이 높은 방송의 EXPLAIN 버퍼 (EXPLAIN 버퍼는 담당 Issue에서 먼저 측정). 판정: 쿼리의 방송 조건·정렬 변경(`after`는 행 비교, [CH-D069](../chat/decisions.md#1-확정-결정)), 부분 인덱스 미채택 [RF-D030](decisions.md#1-확정-결정) (2)·(4) | 확인 |
| RF-F59 | 댓글 목록 인덱스가 부분 인덱스가 아니고 조회는 `deleted_at IS NULL`과 COUNT를 함께 쓴다 | 마이그레이션 `V20261216_1`, `BE/comment/out/CommentRepositoryAdapter.java` | 개선(RF-W08 판정) | 큰 page p95, COUNT 비용, EXPLAIN([CM-D021](../comment/decisions.md#1-확정-결정) (3) 재검토 조건) (COUNT 비용·EXPLAIN은 담당 Issue에서 먼저 측정). 판정: 부분 인덱스로 교체([CM-D027](../comment/decisions.md#1-확정-결정)) [RF-D030](decisions.md#1-확정-결정) (3) | 확인 |
| RF-F60 | 댓글 작성·수정 뒤 저장 값을 다시 읽는다(SELECT 1회 추가) | `BE/comment/out/CommentRepositoryAdapter.java` `refresh` | 유지 | 저장된 값을 돌려주는 계약([CM-D012](../comment/decisions.md#1-확정-결정)·CM-D017) | 확인 |
| RF-F61 | 댓글 쓰기와 방송 삭제·회원 탈퇴·정지가 겹치면 확인 시점의 커밋 상태로 판정한다 | `BE/comment/app/CommentCreateService.java`, `CommentChangeService.java` | 유지 | [CM-D010](../comment/decisions.md#1-확정-결정)·CM-D011·CM-D019·CM-D020이 허용한 경합. 회귀만 | 확인 |
| RF-F62 | 저장됐지만 전파에 실패한 메시지를 다시 보내면 중복으로 처리하고 다시 전파하지 않는다. 누락은 이후 방향 조회로 복구한다 | `BE/chat/app/ChatSendService.java` | 유지 | [CH-D023](../chat/decisions.md#1-확정-결정)·CH-D024·CH-D040. FE 중복 제거 회귀만 | 확인 |
| RF-F63 | STOMP 자원 누수 방어(연결 자리 1회 반환, 끝난 세션의 늦은 SUBSCRIBE 무시, 구독 ID 이력 상한, 늦은 알림 무시)와 FE 연결 정리 | `BE/chat/in/websocket/ChatConnectionLimiter.java`, `RecordedSubscriptionRegistry.java`, `FE/features/chat/chatConnection.ts` | 유지 | [CH-D055](../chat/decisions.md#1-확정-결정)·CH-D066·CH-D067. 회귀만 | 확인 |
