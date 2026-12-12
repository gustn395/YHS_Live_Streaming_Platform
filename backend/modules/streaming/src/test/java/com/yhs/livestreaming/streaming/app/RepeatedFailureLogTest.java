package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.slf4j.LoggerFactory;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** ST-T047: 같은 종류의 장애 로그는 처음 한 번과 이후 1분에 최대 한 번, 복구 기록은 한 번이다(ST-D039 (5)). */
@ExtendWith(OutputCaptureExtension.class)
class RepeatedFailureLogTest {

    private Instant now = Instant.parse("2026-12-11T12:00:00Z");
    private final Clock clock = new Clock() {
        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    };
    private final RepeatedFailureLog failures = new RepeatedFailureLog(LoggerFactory.getLogger("failure-log-test"), clock);

    private static List<String> lines(CapturedOutput output) {
        return output.getAll().lines().filter(line -> line.contains("failure-log-test")).toList();
    }

    @Test
    void sameFailureIsLoggedAtOnceAndThenOncePerMinute(CapturedOutput output) {
        failures.failed("조회", "status=500");
        now = now.plusMillis(59_999);
        failures.failed("조회", "status=500");
        assertThat(lines(output)).singleElement().asString().contains("WARN").endsWith("조회 실패: status=500");

        now = now.plusMillis(1);
        failures.failed("조회", "status=500");
        assertThat(lines(output)).hasSize(2);
    }

    @Test
    void differentFailuresAreLoggedSeparately(CapturedOutput output) {
        failures.failed("조회", "status=500");
        failures.failed("조회", "status=401");
        failures.failed("종료", "status=500");

        assertThat(lines(output)).hasSize(3);
    }

    @Test
    void recoveryIsLoggedOnceAndOnlyAfterALoggedFailure(CapturedOutput output) {
        failures.recovered("조회");
        failures.failed("조회", "status=500");
        failures.recovered("종료");
        failures.recovered("조회");
        failures.recovered("조회");

        assertThat(lines(output)).hasSize(2).last().asString().contains("INFO").endsWith("조회 복구");
    }

    @Test
    void flappingIsStillLimitedToOncePerMinute(CapturedOutput output) {
        for (int i = 0; i < 100; i++) {
            failures.failed("조회", "status=500");
            failures.recovered("조회");
        }

        assertThat(lines(output)).hasSize(2);
    }
}
