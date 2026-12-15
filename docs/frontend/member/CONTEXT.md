# frontend/member — CONTEXT

FE member 모듈 화면의 역할·유스케이스·용어다. 액터와 공통 용어는 [공통 CONTEXT.md](../CONTEXT.md), member 도메인 용어는 [member CONTEXT.md](../../member/CONTEXT.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3))으로 공통 문서에서 ID·본문·날짜를 바꾸지 않고 옮겼다(파일 위치가 바뀌어 상대 링크 경로만 조정).

## 1. 모듈 역할

- member Backend 계약(인증 API의 가입·로그인·OTP·Google, 내 정보·비밀번호·모든 기기 로그아웃·회원 탈퇴)을 쓰는 화면다.
- FE-03(Issue #20)은 회원가입 화면을 만들었다.
- FE-04(Issue #26)는 로그인·이메일 OTP 화면과 Google 로그인 시작·오류 안내를 만들었다.
- FE-07(Issue #40)은 인증 필요 영역의 앱 레이아웃과 내 정보 화면(조회·닉네임 수정)을 만들었다([FE-D055](../decisions.md#1-확정-결정)~[FE-D062](decisions.md#1-확정-결정)).
- FE-08(Issue #45)은 비밀번호 재설정 요청·확정 화면과 비밀번호 변경 화면을 만든다([FE-D063](decisions.md#1-확정-결정)~[FE-D070](decisions.md#1-확정-결정)).

## 2. 유스케이스

| 유스케이스 | 요지 |
| --- | --- |
| 모든 기기 로그아웃 | 로그인한 사용자가 내 정보 화면에서 확인을 거쳐 이 기기를 포함한 모든 로그인 세션을 끝낸다. 서버가 폐기를 확인했을 때만 로그아웃으로 바뀌고, 결과를 알 수 없으면 인증 상태를 유지한다. 요청에는 화면이 확인한 회원 ID(예상 memberId)를 실어, 그 사이 다른 계정으로 바뀐 쿠키로 다른 회원의 세션을 지우지 않게 한다([FE-D075](decisions.md#1-확정-결정)~[FE-D077](decisions.md#1-확정-결정), [FE-D080](decisions.md#1-확정-결정), member [MB-D039](../../member/decisions.md#1-확정-결정)) |
| 회원 탈퇴 | 로그인한 사용자가 내 정보 화면에서 회원 탈퇴 화면으로 가서 경고를 확인하고 본인 확인(LOCAL은 현재 비밀번호, GOOGLE은 메일로 받은 탈퇴 OTP)을 거쳐 탈퇴한다. 서버가 탈퇴를 확인했을 때만 로그아웃으로 바뀌고 로그인 화면에서 완료를 안내한다(용어는 member [CONTEXT](../../member/CONTEXT.md#4-모듈-용어)의 탈퇴·익명화·탈퇴 OTP, [FE-D081](decisions.md#1-확정-결정)~[FE-D084](decisions.md#1-확정-결정)) |
| 내 정보 확인·닉네임 수정 | 로그인한 사용자가 Header의 "내 정보"로 내 정보 화면에 가서 계정 유형에 맞는 회원 프로필을 보고 닉네임을 고친다. 고친 닉네임은 Header에도 바로 보인다([FE-D055](../decisions.md#1-확정-결정)~[FE-D058](decisions.md#1-확정-결정)) |
| 비밀번호 변경 | 로그인한 LOCAL 회원이 내 정보 화면에서 비밀번호 변경 화면으로 가서 현재 비밀번호를 확인받고 새 비밀번호로 바꾼다. 이 브라우저의 로그인은 유지되고 다른 기기는 다시 로그인해야 한다(용어는 member [CONTEXT](../../member/CONTEXT.md#4-모듈-용어), [FE-D063](decisions.md#1-확정-결정)·[FE-D066](decisions.md#1-확정-결정)·[FE-D067](decisions.md#1-확정-결정)) |
| 비밀번호 재설정 | 비밀번호를 잊은 브라우저 사용자가 로그인 화면에서 재설정을 요청하고, 메일로 받은 링크의 확정 화면에서 새 비밀번호를 정한 뒤 로그인 화면으로 간다(용어는 member [CONTEXT](../../member/CONTEXT.md#4-모듈-용어), [FE-D063](decisions.md#1-확정-결정)~[FE-D065](decisions.md#1-확정-결정)·[FE-D068](decisions.md#1-확정-결정)) |
| 회원가입 | 브라우저 사용자가 username·이메일·닉네임·비밀번호를 입력해 가입한다. 가입한 계정은 첫 로그인 OTP 전까지 PENDING이다(계정 상태는 member [CONTEXT](../../member/CONTEXT.md#4-모듈-용어)). 완료 안내 화면으로 이동한다([FE-D022](decisions.md#1-확정-결정)~[FE-D026](decisions.md#1-확정-결정)) |
| 일반 로그인 | 브라우저 사용자가 username·비밀번호로 1차 인증을 통과하면 OTP 확인 화면으로 간다. 이 단계는 로그인 완료가 아니다([FE-D037](decisions.md#1-확정-결정)) |
| Google 로그인 | 브라우저 사용자가 Google 로그인을 시작하면 Backend가 Google 인증 뒤 OTP 확인 화면으로 보내거나, 실패하면 로그인 화면에 오류 코드를 붙여 보낸다([FE-D038](decisions.md#1-확정-결정)) |
| 이메일 OTP 확인 | 두 로그인 방식이 같은 화면에서 이메일로 받은 4자리 OTP를 확인하거나 재발송한다. 확인에 성공하면 인증 상태가 `authenticated`가 되고 이동한다([FE-D034](../decisions.md#1-확정-결정)~[FE-D036](../decisions.md#1-확정-결정)) |

## 3. 모듈 용어

| 용어 | 뜻 |
| --- | --- |
| OTP 확인 화면 상태 | OTP 확인을 기다리는 동안 `/login/otp` 화면만 가진 값(만료 시각·재발송 대기 등). 전역 인증 상태가 아니고 계정 상태 PENDING과도 다르다. 서버 쪽 대기 상태는 member의 OTP Challenge([CONTEXT](../../member/CONTEXT.md#4-모듈-용어))다 |
| 내 정보 화면 | 로그인한 사용자가 자기 회원 프로필을 보고 닉네임을 고치는 `/app/me` 화면([FE-D055](../decisions.md#1-확정-결정), [FE-D058](decisions.md#1-확정-결정)) |
| 회원 프로필 | 화면에 보여 주는 회원 정보(닉네임·이메일·로그인 방식 등). 서버가 원본이고 앱 레이아웃 범위와 방송 상세의 채팅 패널 범위([FE-D159](../chat/decisions.md#1-확정-결정))에만 있다. 인증 판단에 쓰는 principal(`memberId`·`role`)과 다르며 전역 인증 상태에 넣지 않는다([FE-D056](decisions.md#1-확정-결정), [FE-D057](decisions.md#1-확정-결정)) |
