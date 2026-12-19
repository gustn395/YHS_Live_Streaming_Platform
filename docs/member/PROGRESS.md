# member — PROGRESS

작업 상태(`MB-W##`)와 차단 요소만 적는다. 작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 작업 상태

| ID | 작업 | Issue | 상태 |
| --- | --- | --- | --- |
| MB-W01 | DB 기반·스키마(JPA·PostgreSQL·Flyway·Testcontainers) | #10 | 완료(PR #12) |
| MB-W02 | Member Entity·포트·JPA 어댑터 | #10 | 완료(PR #12) |
| MB-W03 | 비밀번호 해시·정책·유출 비밀번호 검사(HIBP) | #10 | 완료(PR #12) |
| MB-W04 | 회원가입 API | #10 | 완료(PR #12) |
| MB-W05~W08 | JWT·쿠키·CSRF·Redis 기반, 로그인 1차 인증, OTP, 토큰 발급(BE-03). 가입 IP Rate Limit(MB-D018)·로그인 재해시 포함 | #13 | 완료(PR #15) |
| MB-W09~W10 | Refresh Rotation, 로그아웃(BE-04). CSRF 세션 인증 전략 수정(GL-T018) 포함 | #17 | 완료(PR #19) |
| MB-W11 | Google OIDC(BE-05): 이메일 OTP 연계, GOOGLE 회원 자동 가입 | #21 | 완료(PR #22) |
| MB-W12 | React 인증 화면(FE 번호 체계) | — | 이관 완료(FE-W03~W05, [frontend PROGRESS](../frontend/PROGRESS.md#1-작업-상태)) |
| MB-W13 | Swagger Spec 대조(각 작업과 병행) | — | 종료(상시 규칙으로 전환: [member AGENTS.md](../../backend/modules/member/AGENTS.md) 5장) |
| MB-W14 | 회원가입 IP 제한(10분 20회)·비밀번호 길이(10~30자) 정책 변경(BE-06, MB-D026·D027) | #24 | 완료(PR #25) |
| MB-W15 | 내 정보 조회·닉네임 수정 API, 모듈 간 회원 조회 공개 인터페이스, 모듈 경계 검사(BE-07, MB-D028·D029, G-D015) | #27 | 완료(PR #28) |
| MB-W16 | 만료 PENDING 회원 정리 배치·LOCAL 가입 시 즉시 회수(BE-08, MB-D030·D031, G-D016) | #30 | 완료(PR #33) |
| MB-W17 | 비밀번호 변경·재설정, 회원별 세션 색인·전체 폐기, 자격 변경 정합성(BE-09, MB-D032~D035) | #36 | 완료(PR #37) |
| MB-W18 | 관리자 회원 조회·정지·역할 변경, 관리자 변경 직렬화·감사 이력, 모든 기기 로그아웃, GOOGLE 로그인 완료 잠금(BE-10, MB-D036~D040, G-D017) | #39 | 완료(PR #41) |
| MB-W19 | OTP 로그인 완료 때 이전 로그인 세션 폐기(BE-11, MB-D041) | #43 | 완료(PR #44) |
| MB-W20 | 설정 검증 보완(로그인 실패·OTP 발급 제한·고정 창 기간·OAuth 포트), 인덱스 검토, 문서 정비, 최종 회귀(BE-12, MB-D042·MB-D043) | #46 | 완료(PR #47) |
| MB-W21 | 회원 탈퇴(익명화·탈퇴 OTP), 로그인 수단 정책 기록(MB-U08 확정), 감사 이력 actor FK 인덱스 검토, Google 엔드포인트 포트 검사(BE-13, MB-D044~D046) | #49 | 완료(PR #51) |
| MB-W22 | 예상 memberId 일치 검증: 모든 기기 로그아웃·회원 탈퇴·탈퇴 OTP 발급(BE-14, MB-D048, MB-U11 확정) | #59 | 완료(PR #61) |
| MB-W23 | 신뢰 프록시 기반 클라이언트 IP 판정·제한 키 단위(MB-D050~MB-D052, MB-U06 확정)와 실기기 실제 IP 보존 구성(streaming [ST-D056](../streaming/decisions.md#1-확정-결정)) | #140 | 완료(PR #143) |

## 2. 차단 요소

- ~~[G-U01](../policy.md#4-공통-미결) DB 연동 테스트 방식 미결~~ — 해소([G-D009](../policy.md#3-공통-결정-이력), 2026-11-26).
- ~~global 공통 기반(Issue #8)~~ — 완료(PR #9, 2026-11-26).
- BE-03(MB-W05)에서 할 일로 넘겨받음: OpenAPI cookie 방식 보안 스킴 정의. 쿠키 이름·속성은 확정([MB-D013](decisions.md#1-확정-결정)). 근거: [docs/global/module.md](../global/module.md) 1장.
- ~~[G-U02](../policy.md#4-공통-미결) CSRF 방식 미결~~ — 해소([G-D014](../policy.md#3-공통-결정-이력), 2026-11-26).
- Frontend 협의 안건(Issue #13에서 FE 코드는 고치지 않음): FE-D014·FE-U04(XSRF 헤더 사용과 `GET /api/v1/auth/csrf` 호출, G-D014), FE-U02(쿠키 이름·오류 코드, MB-D011~D013), FE-U08(`status=OTP_REQUIRED`, MB-D015).
- 외부 공개 전 결정: ~~[MB-U06](decisions.md#2-미결) 신뢰 프록시·클라이언트 IP~~ — 정책 확정([MB-D050~MB-D052](decisions.md#1-확정-결정), Issue #140, 구현·검증은 MB-W23), [MB-U04](decisions.md#2-미결) 키 교체·복구.
- 배포 전 확인(MB-W23, [MB-U12](decisions.md#2-미결)): MB-U06 해소는 운영 보안 검증 완료가 아니다. 운영 환경의 외부 공개 전에 운영 신뢰 프록시 대역 값을 정하고, 실제 클라이언트 IP 보존과 신뢰 프록시 경계를 운영 구조에서 따로 실측한다. 실측 환경의 루프백 신뢰 경계([ST-D056](../streaming/decisions.md#1-확정-결정))는 운영에 그대로 쓰지 않는다.
- 클라이언트 IP 판정 공개 계약([MB-D053](decisions.md#1-확정-결정)): chat [CH-W14](../chat/PROGRESS.md#1-작업-상태)(Issue #180)에서 구현했고 상태도 그 행이 원본이다. 연결 제한도 MB-U12의 운영 신뢰 프록시 값에 영향을 받는다.
- ~~범위 밖 미결 [MB-U07](decisions.md#2-미결) 모든 기기 로그아웃·회원별 세션 색인·정지 시 즉시 폐기~~ — 해소(BE-09 MB-D032~D035, BE-10 MB-D036~D040 확정, 2026-11-29).
- Frontend 협의 안건: FE-U02(Refresh 호출 시점·FE-D007과의 관계, `AUTH_REFRESH_INVALID`, MB-D020~D022). Issue #17에서 FE 문서·코드는 고치지 않는다.
- ~~범위 밖 미결 [MB-U08](decisions.md#2-미결) 기존 LOCAL 회원의 Google 계정 연결~~ — 해소(미지원 확정, [MB-D044](decisions.md#1-확정-결정), Issue #49).
- Frontend 협의 안건: FE-U02(Google 로그인 시작 링크, OTP 입력·실패 화면 경로와 `?error=` 코드, MB-D024). Issue #21에서 FE 문서·코드는 고치지 않는다.
- Frontend 전달 안건: 가입 비밀번호 길이·오류 문구, 로그인 화면 길이 검사 없음(MB-D026), 가입 IP 제한·`Retry-After`(MB-D027). Issue #24에서 FE 문서·코드는 고치지 않는다. 반영 위치: FE-03(PR #20), Merge 순서 #24 → FE-03.
- Frontend 전달 안건: 현재 회원 조회 `GET /api/v1/members/me`·닉네임 수정(MB-D028), FE-U02(실제 Auth Adapter). Issue #27에서 FE 문서·코드는 고치지 않는다.
- Frontend 전달 안건: 비밀번호 변경 화면(`PUT /api/v1/members/me/password`, 오류 코드), 재설정 요청·확정 화면(`/password-reset#token=`, 항상 202, 토큰 무효 400), 배포 시 기존 세션 무효로 전원 재로그인(MB-D032~D034). Issue #36에서 FE 문서·코드는 고치지 않는다.
- ~~후속 과제(PR #37 CodeRabbit 대응에서 발견): `member.limits.otp-issue`·`login-failure` 부분 바인딩, `MemberOAuthProperties` 포트 범위 미검사~~ — 해소(MB-W20, Issue #46, MB-T106~MB-T109).
- 배포 전 확인(BE-10, [MB-D036](decisions.md#1-확정-결정) ⑤): 관리자 목록 검색어(이메일 포함)는 GET 쿼리 문자열이다. 운영 Caddy·Tomcat access log에서 `/api/v1/admin/**` 쿼리 문자열을 제외·마스킹하고, 운영에서 SQL bind 로그를 켜지 않는다. 현재 저장소 설정에는 SQL bind 로그·Tomcat access log가 없고 운영 Caddy 설정이 없다.
- ~~승인 대기(BE-10): 관리자 목록 username·email 접두 검색 인덱스~~ — 결정([MB-D043](decisions.md#1-확정-결정), Issue #46): 두지 않는다. 다시 검토할 조건: 회원 수가 측정 규모(50,000행)를 크게 넘거나, 관리자 목록·COUNT 응답이 느리다는 실측 근거(느린 쿼리 로그·응답 시간)가 생길 때.
- 미결 [MB-U10](decisions.md#2-미결): 감사 이력 `member_admin_actions` 보존 기간(배포 단계 운영 정책과 함께). FK·행 보존은 [MB-D045](decisions.md#1-확정-결정) ⑨로 확정.
- Frontend 전달 안건: 모든 기기 로그아웃(`POST /api/v1/members/me/sessions/revoke-all`, 204·쿠키 삭제·CSRF 재생성, [MB-D039](decisions.md#1-확정-결정)). 관리자 화면은 JSP 단계(시점 미정)이고 Issue #39에서 FE·JSP 코드는 만들지 않는다.
- Frontend 전달 안건: OTP 로그인 완료 때 요청 쿠키가 증명하는 이전 로그인 세션이 서버에서 폐기된다([MB-D041](decisions.md#1-확정-결정)). 응답·쿠키 계약은 그대로라 FE 코드 변경은 없다. 다른 탭 Refresh와의 경합은 FE-D046 인증 쿠키 공통 잠금이 줄인다(잔존 위험은 MB-D041 ⑤). Issue #43에서 FE 문서·코드는 고치지 않는다.
- 배포 전 확인(BE-13, [MB-D045](decisions.md#1-확정-결정) ⑦): 운영 DB에 `withdrawn.invalid` 도메인 이메일이 있는지 조회로 확인한다(`SELECT id FROM members WHERE email LIKE '%@withdrawn.invalid'`). 있으면 임의로 삭제·변경하지 않고 보고한다.
- Frontend 전달 안건: 회원 탈퇴(LOCAL `POST /api/v1/members/me/withdrawal` 현재 비밀번호, GOOGLE `POST /api/v1/members/me/withdrawal/otp` 발급 → OTP 제출, 성공 204·인증 쿠키 삭제·CSRF 재생성, 오류 코드 `MEMBER_WITHDRAWAL_METHOD_MISMATCH`·`MEMBER_WITHDRAWAL_OTP_MISMATCH`·`MEMBER_WITHDRAWAL_OTP_INVALID` 등, [MB-D045](decisions.md#1-확정-결정)·[MB-D046](decisions.md#1-확정-결정)). Issue #49에서 FE 문서·코드는 고치지 않는다.
- ~~Frontend 요청 후속 안건(frontend Issue #55 CodeRabbit AR-1): 미결 [MB-U11](decisions.md#2-미결) 예상 memberId 일치 검증~~ — 확정([MB-D048](decisions.md#1-확정-결정), Issue #59).
- Frontend 전달 안건(Issue #59에서 FE 문서·코드는 고치지 않음): 모든 기기 로그아웃·탈퇴 OTP 발급·탈퇴 요청 본문에 `expectedMemberId`(필수) 전송, 불일치 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`(쿠키·CSRF 유지) 처리([MB-D048](decisions.md#1-확정-결정) ②③). FE-10 화면 적용은 별도 FE Issue·Worktree로 병렬 진행한다.
- Merge 순서(Issue #59, [MB-D048](decisions.md#1-확정-결정) ⑤): FE 후속 PR을 먼저 Merge한 뒤 이 브랜치에 최신 main을 Merge하고, CI와 `e2e-ci` workflow_dispatch FULL(E2E-14)을 확인한 뒤 Merge한다.
- 배포 전 확인(BE-14, [MB-D048](decisions.md#1-확정-결정), PR #61 CodeRabbit 하위 호환성 지적): FE 선행 Merge와 FULL E2E(E2E-14)는 main 코드끼리의 계약 정합만 확인한다. 실제 배포에서는 배포 전에 열려 있던 탭이나 캐시된 이전 Frontend 번들이 `expectedMemberId` 없이 보내 400을 받을 수 있다(서버 상태는 바뀌지 않고, 새로 고친 뒤 다시 시도). 보안상 위험: 구버전 Frontend에서 모든 기기 로그아웃이 400으로 실패하면 폐기하려던 다른 기기(탈취된 기기 포함)의 로그인 세션이 그대로 남는다. 사용자가 실패를 알아채고 새로 고친 뒤 다시 실행할 때까지 그 세션은 유효하다. 필수 검증은 완화하지 않는다(MB-D048 유지). 배포 순서·Frontend 정적 파일 캐시 무효화는 배포 단계에서 확인한다.
