package com.yhs.livestreaming.member.app.withdrawal;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

/**
 * 탈퇴 OTP 저장 포트(MB-D046). 회원당 하나만 유효하고(새 발급이 이전 OTP를 대체), 발급한 로그인 세션(sid)에 묶인다. 회원 단위 발급
 * 제한(60초 간격·시간당·24시간)과 24시간 검증 실패 한도는 로그인 OTP와 같은 카운터를 쓴다(MB-D017). OTP 원문은 저장하지 않는다
 * (HMAC만). 저장소에 닿지 못하거나 결과를 확인하지 못하면
 * {@link com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException}(503)을 던진다.
 */
public interface WithdrawalOtpStore {

    /**
     * 발급 제한을 확인하고 새 OTP를 저장한다(메일 발송 확인 전에는 검증되지 않는다). 제한에 걸리면 저장하지 않고 다시 시도할 수 있는
     * 시간을 돌려준다.
     */
    IssueResult issue(NewWithdrawalOtp otp, Instant now);

    /** 현재 유효한 OTP의 발급 ID(검증 HMAC 계산용). */
    Optional<String> currentIssueId(long memberId);

    /** 메일 발송 성공을 확인한다. 그 사이 다른 발급으로 바뀌었으면 아무것도 하지 않는다. */
    void confirmDelivered(long memberId, String issueId);

    /** 메일 발송 실패: 그 발급의 OTP를 지운다(발급 카운터·간격은 되돌리지 않는다). 다른 발급은 건드리지 않는다. */
    void cancel(long memberId, String issueId);

    /**
     * 검증한다. 일치하면 OTP를 소비(삭제)한다. 실제 값이 틀렸을 때만 OTP당 시도와 24시간 실패를 센다. OTP 없음·만료·발송 미확인·
     * 시도 소진·다른 발급·다른 sid는 {@link VerifyStatus#INVALID}이고 실패로 세지 않는다.
     */
    VerifyResult verify(long memberId, String issueId, String sid, String inputHmac, Instant now);

    record NewWithdrawalOtp(long memberId, String issueId, String sid, String otpHmac, String keyId,
                            Instant otpExpiresAt) {
    }

    /** {@code issued}가 거짓이면 발급 제한(간격·발급 수·24시간 실패)이고 {@code retryAfter}가 남은 시간이다. */
    record IssueResult(boolean issued, Duration retryAfter) {
    }

    enum VerifyStatus {
        MATCH, MISMATCH, INVALID, RATE_LIMITED
    }

    record VerifyResult(VerifyStatus status, Duration retryAfter) {
    }
}
