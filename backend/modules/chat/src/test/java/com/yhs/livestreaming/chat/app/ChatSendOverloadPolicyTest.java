package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** CH-T052 (1)의 판정 몫: 거부 기준 이상이면 허용하지 않는다(CH-D062 (1)). 실행기를 모르고 대기 수만 받는다. */
class ChatSendOverloadPolicyTest {

    private final AtomicInteger pending = new AtomicInteger();
    private final MovingClock clock = new MovingClock();
    private final ChatSendOverloadPolicy policy = new ChatSendOverloadPolicy(pending::get,
            new ChatOutboundProperties(5, 10, null), clock);
    private ListAppender<ILoggingEvent> logs;

    @BeforeEach
    void attachLogs() {
        logs = new ListAppender<>();
        logs.start();
        ((Logger) LoggerFactory.getLogger(ChatSendOverloadPolicy.class)).addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        ((Logger) LoggerFactory.getLogger(ChatSendOverloadPolicy.class)).detachAppender(logs);
    }

    private boolean allowsAt(int deliveries) {
        pending.set(deliveries);
        return policy.allows();
    }

    @Test
    void rejectsFromTheThresholdAndAllowsAgainBelowIt() {
        assertThat(allowsAt(0)).isTrue();
        assertThat(allowsAt(4)).isTrue();
        assertThat(allowsAt(5)).isFalse();
        assertThat(allowsAt(10)).isFalse();
        assertThat(allowsAt(4)).isTrue();
    }

    @Test
    void warnsOncePerMinuteWithSuppressedCount() {
        allowsAt(5);
        allowsAt(5);
        allowsAt(6);
        assertThat(logs.list).singleElement().satisfies(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getFormattedMessage()).contains("억제 0건");
        });

        clock.now = clock.now.plus(Duration.ofSeconds(60));
        allowsAt(5);

        assertThat(logs.list).hasSize(2);
        assertThat(logs.list.get(1).getFormattedMessage()).contains("억제 2건");
    }

    @Test
    void allowedSendsAreNotLogged() {
        allowsAt(4);
        assertThat(logs.list).isEmpty();
    }

    private static final class MovingClock extends Clock {
        private Instant now = Instant.parse("2026-12-17T10:00:00Z");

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
    }
}
