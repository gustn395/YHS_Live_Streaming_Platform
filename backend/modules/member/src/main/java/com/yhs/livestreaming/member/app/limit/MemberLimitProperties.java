package com.yhs.livestreaming.member.app.limit;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 요청·로그인·OTP·Refresh 제한 수치(MB-D015, MB-D017, MB-D018, MB-D020, MB-D027). 기본값이 정책 값이고 설정({@code member.limits.*})으로 바꿀 수 있다.
 * 비밀 값이 아니므로 기본값을 둔다.
 */
@ConfigurationProperties("member.limits")
public record MemberLimitProperties(Window signup, Window login, Window otp, Window refresh, Window oauthStart,
                                    LoginFailure loginFailure, OtpIssue otpIssue, Window passwordReset,
                                    Window passwordResetConfirm, ResetIssue passwordResetIssue) {

    public MemberLimitProperties {
        // 범위별 설정 객체가 없으면 기본값, 있으면 비운 필드만 그 범위의 기본값으로 채운다(설정한 값은 유지).
        // 설정한 값이 범위를 벗어나면 기동에 실패한다: 횟수는 1 이상, 기간은 1ms 이상(Redis에는 밀리초로 넘어간다)
        signup = withDefaults("signup", signup, new Window(20, Duration.ofMinutes(10))); // MB-D027
        login = withDefaults("login", login, new Window(30, Duration.ofMinutes(10)));
        otp = withDefaults("otp", otp, new Window(30, Duration.ofMinutes(10)));
        refresh = withDefaults("refresh", refresh, new Window(120, Duration.ofMinutes(10))); // MB-D020
        oauthStart = withDefaults("oauth-start", oauthStart, new Window(30, Duration.ofMinutes(10))); // MB-D024
        loginFailure = withDefaults(loginFailure, new LoginFailure(10, Duration.ofHours(24), Duration.ofMinutes(15)));
        otpIssue = withDefaults(otpIssue, new OtpIssue(Duration.ofSeconds(60), 5, 20, 10, 5));
        passwordReset = withDefaults("password-reset", passwordReset, new Window(20, Duration.ofMinutes(10))); // MB-D034
        passwordResetConfirm = withDefaults("password-reset-confirm", passwordResetConfirm,
                new Window(20, Duration.ofMinutes(10))); // MB-D034
        passwordResetIssue = withDefaults(passwordResetIssue, new ResetIssue(Duration.ofSeconds(60), 5, 20)); // MB-D034
    }

    /** IP 고정 창: 비운 max·기간만 그 범위의 기본값으로 채운다. max가 1 미만이면 전부 차단, 기간이 1ms 미만이면 창이 없다. */
    private static Window withDefaults(String scope, Window configured, Window defaults) {
        if (configured == null) {
            return defaults;
        }
        String prefix = "member.limits." + scope;
        int max = requireCount(prefix + ".max", orDefault(configured.max(), defaults.max()));
        Duration window = requireDuration(prefix + ".window", orDefault(configured.window(), defaults.window()));
        return new Window(max, window);
    }

    /** 로그인·비밀번호 변경 실패 제한(MB-D017, MB-D033): 일부만 설정하면 0·null이 들어가 첫 실패부터 차단되는 것을 막는다. */
    private static LoginFailure withDefaults(LoginFailure configured, LoginFailure defaults) {
        if (configured == null) {
            return defaults;
        }
        String prefix = "member.limits.login-failure";
        return new LoginFailure(
                requireCount(prefix + ".max-failures", orDefault(configured.maxFailures(), defaults.maxFailures())),
                requireDuration(prefix + ".counter-ttl", orDefault(configured.counterTtl(), defaults.counterTtl())),
                requireDuration(prefix + ".block", orDefault(configured.block(), defaults.block())));
    }

    /** 회원 단위 OTP 제한(MB-D017): 비운 필드만 기본값으로 채운다. */
    private static OtpIssue withDefaults(OtpIssue configured, OtpIssue defaults) {
        if (configured == null) {
            return defaults;
        }
        String prefix = "member.limits.otp-issue";
        return new OtpIssue(
                requireDuration(prefix + ".interval", orDefault(configured.interval(), defaults.interval())),
                requireCount(prefix + ".hourly-max", orDefault(configured.hourlyMax(), defaults.hourlyMax())),
                requireCount(prefix + ".daily-max", orDefault(configured.dailyMax(), defaults.dailyMax())),
                requireCount(prefix + ".daily-failure-max",
                        orDefault(configured.dailyFailureMax(), defaults.dailyFailureMax())),
                requireCount(prefix + ".attempts-per-otp",
                        orDefault(configured.attemptsPerOtp(), defaults.attemptsPerOtp())));
    }

    /**
     * 재설정 발급 제한도 비운 필드만 기본값으로 채운다(일부만 설정하면 null·0이 들어가 메일이 조용히 멈추는 것을 막는다).
     */
    private static ResetIssue withDefaults(ResetIssue configured, ResetIssue defaults) {
        if (configured == null) {
            return defaults;
        }
        String prefix = "member.limits.password-reset-issue";
        return new ResetIssue(
                requireDuration(prefix + ".interval", orDefault(configured.interval(), defaults.interval())),
                requireCount(prefix + ".hourly-max", orDefault(configured.hourlyMax(), defaults.hourlyMax())),
                requireCount(prefix + ".daily-max", orDefault(configured.dailyMax(), defaults.dailyMax())));
    }

    private static <T> T orDefault(T configured, T fallback) {
        return configured != null ? configured : fallback;
    }

    private static int requireCount(String name, int value) {
        if (value < 1) {
            throw new IllegalArgumentException(name + "는 1 이상이어야 한다");
        }
        return value;
    }

    private static Duration requireDuration(String name, Duration value) {
        if (value.compareTo(MIN_DURATION) < 0) {
            throw new IllegalArgumentException(name + "는 1ms 이상이어야 한다");
        }
        return value;
    }

    private static final Duration MIN_DURATION = Duration.ofMillis(1);

    public static MemberLimitProperties defaults() {
        return new MemberLimitProperties(null, null, null, null, null, null, null, null, null, null);
    }

    public Window window(RateLimitScope scope) {
        return switch (scope) {
            case SIGNUP -> signup;
            case LOGIN -> login;
            case OTP -> otp;
            case REFRESH -> refresh;
            case OAUTH_START -> oauthStart;
            case PASSWORD_RESET -> passwordReset;
            case PASSWORD_RESET_CONFIRM -> passwordResetConfirm;
        };
    }

    /**
     * IP 기준 고정 창: 창 안에서 {@code max}번까지 허용. {@code max}는 설정에서 빠질 수 있도록 {@link Integer}다(빠지면 0으로
     * 바인딩되어 전부 차단되는 일을 막고 기본값을 채운다).
     */
    public record Window(Integer max, Duration window) {
    }

    /**
     * 로그인 실패: 연속 {@code maxFailures}번째 실패에 {@code block} 동안 차단, 카운터는 마지막 실패 + {@code counterTtl}.
     * 설정에서 빠진 필드가 null로 바인딩되도록 래퍼 타입이고, 비운 필드는 기본값으로 채운다.
     */
    public record LoginFailure(Integer maxFailures, Duration counterTtl, Duration block) {
    }

    /**
     * 회원 단위 OTP: 발급 간격, 시간당·24시간 발급 수(새 로그인 + 재발송), 24시간 검증 실패 합산, OTP당 시도 수.
     * 설정에서 빠진 필드가 null로 바인딩되도록 래퍼 타입이고, 비운 필드는 기본값으로 채운다.
     */
    public record OtpIssue(Duration interval, Integer hourlyMax, Integer dailyMax, Integer dailyFailureMax,
                           Integer attemptsPerOtp) {
    }

    /**
     * 회원 단위 재설정 토큰 발급(MB-D034): 발급 간격, 시간당·24시간 발급 수. 넘으면 메일만 보내지 않는다(응답은 같은 202).
     * 설정에서 빠진 필드가 null로 바인딩되도록 래퍼 타입이고, 비운 필드는 기본값으로 채운다.
     */
    public record ResetIssue(Duration interval, Integer hourlyMax, Integer dailyMax) {
    }
}
