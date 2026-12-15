package com.yhs.livestreaming.chat.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.chat.app.ChatBroadcastNoticePublisher;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * 방송 이벤트 5종을 알림으로 바꾸는 규칙과 발행 실패 격리(CH-T021, CH-D028·CH-D029·CH-D030·CH-D032). 발행 포트는 기록하는 대역이다.
 * 커밋 시점(AFTER_COMMIT)과 실제 전파는 app 통합 테스트가 확인한다.
 */
class ChatBroadcastEventListenerTest {

    private static final long BROADCAST = 7L;
    private static final long OWNER = 4242L;
    private static final UUID EVENT = UUID.fromString("0d7c7b0a-6f0e-4d0b-9a38-0c4d1a1c9b01");
    private static final UUID SESSION = UUID.fromString("f0c1bdb4-5e22-45b1-a82d-05a11e976e63");
    private static final Instant AT = Instant.parse("2026-12-15T05:00:00.123456Z");

    private final List<String> published = new ArrayList<>();
    private RuntimeException failure;
    private final ChatBroadcastEventListener listener = new ChatBroadcastEventListener(
            new ChatBroadcastNoticePublisher() {
                @Override
                public void publishStatusChanged(long broadcastId, BroadcastState status, Instant occurredAt) {
                    record(broadcastId + " " + status + " " + occurredAt);
                }

                @Override
                public void publishDeleted(long broadcastId, Instant occurredAt) {
                    record(broadcastId + " deleted " + occurredAt);
                }
            });

    private final Logger logger = (Logger) LoggerFactory.getLogger(ChatBroadcastEventListener.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    private void record(String notice) {
        if (failure != null) {
            throw failure;
        }
        published.add(notice);
    }

    @BeforeEach
    void attachLogs() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void detachLogs() {
        logger.detachAppender(logs);
    }

    private void fireAll() {
        listener.onStarted(new BroadcastStartedEvent(EVENT, BROADCAST, OWNER, SESSION, AT));
        listener.onInterrupted(new BroadcastInterruptedEvent(EVENT, BROADCAST, OWNER, SESSION, AT.plusSeconds(1)));
        listener.onResumed(new BroadcastResumedEvent(EVENT, BROADCAST, OWNER, SESSION, AT.plusSeconds(2)));
        listener.onEnded(new BroadcastEndedEvent(EVENT, BROADCAST, OWNER, SESSION, AT.plusSeconds(3)));
        listener.onDeleted(new BroadcastDeletedEvent(EVENT, BROADCAST, OWNER, SESSION, AT.plusSeconds(4)));
    }

    @Test
    void eachEventBecomesItsOwnStateWithTheEventTime() {
        fireAll();

        assertThat(published).containsExactly(
                "7 LIVE " + AT,
                "7 INTERRUPTED " + AT.plusSeconds(1),
                "7 LIVE " + AT.plusSeconds(2),
                "7 ENDED " + AT.plusSeconds(3),
                "7 deleted " + AT.plusSeconds(4));
        assertThat(logs.list).isEmpty();
    }

    @Test
    void publishFailureIsIsolatedAndLogsOnlyTrackingIds() {
        failure = new IllegalStateException("secret broker detail");

        assertThatCode(this::fireAll).doesNotThrowAnyException();

        assertThat(logs.list).hasSize(5).allSatisfy(event -> {
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getFormattedMessage()).contains("broadcastId=7").contains("eventId=" + EVENT)
                    .doesNotContain("secret").doesNotContain("4242").doesNotContain(SESSION.toString());
        });
        assertThat(logs.list).extracting(event -> event.getFormattedMessage().replaceAll(".*event=", ""))
                .containsExactly("BroadcastStartedEvent", "BroadcastInterruptedEvent", "BroadcastResumedEvent",
                        "BroadcastEndedEvent", "BroadcastDeletedEvent");
    }
}
