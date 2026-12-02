# frontend — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 사용자 화면을 제공하는 React SPA(`frontend/`)다. 관리자 화면(JSP)은 범위가 아니다([FE-D002](decisions.md#1-확정-결정)).
- FE-01(Issue #11)은 이후 화면이 공통으로 쓸 기반을 만들었다: API Client, 인증 상태, 오류 처리, 라우팅.
- FE-03(Issue #20)은 회원가입 화면을 만들었다.
- FE-04(Issue #26)는 로그인·이메일 OTP 화면과 Google 로그인 시작·오류 안내를 만들었다.
- FE-05(Issue #35)는 실제 인증 어댑터를 연결해 새로고침 뒤 인증 복원·Access 만료 대응·로그아웃·탭 간 동기화를 만들었다([FE-D045](decisions.md#1-확정-결정)~[FE-D053](decisions.md#1-확정-결정)).
- FE-07(Issue #40)은 인증 필요 영역의 앱 레이아웃과 내 정보 화면(조회·닉네임 수정)을 만들었다([FE-D055](decisions.md#1-확정-결정)~[FE-D062](decisions.md#1-확정-결정)).
- FE-08(Issue #45)은 비밀번호 재설정 요청·확정 화면과 비밀번호 변경 화면을 만든다([FE-D063](decisions.md#1-확정-결정)~[FE-D070](decisions.md#1-확정-결정)).

## 2. 액터

| 액터 | 설명 |
| --- | --- |
| 브라우저 사용자 | SPA를 여는 사람. 인증 여부에 따라 공개 화면 또는 인증 필요 화면에 접근한다 |
| Backend API | `/api` 아래 Spring Boot API. 실제 인증·인가를 검증한다([FE-D012](decisions.md#1-확정-결정)) |

## 3. 유스케이스

| 유스케이스 | 요지 |
| --- | --- |
| 앱 시작 시 인증 초기화 | 인증 어댑터로 현재 인증 여부를 확인해 인증 상태를 정한다(인증 복원). 실패 유형에 따라 미인증 또는 초기화 오류가 된다([FE-D009](decisions.md#1-확정-결정), [FE-D045](decisions.md#1-확정-결정), [FE-D048](decisions.md#1-확정-결정)) |
| Access 만료 대응 | 사용 중 요청이 만료로 401을 받으면 탭 간 Refresh 조정을 거쳐 Refresh하고, GET만 한 번 다시 보낸다([FE-D046](decisions.md#1-확정-결정), [FE-D047](decisions.md#1-확정-결정)) |
| 로그아웃 | 보호 화면에서 로그아웃하면 서버가 세션을 폐기했을 때만 미인증이 되고 다른 탭에도 알린다([FE-D051](decisions.md#1-확정-결정), [FE-D052](decisions.md#1-확정-결정)) |
| 모든 기기 로그아웃 | 로그인한 사용자가 내 정보 화면에서 확인을 거쳐 이 기기를 포함한 모든 로그인 세션을 끝낸다. 서버가 폐기를 확인했을 때만 로그아웃으로 바뀌고, 결과를 알 수 없으면 인증 상태를 유지한다. 요청에는 화면이 확인한 회원 ID(예상 memberId)를 실어, 그 사이 다른 계정으로 바뀐 쿠키로 다른 회원의 세션을 지우지 않게 한다([FE-D075](decisions.md#1-확정-결정)~[FE-D077](decisions.md#1-확정-결정), [FE-D080](decisions.md#1-확정-결정), member [MB-D039](../member/decisions.md#1-확정-결정)) |
| 회원 탈퇴 | 로그인한 사용자가 내 정보 화면에서 회원 탈퇴 화면으로 가서 경고를 확인하고 본인 확인(LOCAL은 현재 비밀번호, GOOGLE은 메일로 받은 탈퇴 OTP)을 거쳐 탈퇴한다. 서버가 탈퇴를 확인했을 때만 로그아웃으로 바뀌고 로그인 화면에서 완료를 안내한다(용어는 member [CONTEXT](../member/CONTEXT.md#4-모듈-용어)의 탈퇴·익명화·탈퇴 OTP, [FE-D081](decisions.md#1-확정-결정)~[FE-D084](decisions.md#1-확정-결정)) |
| 내 정보 확인·닉네임 수정 | 로그인한 사용자가 Header의 "내 정보"로 내 정보 화면에 가서 계정 유형에 맞는 회원 프로필을 보고 닉네임을 고친다. 고친 닉네임은 Header에도 바로 보인다([FE-D055](decisions.md#1-확정-결정)~[FE-D058](decisions.md#1-확정-결정)) |
| 비밀번호 변경 | 로그인한 LOCAL 회원이 내 정보 화면에서 비밀번호 변경 화면으로 가서 현재 비밀번호를 확인받고 새 비밀번호로 바꾼다. 이 브라우저의 로그인은 유지되고 다른 기기는 다시 로그인해야 한다(용어는 member [CONTEXT](../member/CONTEXT.md#4-모듈-용어), [FE-D063](decisions.md#1-확정-결정)·[FE-D066](decisions.md#1-확정-결정)·[FE-D067](decisions.md#1-확정-결정)) |
| 비밀번호 재설정 | 비밀번호를 잊은 브라우저 사용자가 로그인 화면에서 재설정을 요청하고, 메일로 받은 링크의 확정 화면에서 새 비밀번호를 정한 뒤 로그인 화면으로 간다(용어는 member [CONTEXT](../member/CONTEXT.md#4-모듈-용어), [FE-D063](decisions.md#1-확정-결정)~[FE-D065](decisions.md#1-확정-결정)·[FE-D068](decisions.md#1-확정-결정)) |
| 인증 필요 화면 접근 | Auth Guard가 인증 상태에 따라 로딩·오류·로그인 이동·화면 표시 중 하나를 고른다([FE-D012](decisions.md#1-확정-결정)) |
| API 호출과 오류 표시 | 공통 Client가 요청을 검증·전송하고 오류를 정규화한다. 401은 지정한 인증 영향 범위에 따라 인증 상태에 반영한다([FE-D007](decisions.md#1-확정-결정), [FE-D010](decisions.md#1-확정-결정)) |
| 회원가입 | 브라우저 사용자가 username·이메일·닉네임·비밀번호를 입력해 가입한다. 가입한 계정은 첫 로그인 OTP 전까지 PENDING이다(계정 상태는 member [CONTEXT](../member/CONTEXT.md#4-모듈-용어)). 완료 안내 화면으로 이동한다([FE-D022](decisions.md#1-확정-결정)~[FE-D026](decisions.md#1-확정-결정)) |
| 일반 로그인 | 브라우저 사용자가 username·비밀번호로 1차 인증을 통과하면 OTP 확인 화면으로 간다. 이 단계는 로그인 완료가 아니다([FE-D037](decisions.md#1-확정-결정)) |
| Google 로그인 | 브라우저 사용자가 Google 로그인을 시작하면 Backend가 Google 인증 뒤 OTP 확인 화면으로 보내거나, 실패하면 로그인 화면에 오류 코드를 붙여 보낸다([FE-D038](decisions.md#1-확정-결정)) |
| 이메일 OTP 확인 | 두 로그인 방식이 같은 화면에서 이메일로 받은 4자리 OTP를 확인하거나 재발송한다. 확인에 성공하면 인증 상태가 `authenticated`가 되고 이동한다([FE-D034](decisions.md#1-확정-결정)~[FE-D036](decisions.md#1-확정-결정)) |

## 4. 모듈 용어

| 용어 | 뜻 |
| --- | --- |
| 인증 상태 | 앱 전역의 유일한 전역 값. `initializing`·`unauthenticated`·`authenticated` 중 하나 |
| initError | `initializing` 상태에서 초기화가 미인증이 아닌 이유(503·5xx·network·timeout 등)로 실패한 것 |
| 인증 영향 범위 | 요청마다 지정하는 401의 의미: `none`(인증과 무관), `initialization`(초기화 요청), `session`(현재 인증에 의존) |
| 인증 세대 | 인증 주체가 바뀔 때마다 증가하는 번호. 오래된 응답이 새 상태를 덮어쓰는 것을 막는다. 이미 서버에 전달된 요청과 Set-Cookie 반영은 막지 못한다([FE-D050](decisions.md#1-확정-결정)) |
| 인증 어댑터 | 인증 초기화·판정을 Backend 계약과 분리하는 인터페이스 |
| 미연결 어댑터 | 네트워크 호출 없이 항상 미인증인 어댑터. FE-04까지 운영·일반 개발에서 썼고, FE-05부터 운영은 실제 어댑터를 쓴다([FE-D045](decisions.md#1-확정-결정)). 로그인 성공은 어댑터가 아니라 로그인 성공 전환으로 반영한다 |
| 인증 복원 | 앱 시작·새로고침 때 `/me`와 필요하면 Refresh로 서버의 인증을 확인해 인증 상태를 되살리는 것([FE-D045](decisions.md#1-확정-결정)) |
| 탭 간 Refresh 조정 | 같은 브라우저의 여러 탭이 Refresh와 인증 쿠키를 바꾸는 요청을 한 번에 하나만 보내도록 맞추는 것(Web Locks 잠금 + 같은 탭 single-flight, [FE-D046](decisions.md#1-확정-결정)) |
| 재인증 필요 | 미인증의 한 사유(`reauthRequired`). 서버 세션이 남아 있을 수 있어도 FE가 확인할 수 없거나 다른 계정 응답이 와서, 사용자의 명시적 로그인·OTP 성공 전까지 자동 복원하지 않는 탭 상태. Backend 강제 재인증과 다르다([FE-D049](decisions.md#1-확정-결정)) |
| 로그인 성공 전환 | OTP 확인 성공 응답을 받아 인증 상태를 `authenticated`로 바꾸고 인증 세대를 올리는 것([FE-D034](decisions.md#1-확정-결정)) |
| OTP 확인 화면 상태 | OTP 확인을 기다리는 동안 `/login/otp` 화면만 가진 값(만료 시각·재발송 대기 등). 전역 인증 상태가 아니고 계정 상태 PENDING과도 다르다. 서버 쪽 대기 상태는 member의 OTP Challenge([CONTEXT](../member/CONTEXT.md#4-모듈-용어))다 |
| 앱 레이아웃 | 인증 필요 영역의 화면들이 함께 쓰는 틀. Header(서비스 이름·내 정보·닉네임·로그아웃)를 가진다. 공개 화면에는 쓰지 않는다([FE-D055](decisions.md#1-확정-결정)) |
| 내 정보 화면 | 로그인한 사용자가 자기 회원 프로필을 보고 닉네임을 고치는 `/app/me` 화면([FE-D055](decisions.md#1-확정-결정), [FE-D058](decisions.md#1-확정-결정)) |
| 회원 프로필 | 화면에 보여 주는 회원 정보(닉네임·이메일·로그인 방식 등). 서버가 원본이고 앱 레이아웃 범위에만 있다. 인증 판단에 쓰는 principal(`memberId`·`role`)과 다르며 전역 인증 상태에 넣지 않는다([FE-D056](decisions.md#1-확정-결정), [FE-D057](decisions.md#1-확정-결정)) |
| 가안 Mock | 테스트에서만 쓰는 어댑터·응답. 확정 계약이 아님을 "가안"으로 표시한다 |
| Auth Guard | 인증 필요 화면 앞의 화면 접근 제어. 보안 경계가 아니다 |
| CSRF 토큰 확보 | 상태 변경 요청 전에 `XSRF-TOKEN` 쿠키를 읽고, 없으면 `/api/v1/auth/csrf`를 한 번만(single-flight) 호출해 쿠키를 받는 것 |
