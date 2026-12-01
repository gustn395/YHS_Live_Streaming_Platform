package com.yhs.livestreaming.member.app;

import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/**
 * member 모듈 오류 코드(G-D003, MB-D008, MB-D010, MB-D011, MB-D015~D017, MB-D020). detail은 사용자에게 보여 줄 기본 문구다.
 * 로그인·OTP 코드는 인증 흐름 코드라 {@code AUTH_} 접두사를 쓴다(이름은 BE-03 ④ 승인).
 */
public enum MemberErrorCode implements ErrorCode {
    USERNAME_DUPLICATE(HttpStatus.CONFLICT, "MEMBER_USERNAME_DUPLICATE", "이미 사용 중인 아이디입니다."),
    EMAIL_DUPLICATE(HttpStatus.CONFLICT, "MEMBER_EMAIL_DUPLICATE", "이미 가입된 이메일입니다."),
    PASSWORD_BREACHED(HttpStatus.BAD_REQUEST, "MEMBER_PASSWORD_BREACHED",
            "유출된 적이 있는 비밀번호라 쓸 수 없습니다. 다른 비밀번호를 입력해 주세요."),
    PASSWORD_CHECK_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "MEMBER_PASSWORD_CHECK_UNAVAILABLE",
            "지금은 비밀번호 안전 여부를 확인할 수 없어 가입할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    // 로그인(MB-D011): 비밀번호 불일치·없는 username·GOOGLE 계정·PENDING 만료는 모두 같은 응답이다
    LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "AUTH_LOGIN_FAILED", "아이디 또는 비밀번호가 올바르지 않습니다."),
    LOGIN_TEMPORARILY_BLOCKED(HttpStatus.TOO_MANY_REQUESTS, "AUTH_LOGIN_TEMPORARILY_BLOCKED",
            "로그인 실패가 많아 잠시 로그인할 수 없습니다. 잠시 후 다시 시도해 주세요."),
    ACCOUNT_DISABLED(HttpStatus.FORBIDDEN, "MEMBER_ACCOUNT_DISABLED", "사용이 중지된 계정입니다."),
    // OTP(MB-D015~D017): 시도 소진·회원 단위 제한·Challenge 만료를 서로 다른 코드로 구분한다
    OTP_RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "AUTH_OTP_RATE_LIMITED",
            "인증 번호 요청·확인 횟수를 넘었습니다. 잠시 후 다시 시도해 주세요."),
    OTP_MISMATCH(HttpStatus.UNAUTHORIZED, "AUTH_OTP_MISMATCH", "인증 번호가 올바르지 않습니다."),
    OTP_EXPIRED(HttpStatus.UNAUTHORIZED, "AUTH_OTP_EXPIRED", "인증 번호가 만료되었습니다. 인증 번호를 다시 받아 주세요."),
    OTP_CHALLENGE_INVALID(HttpStatus.UNAUTHORIZED, "AUTH_OTP_CHALLENGE_INVALID",
            "인증 시간이 지났습니다. 다시 로그인해 주세요."),
    OTP_DELIVERY_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "MEMBER_OTP_DELIVERY_UNAVAILABLE",
            "지금은 인증 메일을 보낼 수 없습니다. 잠시 후 다시 시도해 주세요."),
    // Refresh(MB-D020·D021): 쿠키 없음·모르는 토큰·만료·재사용 탐지·회원 없음·PENDING을 한 코드로 응답한다
    REFRESH_INVALID(HttpStatus.UNAUTHORIZED, "AUTH_REFRESH_INVALID", "로그인이 만료되었습니다. 다시 로그인해 주세요."),
    // 비밀번호 변경(MB-D033): 세션은 정상이고 입력만 틀린 것이라 401이 아니다
    CURRENT_PASSWORD_MISMATCH(HttpStatus.BAD_REQUEST, "MEMBER_CURRENT_PASSWORD_MISMATCH", "현재 비밀번호가 올바르지 않습니다."),
    PASSWORD_CHANGE_TEMPORARILY_BLOCKED(HttpStatus.TOO_MANY_REQUESTS, "MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED",
            "현재 비밀번호 확인 실패가 많아 잠시 비밀번호를 바꿀 수 없습니다. 잠시 후 다시 시도해 주세요."),
    PASSWORD_CHANGE_CONFLICT(HttpStatus.CONFLICT, "MEMBER_PASSWORD_CHANGE_CONFLICT",
            "비밀번호가 방금 다른 요청으로 바뀌었습니다. 다시 시도해 주세요."),
    PASSWORD_CHANGE_NOT_ALLOWED(HttpStatus.BAD_REQUEST, "MEMBER_PASSWORD_CHANGE_NOT_ALLOWED",
            "비밀번호로 가입한 계정만 비밀번호를 바꿀 수 있습니다."),
    // 비밀번호 재설정(MB-D034): 토큰 없음·만료·사용됨·회원 불일치를 한 코드로 응답한다
    PASSWORD_RESET_TOKEN_INVALID(HttpStatus.BAD_REQUEST, "MEMBER_PASSWORD_RESET_TOKEN_INVALID",
            "재설정 링크가 만료되었거나 이미 사용되었습니다. 비밀번호 재설정을 다시 요청해 주세요."),
    // 관리자 회원 관리(MB-D036, MB-D037)
    MEMBER_NOT_FOUND(HttpStatus.NOT_FOUND, "MEMBER_NOT_FOUND", "회원을 찾을 수 없습니다."),
    ADMIN_TRANSITION_NOT_ALLOWED(HttpStatus.CONFLICT, "MEMBER_ADMIN_TRANSITION_NOT_ALLOWED",
            "이 회원의 현재 상태에서는 요청한 변경을 할 수 없습니다."),
    ADMIN_SELF_CHANGE_FORBIDDEN(HttpStatus.CONFLICT, "MEMBER_ADMIN_SELF_CHANGE_FORBIDDEN",
            "자기 자신을 정지하거나 강등할 수 없습니다."),
    LAST_ADMIN_PROTECTED(HttpStatus.CONFLICT, "MEMBER_LAST_ADMIN_PROTECTED",
            "마지막 관리자는 정지하거나 강등할 수 없습니다."),
    ADMIN_CHANGE_CONFLICT(HttpStatus.CONFLICT, "MEMBER_ADMIN_CHANGE_CONFLICT",
            "다른 관리자 변경과 겹쳤습니다. 잠시 후 다시 시도해 주세요."),
    // 회원 탈퇴(MB-D045, MB-D046): 인증된 요청이라 입력 오류는 401이 아니라 400이다
    WITHDRAWAL_METHOD_MISMATCH(HttpStatus.BAD_REQUEST, "MEMBER_WITHDRAWAL_METHOD_MISMATCH",
            "이 계정은 다른 방법으로 본인 확인을 해야 합니다. 비밀번호로 가입한 계정은 비밀번호를, Google 계정은 메일로 받은 인증 번호를 입력해 주세요."),
    WITHDRAWAL_OTP_MISMATCH(HttpStatus.BAD_REQUEST, "MEMBER_WITHDRAWAL_OTP_MISMATCH", "인증 번호가 올바르지 않습니다."),
    WITHDRAWAL_OTP_INVALID(HttpStatus.BAD_REQUEST, "MEMBER_WITHDRAWAL_OTP_INVALID",
            "인증 번호가 없거나 만료되었습니다. 인증 번호를 다시 받아 주세요."),
    // 예상 memberId 불일치(MB-D048 ③): 다른 탭에서 로그인한 회원이 바뀌었다. 쿠키·CSRF 토큰은 유지한다
    EXPECTED_MEMBER_MISMATCH(HttpStatus.CONFLICT, "MEMBER_EXPECTED_MEMBER_MISMATCH",
            "로그인한 회원이 바뀌었습니다. 화면을 새로 고친 뒤 다시 시도해 주세요.");

    /** 비밀번호 변경·재설정에서 유출 비밀번호 검사를 할 수 없을 때의 안내(코드는 {@link #PASSWORD_CHECK_UNAVAILABLE}). */
    public static final String PASSWORD_CHECK_UNAVAILABLE_FOR_CHANGE_DETAIL =
            "지금은 비밀번호 안전 여부를 확인할 수 없습니다. 잠시 후 다시 시도해 주세요.";

    /** OTP 시도 횟수를 다 쓴 경우의 안내(코드는 {@link #OTP_EXPIRED}와 같고 문구만 다르다). */
    public static final String OTP_EXHAUSTED_DETAIL = "인증 번호 입력 횟수를 모두 사용했습니다. 인증 번호를 다시 받아 주세요.";
    /** 검증 중 새 인증 번호가 발송된 경우의 안내. */
    public static final String OTP_REPLACED_DETAIL = "새 인증 번호가 발송되었습니다. 최근에 받은 인증 번호를 입력해 주세요.";

    private final HttpStatus status;
    private final String code;
    private final String detail;

    MemberErrorCode(HttpStatus status, String code, String detail) {
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String code() {
        return code;
    }

    public String detail() {
        return detail;
    }
}
