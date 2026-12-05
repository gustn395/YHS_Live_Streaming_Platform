package com.yhs.livestreaming.broadcast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * BC-T036: 방송 상태 머신과 불변식(BC-D019·BC-D020·BC-D010). 시각은 고정 값으로 넘기고, 저장 정밀도(마이크로초)에 맞춰 자른다.
 */
class BroadcastTest {

    private static final Instant T0 = Instant.parse("2026-12-01T05:00:00.123456789Z");
    private static final UUID SESSION_A = UUID.fromString("00000000-0000-4000-8000-00000000000a");
    private static final UUID SESSION_B = UUID.fromString("00000000-0000-4000-8000-00000000000b");

    private static Broadcast ready() {
        return Broadcast.create(1L, "첫 방송", "설명", "0123456789abcdef0123456789abcdef");
    }

    private static Broadcast live() {
        Broadcast b = ready();
        b.start(SESSION_A, T0);
        return b;
    }

    private static Broadcast interrupted() {
        Broadcast b = live();
        b.interrupt(SESSION_A, T0.plusSeconds(10));
        return b;
    }

    private static Broadcast ended() {
        Broadcast b = live();
        b.end(T0.plusSeconds(20));
        return b;
    }

    @Test
    void createStartsReady() {
        Broadcast b = ready();

        assertThat(b.getStatus()).isEqualTo(BroadcastStatus.READY);
        assertThat(b.getOwnerId()).isEqualTo(1L);
        assertThat(b.getTitle()).isEqualTo("첫 방송");
        assertThat(b.getDescription()).isEqualTo("설명");
        assertThat(b.getStreamPathId()).isEqualTo("0123456789abcdef0123456789abcdef");
        assertThat(b.getActiveStreamSessionId()).isNull();
        assertThat(b.getStartedAt()).isNull();
        assertThat(b.getInterruptedAt()).isNull();
        assertThat(b.getReconnectDeadlineAt()).isNull();
        assertThat(b.getEndedAt()).isNull();
        assertThat(b.getDeletedAt()).isNull();
    }

    @Test
    void createRejectsMissingRequiredValues() {
        assertThatThrownBy(() -> Broadcast.create(null, "t", null, "p")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Broadcast.create(1L, " ", null, "p")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Broadcast.create(1L, "t", null, "")).isInstanceOf(IllegalArgumentException.class);
        assertThat(Broadcast.create(1L, "t", null, "p").getDescription()).isNull();
    }

    @Test
    void reconnectGraceIs180Seconds() {
        assertThat(Broadcast.RECONNECT_GRACE).isEqualTo(Duration.ofSeconds(180));
    }

    @Nested
    class Start {

        @Test
        void readyToLiveWithSession() {
            Broadcast b = ready();

            assertThat(b.start(SESSION_A, T0)).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_A);
            assertThat(b.getStartedAt()).isEqualTo(T0.truncatedTo(ChronoUnit.MICROS));
        }

        @Test
        void sameSessionOnLiveIsAlreadyApplied() {
            Broadcast b = live();

            assertThat(b.start(SESSION_A, T0.plusSeconds(1))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
            assertThat(b.getStartedAt()).isEqualTo(T0.truncatedTo(ChronoUnit.MICROS));
        }

        @Test
        void otherSessionOnLiveIsRejected() {
            Broadcast b = live();

            assertThat(b.start(SESSION_B, T0.plusSeconds(1))).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_A);
        }

