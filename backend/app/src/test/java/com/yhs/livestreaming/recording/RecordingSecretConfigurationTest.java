package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.app.RecordingProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** 실제 application.yml의 연결로 녹화 비밀의 누락·공백·중복을 기동 때 거부한다(RC-D028, RC-T008). */
class RecordingSecretConfigurationTest {

    private static final String RECORDING = "recording-hook-secret-0123456789abcdef";
    private static final String STREAMING = "streaming-hook-secret-0123456789abcdef";
    private static final String CONTROL = "control-api-secret-0123456789abcdefghi";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(RecordingProperties.class)
    static class Config {
    }

    private static ApplicationContextRunner environment(String recording) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .withPropertyValues("STREAMING_MEDIAMTX_AUTH_SECRET=" + STREAMING,
                        "STREAMING_MEDIAMTX_API_SECRET=" + CONTROL, "RECORDING_ROOT=");
        return recording == null ? runner : runner.withPropertyValues("RECORDING_MEDIAMTX_HOOK_SECRET=" + recording);
    }

    @Test
    void separateSecretsStartEvenWithoutARecordingRoot() {
        environment(RECORDING).run(context -> {
            assertThat(context).hasNotFailed();
            RecordingProperties properties = context.getBean(RecordingProperties.class);
            assertThat(properties.root()).isNull();
            assertThat(properties.controlApiSecret()).isEqualTo(CONTROL);
        });
    }

    @Test
    void missingBlankOrSharedSecretsStopTheStart() {
        for (String recording : new String[] {null, "", "   ", "short", STREAMING, CONTROL}) {
            environment(recording).run(context -> {
                assertThat(context).as("%s", recording).hasFailed();
                assertThat(stackMessages(context.getStartupFailure())).doesNotContain(STREAMING, CONTROL);
            });
        }
    }

    private static String stackMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }
}
