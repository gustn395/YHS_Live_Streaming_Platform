package com.yhs.livestreaming.streaming.out;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** ST-D016: Control API 조회 설정. 기본값은 localhost:9997·connect 1초·read 2초이고, 잘못된 URL·0 이하 Timeout이면 기동에 실패한다. */
class MediaMtxPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PropertiesConfig.class);

    @Test
    void defaultsAreLocalControlApiOneSecondConnectTwoSecondsRead() {
        runner.run(context -> assertThat(context.getBean(MediaMtxProperties.class)).isEqualTo(new MediaMtxProperties(
                URI.create("http://127.0.0.1:9997"), Duration.ofSeconds(1), Duration.ofSeconds(2))));
    }

    @Test
    void valuesCanBeSet() {
        runner.withPropertyValues("streaming.mediamtx.api-base-url=http://mediamtx:9997",
                        "streaming.mediamtx.connect-timeout=500ms", "streaming.mediamtx.read-timeout=3s")
                .run(context -> assertThat(context.getBean(MediaMtxProperties.class)).isEqualTo(new MediaMtxProperties(
                        URI.create("http://mediamtx:9997"), Duration.ofMillis(500), Duration.ofSeconds(3))));
    }

    @Test
    void urlWithoutHttpSchemeFailsStartup() {
        runner.withPropertyValues("streaming.mediamtx.api-base-url=ftp://mediamtx:9997")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void urlWithoutHostFailsStartup() {
        runner.withPropertyValues("streaming.mediamtx.api-base-url=http:///v3")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void zeroConnectTimeoutFailsStartup() {
        runner.withPropertyValues("streaming.mediamtx.connect-timeout=0s")
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void negativeReadTimeoutFailsStartup() {
        runner.withPropertyValues("streaming.mediamtx.read-timeout=-1s")
                .run(context -> assertThat(context).hasFailed());
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(MediaMtxProperties.class)
    static class PropertiesConfig {
    }
}