        @Test
        void interruptedAndEndedAreRejected() {
            Broadcast i = interrupted();
            Broadcast e = ended();

            assertThat(i.start(SESSION_B, T0.plusSeconds(11))).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(i.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
            assertThat(e.start(SESSION_B, T0.plusSeconds(21))).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(e.getStatus()).isEqualTo(BroadcastStatus.ENDED);
        }

        @Test
        void sessionIsRequired() {
            assertThatThrownBy(() -> ready().start(null, T0)).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    class Interrupt {

        @Test
        void liveCurrentSessionToInterruptedWithDeadline() {
            Broadcast b = live();
            Instant at = T0.plusSeconds(10);

            assertThat(b.interrupt(SESSION_A, at)).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
            Instant stored = at.truncatedTo(ChronoUnit.MICROS);
            assertThat(b.getInterruptedAt()).isEqualTo(stored);
            assertThat(b.getReconnectDeadlineAt()).isEqualTo(stored.plusSeconds(180));
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_A);
        }

        @Test
        void otherSessionOnLiveIsStaleIgnored() {
            Broadcast b = live();

            assertThat(b.interrupt(SESSION_B, T0.plusSeconds(10))).isEqualTo(TransitionOutcome.STALE_IGNORED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getInterruptedAt()).isNull();
        }

        @Test
        void repeatedSameSessionIsAlreadyAppliedWithoutMovingDeadline() {
            Broadcast b = interrupted();
            Instant deadline = b.getReconnectDeadlineAt();

            assertThat(b.interrupt(SESSION_A, T0.plusSeconds(50))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
            assertThat(b.getReconnectDeadlineAt()).isEqualTo(deadline);
        }

        @Test
        void otherSessionOnInterruptedAndAnyOnEndedAreStaleIgnored() {
            assertThat(interrupted().interrupt(SESSION_B, T0.plusSeconds(11))).isEqualTo(TransitionOutcome.STALE_IGNORED);
            Broadcast e = ended();
            assertThat(e.interrupt(SESSION_A, T0.plusSeconds(21))).isEqualTo(TransitionOutcome.STALE_IGNORED);
            assertThat(e.getStatus()).isEqualTo(BroadcastStatus.ENDED);
            assertThat(e.getInterruptedAt()).isNull();
        }

        @Test
        void readyIsRejected() {
            Broadcast b = ready();

            assertThat(b.interrupt(SESSION_A, T0)).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.READY);
        }
    }

    @Nested
    class Resume {

        @Test
        void newSessionBeforeDeadlineReturnsToLiveAndClearsDeadline() {
            Broadcast b = interrupted();
            Instant interruptedAt = b.getInterruptedAt();

            assertThat(b.resume(SESSION_B, T0.plusSeconds(60))).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_B);
            assertThat(b.getInterruptedAt()).isEqualTo(interruptedAt);
            assertThat(b.getReconnectDeadlineAt()).isNull();
            assertThat(b.getStartedAt()).isEqualTo(T0.truncatedTo(ChronoUnit.MICROS));
        }

        @Test
        void oneMicrosecondBeforeDeadlineIsAllowedWithFixedClock() {
            Broadcast b = interrupted();
            Clock clock = Clock.fixed(b.getReconnectDeadlineAt().minus(1, ChronoUnit.MICROS), ZoneOffset.UTC);

            assertThat(b.resume(SESSION_B, Instant.now(clock))).isEqualTo(TransitionOutcome.CHANGED);
        }

        @Test
        void subMicrosecondBeforeDeadlineIsAllowed() {
            Broadcast b = interrupted();

            assertThat(b.resume(SESSION_B, b.getReconnectDeadlineAt().minusNanos(1)))
                    .isEqualTo(TransitionOutcome.CHANGED);
        }

        @Test
        void atDeadlineIsRejectedWithFixedClock() {
            Broadcast b = interrupted();
            Instant deadline = b.getReconnectDeadlineAt();
            Clock atDeadline = Clock.fixed(deadline, ZoneOffset.UTC);

            assertThat(b.resume(SESSION_B, Instant.now(atDeadline))).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(b.resume(SESSION_B, Instant.now(Clock.offset(atDeadline, Duration.ofNanos(1)))))
                    .isEqualTo(TransitionOutcome.REJECTED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
            assertThat(b.getReconnectDeadlineAt()).isEqualTo(deadline);
        }

        @Test
        void currentSessionIsRejected() {
            Broadcast b = interrupted();

            assertThat(b.resume(SESSION_A, T0.plusSeconds(60))).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
        }

        @Test
        void sameSessionOnLiveIsAlreadyAppliedOtherwiseRejected() {
            Broadcast b = interrupted();
            b.resume(SESSION_B, T0.plusSeconds(60));

            assertThat(b.resume(SESSION_B, T0.plusSeconds(61))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
            assertThat(b.resume(SESSION_A, T0.plusSeconds(61))).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(ready().resume(SESSION_A, T0)).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(ended().resume(SESSION_B, T0.plusSeconds(21))).isEqualTo(TransitionOutcome.REJECTED);
        }
    }

    @Nested
    class End {

        @Test
        void liveToEnded() {
            Broadcast b = live();
            Instant at = T0.plusSeconds(20);

            assertThat(b.end(at)).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.ENDED);
            assertThat(b.getEndedAt()).isEqualTo(at.truncatedTo(ChronoUnit.MICROS));
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_A);
        }

        @Test
        void interruptedToEndedKeepsInterruptionAndDeadline() {
            Broadcast b = interrupted();
            Instant interruptedAt = b.getInterruptedAt();
            Instant deadline = b.getReconnectDeadlineAt();

            assertThat(b.end(T0.plusSeconds(30))).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.ENDED);
            assertThat(b.getInterruptedAt()).isEqualTo(interruptedAt);
            assertThat(b.getReconnectDeadlineAt()).isEqualTo(deadline);
        }

