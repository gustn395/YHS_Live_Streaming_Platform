package com.yhs.livestreaming.member.app.limit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** 제한 설정 바인딩(MB-D017, MB-D018, MB-D027): 일부 값만 설정해도 나머지는 정책 기본값으로 채운다. */
class MemberLimitPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void noSettingsMeansPolicyDefaults() {
        runner.run(context -> {
            MemberLimitProperties limits = context.getBean(MemberLimitProperties.class);
            assertThat(limits.signup()).isEqualTo(new MemberLimitProperties.Window(20, Duration.ofMinutes(10))); // MB-D027
            assertThat(limits.login()).isEqualTo(new MemberLimitProperties.Window(30, Duration.ofMinutes(10)));
            assertThat(limits.otp()).isEqualTo(new MemberLimitProperties.Window(30, Duration.ofMinutes(10)));
        });
    }

    @Test
    void settingOnlyMaxKeepsTheScopeDefaultWindow() {
        runner.withPropertyValues("member.limits.signup.max=10", "member.limits.login.max=50",
                        "member.limits.otp.max=40")
                .run(context -> {
                    MemberLimitProperties limits = context.getBean(MemberLimitProperties.class);
                    assertThat(limits.signup()).isEqualTo(new MemberLimitProperties.Window(10, Duration.ofMinutes(10)));
                    assertThat(limits.login()).isEqualTo(new MemberLimitProperties.Window(50, Duration.ofMinutes(10)));
                    assertThat(limits.otp()).isEqualTo(new MemberLimitProperties.Window(40, Duration.ofMinutes(10)));
                });
    }

    @Test
    void settingBothMaxAndWindowKeepsBoth() {
        runner.withPropertyValues("member.limits.signup.max=7", "member.limits.signup.window=30m")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).signup())
                        .isEqualTo(new MemberLimitProperties.Window(7, Duration.ofMinutes(30))));
    }

    @Test
    void settingOnlyWindowKeepsTheScopeDefaultMax() { // max가 빠지면 0(전부 차단)이 되지 않는다
        runner.withPropertyValues("member.limits.signup.window=30m", "member.limits.otp.window=5m")
                .run(context -> {
                    MemberLimitProperties limits = context.getBean(MemberLimitProperties.class);
                    assertThat(limits.signup()).isEqualTo(new MemberLimitProperties.Window(20, Duration.ofMinutes(30)));
                    assertThat(limits.otp()).isEqualTo(new MemberLimitProperties.Window(30, Duration.ofMinutes(5)));
                });
    }

    @Test
    void refreshDefaultsToOneHundredTwentyPerTenMinutesAndAcceptsPartialSettings() { // MB-T040, MB-D020
        runner.run(context -> {
            MemberLimitProperties limits = context.getBean(MemberLimitProperties.class);
            assertThat(limits.refresh()).isEqualTo(new MemberLimitProperties.Window(120, Duration.ofMinutes(10)));
            assertThat(limits.window(RateLimitScope.REFRESH)).isEqualTo(limits.refresh());
        });
        runner.withPropertyValues("member.limits.refresh.max=200")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).refresh())
                        .isEqualTo(new MemberLimitProperties.Window(200, Duration.ofMinutes(10))));
        runner.withPropertyValues("member.limits.refresh.window=5m")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).refresh())
                        .isEqualTo(new MemberLimitProperties.Window(120, Duration.ofMinutes(5))));
        runner.withPropertyValues("member.limits.refresh.max=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void oauthStartDefaultsToThirtyPerTenMinutes() { // MB-T052, MB-D024
        runner.run(context -> assertThat(context.getBean(MemberLimitProperties.class).window(RateLimitScope.OAUTH_START))
                .isEqualTo(new MemberLimitProperties.Window(30, Duration.ofMinutes(10))));
        runner.withPropertyValues("member.limits.oauth-start.max=5")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).oauthStart())
                        .isEqualTo(new MemberLimitProperties.Window(5, Duration.ofMinutes(10))));
    }

    @Test
    void maxBelowOneFailsStartup() {
        runner.withPropertyValues("member.limits.login.max=0")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void passwordResetIssueFillsEachMissingFieldWithItsDefault() { // PR #37 CodeRabbit, MB-D034
        runner.withPropertyValues("member.limits.password-reset-issue.hourly-max=7")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).passwordResetIssue())
                        .isEqualTo(new MemberLimitProperties.ResetIssue(Duration.ofSeconds(60), 7, 20)));
        runner.withPropertyValues("member.limits.password-reset-issue.interval=2m")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).passwordResetIssue())
                        .isEqualTo(new MemberLimitProperties.ResetIssue(Duration.ofMinutes(2), 5, 20)));
        runner.run(context -> assertThat(context.getBean(MemberLimitProperties.class).passwordResetIssue())
                .isEqualTo(new MemberLimitProperties.ResetIssue(Duration.ofSeconds(60), 5, 20)));
    }

    @Test
    void passwordResetIssueRejectsZeroMaximumsOrNonPositiveInterval() { // 전부 제한·간격 없음으로 조용히 바뀌지 않게
        for (String bad : new String[] {"member.limits.password-reset-issue.hourly-max=0",
                "member.limits.password-reset-issue.daily-max=0", "member.limits.password-reset-issue.interval=0s"}) {
            runner.withPropertyValues(bad).run(context -> assertThat(context).as(bad).hasFailed());
        }
    }

    private static final MemberLimitProperties.LoginFailure LOGIN_FAILURE_DEFAULTS =
            new MemberLimitProperties.LoginFailure(10, Duration.ofHours(24), Duration.ofMinutes(15));
    private static final MemberLimitProperties.OtpIssue OTP_ISSUE_DEFAULTS =
            new MemberLimitProperties.OtpIssue(Duration.ofSeconds(60), 5, 20, 10, 5);

    @Test
    void loginFailureUsesPolicyDefaultsWhenOmittedAndKeepsValidSettings() { // MB-T106, MB-D017
        runner.run(context -> assertThat(context.getBean(MemberLimitProperties.class).loginFailure())
                .isEqualTo(LOGIN_FAILURE_DEFAULTS));
        runner.withPropertyValues("member.limits.login-failure.max-failures=3",
                        "member.limits.login-failure.counter-ttl=1h", "member.limits.login-failure.block=5m")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).loginFailure())
                        .isEqualTo(new MemberLimitProperties.LoginFailure(3, Duration.ofHours(1), Duration.ofMinutes(5))));
    }

    @Test
    void loginFailureFillsEachMissingFieldWithItsDefault() { // MB-T106: 일부만 설정해도 0·null로 바인딩되지 않는다
        runner.withPropertyValues("member.limits.login-failure.block=30m")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).loginFailure())
                        .isEqualTo(new MemberLimitProperties.LoginFailure(10, Duration.ofHours(24), Duration.ofMinutes(30))));
        runner.withPropertyValues("member.limits.login-failure.max-failures=4")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).loginFailure())
                        .isEqualTo(new MemberLimitProperties.LoginFailure(4, Duration.ofHours(24), Duration.ofMinutes(15))));
        runner.withPropertyValues("member.limits.login-failure.counter-ttl=2h")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).loginFailure())
                        .isEqualTo(new MemberLimitProperties.LoginFailure(10, Duration.ofHours(2), Duration.ofMinutes(15))));
    }

    @Test
    void loginFailureRejectsOutOfRangeValues() { // MB-T106: 첫 실패부터 차단·TTL 0으로 조용히 바뀌지 않게
        for (String bad : new String[] {"member.limits.login-failure.max-failures=0",
                "member.limits.login-failure.max-failures=-1", "member.limits.login-failure.counter-ttl=0s",
                "member.limits.login-failure.counter-ttl=-1s", "member.limits.login-failure.block=0s",
                "member.limits.login-failure.block=-5m", "member.limits.login-failure.block=500us"}) {
            runner.withPropertyValues(bad).run(context -> assertThat(context).as(bad).hasFailed());
        }
    }

    @Test
    void otpIssueUsesPolicyDefaultsWhenOmittedAndKeepsValidSettings() { // MB-T107, MB-D017
        runner.run(context -> assertThat(context.getBean(MemberLimitProperties.class).otpIssue())
                .isEqualTo(OTP_ISSUE_DEFAULTS));
        runner.withPropertyValues("member.limits.otp-issue.interval=30s", "member.limits.otp-issue.hourly-max=3",
                        "member.limits.otp-issue.daily-max=9", "member.limits.otp-issue.daily-failure-max=7",
                        "member.limits.otp-issue.attempts-per-otp=2")
                .run(context -> assertThat(context.getBean(MemberLimitProperties.class).otpIssue())
                        .isEqualTo(new MemberLimitProperties.OtpIssue(Duration.ofSeconds(30), 3, 9, 7, 2)));
    }

    @Test
    void otpIssueFillsEachMissingFieldWithItsDefault() { // MB-T107
        String[][] cases = {
            {"member.limits.otp-issue.interval=2m"}, {"member.limits.otp-issue.hourly-max=8"},
            {"member.limits.otp-issue.daily-max=30"}, {"member.limits.otp-issue.daily-failure-max=15"},
            {"member.limits.otp-issue.attempts-per-otp=3"}};
        MemberLimitProperties.OtpIssue[] expected = {
            new MemberLimitProperties.OtpIssue(Duration.ofMinutes(2), 5, 20, 10, 5),
            new MemberLimitProperties.OtpIssue(Duration.ofSeconds(60), 8, 20, 10, 5),
            new MemberLimitProperties.OtpIssue(Duration.ofSeconds(60), 5, 30, 10, 5),
            new MemberLimitProperties.OtpIssue(Duration.ofSeconds(60), 5, 20, 15, 5),
            new MemberLimitProperties.OtpIssue(Duration.ofSeconds(60), 5, 20, 10, 3)};
        for (int i = 0; i < cases.length; i++) {
            MemberLimitProperties.OtpIssue want = expected[i];
            runner.withPropertyValues(cases[i]).run(context -> assertThat(
                    context.getBean(MemberLimitProperties.class).otpIssue()).isEqualTo(want));
        }
    }

    @Test
    void otpIssueRejectsOutOfRangeValues() { // MB-T107
        for (String bad : new String[] {"member.limits.otp-issue.interval=0s", "member.limits.otp-issue.interval=-1s",
                "member.limits.otp-issue.interval=999us", "member.limits.otp-issue.hourly-max=0",
                "member.limits.otp-issue.daily-max=0", "member.limits.otp-issue.daily-failure-max=0",
                "member.limits.otp-issue.attempts-per-otp=0", "member.limits.otp-issue.attempts-per-otp=-2"}) {
            runner.withPropertyValues(bad).run(context -> assertThat(context).as(bad).hasFailed());
        }
    }

    @Test
    void windowDurationBelowOneMillisecondFailsStartupInEveryScope() { // MB-T108: Redis에는 밀리초로 넘어간다
        for (String scope : new String[] {"signup", "login", "otp", "refresh", "oauth-start", "password-reset",
                "password-reset-confirm"}) {
            for (String bad : new String[] {"0s", "-1m", "500us"}) {
                String property = "member.limits." + scope + ".window=" + bad;
                runner.withPropertyValues(property).run(context -> assertThat(context).as(property).hasFailed());
            }
            String ok = "member.limits." + scope + ".window=1ms";
            runner.withPropertyValues(ok).run(context -> assertThat(context).as(ok).hasNotFailed());
        }
    }

    @Test
    void passwordResetIssueIntervalBelowOneMillisecondFailsStartup() { // MB-T108: 기간 검사 기준을 한곳에 맞춘다
        runner.withPropertyValues("member.limits.password-reset-issue.interval=500us")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MemberLimitProperties.class)
    static class PropertiesConfig {
    }
}
