# frontend/member — module

FE member 모듈(member Backend 계약(인증 API의 가입·로그인·OTP·Google, 내 정보·비밀번호·모든 기기 로그아웃·회원 탈퇴)을 쓰는 화면)의 설계·현재 상태다. FE 공통 구조·인증 기반·API Client·라우팅은 [공통 module.md](../module.md). 작성 규칙: [docs/INDEX.md 4장](../../INDEX.md#4-작성-규칙)

## 1. To-Be 설계

| 구성 요소 | 설계 요지 | 근거 |
| --- | --- | --- |
| 회원가입 화면 | 공개 경로의 가입 화면과 완료 안내 화면. 클라이언트 형식 검증, 서버 오류 필드 표시, 429·503 안내, 비밀번호 표시 토글. 파일·경로 구조는 2장 As-Is | [FE-D022](decisions.md#1-확정-결정)~[FE-D026](decisions.md#1-확정-결정), [FE-D028](../decisions.md#1-확정-결정) |
| 모든 기기 로그아웃 (FE-10) | `/app/me` 계정 관리 영역(LOCAL·GOOGLE 공통)에서 화면 안 확인(초기 포커스 `취소`) 뒤 revoke-all(`session` 범위·쿠키 잠금). 204면 로그아웃과 같은 전환(`signedOutAll`)·`/login`, 실패는 재시도·결과 불명으로 나눠 인증 유지, 재시도는 같은 세대·회원일 때만 | [FE-D075](decisions.md#1-확정-결정)~[FE-D078](decisions.md#1-확정-결정) |
| 비밀번호 변경·재설정 (FE-08) | 공개 `/password-reset/request`(로그인 화면 링크, 202 같은 안내)·`/password-reset`(fragment 토큰을 메모리에만 두고 주소에서 제거, 유지·폐기 기준, 성공 뒤 `/login`, 인증 상태 불변), 인증 필요 `/app/me/password`(LOCAL만 링크, GOOGLE 안내, 성공 뒤 `/app/me`). 새 비밀번호·확인 칸과 가입 검증 재사용, 현재 비밀번호 10~30자, 결과 불명 구분, 429 메모리 대기. 변경 PUT만 `session` 범위·쿠키 잠금 | [FE-D063](decisions.md#1-확정-결정)~[FE-D070](decisions.md#1-확정-결정) |
| 로그인·OTP 화면 (FE-04) | `/login`: 빈 값만 검사하는 로그인 폼, Google 시작 버튼, `?error=` 고정 문구 안내. `/login/otp`: 화면 지역 상태(만료 시각·재발송 대기), 입력 칸 하나·문자열 OTP, 확인·재발송, 코드별 오류 처리, 성공 뒤 `from` 또는 `/app` | [FE-D035](decisions.md#1-확정-결정)~[FE-D038](decisions.md#1-확정-결정) |

## 2. As-Is

기준 시점과 작업별 변경 요지는 [공통 module.md 2장](../module.md#2-as-is) 첫 문단을 따른다. 2026-12-05 FE 문서 구조 개편([FE-D090](../decisions.md#1-확정-결정) (3))으로 공통 문서에서 ID·본문·날짜를 바꾸지 않고 옮겼다(파일 위치가 바뀌어 상대 링크 경로만 조정).

- 회원가입(`src/features/signup/`): `signupValidation.ts`(Backend 규칙 재현 범위는 [FE-D031](../decisions.md#1-확정-결정), 비밀번호 길이 상수는 [FE-D033](decisions.md#1-확정-결정)(MB-D026), `javaStrip`·
  `normalizeUsername`·필드별 검증, 이메일은 마지막 `@` 기준·local part의 따옴표 조각과 그 안의 백슬래시 이스케이프 허용), `signupApi.ts`(`submitSignup`, 상태 201과 본문을 함께 검사),
  `SignupForm.tsx`(React state, blur·재검사·제출 시 전체, 서버 오류 코드별 고정 문구, 코드별 안내는 계약 상태와 함께(중복 409, 유출 400), CSRF가 아닌 403도 화면에 머물러 공통 배너([FE-D032](decisions.md#1-확정-결정)), 동기 플래그로 제출 1건, 언마운트 시 요청 취소·타이머 정리, 비밀번호 토글은 글자 "표시" 고정·`aria-pressed`·눌림 스타일 `togglePressed`).
  서버 필드 오류는 제출 때 값과 지금 값을 Backend가 판정하는 값(username 소문자, 이메일 strip·소문자, 닉네임 strip, 비밀번호 원문)으로
  비교해 바뀌지 않은 필드에만 붙인다(비밀번호 오류는 아이디에도, 확인 오류는 비밀번호에도 의존, 유출 비밀번호는 비밀번호만). 붙일 오류가 없으면
  `role="status"` 고정 안내만 보인다. 붙인 서버 오류는 의존 필드를 `serverDepsRef`에 함께 기억해, 입력이 그 의존 필드를 바꾸면 지우고,
  클라이언트·서버 오류가 표시됐던 필드는 입력마다 다시 검사한다. 서버 오류가 오면 포커스는 표시 중인 클라이언트 오류와 합친 목록의 첫 필드로 옮긴다. 이벤트 처리는 최신 값·오류 ref(`valuesRef`·`clientErrorsRef`·`serverErrorsRef`) 위에 쌓고,
  오류 변경은 입력·blur·제출·서버 응답 모두 `updateErrors` 한 경로로 한다. 오류 요약은 개수 없는 고정 문구 `role="alert"`이고 실패할 때마다
  새 요소로 다시 알리며, 오류가 0건이 되면 꺼진다(다음 제출 실패까지 다시 켜지지 않음). 429는 마감 시각을 기억하고 공용 `shared/time/deadline.ts`의 `waitUntil`로
  기다리며(FE-04에서 바꿈, 동작 같음), 마감 전에는 버튼과 submit 이벤트를 모두 막는다. 화면은 `src/app/pages/SignupPage.tsx`(성공 시
  `/signup/complete`로 replace, state `{ signupCompleted: true }`)와 `SignupCompletePage.tsx`(state 없으면 `/signup`으로 replace),
  배치는 `AuthLayout.module.css`.
- 로그인(`src/features/login/`): `loginApi.ts`(`submitLogin`, 입력 그대로 전송, 200 `OTP_REQUIRED` 계약), `LoginForm.tsx`(빈 값만 막음·첫 빈 필드 포커스,
  401·400 같은 문구, 403 DISABLED 안내, 그 밖의 403·5xx·형식 오류 공통 문구로 화면 유지, 429 `Retry-After` 대기, 503 안내, 입력 유지, 처리 중 1건,
  `ready=false`면 제출 없음, 언마운트 때 요청 취소), `loginText.ts`(고정 문구), `googleLoginError.ts`(6개 코드 고정 문구·그 밖은 일반 문구).
  의존 방향은 login → otp 한쪽이다(`OtpRequired`·`parseOtpRequired`).
- OTP(`src/features/otp/`): `otpApi.ts`(`verifyOtp`는 `features/auth/memberAuthApi`의 `verifyOtpCode`에 맡김: 문자열 code·200 `LoginSuccessResponse` 검사 →
  `LoginPrincipal`(= `AuthPrincipal`, memberId·role). `accessTokenExpiresAt`은 시각 형식만 검사하고 버린다(규칙은 test-spec FE-T031, 시각 파서는 `shared/time/isoInstant.ts`),
  의존 방향은 otp → auth 한쪽,
  `resendOtp` 본문 없음, `parseOtpRequired` 로그인·재발송 공용, 재발송 간격 `RESEND_INTERVAL_SECONDS` 60초), `OtpForm.tsx`(입력 칸 하나·숫자만 4자리·`maxLength` 없음,
  4자리일 때만 확인, 확인·재발송 배타(`pendingRef`), 남은 시간 분:초와 재발송 대기 초를 `useCountdown`으로 1초마다 갱신, 코드별 처리와 다시 시작 사유 `onRestart`,
  확인 429는 확인 버튼만·재발송 429는 재발송 대기로 막음, `onVerified`가 false면 반영 실패 안내·진행 중 해제([FE-D042](decisions.md#1-확정-결정) (1)),
  언마운트 때 요청 취소·타이머 정리, 확인 함수 `verify`를 받으면 그것으로 확인하고 없으면 `verifyOtp`로 직접 보냄), `otpText.ts`(고정 문구, 다시 시작 사유 목록 `OTP_RESTART_REASONS`와 타입·`isOtpRestartReason`).
- 로그인·OTP 화면(`src/app/pages/`): `LoginPage.tsx`(`?from=`을 safeRedirect로 검사, 미인증 사유(initial 제외)별 안내·다시 시작 사유·Google 오류 안내, `?error=`와 다시 시작 사유는
  처음 값으로 문구를 정한 뒤 `error` 쿼리와 history state를 replace로 지움(`from` 유지, FE-D038·FE-D042 (2)), 성공하면 `/login/otp`로
  `{otpExpiresAt, resendAvailableAt(지금 + RESEND_INTERVAL_SECONDS), from}` state를 넘겨 이동, Google 시작 `<a href>`),
  `loginPageText.ts`, `loginFlowState.ts`(두 화면 사이 history state 타입 `OtpPageState`·`LoginPageState`, `loginPath(from)`), `OtpPage.tsx`(state 모양 확인·`from` 재검사, Context의 `verifyOtp`가 있으면 OtpForm에 넘겨 잠금 안에서 확인, 성공하면 `completeLogin`이 true일 때만 `from ?? '/app'`으로 replace(false면 이동 없음),
  재발송하면 history state를 새 값으로 replace, 다시 시작이면 `/login?from=`으로 replace하고 사유 state, 처음부터 다시 로그인 링크는 `from`을 유지). history state는 브라우저가 새로고침에도 유지하므로 일반 로그인 뒤 새로고침해도 저장된
  만료 시각·재발송 가능 시각을 그대로 쓴다(마감 시각이라 새로고침으로 늘어나지 않음).
- 내 정보·회원 탈퇴(FE-07·FE-11. 앱 레이아웃과 화면 요청의 인증 쿠키 잠금은 [공통 module.md 2장](../module.md#2-as-is) "앱 레이아웃·내 정보"):
  - `src/features/profile/memberProfileApi.ts`: `fetchProfile`(GET `/me`, `session`)·`updateNickname`(PATCH `/me` `{nickname, expectedMemberId}`, `session`, CSRF는 공통 Client, FE-D200)·`isExpectedMemberMismatch`(409와 코드
    `MEMBER_EXPECTED_MEMBER_MISMATCH`가 모두 맞을 때만). 둘 다
    `authCookieLock: true`로 인증 쿠키 공통 잠금 안에서 보낸다(FE-D061).
    파서는 memberId를 먼저 비교해 다르면 `memberMismatch`(형식 오류에 가려지지 않음), 그다음 8개 필드·`accountType`·`accountStatus` 열거값·LOCAL만 username을 검사한다.
    role은 비어 있지 않은 문자열만 본다(FE-D060 예외, 인증 응답의 principal 파서는 그대로).
  - `MemberProfileProvider.tsx`(+`memberProfileContext.ts`·`useMemberProfile.ts`): 주체(`{epoch, memberId}`)별 상태 `loading`·`ready`·`error`. 현재 주체의 상태가 없을 때만
    조회한다(실패도 상태라 자동 재조회 없음). 같은 주체의 조회가 진행 중이면 다시 보내지 않는다. 응답은 마지막 요청이고 시작 주체가 지금 주체와 같을 때만 반영한다.
    렌더할 때도 저장된 주체가 지금 주체와 다르면 프로필을 내주지 않는다. memberId 불일치는 `reportSessionEnd(시작 세대, 'reauthRequired')`, 403 DISABLED는
    `'accountDisabled'`. 언마운트(StrictMode 가상 언마운트 포함)하면 진행 중 조회를 abort한다. `replaceProfile`은 PATCH 성공 응답 전용이다.
  - `NicknameEditor.tsx`(+`profileText.ts`): 지역 상태(수정 모드·입력·필드 오류·저장 중). `validateNickname`·`javaStrip`(가입 화면)을 재사용한다. 오류는
    `classifyFormFailure`로 나누고 `session-renewed`는 먼저 다시 저장 안내, transport(network·timeout·2xx 형식 오류)는 결과 불명, 503·5xx는 미반영을 단정하지 않는
    안내(전송 전 실패 `beforeSend`면 저장하지 못했다고 안내). 저장 중 입력 칸은 `readOnly`(제출값 고정, 오류 칸 포커스는 가능). 늦은 응답은 시작 주체와 비교해 버린다.
    화면이 주체별 `key`로 다시 만든다. 보내기 전에 화면 주체(공유 프로필의 세대·memberId)와 지금 인증 주체를 비교해 다르면 보내지 않는다. 409 회원 불일치
    (`isExpectedMemberMismatch`)는 오류 분류 전에 `reportSessionEnd(시작 세대, 'reauthRequired')`만 부르고 안내하지 않는다. 응답 memberId 불일치(옛 Backend
    사후 탐지)는 성공 응답 경로의 `memberMismatch`로 따로 처리한다(FE-D200 (2)·(3)).
  - 회원 탈퇴(FE-11, [FE-D081](decisions.md#1-확정-결정)~[FE-D084](decisions.md#1-확정-결정)·[FE-D086](decisions.md#1-확정-결정)): `src/app/pages/WithdrawalPage.tsx`(공유 프로필로 로딩·실패·다시 시도,
    폼은 주체별 `key`, `내 정보로 돌아가기` 링크). `features/withdrawal/`: `withdrawalApi.ts`(`issueWithdrawalOtp`: `POST /members/me/withdrawal/otp`,
    본문 `{expectedMemberId}`, 202와 `otpExpiresAt` ISO 시각만 성공. `withdraw`: `POST /members/me/withdrawal`, 본문 `{password | otp, expectedMemberId}`, 204만.
    둘 다 session 범위·`authCookieLock`), `withdrawalOutcome.ts`(`classifyWithdrawFailure`: `silent`·`mismatch`·`disabled`·`notice`(문구 키·필드·`Retry-After`)·`unknown`과
    OTP 처리 `keep`·`clearInput`·`discard`. `classifyIssueFailure`: 발급 결과 불명은 `issueUnknown`), `withdrawalText.ts`, `WithdrawalForm.tsx`(경고 목록·필수
    체크박스·LOCAL `PasswordField`(FE-D067 (3) 검사)·GOOGLE 발급 버튼(체크 전 비활성, 60초 재발급 대기·429 `Retry-After` 대기)과 4자리 입력·남은 시간·만료 안내.
    비밀번호·OTP는 컴포넌트 상태에만 있고 언마운트·주체 변경(`key`)으로 사라진다. 보내기 전에 화면 주체와 인증 주체(세대·memberId)를 비교해 다르면
    보내지 않고 입력을 모두 지운다. 화면 상태는 화면이 남아 있고 시작 세대·주체가 지금과 같을 때만 바꾼다(발급 응답 포함). 동기 플래그로 1건.
    언마운트하면 발급 요청만 abort하고 탈퇴 요청은 계속한다. 재발급 결과 불명이면 기존 발급 상태도 버리고 남은 재발급 대기는 유지하며, 발급 버튼은
    대기 중이면 남은 초를 보인다(FE-D086 (1)·(2)). 발급을 보낸 뒤 503 `MEMBER_OTP_DELIVERY_UNAVAILABLE`·`AUTH_SESSION_STORE_UNAVAILABLE`이면 기존 발급 상태도 버린다(FE-D087·FE-D088). 칸 오류로 끝난 제출은
    `FormBanner` 오류 요약(`fieldSummary`)과 칸 오류를 함께 보이고 그 칸으로 포커스, 칸을 고치면 요약을 지운다(FE-D028).
    204면 같은 흐름에서 `completeSignOutAll(시작 세대, 'withdrawn')`만 부르고 이동은 `RequireAuth`가 한다. 화면을 떠난 뒤의 204는 화면 주체 비교 없이
    Provider의 세대 검사만 거친다(같은 세대는 같은 회원, FE-D086 (3)). 실패 응답은 화면이 없으면 버린다. 409 불일치·403 사용 중지는 입력을 지우고
    `reportSessionEnd(시작 세대, reauthRequired | accountDisabled)`. GOOGLE에서 OTP가 소비됐을 수 있는 실패는 발급 상태를 버리고 재발급을 안내한다(마지막 ADMIN은
    사유만). 자동 재요청·자동 `/me`·결과 불명 알림 없음).
    한계(FE-11 CodeRabbit 3차 AR-3, 코드 변경 없음): 탈퇴 OTP 발급 상태는 폼 컴포넌트 지역 상태이고 탭 간 알림([FE-D051](../decisions.md#1-확정-결정))은
    login·logout·session-lost만 보내므로 탭끼리 발급 상태가 맞춰지지 않는다. Backend는 클라이언트가 발급 ID를 보내지 않아 최신 발급 기준으로 검증하므로,
    같은 브라우저(같은 로그인 세션)의 한 탭에서 재발급한 뒤 다른 탭에서 옛 번호를 내면 불일치로 새 OTP의 시도 횟수와 24시간 실패 횟수(로그인 OTP와
    합산)가 소모된다. 후속 개선 후보: ① 탭 알림에 발급 사실 공유(FE-D051 계약 변경) ② Backend가 발급 ID를 받아 다른 발급이면 무효 처리(member 결정
    필요) ③ 화면에 "다른 탭에서 다시 받았다면 최신 메일의 번호를 입력" 안내.
  - 한계: 세대가 바뀌기 전에 서버에 전달된 PATCH는 취소되지 않는다. 다른 회원 쿠키로 바뀐 경우는 Backend가 예상 memberId 검증([MB-D055](../../member/decisions.md#1-확정-결정))을 적용한 뒤
    저장 전에 409로 거부된다(FE-D200). 다른 탭의 닉네임 변경은 새로고침·레이아웃 재마운트 때 반영된다.
- 비밀번호 변경·재설정(FE-08, FE-D063~FE-D070), `src/features/password/`:
  - `passwordApi.ts`: `requestPasswordReset`(POST `/auth/password-reset` `{email}`, none, 202만 성공)·`confirmPasswordReset`(POST `/auth/password-reset/confirm`
    `{token,newPassword}`, none, 204만)·`changePassword`(PUT `/members/me/password` `{currentPassword,newPassword}`, session·`authCookieLock`, 204만). 그 밖의 2xx는
    파서가 던져 `invalid-response`가 된다. 값은 원문 그대로 보낸다.
  - `passwordOutcome.ts`: `classifyPasswordFailure(api, error)`가 `classifyFormFailure`를 바탕으로 API별 의미를 정한다. transport는 `beforeSend`면 `notSent`,
    아니면 `unknown`(`invalid-response` 포함), 503은 API별 허용 코드만 `retryLater`(그 밖은 `unknown`), 5xx는 `unknown`, 400·403·409 코드는 해당 API에서만 의미를 갖는다.
    `ApiRequestError`는 `notSent`. 토큰·입력값 처리는 폼이 한다(FE-D048과 별개).
  - `passwordValidation.ts`: 현재 비밀번호(필수, NFC code point 10~30, trim 없음)와 새 비밀번호(`validatePassword` 재사용, 재설정은 아이디 `''`). 길이 상수는
    `signupValidation`의 `PASSWORD_MIN`·`PASSWORD_MAX`(export만 추가).
  - `resetToken.ts`: `readResetToken(hash)`(순수, `token=` 하나·Base64url 43자만 토큰, 키 없음은 누락, 그 밖은 형식 오류, 디코딩 없음)·`clearResetFragment()`
    (`history.replaceState(history.state, '', pathname+search)`, fragment가 없으면 아무것도 안 함).
  - `PasswordField.tsx`(가입 화면 CSS·표시 토글 방식), `PasswordResetRequestForm.tsx`, `PasswordResetConfirmForm.tsx`, `PasswordChangeForm.tsx`, `passwordText.ts`.
    세 폼 공통: 동기 플래그로 1건, 처리 중 입력 `readOnly`, 실패 칸 포커스, `useRetryBlock`(429 마감 시각, 저장 안 함), 언마운트 때 abort, 자동 재전송 없음.
    확정 폼은 살아 있는지(`aliveRef`)와 abort를 응답 반영 전에 보고, 토큰 무효·결과 불명은 화면에 알려 토큰을 버리게 한다. 변경 폼은 제출 때 시작 주체
    (`{epoch, memberId}`)를 기록해 응답 반영·이동 전에 현재 주체와 비교하고, 403 DISABLED는 시작 세대로 `reportSessionEnd`, 결과 불명은 세 칸을 비운다.
  - `src/app/pages/PasswordResetRequestPage.tsx`, `PasswordResetPage.tsx`(토큰은 `useState` 초기화에서 순수하게 읽고 Effect에서 주소 정리, `hashchange`로 같은
    경로의 새 토큰을 받으면 폼을 `key`로 새로 만듦, 토큰을 쓸 수 없게 되면 토큰 없는 안내 상태로 바꿈, 성공 뒤 `/login` replace와 `LoginPageState`
    `passwordReset` 안내), `PasswordChangePage.tsx`(공유 프로필로 로딩·실패·GOOGLE 분기, 주체별 `key`, 성공 뒤 `/app/me` replace와 `myInfoFlowState.ts` 안내).
    `LoginPage.tsx`는 `비밀번호를 잊으셨나요?` 링크와 재설정 안내(status, 한 번 보인 뒤 지움), `MyInfoPage.tsx`는 LOCAL만 `비밀번호 변경` 링크와 변경 안내.
  - 한계(후속 수정 후보, FE-10 CodeRabbit CR-1과 같은 패턴): `classifyPasswordFailure`는 CSRF 발급 실패처럼 전송 전(`beforeSend`)에 끝난 5xx·
    정해지지 않은 503을 `unknown`으로 본다(보내지 않았으므로 반영 안 됨이 맞다). 아직 고치지 않았다.
  - 한계: 재설정 확정 뒤 이 탭이 재설정한 회원이었다면 인증 상태는 다음 인증 요청의 401·Refresh 실패로 정리된다(FE-D065). 서버에 이미 전달된 요청은
    abort로 취소되지 않는다.

## 3. 공개 API

- 다른 모듈이 import하는 공개 API는 없다. 화면 코드가 쓰는 공통 진입점은 [공통 module.md 3장](../module.md#3-공개-api).

## 4. 다른 모듈 의존

| 대상 | 의존 내용 | 근거 |
| --- | --- | --- |
| Backend 인증 계약 | 로그인·OTP·Google 로그인: `POST /api/v1/auth/login`·`/otp/resend`·`/otp/verify`, `GET /api/v1/auth/oauth2/authorization/google`, 실패 이동 `/login?error=`·성공 이동 `/login/otp`. 인증 복원·만료 대응·로그아웃(FE-05): `GET /api/v1/members/me`, `POST /api/v1/auth/refresh`, `POST /api/v1/auth/logout`, 모든 기기 로그아웃(FE-10) `POST /api/v1/members/me/sessions/revoke-all`(요청·응답·오류 코드는 [member module.md](../../member/module.md) API 표) | [FE-D034](../decisions.md#1-확정-결정)~[FE-D038](decisions.md#1-확정-결정), [FE-D045](../decisions.md#1-확정-결정)~[FE-D052](../decisions.md#1-확정-결정), [FE-D076](decisions.md#1-확정-결정) |
| Backend 내 정보 | `GET`·`PATCH /api/v1/members/me`(응답 `MemberProfileResponse`, 오류 코드는 [member module.md](../../member/module.md) API 표), 닉네임 규칙 MB-D008. PATCH 본문 `expectedMemberId`(필수, 불일치 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`: [MB-D055](../../member/decisions.md#1-확정-결정)·[G-D026](../../policy.md#3-공통-결정-이력)) | [FE-D056](decisions.md#1-확정-결정)~[FE-D058](decisions.md#1-확정-결정), [FE-D200](decisions.md#1-확정-결정), MB-D028 |
| Backend 회원가입 | `POST /api/v1/auth/signup` 요청·응답·오류 코드([member module.md](../../member/module.md) API 표), 검증 규칙(MB-D004·D005·D008) | [FE-D022](decisions.md#1-확정-결정), [FE-D031](../decisions.md#1-확정-결정) |

## 5. 데이터 모델

- 서버 데이터 모델은 없다. 클라이언트 상태는 [공통 module.md 5장](../module.md#5-데이터-모델).
