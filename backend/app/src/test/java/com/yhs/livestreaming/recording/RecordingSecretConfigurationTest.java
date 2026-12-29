package com.yhs.livestreaming.recording;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.app.RecordingProperties;
import com.yhs.livestreaming.recording.app.StorageProperties;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.MutablePropertySources;
import org.springframework.core.env.StandardEnvironment;

/** 실제 application.yml의 연결로 녹화 비밀의 누락·공백·중복을 기동 때 거부한다(RC-D028, RC-T008). */
class RecordingSecretConfigurationTest {

    private static final String RECORDING = "recording-hook-secret-0123456789abcdef";
    private static final String STREAMING = "streaming-hook-secret-0123456789abcdef";
    private static final String CONTROL = "control-api-secret-0123456789abcdefghi";

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({RecordingProperties.class, StorageProperties.class})
    static class Config {
    }

    private static ApplicationContextRunner environment(String recording) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withInitializer(RecordingSecretConfigurationTest::hideTheMachine)
                .withInitializer(new ConfigDataApplicationContextInitializer())
                .withUserConfiguration(Config.class)
                .withPropertyValues("STREAMING_MEDIAMTX_AUTH_SECRET=" + STREAMING,
                        "STREAMING_MEDIAMTX_API_SECRET=" + CONTROL, "RECORDING_ROOT=");
        return recording == null ? runner : runner.withPropertyValues("RECORDING_MEDIAMTX_HOOK_SECRET=" + recording);
    }

    /** 이 PC의 환경변수와 시스템 속성을 비운다. 빈 값으로 덮으면 "미설정"이 아니라 "공백"을 검사하게 된다. */
    private static void hideTheMachine(ConfigurableApplicationContext context) {
        MutablePropertySources sources = context.getEnvironment().getPropertySources();
        sources.replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
                new MapPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, Map.of()));
        sources.replace(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
                new MapPropertySource(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME, Map.of()));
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

    /** 개발자 PC에 유효한 비밀이 설정돼 있어도 "미설정"은 미설정으로 검사한다. */
    @Test
    void aSecretOfTheMachineDoesNotHideTheMissingOne() {
        environment(null).withSystemProperties("RECORDING_MEDIAMTX_HOOK_SECRET=" + RECORDING)
                .run(context -> assertThat(context).hasFailed());
    }

    /** FFmpeg 위치는 환경변수에서 오고, 없어도 기동한다(RC-T060). */
    @Test
    void ffmpegPathsComeFromTheEnvironmentAndMayBeMissing() {
        environment(RECORDING).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getEnvironment().getProperty("recording.postprocess.ffmpeg-path")).isEmpty();
            assertThat(context.getEnvironment().getProperty("recording.postprocess.ffprobe-path")).isEmpty();
        });
        environment(RECORDING).withPropertyValues("RECORDING_FFMPEG_PATH=/opt/ffmpeg", "RECORDING_FFPROBE_PATH=/opt/ffprobe")
                .run(context -> {
                    assertThat(context.getEnvironment().getProperty("recording.postprocess.ffmpeg-path"))
                            .isEqualTo("/opt/ffmpeg");
                    assertThat(context.getEnvironment().getProperty("recording.postprocess.ffprobe-path"))
                            .isEqualTo("/opt/ffprobe");
                });
    }

    /** 다시보기 Storage 설정은 환경변수에서 오고, 없거나 틀려도 기동한다(RC-T063). 키에는 기본값이 없다. */
    @Test
    void storageSettingsComeFromTheEnvironmentAndMayBeMissing() {
        environment(RECORDING).run(context -> {
            assertThat(context).hasNotFailed();
            assertThat(context.getBean(StorageProperties.class).isEmpty()).isTrue();
        });
        environment(RECORDING).withPropertyValues("RECORDING_STORAGE_ENDPOINT=not a url", "RECORDING_STORAGE_BUCKET=replay",
                "RECORDING_STORAGE_ACCESS_KEY=access", "RECORDING_STORAGE_SECRET_KEY=secret").run(context -> {
                    assertThat(context).hasNotFailed();
                    StorageProperties storage = context.getBean(StorageProperties.class);
                    assertThat(storage.problems()).containsExactly("endpoint");
                    assertThat(storage.bucket()).isEqualTo("replay");
                    assertThat(storage.accessKey()).isEqualTo("access");
                    assertThat(storage.secretKey()).isEqualTo("secret");
                    assertThat(storage.admissionThresholdBytes()).isEqualTo(10_000_000_000L);
                });
    }

    private static String stackMessages(Throwable failure) {
        StringBuilder messages = new StringBuilder();
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            messages.append(cause.getMessage()).append('\n');
        }
        return messages.toString();
    }
}
