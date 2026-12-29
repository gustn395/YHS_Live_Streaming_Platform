package com.yhs.livestreaming.recording.out;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * ffmpeg와 ffprobe를 쓸 수 있는지(RC-D045 (4)). 둘 다 8.1.x일 때만 쓴다. 1분마다 다시 확인해서 고치면 재기동 없이 돌아온다. 쓸 수 없는 것은
 * 처리 실패가 아니며, 후처리를 시작하지 않을 뿐이다.
 */
@Component
@EnableConfigurationProperties(FfmpegProperties.class)
class FfmpegEnvironment {

    private static final Logger log = LoggerFactory.getLogger(FfmpegEnvironment.class);
    private static final Duration RECHECK = Duration.ofMinutes(1);
    private static final Duration VERSION_TIMEOUT = Duration.ofSeconds(10);
    /** 배포본마다 앞의 {@code n}과 뒤의 빌드 정보가 다르다. */
    private static final String VERSION_81 = " version n?8\\.1(\\.[0-9]+)?([- ].*)?";

    private final FfmpegProperties properties;
    private final Function<Path, Optional<String>> versionLine;
    private final LongSupplier nanos;
    private Boolean ready;
    private long checkedAt;

    @Autowired
    FfmpegEnvironment(FfmpegProperties properties) {
        this(properties, FfmpegEnvironment::readVersion, System::nanoTime);
    }

    /** @param versionLine 프로그램의 {@code -version} 첫 줄. 실행하지 못하면 비어 있다 */
    FfmpegEnvironment(FfmpegProperties properties, Function<Path, Optional<String>> versionLine, LongSupplier nanos) {
        this.properties = properties;
        this.versionLine = versionLine;
        this.nanos = nanos;
    }

    synchronized boolean isReady() {
        return ready != null && nanos.getAsLong() - checkedAt < RECHECK.toNanos() ? ready : recheck();
    }

    /** 프로그램이 실패했을 때 파일 탓인지 가리려고 바로 다시 확인한다. */
    synchronized boolean recheck() {
        long now = nanos.getAsLong();
        boolean usable = isUsable("ffmpeg", properties.ffmpegPath()) && isUsable("ffprobe", properties.ffprobePath());
        checkedAt = now;
        if (ready == null || ready != usable) {
            if (usable) {
                log.info("FFmpeg 8.1.x를 확인했다. 녹화 후처리를 한다");
            } else {
                log.warn("ffmpeg나 ffprobe가 없거나 실행되지 않거나 8.1.x가 아니다. 고칠 때까지 녹화 후처리를 멈춘다");
            }
        }
        ready = usable;
        return usable;
    }

    private boolean isUsable(String program, Path path) {
        return path != null && versionLine.apply(path)
                .filter(line -> Pattern.matches(Pattern.quote(program) + VERSION_81, line)).isPresent();
    }

    private static Optional<String> readVersion(Path program) {
        AtomicReference<String> first = new AtomicReference<>();
        try {
            ProgramRunner.Result result = new ProgramRunner().run(List.of(program.toString(), "-version"),
                    program.getParent(), VERSION_TIMEOUT, line -> first.compareAndSet(null, line), () -> false);
            return result.ending() == ProgramRunner.Ending.EXITED && result.exitCode() == 0
                    ? Optional.ofNullable(first.get()) : Optional.empty();
        } catch (IOException ex) {
            return Optional.empty();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }
}