        @Test
        void repeatedEndIsAlreadyAppliedAndKeepsEndedAt() {
            Broadcast b = ended();
            Instant endedAt = b.getEndedAt();

            assertThat(b.end(T0.plusSeconds(40))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
            assertThat(b.getEndedAt()).isEqualTo(endedAt);
        }

        @Test
        void readyIsRejected() {
            Broadcast b = ready();

            assertThat(b.end(T0)).isEqualTo(TransitionOutcome.REJECTED);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.READY);
            assertThat(b.getEndedAt()).isNull();
        }
    }

    @Nested
    class InvalidTime {

        @Test
        void nullNowIsRejectedInEveryStateEvenWithoutChange() {
            assertThatThrownBy(() -> live().start(SESSION_A, null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ended().end(null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ready().resume(SESSION_A, null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ended().interrupt(SESSION_A, null)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void interruptBeforeStartIsInvalidAndKeepsState() {
            Broadcast b = live();

            assertThatThrownBy(() -> b.interrupt(SESSION_A, T0.minusSeconds(1)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getInterruptedAt()).isNull();
        }

        @Test
        void endBeforeStartOrInterruptionIsInvalidAndKeepsState() {
            Broadcast fromLive = live();
            assertThatThrownBy(() -> fromLive.end(T0.minusSeconds(1))).isInstanceOf(IllegalArgumentException.class);
            assertThat(fromLive.getStatus()).isEqualTo(BroadcastStatus.LIVE);

            Broadcast fromInterrupted = interrupted();
            assertThatThrownBy(() -> fromInterrupted.end(T0.plusSeconds(5))).isInstanceOf(IllegalArgumentException.class);
            assertThat(fromInterrupted.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
            assertThat(fromInterrupted.getEndedAt()).isNull();
        }

        @Test
        void resumeBeforeInterruptionIsInvalidAndKeepsSessionAndDeadline() {
            Broadcast b = interrupted();
            Instant interruptedAt = b.getInterruptedAt();
            Instant deadline = b.getReconnectDeadlineAt();

            assertThatThrownBy(() -> b.resume(SESSION_B, interruptedAt.minus(1, ChronoUnit.MICROS)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.INTERRUPTED);
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_A);
            assertThat(b.getReconnectDeadlineAt()).isEqualTo(deadline);
            assertThat(b.getInterruptedAt()).isEqualTo(interruptedAt);
        }

        @Test
        void resumeAtInterruptionInstantIsAllowed() {
            Broadcast b = interrupted();

            assertThat(b.resume(SESSION_B, b.getInterruptedAt())).isEqualTo(TransitionOutcome.CHANGED);
        }

        @Test
        void reInterruptBeforePreviousInterruptionIsInvalidAndKeepsState() {
            Broadcast b = interrupted();
            Instant firstInterruptedAt = b.getInterruptedAt();
            b.resume(SESSION_B, T0.plusSeconds(60));

            assertThatThrownBy(() -> b.interrupt(SESSION_B, firstInterruptedAt.minus(1, ChronoUnit.MICROS)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getActiveStreamSessionId()).isEqualTo(SESSION_B);
            assertThat(b.getInterruptedAt()).isEqualTo(firstInterruptedAt);
            assertThat(b.getReconnectDeadlineAt()).isNull();
        }

        @Test
        void reInterruptAfterPreviousInterruptionIsAllowed() {
            Broadcast b = interrupted();
            b.resume(SESSION_B, T0.plusSeconds(60));
            Instant at = T0.plusSeconds(90);

            assertThat(b.interrupt(SESSION_B, at)).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.getInterruptedAt()).isEqualTo(at.truncatedTo(ChronoUnit.MICROS));
            assertThat(b.getReconnectDeadlineAt()).isEqualTo(at.truncatedTo(ChronoUnit.MICROS).plus(Broadcast.RECONNECT_GRACE));
        }

        @Test
        void interruptBeforeLastReconnectIsInvalidAndKeepsState() {
            Broadcast b = interrupted();
            Instant firstInterruptedAt = b.getInterruptedAt();
            b.resume(SESSION_B, T0.plusSeconds(60));

            assertThatThrownBy(() -> b.interrupt(SESSION_B, T0.plusSeconds(30)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getInterruptedAt()).isEqualTo(firstInterruptedAt);
            assertThat(b.getReconnectDeadlineAt()).isNull();
        }

        @Test
        void endBeforeLastReconnectIsInvalidAndKeepsState() {
            Broadcast b = interrupted();
            b.resume(SESSION_B, T0.plusSeconds(60));

            assertThatThrownBy(() -> b.end(T0.plusSeconds(30))).isInstanceOf(IllegalArgumentException.class);
            assertThat(b.getStatus()).isEqualTo(BroadcastStatus.LIVE);
            assertThat(b.getEndedAt()).isNull();
        }

        @Test
        void reconnectInstantIsAllowedForLaterInterruptAndEnd() {
            Broadcast b = interrupted();
            Instant resumedAt = T0.plusSeconds(60);
            b.resume(SESSION_B, resumedAt);

            assertThat(b.interrupt(SESSION_B, resumedAt)).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.end(resumedAt)).isEqualTo(TransitionOutcome.CHANGED);
        }

        @Test
        void earlierTimeWithoutStateChangeKeepsExistingOutcomes() {
            Broadcast b = interrupted();
            b.resume(SESSION_B, T0.plusSeconds(60));

            assertThat(b.interrupt(SESSION_A, T0.plusSeconds(30))).isEqualTo(TransitionOutcome.STALE_IGNORED);
            b.end(T0.plusSeconds(90));
            assertThat(b.end(T0.plusSeconds(30))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);
            assertThat(b.interrupt(SESSION_B, T0.plusSeconds(30))).isEqualTo(TransitionOutcome.STALE_IGNORED);
        }

        @Test
        void sameInstantIsAllowed() {
            Broadcast b = live();

            assertThat(b.interrupt(SESSION_A, T0)).isEqualTo(TransitionOutcome.CHANGED);
            assertThat(b.end(T0)).isEqualTo(TransitionOutcome.CHANGED);
        }
    }

    // ---- 사용한 세션 기록 (BC-D059) ----

    @Test
    void startRecordsTheSessionAsUsed() {
        Broadcast b = live();

        assertThat(b.hasUsedStreamSession(SESSION_A)).isTrue();
        assertThat(b.hasUsedStreamSession(SESSION_B)).isFalse();
    }

    @Test
    void resumeRecordsTheNewSessionAndKeepsEarlierOnes() {
        Broadcast b = interrupted();

        assertThat(b.resume(SESSION_B, T0.plusSeconds(20))).isEqualTo(TransitionOutcome.CHANGED);

        assertThat(b.hasUsedStreamSession(SESSION_A)).isTrue();
        assertThat(b.hasUsedStreamSession(SESSION_B)).isTrue();
    }

    @Test
    void transitionsWithoutChangeDoNotRecordSessions() {
        UUID other = UUID.fromString("00000000-0000-4000-8000-00000000000c");
        Broadcast b = live();
        assertThat(b.start(other, T0.plusSeconds(1))).isEqualTo(TransitionOutcome.REJECTED);
        b.interrupt(SESSION_A, T0.plusSeconds(10));
        Instant deadline = b.getReconnectDeadlineAt();
        assertThat(b.resume(other, deadline)).isEqualTo(TransitionOutcome.REJECTED);

        assertThat(b.hasUsedStreamSession(other)).isFalse();
    }
}
