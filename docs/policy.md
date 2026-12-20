# 업무 규칙 (policy)

현재 유효한 업무 규칙의 원본이다. 결정의 이유·이력은 모듈 `decisions.md`(모듈 결정)와 이 문서 3장(공통 결정)에 둔다.
작성 규칙: [docs/INDEX.md 4장](INDEX.md#4-작성-규칙)

## 1. 공통 규칙

- 오류 응답은 ProblemDetail(RFC 9457) + `code` + `errors[]` 형식이다. Spring Security의 401·403도 같다. 성공 응답은 감싸지 않는다([G-D003](#3-공통-결정-이력)).
- 보안 체인은 stateless다. 각 모듈이 등록한 공개 경로, `/actuator/health`, 개발·테스트의 Swagger만 인증 없이 허용하고 나머지는 인증이 필요하다. `/api/v1/admin/**`는 ADMIN 역할만 허용한다([G-D004](#3-공통-결정-이력), [G-D011](#3-공통-결정-이력), [G-D017](#3-공통-결정-이력)). 관리 화면(JSP) 경로 `/manage/**`의 미인증 요청은 401 대신 로그인 화면으로 리다이렉트하고, 세션은 만들지 않는다([G-D021](#3-공통-결정-이력)).
- CSRF는 SPA 이중 제출 방식(`XSRF-TOKEN` 쿠키 + `X-XSRF-TOKEN` 헤더)으로 막고, 로그인·가입·OTP 같은 공개 상태 변경 API도 보호한다. CSRF 보호가 꺼진 상태로는 쿠키 기반 인증을 도입하거나 외부에 공개하지 않는다([G-D005](#3-공통-결정-이력), [G-D014](#3-공통-결정-이력)). CSRF 토큰은 로그인 최종 성공과 로그아웃 때 새로 만들고, Refresh 때는 유지한다([G-D014](#3-공통-결정-이력), [MB-D020](member/decisions.md#1-확정-결정), [MB-D022](member/decisions.md#1-확정-결정)). JSP 폼은 같은 토큰을 숨김 필드 `_csrf`로 보낸다([G-D021](#3-공통-결정-이력)).
- Boot 기본 계정·HTTP Basic·폼 로그인을 쓰지 않는다([G-D013](#3-공통-결정-이력)).
- 다른 모듈은 현재 회원을 `@CurrentMember`(`AuthenticatedMember`)로 받는다([G-D006](#3-공통-결정-이력)).
- springdoc 문서·Swagger UI는 운영 기본값이 비활성이다([G-D008](#3-공통-결정-이력)). springdoc은 Boot와 같은 마이너 버전으로 빌드된 릴리스를 쓰고, Boot·Framework 모듈 버전이 섞이면 빌드가 실패한다([G-D012](#3-공통-결정-이력)).
- 단위 테스트는 외부 인프라 없이 실행하고, DB 연동 테스트는 Testcontainers를 쓴다([G-D009](#3-공통-결정-이력)).

- 업무 이벤트의 발행·소비·유실 허용 기준은 [G-D019](#3-공통-결정-이력)를 따른다(BC-W03부터 적용). Donation 후원 확정 이벤트만 예외로 Outbox를 쓴다([G-D024](#3-공통-결정-이력)).

## 2. 모듈별 규칙

### member

- 인증은 JWT Access Token + 불투명 Refresh Token이다([MB-D002](member/decisions.md#1-확정-결정)).
- 일반 가입 직후 계정은 PENDING·이메일 미확인이고, 첫 로그인 OTP로 ACTIVE가 된다. PENDING은 24시간 뒤 정리 대상이다([MB-D003](member/decisions.md#1-확정-결정)).
- 새로 설정하는 비밀번호는 NFC 기준 10~30자(프로젝트 자체 정책, 기존 비밀번호는 그대로 사용), 구성 규칙 없음, username·서비스 이름 파생어 거부([MB-D026](member/decisions.md#1-확정-결정), [MB-D004](member/decisions.md#1-확정-결정), [MB-D005](member/decisions.md#1-확정-결정)).
- 유출 비밀번호는 HIBP range API(k-익명성)로 검사해 거부하고, 검사할 수 없으면 가입을 거부한다(503)([MB-D010](member/decisions.md#1-확정-결정)).
- 비밀번호는 PBKDF2-HMAC-SHA256 + pepper로 해시하고 원문을 저장·로깅하지 않는다([MB-D006](member/decisions.md#1-확정-결정)).
- 비밀 키는 용도별로 분리하고 기본값 없는 환경변수로만 받으며, 잘못되면 기동에 실패한다([MB-D007](member/decisions.md#1-확정-결정)).
- username·이메일은 소문자로 정규화하고 중복이면 409다. 회원가입에서만 중복을 안내한다([MB-D008](member/decisions.md#1-확정-결정), [MB-D009](member/decisions.md#1-확정-결정)).
- LOCAL 로그인은 매번 비밀번호 1차 인증 → 이메일 OTP(4자리) → 토큰 발급이다(Google 로그인은 아래 Google 규칙). 인증 실패 응답은 계정 존재와 관계없이 같다([MB-D011](member/decisions.md#1-확정-결정), [MB-D015](member/decisions.md#1-확정-결정)).
- Access Token은 HS256 JWT(15분), Refresh Token은 256비트 난수(7일 절대 만료, 해시만 저장)이고 HttpOnly·Secure·SameSite=Strict 쿠키로 전달한다([MB-D012](member/decisions.md#1-확정-결정)~[MB-D014](member/decisions.md#1-확정-결정)).
- OTP 메일은 SMTP로 동기 발송하고 실패하면 503이다([MB-D016](member/decisions.md#1-확정-결정)).
- 로그인 실패·회원 단위 OTP·IP 기준 요청 수를 제한하고(429), Redis를 쓸 수 없으면 인증 관련 요청을 503으로 거부한다([MB-D017](member/decisions.md#1-확정-결정)~[MB-D019](member/decisions.md#1-확정-결정)) 단, 인증이 필요 없는 공개 경로는 로그인 세션을 확인할 수 없어도 비로그인으로 처리한다([G-D018](#3-공통-결정-이력)).
- IP 요청 제한의 클라이언트 IP는 직접 연결한 주소이고, 그 주소가 설정한 신뢰 프록시일 때만 `X-Forwarded-For`를 오른쪽부터 읽는다(기본은 신뢰 프록시 없음). IPv6는 /64 단위로 센다([MB-D050](member/decisions.md#1-확정-결정)~[MB-D052](member/decisions.md#1-확정-결정)). 채팅의 IP별 연결 제한도 같은 판정을 쓴다([MB-D053](member/decisions.md#1-확정-결정)). 운영 환경 값과 검증은 미결([MB-U12](member/decisions.md#2-미결)).
- Google 로그인은 OIDC 인증을 1차 인증으로만 쓰고 LOCAL과 같이 이메일 OTP를 거친다. 처음 로그인하면 PENDING GOOGLE 회원으로 자동 가입하며 LOCAL 계정과 병합하지 않는다([MB-D023](member/decisions.md#1-확정-결정)~[MB-D025](member/decisions.md#1-확정-결정)).
- 로그인한 회원은 자기 정보를 조회하고 닉네임만 바꿀 수 있다. 요청마다 계정 상태를 다시 확인해 정지·없는 회원의 세션을 폐기한다. 다른 모듈은 member의 공개 인터페이스로만 회원을 조회하고 이메일·username은 받지 않는다([MB-D028](member/decisions.md#1-확정-결정), [MB-D029](member/decisions.md#1-확정-결정)).
- 만료 PENDING 회원은 1시간마다 배치로 정리하고, 그 회원이 쥔 username·이메일로 LOCAL 가입하면 그 자리에서 회수한다. 반복 가입은 IP 가입 제한과 24시간 만료로 대응한다([MB-D030](member/decisions.md#1-확정-결정), [MB-D031](member/decisions.md#1-확정-결정)).
- LOCAL 회원은 현재 비밀번호를 확인해 비밀번호를 바꿀 수 있고(지금 기기만 로그인 유지), 잊었으면 이메일 링크(30분, 1회)로 재설정한다(모든 기기 로그아웃). 재설정 요청은 계정 존재와 관계없이 같은 응답이다. 비밀번호가 바뀌면 이전 비밀번호로 시작한 로그인은 완료되지 않는다([MB-D032](member/decisions.md#1-확정-결정)~[MB-D035](member/decisions.md#1-확정-결정)).
- ADMIN은 회원을 조회하고 정지·해제·역할 변경을 할 수 있다(사유 필수, 감사 이력 기록, 자기 자신과 마지막 ADMIN은 정지·강등 불가). 정지·역할 변경은 그 회원의 기존 로그인을 즉시 끊는다. 로그인한 회원은 현재 기기를 포함한 모든 기기에서 로그아웃할 수 있다([MB-D036](member/decisions.md#1-확정-결정)~[MB-D040](member/decisions.md#1-확정-결정), [G-D017](#3-공통-결정-이력)).
- OTP로 로그인을 완료하면 요청 쿠키가 증명하는 이전 로그인 세션을 폐기한다. 폐기에 실패해도 로그인은 성공한다([MB-D041](member/decisions.md#1-확정-결정)).
- LOCAL 회원은 ID·비밀번호로만, GOOGLE 회원은 Google OAuth로만 로그인하고(둘 다 이메일 OTP), 서로 연결하거나 병합하지 않는다([MB-D044](member/decisions.md#1-확정-결정)).
- 회원은 본인 확인(LOCAL 현재 비밀번호, GOOGLE 이메일 OTP) 뒤 스스로 탈퇴할 수 있다. 탈퇴하면 개인정보를 즉시 익명화하고 모든 로그인 세션을 폐기하며, 같은 이메일로 다시 가입할 수 있다. 마지막 ACTIVE ADMIN은 탈퇴할 수 없다([MB-D045](member/decisions.md#1-확정-결정), [MB-D046](member/decisions.md#1-확정-결정)).
- 모든 기기 로그아웃과 탈퇴(탈퇴 인증 번호 발급 포함)는 화면이 확인한 회원과 로그인한 회원이 같을 때만 처리하고, 다르면 아무것도 바꾸지 않는다([MB-D048](member/decisions.md#1-확정-결정)).

### broadcast

구현 전의 확정 규칙이다. 기획안 원문([source-plan.md](broadcast/source-plan.md))은 현재 규칙이 아니고 아래 결정이 우선한다([BC-D001](broadcast/decisions.md#1-확정-결정)).

- 방송 상태는 READY·LIVE·INTERRUPTED·ENDED이고, LIVE 전환·재연결은 실제 송출 확인 뒤에만 한다. 시작·재연결·종료 API는 streaming이 제공하고, 소유권·상태 판정은 broadcast가 한다. 명시적 종료는 ENDED를 먼저 확정하고 그 뒤의 중복 종료·Hook은 상태를 바꾸지 않는다([BC-D008](broadcast/decisions.md#1-확정-결정)).
- 재연결 유예는 비정상 중단 시각 + 180초이고 그 전(`now < 마감`)에만 재연결할 수 있다. 다른 모듈은 이 유예를 따로 정하지 않는다([BC-D010](broadcast/decisions.md#1-확정-결정)). 재연결에는 유효한 로그인 세션·방송 소유자·회원 ACTIVE 확인이 필요하다([BC-D009](broadcast/decisions.md#1-확정-결정)).
- 정지·탈퇴 회원은 방송을 관리·시작·재연결할 수 없고, 송출 자격증명 발급과 새 Publish도 허용하지 않는다. 진행 중인 방송의 즉시 강제 종료는 하지 않는다([BC-D011](broadcast/decisions.md#1-확정-결정)). 연결이 남은 정지·탈퇴 회원의 송출은 Streaming 대사가 차단한다. 차단 뒤 방송 상태는 기존 상태 전이 및 자동 종료 정책을 따른다([ST-D050](streaming/decisions.md#1-확정-결정)). 차단 시각은 보장하지 않는다. 명시적 종료는 예외로 소유자만 확인하고 회원 ACTIVE는 보지 않는다([BC-D060](broadcast/decisions.md#1-확정-결정)).
- 방송 생성은 ACTIVE 회원만 할 수 있다. 소유자가 PENDING·DISABLED·WITHDRAWN이면 403, 회원이 없으면 500이다. 생성 중 회원 상태 확인의 잠금 대기 시간 초과(SQLState 55P03)만 409로 응답한다. 판정·잠금 세부는 [BC-D068](broadcast/decisions.md#1-확정-결정)·[BC-D069](broadcast/decisions.md#1-확정-결정)를 따른다.
- streaming은 broadcast 공개 계약(전이 명령·조회)으로만 상태 전이와 송출 허용 여부를 요청하고, 전이 명령은 호출자 트랜잭션 밖에서 부른다. 결과·충돌·조회·재연결 세션·종료 판정 세부는 [BC-D050](broadcast/decisions.md#1-확정-결정)~[BC-D061](broadcast/decisions.md#1-확정-결정)을 따른다.
- 송출 경로 식별자는 비밀이 아니며 공개 응답에 넣지 않는다. 송출 자격증명은 streaming이 발급·검증한다([BC-D006](broadcast/decisions.md#1-확정-결정)).
- 방송 상세는 broadcast 소유 데이터만 제공하고, 다른 모듈 연계 영역은 그 모듈이 구현할 때 연결한다([BC-D013](broadcast/decisions.md#1-확정-결정)). 방송 생성의 중복 요청은 서버에서 막지 않는다([BC-D012](broadcast/decisions.md#1-확정-결정)).
- 방송 제목·설명 입력 규칙과 상세·내 방송 응답은 [BC-D024](broadcast/decisions.md#1-확정-결정)~[BC-D027](broadcast/decisions.md#1-확정-결정)을 따른다. 공개 목록은 LIVE·INTERRUPTED 방송만 비로그인으로 보이고 노출·정렬·검색·페이지는 [BC-D031](broadcast/decisions.md#1-확정-결정)~[BC-D034](broadcast/decisions.md#1-확정-결정)을 따른다.
- 방송 수정·삭제는 삭제 제외 조회 → 소유권 → 상태 순서로 판정한다(없거나 삭제된 방송 404, 존재하는 타인 방송 403). 수정은 삭제되지 않은 모든 상태에서 제목·설명만 바꾸고, 논리 삭제는 READY·ENDED만 허용한다(LIVE·INTERRUPTED는 409). 수정·삭제 경쟁의 낙관적 잠금 충돌은 409이며 자동 재시도하지 않는다([BC-D028](broadcast/decisions.md#1-확정-결정)~[BC-D030](broadcast/decisions.md#1-확정-결정)).
- 관리 화면(JSP)의 PRG 결과 전달, 인증 만료 뒤 폼 입력, HTML 오류 화면, 실행·검증 방식은 [BC-D035](broadcast/decisions.md#1-확정-결정)~[BC-D037](broadcast/decisions.md#1-확정-결정)을 따른다. 관리 화면 방송 등록(폼 검증 실패·PRG·중복 클릭 방지)과 내 방송 목록은 [BC-D038](broadcast/decisions.md#1-확정-결정)~[BC-D041](broadcast/decisions.md#1-확정-결정)을 따른다. 관리 화면 방송 수정·삭제와 409 오류 화면은 [BC-D042](broadcast/decisions.md#1-확정-결정)~[BC-D044](broadcast/decisions.md#1-확정-결정), 렌더링 단계 예외 등 컨테이너 오류 처리는 [G-D022](#3-공통-결정-이력)를 따른다.

### streaming

구현 중인 확정 규칙이다(송출 세션 저장 구조, broadcast 대사 포트, 송출 준비·Publish 인증, 송출 신호, 시청 정보, 재연결, 명시적 종료, 대사, 시청자 수, 정지·탈퇴 회원의 진행 중 송출 차단까지 구현, 통합 검증은 진행 중). 이유·이력은 [streaming decisions.md](streaming/decisions.md#1-확정-결정)에 둔다.

- 송출 세션 상태는 PREPARING·CONNECTING·ACTIVE·STOPPING·CLOSED·FAILED이고 정해진 전이만 허용한다([ST-D011](streaming/decisions.md#1-확정-결정)).
- 방송당 유효 세션(끝나지 않은 PREPARING·CONNECTING·ACTIVE·STOPPING)은 하나다. 새 세션 요청은 기존 세션이 PREPARING이면 그 세션을 닫고(만료 전 CLOSED, 만료 FAILED) 새로 만들고, CONNECTING 이후면 거부한다. 다만 자격증명이 만료됐고 MediaMTX에 실제 연결이 없는 CONNECTING은 FAILED로 닫고 새로 만든다. 재연결에서는 MediaMTX에 실제 연결이 없는 CONNECTING(만료와 관계없이 FAILED)·ACTIVE(CLOSED)를 닫고 새로 만든다. 같은 세션을 두고 경쟁하면 한쪽만 반영되고 자동 재시도하지 않는다([ST-D012](streaming/decisions.md#1-확정-결정), [ST-D023](streaming/decisions.md#1-확정-결정), [ST-D033](streaming/decisions.md#1-확정-결정)).
- 재연결은 INTERRUPTED 방송의 마감 전에만 허용하고, 마감은 broadcast가 자격증명 발급·Publish 인증·송출 확인에서 각각 판정한다. 끊김을 감지하기 전(LIVE)의 재연결 요청은 거부하며 옛 송출을 강제로 끊지 않는다([ST-D034](streaming/decisions.md#1-확정-결정), [ST-D035](streaming/decisions.md#1-확정-결정)).
- 명시적 종료는 방송을 ENDED로 확정한 뒤 그 방송의 송출 연결을 끊는다. 연결 종료를 확인하지 못해도 ENDED는 유지하고 확인 여부를 응답으로 알린다. 확인 여부는 모든 시청 연결의 즉시 종료를 보장하지 않는다([ST-D036](streaming/decisions.md#1-확정-결정)~[ST-D038](streaming/decisions.md#1-확정-결정)).
- 송출 자격증명은 `now >= 만료 시각`이면 만료이고 사용하는 시점에 판정한다. 만료는 새 세션 요청·Publish 인증과 쓰이지 않은 세션의 대사 정리에서만 쓰고 송출 중인 세션을 끝내지 않는다([ST-D013](streaming/decisions.md#1-확정-결정), [ST-D039](streaming/decisions.md#1-확정-결정)).
- 송출 자격증명은 서버가 만든 256비트 난수이고, 원문은 저장·로깅하지 않고 SHA-256 해시만 저장한다([ST-D014](streaming/decisions.md#1-확정-결정)).
- 송출 자격증명은 300초 동안 유효하고 Publish 인증을 한 번만 통과한다. 새 Publish마다 송출 허용을 다시 확인하며, 인증 거부는 송출 세션을 바꾸지 않는다([ST-D020](streaming/decisions.md#1-확정-결정)).
- 시청(read)은 자격증명 없이 LIVE·INTERRUPTED 방송의 경로에서만 허용한다. 허용이 실제 재생 가능을 뜻하지는 않는다([ST-D021](streaming/decisions.md#1-확정-결정)).
- MediaMTX 인증 요청은 streaming 전용 보안 체인이 받고, 방향별 비밀 두 개(기본값 없음, 없으면 기동 실패)로 검증하며 검증할 수 없으면 거부한다. global 보안 체인은 바꾸지 않는다([ST-D019](streaming/decisions.md#1-확정-결정)). 송출 시작·끊김 신호도 같은 인증 요청 비밀로 검증한다([ST-D028](streaming/decisions.md#1-확정-결정)).
- 송출 신호는 중복되거나 순서가 바뀔 수 있다고 보고 처리한다. 끝난 송출 세션의 시작 신호로 방송을 LIVE로 만들지 않고, 끊김 신호는 그 세션이 현재 세션일 때만 방송을 INTERRUPTED로 바꾼다([ST-D025](streaming/decisions.md#1-확정-결정)). 송출 확인이 거부되면 송출 세션을 FAILED로 닫고, 그 세션으로 LIVE가 된 방송이면 INTERRUPTED로 바꾼다([ST-D027](streaming/decisions.md#1-확정-결정)).
- 재생 정보는 공개이고, 존재하는 방송이면 상태와 관계없이 응답하되 재생 주소는 LIVE·INTERRUPTED일 때만 준다([ST-D031](streaming/decisions.md#1-확정-결정)). 송출 경로 식별자는 WHIP·WHEP 주소의 경로에만 포함하고 응답의 별도 필드로 내보내지 않는다([ST-D022](streaming/decisions.md#1-확정-결정)).
- 송출 상태 조회의 송출 확인 여부는 DB에 기록된 송출 세션 상태만 뜻하고 실제 연결·재생 가능을 보장하지 않는다. 방송 상태와 일시적으로 달라도 정상이다([ST-D032](streaming/decisions.md#1-확정-결정)).
- broadcast 대사 포트의 송출 활성 여부는 MediaMTX의 실제 송출 세션으로 판정하고 DB 상태만으로 정하지 않는다. 조회 장애·Timeout·응답 이상은 비활성이 아니라 조회 불가다([ST-D015](streaming/decisions.md#1-확정-결정)).
- streaming은 이전 주기가 끝나고 10초 뒤마다(실제 간격은 10초에 주기 실행 시간을 더한 값) 송출 세션·방송 상태와 MediaMTX의 실제 송출을 비교해 놓친 신호를 보정하고, 끝난 세션·종료되거나 삭제된 방송·DB에 없는 송출을 끊는다. 실패한 조회를 근거로 상태를 바꾸거나 끊지 않는다([ST-D039](streaming/decisions.md#1-확정-결정)~[ST-D041](streaming/decisions.md#1-확정-결정)). 송출 확인이 거부된 송출은 바로 한 번 끊고 실패하면 대사가 차단을 다시 시도하며, 노출이 끝나는 시간은 보장하지 않는다([ST-D042](streaming/decisions.md#1-확정-결정)).
- 송출 준비·재연결 중 MediaMTX 조회 장애(연결 실패·Timeout·5xx)는 503이고, 다른 송출이 진행 중인 409와 구분한다([ST-D043](streaming/decisions.md#1-확정-결정)).
- 시청자 수는 공개로 조회하며 연결이 성립한 시청 연결 수이고 사람 수가 아니다. 짧은 캐시로 갱신이 늦을 수 있다. LIVE·INTERRUPTED가 아닌 방송은 0이고 이 0은 남은 연결의 종료를 보장하지 않는다. 집계할 수 없으면 값 없음(null)이며 부분 값을 내지 않는다. 채팅 접속자 수와 분리한다([ST-D045](streaming/decisions.md#1-확정-결정)~[ST-D047](streaming/decisions.md#1-확정-결정)).

### chat

구현 중인 확정 규칙이다(메시지 도메인·저장 기반 CH-BE-01, 기록 조회 CH-BE-02, WebSocket 연결·인증·인가 CH-BE-03, 메시지 작성·전파 CH-BE-04, 전송 제한 CH-BE-05, 방송 상태 알림 CH-BE-06, 메시지 삭제 CH-BE-07, 재연결·누락 복구 CH-BE-08, 채팅 접속자 수 CH-BE-09, 만료 삭제 CH-BE-10, 구독·연결 제한 CH-BE-13, outbound 과부하 보호 CH-BE-14). 기획안 원문([source-plan.md](chat/source-plan.md))은 현재 규칙이 아니고 아래 결정이 우선한다([CH-D001](chat/decisions.md#1-확정-결정)). 이유·이력은 [chat decisions.md](chat/decisions.md#1-확정-결정)에 둔다.

- 메시지 본문은 제어 문자·짝 없는 surrogate를 거부하고(앞뒤 공백 제거 전 검사), 앞뒤 공백을 지운 뒤 비어 있지 않고 300자(코드 포인트) 이하여야 한다. 규칙은 Domain 한 곳에만 둔다([CH-D006](chat/decisions.md#1-확정-결정)).
- 같은 회원의 같은 clientMessageId 재전송은 방송·본문이 같으면 기존 메시지 한 건으로 처리하고 다르면 거부한다. 논리 삭제된 메시지는 되살리거나 다시 내보내지 않는다([CH-D007](chat/decisions.md#1-확정-결정)).
- 같은 방송 안에서 메시지 ID 순서는 커밋 순서와 같다(방송별 저장 직렬화). 이것은 STOMP 전파 순서를 보장하지 않는다([CH-D008](chat/decisions.md#1-확정-결정)).
- 발신자 닉네임은 저장하지 않고 표시할 때 회원 정보에서 조회한다. 닉네임 변경·탈퇴 익명화는 다음 조회·전파부터 반영된다([CH-D009](chat/decisions.md#1-확정-결정)).
- 메시지 유형은 현재 일반 메시지(TEXT)만 있다. 후원·시스템 메시지는 그 기능의 Issue가 추가한다([CH-D010](chat/decisions.md#1-확정-결정)).
- 채팅 기록은 비로그인으로 조회한다. LIVE·INTERRUPTED·ENDED 방송은 기록을, READY 방송은 빈 목록을 주고, 없는 방송과 삭제된 방송은 구분하지 않고 찾을 수 없음으로 응답한다([CH-D011](chat/decisions.md#1-확정-결정)).
- 기록은 메시지 ID 커서로 최신부터 과거 방향으로 페이지를 나눈다(기본 30건, 최대 100건). 논리 삭제·보관기간 만료 메시지는 나오지 않는다([CH-D012](chat/decisions.md#1-확정-결정)).
- 보관기간(기본 30일)이 지난 메시지는 물리 삭제 전에도 조회되지 않으며, 조회와 만료 삭제는 같은 기준을 쓴다([CH-D013](chat/decisions.md#1-확정-결정)).
- 보관기간이 지난 메시지는 예약 작업이 물리 삭제한다. 기본 일정은 매일 04:00(Asia/Seoul)이고, 운영자가 설정으로 일정을 바꾸거나 자동 실행을 끌 수 있다. 실패하면 제한된 횟수만 재시도하고, 남은 메시지는 다음 예정 실행에서 다시 삭제 대상이 된다. 그 실행도 실패하면 남을 수 있으므로 특정 시각까지의 삭제 완료는 보장하지 않는다([CH-D050](chat/decisions.md#1-확정-결정)~[CH-D052](chat/decisions.md#1-확정-결정)).
- 기록의 작성자를 회원 정보에서 찾지 못하면 조회 전체를 서버 오류로 처리한다([CH-D014](chat/decisions.md#1-확정-결정)).
- 채팅 WebSocket은 비로그인으로도 연결해 구독할 수 있고, 메시지 전송은 로그인 연결만 할 수 있다. 연결은 허용된 출처에서만 받고 CSRF 토큰이 필요하다([CH-D015](chat/decisions.md#1-확정-결정)).
- 전송할 때마다 로그인 세션과 토큰 만료를 다시 확인하고, 로그아웃·정지·탈퇴·만료·저장소 장애면 전송을 거부하고 연결을 끊는다([CH-D016](chat/decisions.md#1-확정-결정)).
- 구독은 있는 방송의 채팅에만 할 수 있고, 없는 방송과 삭제된 방송은 구분하지 않고 거부한다. 허용된 경로 밖의 구독·전송은 거부한다([CH-D017](chat/decisions.md#1-확정-결정)).
- 일반 메시지는 LIVE 방송에만 보낼 수 있다. 판정은 방송별 저장 잠금을 얻은 뒤, 그 시점에 커밋된 방송 상태로 한다([CH-D020](chat/decisions.md#1-확정-결정)).
- 같은 방송의 저장 잠금을 일정 시간(기본 2초) 안에 얻지 못하면 저장하지 않고, 다시 보내도 된다는 오류를 준다([CH-D021](chat/decisions.md#1-확정-결정)).
- 전송 실패 사유(입력 오류·방송 없음·LIVE 아님·멱등 충돌·잠금 대기 초과·서버 과부하·전송 제한 초과·전송 제한 확인 불가)는 보낸 연결에만 알리고 내부 정보를 담지 않는다. 전송 제한을 통과한 같은 메시지의 재전송은 오류 없이 한 건으로 처리하고, 제한을 넘으면 재전송도 제한 초과로 거부한다. 서버가 과부하면 재전송도 거부될 수 있다([CH-D022](chat/decisions.md#1-확정-결정), [CH-D023](chat/decisions.md#1-확정-결정), [CH-D026](chat/decisions.md#1-확정-결정), [CH-D027](chat/decisions.md#1-확정-결정), [CH-D063](chat/decisions.md#1-확정-결정)).
- 구독자에게 보낼 작업이 서버 전체에서 거부 기준(기본 50,000건) 이상 쌓이면 새 메시지를 저장하지 않고, 다시 보내도 된다는 오류를 준다. 연결은 유지하고 전송 횟수로 세지 않는다. 대기는 최종 상한(기본 100,000건)까지만 쌓으며, 대기가 가득 찼다는 이유로 버리지 않는다. 받는 속도가 느려 한도(기본 128KB, 10초)를 넘은 연결은 그 연결에 다음 프레임을 보내려 할 때 끊고 클라이언트가 재연결로 복구한다. 10초가 되는 즉시 끊는다고 보장하지 않는다([CH-D062](chat/decisions.md#1-확정-결정)~[CH-D064](chat/decisions.md#1-확정-결정)).
- 회원은 모든 방송을 합쳐 1초에 2건, 10초에 10건까지 보낼 수 있다(설정값). 넘거나 Redis로 확인할 수 없으면 저장하지 않고 보낸 연결에만 알리며 연결은 유지한다. 입력 오류와 제한 초과로 거부한 전송은 세지 않는다. 제한을 통과한 전송은 같은 메시지의 재전송이거나 이후 거부·롤백돼도 한 건으로 세고 되돌리지 않는다([CH-D025](chat/decisions.md#1-확정-결정)~[CH-D027](chat/decisions.md#1-확정-결정)).
- 저장된 메시지의 실시간 전파가 실패해도 저장 실패로 알리지 않고, 기록 조회로 복구한다. 자동 재전파는 하지 않는다([CH-D024](chat/decisions.md#1-확정-결정)).
- 방송 시작·중단·복구·종료·삭제는 커밋 뒤 채팅 구독자에게 알린다. 알림은 순서와 전달을 보장하지 않는 보조 수단이고 최종 기준은 서버의 현재 방송 상태다. 알림 실패는 방송 상태 변경에 영향을 주지 않는다([CH-D028](chat/decisions.md#1-확정-결정), [CH-D029](chat/decisions.md#1-확정-결정), [CH-D032](chat/decisions.md#1-확정-결정)).
- 방송이 삭제돼도 채팅 연결은 끊지 않고 메시지도 바로 지우지 않는다. 메시지는 생성 시각 기준 보관기간이 지나면 정리한다([CH-D030](chat/decisions.md#1-확정-결정), [CH-D031](chat/decisions.md#1-확정-결정)).
- 메시지는 작성자와 그 방송 소유자만 지울 수 있고 관리자 역할만으로는 지울 수 없다. 삭제는 논리 삭제이며, 권한 있는 회원이 이미 지운 메시지를 다시 지워도 성공으로 응답하고 아무것도 바꾸지 않는다([CH-D034](chat/decisions.md#1-확정-결정), [CH-D035](chat/decisions.md#1-확정-결정)).
- 삭제되지 않은 방송이면 종료 뒤에도 메시지를 지울 수 있다. 없는 메시지·다른 방송의 메시지·만료 메시지는 구분하지 않고 찾을 수 없음으로 응답한다([CH-D035](chat/decisions.md#1-확정-결정)).
- 메시지 삭제는 커밋 뒤 채팅 구독자에게 한 번 알린다. 알림이 실패해도 삭제는 유지되고 다시 보내지 않으며, 수신은 보장하지 않는다([CH-D037](chat/decisions.md#1-확정-결정)).
- 클라이언트는 삭제 알림을 받은 메시지를 다시 표시하지 않는다. 이것은 삭제된 본문이 네트워크로 전송되지 않는다는 보장이 아니다([CH-D038](chat/decisions.md#1-확정-결정)).
- 특정 메시지 이후의 기록을 오래된 것부터 페이지로 조회할 수 있다. 과거 방향 조회와 한 요청에서 함께 쓸 수 없다([CH-D040](chat/decisions.md#1-확정-결정)).
- 채팅 구독은 요청하면 실제로 등록된 뒤에만 완료를 확인해 준다. 클라이언트는 이 확인을 받은 뒤 누락을 복구하고, 받지 못하면 복구가 끝났다고 판단하지 않는다([CH-D041](chat/decisions.md#1-확정-결정)).
- 누락 복구는 현재 화면의 보관 구간을 서버 기록과 대조해 새 메시지를 더하고 없어진 메시지를 지운다. 확인하지 못한 구간은 지우지 않는다([CH-D042](chat/decisions.md#1-확정-결정)).
- 누락 복구는 모든 상황의 완전한 복구를 보장하지 않는다. 연결이 유지된 상태의 전파 실패는 다음 재연결 복구나 새로고침 때 반영된다([CH-D043](chat/decisions.md#1-확정-결정)).
- 채팅 접속자 수는 방송 채팅의 구독이 실제로 등록된 연결 수이고 사람 수가 아니다. 로그인 여부와 관계없이 탭마다 세며, 같은 연결의 중복 구독은 한 번만 센다. 시청자 수와 분리한다([CH-D044](chat/decisions.md#1-확정-결정)).
- 채팅 접속자 수는 공개로 조회하고 모든 방송 상태에서 실제 집계 값을 준다. 없는 방송과 삭제된 방송은 구분하지 않고 찾을 수 없음으로 응답한다. 방송이 삭제되면 연결은 유지하고 접속 기록의 갱신만 멈춘다([CH-D047](chat/decisions.md#1-확정-결정)).
- 접속 기록은 갱신이 끊기면 만료된다(기본 60초). 집계할 수 없으면 값 없음(null)이고, 이 장애는 채팅 연결·구독·수신을 막지 않는다. 복구와 만료 정리 전까지 실제보다 많거나 적을 수 있다. 인증과 전송 제한은 기존대로 확인할 수 없으면 거부한다([CH-D045](chat/decisions.md#1-확정-결정), [CH-D048](chat/decisions.md#1-확정-결정)).
- 채팅 연결 하나가 요청할 수 있는 구독은 거부된 것까지 누적해 기본 20회다(설정값, 2 이상). 구독을 해제해도 줄지 않고, 넘으면 오류를 보내고 연결을 끊는다. 다시 연결하면 처음부터 센다([CH-D054](chat/decisions.md#1-확정-결정)).
- 같은 클라이언트 IP의 동시 채팅 연결은 로그인 여부와 관계없이 기본 100개까지다(설정값). 연결을 맺는 중인 자리도 세며, 넘으면 연결을 거부한다(429). 서버 전체 연결 수의 상한은 아니다([CH-D055](chat/decisions.md#1-확정-결정)).

### comment

구현 중인 확정 규칙이다. 기획안 원문([source-plan.md](comment/source-plan.md))은 현재 규칙이 아니고 아래 결정이 우선한다([CM-D001](comment/decisions.md#1-확정-결정)). 이유·이력은 [comment decisions.md](comment/decisions.md#1-확정-결정)에 둔다.

- 댓글은 방송별로 비로그인도 조회하고 로그인 회원만 쓴다. 수정·삭제는 작성자만 하며 방송 소유자에게 다른 회원의 댓글 삭제 권한을 주지 않는다. 작성자는 서버 인증 정보로만 정한다([CM-D003](comment/decisions.md#1-확정-결정)).
- 방송 상태(READY·LIVE·INTERRUPTED·ENDED)와 관계없이 댓글을 쓰고 조회한다. 본문은 앞뒤 공백을 지운 뒤 비어 있지 않고 1,000자(코드 포인트) 이하여야 한다. 개행·탭은 허용하고 그 밖의 제어 문자와 공백류·서식 문자만 있는 본문은 거부한다([CM-D003](comment/decisions.md#1-확정-결정), [CM-D008](comment/decisions.md#1-확정-결정)).
- 삭제는 논리 삭제이고 삭제된 댓글은 공개 목록에서 제외한다. 댓글은 자동 만료되지 않으며 Chat 보관기간을 적용하지 않는다([CM-D003](comment/decisions.md#1-확정-결정)).
- 같은 댓글의 수정·삭제가 겹치면 낙관적 잠금으로 한쪽만 반영하고 다른 요청은 충돌로 거부한다. 다만 본문이 같은 수정은 저장할 것이 없어 다른 변경과 겹쳐도 충돌로 거부하지 않고 성공이다. 수정 요청에 버전을 받지 않으므로 오래된 화면에서 나중에 저장하는 덮어쓰기는 막지 못한다. 작성자가 이미 삭제한 댓글을 다시 삭제하면 아무것도 바꾸지 않고 성공이며, 삭제된 댓글은 수정할 수 없다([CM-D017](comment/decisions.md#1-확정-결정), [CM-D018](comment/decisions.md#1-확정-결정)).
- 삭제된 방송의 댓글은 신규 작성·공개 조회와 작성자의 수정·삭제를 모두 막고, 방송 상태를 요청마다 직접 확인한다(방송 삭제 이벤트는 소비하지 않는다). 삭제되지 않은 방송이면 상태와 관계없이 작성자가 수정·삭제할 수 있다. 방송이 삭제돼도 댓글 데이터는 바꾸지 않는다([CM-D006](comment/decisions.md#1-확정-결정), [CM-D019](comment/decisions.md#1-확정-결정)).
- 공개 목록은 방송 목록과 같은 형식의 페이지이고, 전체 수는 그 방송의 삭제되지 않은 댓글 기준이다([CM-D014](comment/decisions.md#1-확정-결정)). 작성자 닉네임은 저장하지 않고 조회 시점의 값을 보인다(탈퇴한 회원은 고정 닉네임, [CM-D015](comment/decisions.md#1-확정-결정)). 방송 존재는 댓글을 읽기 전에 확인한 시점의 커밋된 값이 기준이고, 확인 뒤의 방송 삭제와 겹친 조회는 허용한다([CM-D016](comment/decisions.md#1-확정-결정)).
- 댓글 작성 요청에는 화면이 보여 준 회원의 ID를 반드시 함께 보낸다. 인증된 회원과 다르면 저장하지 않고 거부한다. 이 값은 비교에만 쓰고 작성자를 정하지 않으며, 수정·삭제에는 적용하지 않는다([CM-D024](comment/decisions.md#1-확정-결정)).
- ACTIVE 회원만 댓글을 쓰고 수정·삭제한다. 방송·회원 상태는 저장 트랜잭션 안에서 확인한 시점의 커밋된 값이 기준이고, 확인 뒤의 방송 삭제·탈퇴·정지와 겹친 작성·수정·삭제는 허용한다([CM-D010](comment/decisions.md#1-확정-결정), [CM-D011](comment/decisions.md#1-확정-결정), [CM-D019](comment/decisions.md#1-확정-결정), [CM-D020](comment/decisions.md#1-확정-결정)).

### donation

구현 전의 확정 규칙이다. 기획안 원문([source-plan.md](donation/source-plan.md))은 현재 규칙이 아니고 아래 결정이 우선한다([DN-D001](donation/decisions.md#1-확정-결정)). 이유·이력은 [donation decisions.md](donation/decisions.md#1-확정-결정)에 둔다.

- 로그인 회원만 LIVE 방송에 후원 주문을 만든다. 수신자는 방송 소유자로 서버가 정하고, 본인 방송에는 후원하지 않으며, 주문 생성 때 후원자·수신자가 모두 ACTIVE여야 한다. 금액은 KRW 정수 1,000~1,000,000원, 메시지는 300자 이하다([DN-D004](donation/decisions.md#1-확정-결정)).
- 이미 만든 유효 주문의 승인은 방송 상태를 다시 판정하지 않는다. 방송이 삭제돼도 후원 거래는 보존하되 공개 후원 내역·합계는 노출하지 않는다([DN-D007](donation/decisions.md#1-확정-결정)).
- 주문 상태는 PENDING·APPROVING·COMPLETED·FAILED·CANCELED·EXPIRED·UNKNOWN·REFUNDED 8개다([DN-D005](donation/decisions.md#1-확정-결정)). 결제 승인은 DB 트랜잭션 밖에서 서버 금액으로 호출하고, 결과를 판단할 수 없으면 UNKNOWN으로 두어 PG 조회로 확정한다. 정상 승인과 복구는 같은 확정 로직을 쓰며 같은 주문은 한 번만 확정된다([DN-D006](donation/decisions.md#1-확정-결정), [DN-D008](donation/decisions.md#1-확정-결정)).
- Webhook 입력은 신뢰하지 않고 서버 주문과 PG 조회 결과로만 판단한다([DN-D009](donation/decisions.md#1-확정-결정)). 환불·부분 취소 기능은 없고, Toss 쪽 전액 취소가 감지되면 REFUNDED로 바꿔 거래 행은 남기고 합계에서 뺀다. 외부 부분 취소의 처리는 미결이다([DN-D010](donation/decisions.md#1-확정-결정), [DN-U05](donation/decisions.md#2-미결)).
- 후원 확정 이벤트는 Donation이 소유한 Outbox로 Chat에 전달한다([G-D024](#3-공통-결정-이력), [DN-D011](donation/decisions.md#1-확정-결정)~[DN-D014](donation/decisions.md#1-확정-결정)). 재전달은 기한 안에서만 하므로 기한을 넘기거나 영구 거부되면 알림이 전달되지 않을 수 있고, 알림 실패는 결제 상태를 바꾸지 않는다.
- 공개 후원 내역·합계는 COMPLETED 후원만 포함하고 후원자 닉네임은 조회 시점의 값을 보인다([DN-D015](donation/decisions.md#1-확정-결정)).

## 3. 공통 결정 이력

| ID | 결정 | 이유 | 출처·날짜 |
| --- | --- | --- | --- |
| G-D001 | 공통 기반은 별도 `global` 모듈로 Member보다 먼저 만든다. 범위: 공통 예외, 공통 오류 응답, 공통 인증 계약, 공통 보안 구성 요소, OpenAPI 공통 설정. | Member 명세의 선행 작업(Global Security)이 비어 있고, Security 필터 체인은 앱 전체에 하나라 member 안에 두면 다른 모듈의 규칙까지 member가 알아야 한다. | Member 1차 Q3·6차 Q2, Issue #8, 2026-11-26 |
| G-D002 | global 문서는 `docs/global/`에 모듈 문서 7종으로 두고, 테스트·작업 ID는 `GL-T###`·`GL-W##`을 쓴다. global의 결정·미결은 이 문서의 `G-D`·`G-U`에 둔다. | 다른 모듈과 같은 Workflow로 As-Is·테스트·진행을 관리한다. | Member 3차 Q1, 2026-11-26 |
| G-D003 | 오류 응답은 ProblemDetail(RFC 9457) + 확장 필드 `code`(기계용 오류 코드) + 검증 오류 `errors[]`(필드·메시지)다. Spring Security의 401·403에도 같은 형식을 쓴다. 성공 응답은 감싸지 않는다. | Spring 기본 지원이고 Boot 3.5와 호환되며, 같은 상태 코드 안에서 프론트가 원인을 구분할 수 있다. | Member 2차 Q2, R-22, 2026-11-26 |
| G-D004 | global에 stateless 기본 `SecurityFilterChain`을 둔다. 모듈이 등록한 공개 경로·`/actuator/health`·개발·테스트의 Swagger만 허용하고 나머지는 인증이 필요하다. JWT 검증 필터는 global에 두고 MB-W05에서 구현한다. | 회원가입 API가 처음부터 실제 보안 체인 아래에서 테스트되고 보안 리뷰를 받는다. | Member 2차 Q1·6차 Q2, 2026-11-26 |
| G-D005 | CSRF 보호는 global 단계에서 끈다. 꺼진 동안 쿠키 기반 인증을 도입하지 않고, CSRF가 꺼진 상태로 인증 기능을 외부에 공개하지 않는다. 활성화와 공격 방어 테스트는 MB-W05 완료 기준이다. | 인증 쿠키가 없는 단계에서는 막을 공격이 없고, 공개 API가 403이 되는 것을 피한다. 꺼진 사실은 이 결정과 테스트로 드러낸다. | Member 4차 Q1, R-16, 2026-11-26 |
| G-D006 (보완 → G-D023) | 공통 인증 계약: 인증 주체 `AuthenticatedMember(memberId, role, sessionId)`, 컨트롤러 인자 `@CurrentMember`, 로그인 세션 검증 포트 `LoginSessionVerifier`(인터페이스는 global, 구현은 member). | 다른 모듈이 member 내부나 JWT 클레임 구조에 의존하지 않는다. | Member 2차 Q3, 2026-11-26 |
| G-D007 | 로그인 세션 검증은 허용 목록 `auth:session:{sessionId}`로 한다. 세션이 없으면 401, 저장소 오류면 503이며 통과시키지 않는다. 세션 TTL은 절대 만료 시각 기준이다. JWT의 memberId와 세션 소유 회원이 같은지 검증한다. | 저장소 데이터가 사라져도 폐기한 세션이 통과하지 않고, 장애와 인증 실패를 구분한다. 명세 3.3의 `revoked` 키 예시를 대체한다. | Member 2차 Q4, R-10, R-11, 2026-11-26 |
| G-D008 | **(버전 부분 변경 → G-D012, 2026-11-26)** API 문서는 springdoc 3.2.1(Spring Boot 4.1.x 호환, `backend/gradle/libs.versions.toml`)을 쓴다. 공통 `OpenAPI` 설정은 global에 두고, 각 API의 Spec 인터페이스는 그 API를 구현할 때 작성한다. 개발·테스트에서는 허용하고 운영에서는 기본 비활성이다. | springdoc 공식 호환표(Boot 4.1.x ↔ 3.1.x~3.2.x). 오류 스키마를 한 곳에서 정의한다. | Member 4차 Q2, 2026-11-26 |
| G-D009 | DB 연동 테스트는 Testcontainers + `@ServiceConnection`으로 한다. 단위 테스트는 외부 인프라(DB·Redis·Docker) 없이 실행한다. [README 9장](../backend/README.md#9-결정-사항-step-3-2026-11-24) Q5의 "DB 없이 테스트"는 "테스트가 외부에 미리 준비된 DB에 의존하지 않는다"는 뜻으로 바꿔 읽는다. | 운영과 같은 PostgreSQL·Redis에서 부분 인덱스·원자 연산·장애를 검증한다. | Member 1차 Q4, R-23, 2026-11-26 (G-U01 확정) |
| G-D010 | DB 공통 설정은 global에, 스키마는 각 도메인 모듈에 둔다. JPA·PostgreSQL·Flyway·Testcontainers는 첫 엔티티 작업(BE-02, MB-W01)에서 도입한다. | [README 6장](../backend/README.md#6-의존성-도입-계획-q3)의 "첫 엔티티 때" 도입 시점과 맞춘다. | Member 5차 Q2·6차 Q1, 2026-11-26 |
| G-D011 | 노출하지 않은 Actuator 엔드포인트에 대한 익명 요청은 다른 보호 경로처럼 401이다. 비노출 여부는 인증된 요청이 404인지로 검증한다. | 공개 경로만 허용하는 G-D004와 같고, exposure 설정을 실수로 넓혀도 인증 없이 열리지 않는다. | Member 7차 Q1(Issue #8), 2026-11-26 |
| G-D012 | springdoc 버전은 3.1.1이다(G-D008의 3.2.1을 바꾼다. 나머지 G-D008 내용은 유지). springdoc은 같은 Spring Boot 마이너 버전으로 빌드된 릴리스를 쓰고, 빌드는 `org.springframework.boot` 모듈이 모두 Boot 버전과 같고 Spring Framework 모듈이 한 버전인지 검사한다. | springdoc 3.2.1은 Boot 4.2.0으로 빌드돼 `spring-boot-webmvc 4.2.0`·`spring-web 7.1.0`을 끌어오고, Gradle 충돌 해결로 Boot 4.1.3과 섞여 자동 설정이 깨졌다(관측 convention 빈 2개). 3.1.1은 Boot 4.1.0으로 빌드됐다(Maven Central POM 부모 버전). | Member 8차 Q1(Issue #8), 2026-11-26 |
| G-D013 | Spring Boot 기본 계정(인메모리 사용자와 기동 시 생성 비밀번호)을 쓰지 않는다(`UserDetailsServiceAutoConfiguration` 제외). 인증은 global 보안 체인과 member 모듈이 맡는다. HTTP Basic·폼 로그인 같은 기본 인증 방식은 켜지 않는다. | 기본 계정은 쓰는 곳이 없는데 생성 비밀번호가 로그에 남고, 인증 경로가 하나 더 생긴다. | Member 9차 Q2(Issue #8 S6 리뷰), 2026-11-26 |
| G-D014 | CSRF는 SPA 이중 제출 방식으로 막는다. Spring Security 7의 `csrf.spa()`는 쓰지 않고, [Spring Security 6.5 공식 문서](https://docs.spring.io/spring-security/reference/6.5/servlet/exploits/csrf.html)의 구성(`CookieCsrfTokenRepository.withHttpOnlyFalse()` + 문서 기반 `SpaCsrfTokenRequestHandler`, BREACH 대응)을 적용한다. 토큰은 `XSRF-TOKEN` 쿠키(HttpOnly 아님, Secure, SameSite=Strict, Path=/, Domain 미지정)와 `X-XSRF-TOKEN` 헤더로 주고받는다. 로그인·회원가입·OTP 등 공개 상태 변경 API도 보호한다. 인증 전 초기 토큰은 공개 `GET /api/v1/auth/csrf`(204, 본문 없음, `Cache-Control: no-store`)로 받고, 지연 로딩된 토큰을 실제로 로드해 쿠키를 발급한다. OTP 최종 인증에 성공하면 CSRF 토큰을 명시적으로 갱신해 새 쿠키를 준다(비밀번호 1차 인증은 최종 로그인과 구분). 자체 로그인 API에서 Spring Security 인증 성공 처리가 자동으로 실행된다고 가정하지 않는다. 로그아웃 관련 CSRF 처리는 BE-04에서 한다. Frontend 반영(FE-D014·FE-U04)은 Frontend 협의 안건이다. G-U02를 닫고, G-D005의 활성화 조건을 채운다. | 쿠키 인증을 도입하면 CSRF 보호가 필요하다(G-D005). SPA와 API가 같은 출처(FE-D002)이고 stateless 체인(G-D004)과 맞는다. 비즈니스 코드는 Boot 3.5 / Security 6.x 호환 API를 우선한다(루트 AGENTS.md). | BE-03 1라운드 Q3(구현 방식 수정)·2라운드 Q1·3라운드 Q4, Issue #13, 2026-11-26 |
| G-D015 | **(계층 규칙 보완 → G-D025, 2026-12-20)** 모듈 경계는 ArchUnit 테스트(app 모듈 테스트, 테스트 의존성만)로 자동 검사한다. 규칙: 다른 모듈은 member 중 `com.yhs.livestreaming.member.app.api` 패키지만 참조한다. global은 도메인 모듈을 참조하지 않는다(G-D001). 다른 도메인 모듈의 공개 패키지가 생기면 같은 테스트에 규칙을 더한다. 도입 버전은 [README 6장](../backend/README.md#6-의존성-도입-계획-q3)을 따른다. | [README 5장](../backend/README.md#5-모듈과-패키지-규칙)의 "다른 도메인은 `app` 공개 API로만" 규칙을 같은 Gradle 모듈 안의 Java 접근 제어만으로는 강제할 수 없다. 빌드 구조를 바꾸지 않고 CI에서 막는다. | BE-07 1라운드 Q7, Issue #27, 2026-11-27 |
| G-D016 | 이 프로젝트(개인 사이드 프로젝트)는 Spring Boot 단일 인스턴스 배포를 전제로 하고 다중 인스턴스 운영을 전제로 설계하지 않는다. 스케줄 작업의 중복 실행을 막는 분산 잠금(PostgreSQL advisory lock, ShedLock 등)은 두지 않고 다중 서버 중복 실행 전용 테스트도 두지 않는다. 대신 스케줄 작업은 조건부·멱등으로 만들고, 단일 인스턴스 안에서 동시에 일어나는 요청·작업 사이의 DB 트랜잭션 정합성은 검증한다. 스케줄링 활성화(`@EnableScheduling`)는 global 공통 설정에 두고, 각 작업의 자동 실행 여부는 그 모듈의 설정값으로 끈다. 스케일아웃이 실제로 필요해지면 중복 실행 방지와 분산 잠금을 다시 검토한다. | 지금 필요하지 않은 확장성을 위해 구현 복잡도와 테스트 범위를 늘리지 않는다. 멱등 작업은 중복 실행돼도 결과가 같다. | BE-08 1라운드 Q2·Q3(사용자 범위 명시), Issue #30, 2026-11-27 |
| G-D017 | `/api/v1/admin/**`는 ADMIN 역할(`ROLE_ADMIN`, 인증 필터가 Access Token `role`로 부여)이 있을 때만 허용한다. global 보안 체인의 URL 규칙(`hasRole("ADMIN")`)으로 하고, 공개 경로 규칙 뒤·나머지 인증 규칙 앞에 둔다. 관리자 경로는 공개 경로와 겹치지 않는다. 미인증은 401 `AUTH_UNAUTHENTICATED`, 역할 없음은 403 `AUTH_ACCESS_DENIED`로 기존 계약(G-D003)을 그대로 쓴다. `@EnableMethodSecurity`·`@PreAuthorize`는 쓰지 않는다. global은 경로 접두와 역할 이름 문자열만 알고 member 내부 타입에 의존하지 않는다(G-D001, G-D015 경계 검사 유지). | 역할 인가 규칙을 보안 체인 한 곳에 두면 새 관리자 메서드에 인가를 빠뜨릴 위험이 적다. 메서드 보안은 global 설정 변경과 중복 테스트를 늘린다. 변경 API의 요청자 재확인은 member가 잠금 안에서 따로 한다(MB-D037). | Member BE-10 3라운드 Q8, Issue #39, 2026-11-29 |
| G-D018 | 로그인 세션 저장소 장애(G-D007의 "저장소 오류")가 공개 경로 요청에서 나면 인증 주체를 넣지 않고 익명으로 계속한다. 공개 경로는 보안 체인 `permitAll`과 같은 매처(HTTP 메서드 포함: 각 모듈의 `PublicEndpointContributor` 경로와 `/actuator/health`)로 판정한다. 그 밖의 경로는 G-D007대로 503이고 통과시키지 않는다. 응답 쿠키는 바꾸지 않는다. G-D007·MB-D019 본문은 유지하고 이 결정이 공개 경로에 한해 보완한다. 공개 API가 자체로 Redis를 쓰면(가입·로그인·OTP 등) 그 API는 MB-D019대로 503이다. | 공개 API는 인증이 필요 없으므로 세션 확인 실패로 막을 이유가 없고, 인증 주체를 넣지 않아 인증 우회가 아니다(장애 중 로그인 회원은 익명과 같다). 같은 매처를 써서 공개 경로 목록을 두 곳에 두지 않는다. 지금 공개 API 중 로그인 여부로 응답이 달라지는 것은 없다. | Broadcast BC-BE-02 Phase 5 CodeRabbit 2차 R2 Q1=a, Issue #64, 2026-12-02 |
| G-D019 | **(보완 → G-D024, 2026-12-19)** 업무 이벤트는 상태 변경 트랜잭션 내부에서 `ApplicationEventPublisher`로 발행하고 `@TransactionalEventListener(AFTER_COMMIT)`으로 소비한다. 일반 `@EventListener`의 커밋 전 업무 처리는 금지한다. 성공 커밋 때만 소비하며 롤백된 변경·실패한 경쟁 요청은 소비하지 않고, 상태 변경이 없는 요청은 이벤트를 추가 발행하지 않는다. 기본은 같은 스레드이며 `@Async`·Kafka·Outbox·영속 재전달·자동 재시도를 도입하지 않는다. 커밋 전 발행 과정의 예외로 해당 트랜잭션이 실패하면 상태 변경도 롤백한다. 커밋 후 소비 실패는 이미 커밋된 상태 변경을 되돌리지 못하며, 소비 실패·서버 장애로 인한 유실 가능성을 허용한다. 실제 소비자 구현 시 소비자별 유실 허용 범위([BC-U06](broadcast/decisions.md#2-미결))와 별도 트랜잭션 경계를 재검토한다. 이벤트는 eventId·대상 ID·소유자 ID·발생 시각 및 해당 시 송출 세션 ID로 식별한다(방송 합격 기준 BC-T014). 현재 구현 완료를 뜻하지 않는다. | 현재 필요하지 않은 전달 인프라를 추가하지 않으면서 커밋 확정과 소비를 구분한다. 커밋 후 실행은 별도 스레드 실행이나 전달 보장을 뜻하지 않는다. | Broadcast BC-BE-03 Phase 1 Q2=a 및 추가 조건, ①·Phase 2-5 승인, Issue #68, 2026-12-03 |
| G-D021 | 관리 화면(JSP) 경로 `/manage`·`/manage/**`(경로 세그먼트 경계로 판정하며 `/management`·`/manage-other` 등은 해당 없음)의 보안 처리. (1) 미인증(Access 쿠키 없음·잘못된 토큰·만료 포함): GET은 302 `/login?from=<원래 경로와 쿼리>`, 유효한 CSRF 토큰이 있는 비GET은 303 `/login?from=/manage`다. CSRF 토큰 누락·변조 비GET은 인증 여부와 관계없이 403이다. `from`에는 서버가 같은 출처의 내부 경로만 넣고 React가 다시 검사한다([FE-D012](frontend/decisions.md#1-확정-결정)). 인증 만료로 실패한 비GET은 자동으로 다시 제출하지 않는다. 그 밖의 경로는 기존대로 401·403 ProblemDetail이다. (2) 바꾸지 않는 것: Refresh 쿠키 Path `/api/v1/auth`([MB-D013](member/decisions.md#1-확정-결정)), STATELESS(G-D004, 로그인 리다이렉트·렌더링·PRG·인증 복원에서 HttpSession을 만들지 않는다), 로그인 세션 저장소 장애 때 보호 경로 503과 공개 경로 익명 처리(G-D018). (3) JSP 폼 CSRF: G-D014의 쿠키·검증 구성을 그대로 쓰고, 폼은 요청 속성의 XOR 토큰을 숨김 필드 `_csrf`로 보낸다. `XSRF-TOKEN` 쿠키가 없으면 JSP 렌더링 때 토큰을 발급한다(G-D014의 초기 발급 경로 `GET /api/v1/auth/csrf`에 더한다). SPA 헤더 방식과 로그인 최종 성공·로그아웃 때 갱신, Refresh 때 유지는 바꾸지 않는다. G-D004·G-D014 본문은 유지하고 이 결정이 관리 화면 경로에 한해 보완한다. 화면 흐름·오류 화면·검증 방식은 [BC-D035](broadcast/decisions.md#1-확정-결정)~[BC-D037](broadcast/decisions.md#1-확정-결정), React 이동은 [FE-D089](frontend/decisions.md#1-확정-결정)다. | JSP 문서 요청에 401 JSON을 주면 사람이 읽을 수 없다. Refresh 쿠키는 Path 제한으로 문서 요청에 실리지 않으므로 React 로그인 화면의 기존 Refresh로 회복하고, Path를 넓히지 않아 Refresh 토큰이 실리는 범위가 그대로다. 일반 폼은 헤더를 붙일 수 없어 숨김 필드가 필요하고, 같은 저장소·검증기를 쓰면 SPA와 JSP가 한 토큰을 공유한다. 경로 기준 판정은 Accept 헤더 기준보다 예측·테스트가 쉽다. | Broadcast BC-BE-05 Phase 1 1라운드 Q1·Q2, 2라운드 Q2·Q3=a 및 추가 조건, Issue #71 보완, Phase 2-5 승인, 2026-12-04 |
| G-D022 | 관리 화면 경로의 컨테이너 오류 처리(ERROR 디스패치). (1) 보안 체인은 서블릿 ERROR 디스패치이면서 실제 대상이 `/error`이고, 컨테이너가 설정한 원래 요청 URI(`jakarta.servlet.error.request_uri`)가 `/manage` 또는 `/manage/**`(G-D021과 같은 경로 세그먼트 경계)인 요청만 인증 없이 허용한다. 유사 경로(`/management`·`/manage-other` 등)·일반 REQUEST 디스패치의 `/error`·`/error`가 아닌 ERROR 대상은 이 규칙에 해당하지 않는다. (2) 허용한 ERROR 디스패치는 원래 오류 상태 코드(없으면 500)를 유지한 관리 화면 HTML 오류 화면([BC-D036](broadcast/decisions.md#1-확정-결정))으로 응답한다. View 렌더링 단계 예외와 컨테이너 `sendError`를 모두 이 경로로 처리한다. 예외 메시지·스택 등 내부 정보는 넣지 않고, 오류 화면 처리 중 다시 오류가 나도 오류 처리를 반복하지 않는다. (3) 클라이언트가 `/error`를 직접 요청(REQUEST 디스패치)하면 기존 동작을 유지한다(인증 필요, 미인증 401 ProblemDetail). 관리 경로가 아닌 ERROR 디스패치, REST 오류 계약(G-D003)·인증 흐름(G-D021)은 바꾸지 않는다. (4) 응답이 이미 전송(commit)된 뒤의 오류는 상태 코드·본문을 바꿀 수 없는 한계로 두고 로그만 남긴다. 이 분기는 단위 테스트로 검증하고 실제 서버 재현은 하지 않는다. G-D004·G-D021 본문은 유지하고 이 결정이 관리 화면 오류 경로에 한해 보완한다. (5) (1)에서 허용한 ERROR 디스패치를 (2)로 처리하는 동안, 관리 화면 오류 View로 가는 내부 렌더링 요청 하나를 추가로 허용한다. 서블릿 컨테이너(내장 Tomcat)는 이 내부 요청도 ERROR 디스패치로 보기 때문이다. ERROR 디스패치, 유효한 처리 표지(오류 처리기가 (1)의 최초 진입이 인가를 통과한 뒤에만 서버 내부 요청 속성으로 설정하고 그 처리가 끝나면 지운다), (1)과 같은 원래 요청 URI 조건, 실제 대상이 지정된 관리 화면 오류 View 경로 하나인 것을 모두 충족해야 한다. 표지만 있거나, 대상이 다른 경로(다른 View 포함)이거나, 원래 URI가 관리 경로가 아니거나, ERROR가 아닌 디스패치이면 허용하지 않는다. (1) 문구보다 넓어지는 범위는 대상이 `/error`가 아닌 ERROR 디스패치 중 이 오류 View 경로 하나뿐이며, 이 View는 `/WEB-INF/` 아래라 클라이언트가 직접 요청할 수 없다. | View 렌더링 예외는 Controller 단계 예외 처리기를 거치지 않고 ERROR 디스패치로 넘어가며, 그때 stateless 체인은 인증 정보를 복원하지 않아 익명 인가 거부로 401 빈 본문이 됐다([BC-U11](broadcast/decisions.md#2-미결)). 원래 URI를 관리 경로로 한정하면 REST의 ERROR 디스패치 동작과 계약이 바뀌지 않는다. 필터에서 예외만 잡으면 `sendError` 경로가 남는다. 원래 URI 속성은 컨테이너가 설정해 클라이언트가 바꿀 수 없다. | Broadcast BC-BE-07 Phase 1 1라운드 Q2·Q3·Q7=a 및 추가 조건, Issue #78, Phase 2-5 승인, 2026-12-05. (5)는 BC-BE-07 S6 후속 Q1=a(내장 Tomcat에서 오류 처리 중 forward가 ERROR로 보임, 공통 보안 구성이 개별 View에 의존하지 않게 함)·보충 문구 승인, 2026-12-05 |
| G-D023 | 인증 결과의 토큰 만료 시각([G-D006](#3-공통-결정-이력) 보완): (1) global 인증 필터는 Access 쿠키 인증에 성공하면 검증한 토큰의 만료 시각을 Authentication의 details로 함께 넣는다. details는 만료 시각(`expiresAt`)만 담는 global 공개 record이고, 원본 JWT·쿠키 값·다른 클레임은 담지 않는다. (2) `AuthenticatedMember`와 `@CurrentMember`는 바꾸지 않는다. (3) 이 값을 쓰는 모듈은 인증된 요청·연결에서 details가 없거나 예상 타입이 아니면 실패로 처리한다(fail-closed). 현재 사용처는 chat WebSocket 연결 중 재검증이다([CH-D016](chat/decisions.md#1-확정-결정)). | WebSocket처럼 인증 뒤 오래 유지되는 연결은 토큰 만료 시각을 알아야 만료 뒤 동작을 막을 수 있는데, 지금은 필터가 검증한 만료 시각을 버린다. 인증 주체에 필드를 더하면 모든 사용처와 테스트 지원이 바뀌고 REST에는 쓸모없는 값이 퍼진다. 같은 요청에서 토큰을 다시 파싱하면 필터 판단(세션 확인)과 어긋날 수 있다. 기존 details 사용처는 없다(2026-12-14 확인). | Chat CH-BE-03 2라운드 Q9=a와 사용자 조건, Issue #149, 2026-12-14 |
| G-D024 | 업무 이벤트 전달의 예외 범위([G-D019](#3-공통-결정-이력) 보완): (1) Donation 후원 확정 이벤트에 한해 Transactional Outbox(영속 재전달·자동 재시도 포함)를 허용한다. (2) global에는 공통 Outbox 기반을 두지 않는다. (3) 그 밖의 업무 이벤트와 다른 모듈은 G-D019를 그대로 따른다. 다른 이벤트에 Outbox가 필요하면 새 공통 결정으로 범위를 넓힌다. Donation 쪽 소유권·적용(대상·저장 시점·전달 완료·재시도·종결)은 [DN-D011](donation/decisions.md#1-확정-결정)~[DN-D014](donation/decisions.md#1-확정-결정)다. | 결제 완료처럼 금전 사실에서 나온 후속 처리는 커밋 직후 장애로 영구 유실되면 안 된다. 예외 범위를 한 모듈의 한 이벤트로 좁혀 G-D019의 "필요하지 않은 전달 인프라를 두지 않는다" 원칙을 유지한다. | Donation 초기 기획 1라운드 Q1=a 및 조건(소유권 Donation, Global 공통화 안 함), DN-DOC-01 Phase 2-5 조건(공통 예외 범위만 기록), Issue #213, 2026-12-19 |
| G-D025 | 모듈 계층 의존 규칙([G-D015](#3-공통-결정-이력) 보완): (1) ArchUnit으로 모든 도메인 모듈에 계층 의존 방향을 검사한다. `in`은 `out`을, `app`은 `in`·`out`을, `domain`은 `app`·`in`·`out`을 참조하지 않는다. (2) 같은 모듈 안에서 `in`이 `domain`을 참조하는 것(엔티티 읽기, Enum, 값 객체, 도메인 예외)은 허용한다. `in`은 영속 저장소 Port(`app` 인터페이스 가운데 `out` 구현체가 DB에 접근하는 것, 이름이 아니라 구현체의 책임으로 판정)를 참조하지 않고, broadcast·comment의 `in`은 엔티티 상태 변경 메서드를 부르지 않는다. 둘 다 ArchUnit으로 검사한다([BC-D072](broadcast/decisions.md#1-확정-결정) (5), RF-02 ④ Q1=c). member·chat·streaming의 `in`은 지금 엔티티를 참조하지 않아 엔티티 상태 변경 검사 대상이 없다. 이 모듈들의 `in`이 엔티티를 참조하게 되면 검사 확대 여부를 검토한다. (3) (2)는 같은 모듈 안에서만 적용된다. 다른 모듈은 계속 그 모듈의 공개 API 패키지만 참조하고, 다른 모듈의 `domain`을 직접 참조하지 않는다. | [README 5장](../backend/README.md#5-모듈과-패키지-규칙)의 `in → app → domain`이 `in`의 `domain` 직접 참조를 정하지 않았다. 응답 DTO의 엔티티·Enum 읽기는 정상 사용이고(2026-12-20 기준 17개 파일), 막으면 변환 계층·재노출 타입이 늘어난다. 실제 위험인 `out` 직접 접근과 역방향 의존만 자동으로 막는다. | Refactoring RF-02 ① Q2=a 및 조건(같은 모듈 한정, 공개 API 경계 유지), Issue #217, Phase 2-5 승인, 2026-12-20. (2) 문구는 ④ Q1=c 구현과 맞추려고 같은 Issue 안에서 고쳤다(미병합 기록이라 새 번호 없음, S6 리뷰 Q1=a와 조건, 2026-12-20) |

## 4. 공통 미결

| ID | 미결 | 상태 | 출처·결정 시점 |
| --- | --- | --- | --- |
| G-U01 | DB 연동 테스트 방식(Testcontainers, Docker Compose 등): JPA 도입 단계에서 결정. | 확정 (G-D009) | `backend/README.md` 8장에서 이관(2026-11-25). 결정 시점 근거: [README 6장](../backend/README.md#6-의존성-도입-계획-q3) |
| G-U02 | CSRF 보호 방식(예: 쿠키 이중 제출 토큰)과 쿠키 속성. CSRF가 꺼진 동안의 조건은 G-D005. | 확정 (G-D014) | Member 4차 Q1(2026-11-26). 결정 시점: BE-03(MB-W05) 착수 전 |
| G-U03 | 화면이 보여 준 회원과 요청을 인증한 회원의 일치를 다른 상태 변경 API에서도 확인할지. 방송 생성·닉네임 변경 등은 **검토 후보**이며, 재현하지 않았으므로 확정된 결함이 아니다. 이미 적용한 곳은 [MB-D048](member/decisions.md#1-확정-결정)(모든 기기 로그아웃·탈퇴·탈퇴 인증 번호 발급)과 [CM-D024](comment/decisions.md#1-확정-결정)(댓글 작성)다. | 미결 | [CM-U15](comment/decisions.md#2-미결) (3)에서 이관(Issue #200, 2026-12-18). 결정 주체: 해당 API의 모듈과 FE 공통 인증. 결정 시점: 해당 모듈의 후속 Issue 착수 때 |
