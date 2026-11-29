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
| MB-W12 | React 인증 화면(FE 번호 체계) | — | 대기 |
| MB-W13 | Swagger Spec 대조(각 작업과 병행) | — | 진행 중 |
| MB-W14 | 회원가입 IP 제한(10분 20회)·비밀번호 길이(10~30자) 정책 변경(BE-06, MB-D026·D027) | #24 | 완료(PR #25) |
| MB-W15 | 내 정보 조회·닉네임 수정 API, 모듈 간 회원 조회 공개 인터페이스, 모듈 경계 검사(BE-07, MB-D028·D029, G-D015) | #27 | 완료(PR #28) |
| MB-W16 | 만료 PENDING 회원 정리 배치·LOCAL 가입 시 즉시 회수(BE-08, MB-D030·D031, G-D016) | #30 | 완료(PR #33) |
| MB-W17 | 비밀번호 변경·재설정, 회원별 세션 색인·전체 폐기, 자격 변경 정합성(BE-09, MB-D032~D035) | #36 | 진행 중 |

## 2. 차단 요소

- ~~[G-U01](../policy.md#4-공통-미결) DB 연동 테스트 방식 미결~~ — 해소([G-D009](../policy.md#3-공통-결정-이력), 2026-11-26).
- ~~global 공통 기반(Issue #8)~~ — 완료(PR #9, 2026-11-26).
- BE-03(MB-W05)에서 할 일로 넘겨받음: OpenAPI cookie 방식 보안 스킴 정의. 쿠키 이름·속성은 확정([MB-D013](decisions.md#1-확정-결정)). 근거: [docs/global/module.md](../global/module.md) 1장.
- ~~[G-U02](../policy.md#4-공통-미결) CSRF 방식 미결~~ — 해소([G-D014](../policy.md#3-공통-결정-이력), 2026-11-26).
- Frontend 협의 안건(Issue #13에서 FE 코드는 고치지 않음): FE-D014·FE-U04(XSRF 헤더 사용과 `GET /api/v1/auth/csrf` 호출, G-D014), FE-U02(쿠키 이름·오류 코드, MB-D011~D013), FE-U08(`status=OTP_REQUIRED`, MB-D015).
- 외부 공개 전 결정: [MB-U06](decisions.md#2-미결) 신뢰 프록시·클라이언트 IP, [MB-U04](decisions.md#2-미결) 키 교체·복구.
- 범위 밖 미결(BE-04 구현을 막지 않음): [MB-U07](decisions.md#2-미결) 모든 기기 로그아웃·회원별 세션 색인·정지 시 즉시 폐기. 색인·전체 폐기와 비밀번호 변경·재설정 시 폐기는 BE-09(MB-D032~D035)에서 부분 확정, 나머지는 BE-10에서 결정.
- Frontend 협의 안건: FE-U02(Refresh 호출 시점·FE-D007과의 관계, `AUTH_REFRESH_INVALID`, MB-D020~D022). Issue #17에서 FE 문서·코드는 고치지 않는다.
- 범위 밖 미결(BE-05 구현을 막지 않음): [MB-U08](decisions.md#2-미결) 기존 LOCAL 회원의 Google 계정 연결.
- Frontend 협의 안건: FE-U02(Google 로그인 시작 링크, OTP 입력·실패 화면 경로와 `?error=` 코드, MB-D024). Issue #21에서 FE 문서·코드는 고치지 않는다.
- Frontend 전달 안건: 가입 비밀번호 길이·오류 문구, 로그인 화면 길이 검사 없음(MB-D026), 가입 IP 제한·`Retry-After`(MB-D027). Issue #24에서 FE 문서·코드는 고치지 않는다. 반영 위치: FE-03(PR #20), Merge 순서 #24 → FE-03.
- Frontend 전달 안건: 현재 회원 조회 `GET /api/v1/members/me`·닉네임 수정(MB-D028), FE-U02(실제 Auth Adapter). Issue #27에서 FE 문서·코드는 고치지 않는다.
- Frontend 전달 안건: 비밀번호 변경 화면(`PUT /api/v1/members/me/password`, 오류 코드), 재설정 요청·확정 화면(`/password-reset#token=`, 항상 202, 토큰 무효 400), 배포 시 기존 세션 무효로 전원 재로그인(MB-D032~D034). Issue #36에서 FE 문서·코드는 고치지 않는다.
- 후속 과제(PR #37 CodeRabbit 대응에서 발견, 이번 PR에서 고치지 않음): `member.limits.otp-issue`·`login-failure`는 일부 필드만 설정하면 나머지가 null·0으로 바인딩된다(`ResetIssue`처럼 필드별 기본값·범위 검사 필요). `MemberOAuthProperties`는 공개 출처의 포트 범위(1~65535)를 검사하지 않는다.
