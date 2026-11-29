package com.yhs.livestreaming.member.app.admin;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** MB-T093: 관리자 변경 잠금 대기 상한(MB-D037 ①). 기본값 3초, 0 이하면 기동에 실패한다. */
class MemberAdminPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultLockTimeoutIsThreeSeconds() {
        runner.run(context -> assertThat(context.getBean(MemberAdminProperties.class).lockTimeout())
                .isEqualTo(Duration.ofSeconds(3)));
    }

    @Test
    void lockTimeoutCanBeSet() {
        runner.withPropertyValues("member.admin.lock-timeout=500ms")
                .run(context -> assertThat(context.getBean(MemberAdminProperties.class).lockTimeout())
                        .isEqualTo(Duration.ofMillis(500)));
    }

    @Test
    void lockTimeoutBelowOneMillisecondFailsStartup() { // S6: 1ms 미만은 0ms(PostgreSQL에서 무기한 대기)가 된다
        for (String invalid : new String[] {"member.admin.lock-timeout=0s", "member.admin.lock-timeout=-1s",
                "member.admin.lock-timeout=500us"}) {
            runner.withPropertyValues(invalid).run(context -> assertThat(context).hasFailed());
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MemberAdminProperties.class)
    static class PropertiesConfig {
    }
}
