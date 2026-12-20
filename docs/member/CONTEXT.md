# member — CONTEXT

작성 규칙: [docs/INDEX.md 4장](../INDEX.md#4-작성-규칙)

## 1. 모듈 역할

- 역할 원문: [backend/README.md 5장](../../backend/README.md#5-모듈과-패키지-규칙)의 `member/` 항목과
  [modules/member/build.gradle.kts](../../backend/modules/member/build.gradle.kts) 주석(회원가입, 로그인, OTP, OAuth, 회원 정보).

## 2. 액터

- 방문자: 아직 회원이 아니거나 로그인하지 않은 사용자. 회원가입·로그인을 한다.
- 회원: 가입한 사용자. 로그인(BE-03)으로 토큰을 받는다. 자기 정보를 조회하고 닉네임을 바꾼다(MB-W15). LOCAL 회원은 비밀번호를 바꾸거나 재설정한다(MB-W17). 모든 기기에서 로그아웃한다(MB-W18). 본인 확인 뒤 스스로 탈퇴할 수 있다([MB-D045](decisions.md#1-확정-결정)). LOCAL은 ID·비밀번호로만, GOOGLE은 Google OAuth로만 로그인한다([MB-D044](decisions.md#1-확정-결정)).
- 관리자(ADMIN): role이 ADMIN인 회원. 회원을 조회하고 정지·정지 해제·역할 변경을 한다(MB-W18). 첫 관리자는 운영자가 DB에서 지정한다([MB-D036](decisions.md#1-확정-결정)).

## 3. 유스케이스

- 일반 회원가입(MB-W04): 방문자가 username·비밀번호·이메일·닉네임으로 가입하면 PENDING 회원이 생긴다([MB-D003](decisions.md#1-확정-결정)). 토큰은 발급하지 않는다.
- 로그인(MB-W06~W08, BE-03): 방문자가 username·비밀번호로 1차 인증을 통과하면 OTP Challenge가 생기고 이메일로 OTP를 받는다. OTP를 확인하면 로그인 세션과 토큰이 발급되고, PENDING 회원은 ACTIVE가 된다([MB-D011](decisions.md#1-확정-결정), [MB-D015](decisions.md#1-확정-결정)). 이 브라우저가 쥐고 있던 이전 로그인 세션은 서버에서 폐기한다([MB-D041](decisions.md#1-확정-결정)).
- Refresh(MB-W09, BE-04): 회원이 Refresh Token으로 같은 로그인 세션에서 새 Access·Refresh Token을 받는다. 로그인 세션의 절대 만료 시각(최초 로그인 + 7일)은 그대로이고 늘어나지 않는다. Refresh마다 회원 상태를 다시 확인한다([MB-D020](decisions.md#1-확정-결정), [MB-D021](decisions.md#1-확정-결정)).
- 로그아웃(MB-W10, BE-04): 회원이 이 브라우저가 쥔 로그인 세션을 서버에서 폐기하고 인증 쿠키를 지운다([MB-D022](decisions.md#1-확정-결정)).
- 내 정보 조회·수정(MB-W15, BE-07): 로그인한 회원이 자기 정보를 보고 닉네임을 바꾼다. 정지된 회원은 쓸 수 없고 그 세션은 폐기된다([MB-D028](decisions.md#1-확정-결정)). 다른 모듈은 공개 인터페이스로 회원 요약만 조회한다([MB-D029](decisions.md#1-확정-결정)).
- 만료 PENDING 정리(MB-W16, BE-08): 가입 뒤 24시간 안에 첫 OTP를 마치지 않은 PENDING 회원을 주기 배치로 지우고, 그 회원이 쥔 username·이메일로 누가 가입하면 그 자리에서 회수한다([MB-D030](decisions.md#1-확정-결정)).
- 비밀번호 변경(MB-W17, BE-09): 로그인한 LOCAL 회원이 현재 비밀번호를 확인받고 새 비밀번호로 바꾼다. 지금 쓰는 기기의 로그인 세션은 유지되고 다른 기기의 세션은 폐기된다([MB-D033](decisions.md#1-확정-결정)).
- 비밀번호 재설정(MB-W17, BE-09): 비밀번호를 잊은 방문자가 이메일을 입력하면, ACTIVE LOCAL 회원일 때만 그 이메일로 재설정 링크가 간다. 링크로 새 비밀번호를 정하면 그 회원의 모든 로그인 세션이 폐기되고 다시 로그인해야 한다([MB-D034](decisions.md#1-확정-결정)).
- Google 로그인(MB-W11, BE-05): 방문자가 Google 인증(OIDC)을 1차 인증으로 통과하면 LOCAL과 같이 OTP Challenge가 생기고 이번 Google 이메일로 OTP를 받는다. 처음이면 PENDING GOOGLE 회원이 자동으로 생긴다. OTP를 확인하면 로그인 세션과 토큰이 발급되고 PENDING 회원은 ACTIVE가 된다([MB-D023](decisions.md#1-확정-결정)~[MB-D025](decisions.md#1-확정-결정)).

- 모든 기기 로그아웃(MB-W18, BE-10): 로그인한 회원이 지금 기기를 포함한 자기 로그인 세션을 모두 폐기하고 진행 중인 OTP Challenge를 무효로 한다. 이미 OTP를 통과한 진행 중 로그인까지 취소하지는 않는다([MB-D039](decisions.md#1-확정-결정)). 화면이 확인한 회원(예상 memberId)과 로그인한 회원이 다르면 거부한다([MB-D048](decisions.md#1-확정-결정)).
- 회원 관리(MB-W18, BE-10): 관리자가 회원을 검색·조회하고, 사유를 적어 회원을 정지·정지 해제하거나 역할을 바꾼다. 정지·역할 변경은 그 회원의 로그인 세션을 즉시 폐기하고 모든 변경은 감사 이력에 남는다. 자기 자신과 마지막 ACTIVE 관리자는 정지·강등할 수 없다([MB-D036](decisions.md#1-확정-결정)~[MB-D038](decisions.md#1-확정-결정)).
- 회원 탈퇴(MB-W21, BE-13): 로그인한 ACTIVE 회원이 본인 확인(LOCAL은 현재 비밀번호, GOOGLE은 이메일로 받은 탈퇴 OTP) 뒤 탈퇴한다. 개인정보는 즉시 익명화되고 모든 로그인 세션이 폐기되며, 같은 이메일로 다시 가입하면 다른 회원이 된다. 마지막 ADMIN은 탈퇴할 수 없다([MB-D045](decisions.md#1-확정-결정), [MB-D046](decisions.md#1-확정-결정)). 탈퇴와 탈퇴 OTP 발급도 예상 memberId가 로그인한 회원과 다르면 거부한다([MB-D048](decisions.md#1-확정-결정)).

## 4. 모듈 용어

| 용어 | 뜻 |
| --- | --- |
| 회원(Member) | 내부 회원 ID(memberId)로 식별되는 사용자. 가입 방식과 관계없이 하나의 식별 단위다 |
| 계정 유형(account type) | 회원이 어떤 방식으로 가입했는지: LOCAL(username·비밀번호) / GOOGLE(OAuth) |
| 만료 PENDING 회원 | 가입 시각 + 24시간이 지난 PENDING 회원. 로그인·활성화할 수 없고 정리·회수 대상이다(MB-D003, MB-D030) |
| 계정 상태(account status) | PENDING(가입 직후, 첫 OTP 전) / ACTIVE(사용 가능) / DISABLED(사용 중지) / WITHDRAWN(탈퇴, 개인정보 익명화, 되돌릴 수 없음) |
| 이메일 확인 여부(email_verified) | 이메일 소유가 확인됐는지. 계정 상태와 별개의 값이다. 일반 가입은 미확인 PENDING으로 시작하고, 첫 OTP 성공 때 확인됨·ACTIVE가 된다 |
| 문맥 단어(context word) | 비밀번호로 쓸 수 없는 서비스 이름, username과 그 파생어 |
| 유출 비밀번호 검사(breached password check) | 비밀번호가 알려진 유출 자료에 있는지 HIBP Pwned Passwords로 확인하는 것. 결과는 유출·통과·확인 불가 셋이다 |
| pepper | 비밀번호 해시에 한 번 더 쓰는 서버 비밀 키. DB 밖(환경변수)에 둔다 |
| 1차 인증(primary authentication) | 로그인에서 본인을 처음 확인하는 단계: LOCAL은 username·비밀번호, GOOGLE은 Google 인증(OIDC). 성공해도 로그인이 끝난 것이 아니며 토큰을 주지 않는다 |
| OTP Challenge | 1차 인증을 통과하고 OTP 확인을 기다리는 상태. 불투명 난수로 식별하고, 이것으로는 보호 API를 쓸 수 없다 |
| OTP | 이메일로 보내는 4자리 일회용 확인 번호. 한 Challenge 안에서 재발송하면 이전 OTP는 무효가 된다 |
| Refresh Token 교체(Rotation) | Refresh할 때마다 새 Refresh Token을 주고 이전 토큰을 다시 쓸 수 없게 하는 것. 로그인 세션(sid)과 절대 만료 시각은 그대로다 |
| 재사용 탐지(reuse detection) | 이미 교체된(사용된) Refresh Token이 다시 제출되면 탈취 가능성으로 보고 그 로그인 세션 전체를 폐기하는 것 |
| OAuth 연결(OAuth account link) | GOOGLE 회원과 외부 공급자 계정을 잇는 기록. 공급자(GOOGLE)와 공급자 사용자 ID(OIDC sub)로 회원 하나를 가리킨다 |
| OIDC sub | 공급자가 사용자마다 바꾸지 않고 주는 고유 ID. 이메일은 바뀔 수 있으므로 GOOGLE 회원은 sub로 찾는다 |
| OAuth 임시 인증 상태 | Google로 갔다가 돌아오는 동안만 쓰는 일회용 기록(state 등). 시작한 브라우저와 묶여 있고 한 번만 쓸 수 있다 |
| 비밀번호 변경(password change) | 로그인한 회원이 현재 비밀번호를 확인받고 비밀번호를 바꾸는 것. 재설정과 다르다 |
| 비밀번호 재설정(password reset) | 로그인하지 않은 회원이 이메일로 받은 일회용 링크로 비밀번호를 새로 정하는 것. 이메일 소유 확인이 유일한 확인 단계다 |
| 회원 단위 전체 세션 폐기 | 한 회원이 가진 로그인 세션을 모두(또는 지정한 하나만 남기고) 폐기하는 것. 회원별 세션 색인으로 찾는다(MB-D032) |
| 자격 지문(credential fingerprint) | 로그인 1차 인증에서 검증한 비밀번호 해시를 가리키는 값. 로그인을 마칠 때 비밀번호가 그 사이 바뀌었는지 판정한다(MB-D035) |
| 역할(role) | 회원의 권한 등급: USER(일반 회원) / ADMIN(관리자). 계정 상태와 별개의 값이다(MB-D036) |
| 정지·정지 해제 | 관리자가 ACTIVE 회원을 DISABLED로 바꾸는 것과 DISABLED 회원을 ACTIVE로 되돌리는 것. 해제해도 정지 전의 로그인·인증 진행은 되살아나지 않는다(MB-D038) |
| 감사 이력(admin action log) | 관리자가 회원 상태·역할을 바꿀 때마다 남는 기록: 누가, 누구를, 무엇에서 무엇으로, 왜, 언제. 추가만 한다(MB-D037) |
| 모든 기기 로그아웃 | 회원이 지금 기기를 포함한 자기 로그인 세션을 모두 폐기하는 것. 비밀번호 변경(지금 기기 유지)과 다르다(MB-D039) |
| 탈퇴·익명화 | 회원이 스스로 계정을 없애는 것. 회원 기록과 내부 회원 ID는 남기고 이메일·username·비밀번호·닉네임 같은 개인정보를 즉시 지운다. 정지(관리자가 사용을 멈추는 것)와 다르다(MB-D045) |
| 탈퇴 OTP | GOOGLE 회원이 탈퇴할 때 본인 확인용으로 이메일로 받는 일회용 번호. 로그인 OTP Challenge와 별개이고, 발급한 로그인 세션에서만 쓸 수 있다(MB-D046) |
| 예상 memberId(expected memberId) | 뜻은 [GLOSSARY](../GLOSSARY.md#1-공통-용어)가 원본이다. Member에서는 모든 기기 로그아웃·탈퇴·탈퇴 인증 번호 발급(MB-D048)과 닉네임 변경(MB-D055) 요청의 `expectedMemberId`다 |
