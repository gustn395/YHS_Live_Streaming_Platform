package com.yhs.livestreaming.streaming.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * ST-T035: ST-D011 전이표의 전이만 성공하고 나머지는 거부되며 상태가 바뀌지 않는다. ST-T036 만료 경계: {@code now == credentialExpiresAt}이면
 * 자격증명 만료다(ST-D013). 자격증명 만료는 세션 상태를 바꾸지 않는다(④ 보완: TTL 만료만으로 ACTIVE를 끝내지 않음).
 */
class StreamSessionTest {

    private static final UUID ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String HASH = "a".repeat(64);
    private static final Instant T0 = Instant.parse("2026-12-07T05:00:00.123456789Z");
    private static final Instant EXPIRES = T0.plusSeconds(300);

    private enum Op {
        MARK_CONNECTING(s -> s.markConnecting("conn-1")),
        MARK_ACTIVE(s -> s.markActive(T0.plusSeconds(2))),
        REQUEST_STOP(StreamSession::requestStop),
        CLOSE(s -> s.close(T0.plusSeconds(3))),
        FAIL(s -> s.fail(T0.plusSeconds(3)));

        private final Function<StreamSession, SessionTransitionOutcome> action;

        Op(Function<StreamSession, SessionTransitionOutcome> action) {
            this.action = action;
        }
    }

    /** ST-D011 전이표. 이 표에 없는 (상태, 동작)은 거부다. */
    private static StreamSessionStatus allowedTarget(StreamSessionStatus from, Op op) {
        return switch (from) {
            case PREPARING -> switch (op) {
                case MARK_CONNECTING -> StreamSessionStatus.CONNECTING;
                case CLOSE -> StreamSessionStatus.CLOSED;
                case FAIL -> StreamSessionStatus.FAILED;
                default -> null;
            };
            case CONNECTING -> switch (op) {
                case MARK_ACTIVE -> StreamSessionStatus.ACTIVE;
                case CLOSE -> StreamSessionStatus.CLOSED;
                case FAIL -> StreamSessionStatus.FAILED;
                default -> null;
            };
            case ACTIVE -> switch (op) {
                case REQUEST_STOP -> StreamSessionStatus.STOPPING;
                case CLOSE -> StreamSessionStatus.CLOSED;
                default -> null;
            };
            case STOPPING -> op == Op.CLOSE ? StreamSessionStatus.CLOSED : null;
            case CLOSED, FAILED -> null;
        };
    }

    private static StreamSession sessionIn(StreamSessionStatus status) {
        StreamSession session = StreamSession.prepare(ID, 10L, 20L, HASH, EXPIRES);
        switch (status) {
            case PREPARING -> { }
            case CONNECTING -> session.markConnecting("conn-1");
            case ACTIVE -> {
                session.markConnecting("conn-1");
                session.markActive(T0.plusSeconds(1));
            }
            case STOPPING -> {
                session.markConnecting("conn-1");
                session.markActive(T0.plusSeconds(1));
                session.requestStop();
            }
            case CLOSED -> session.close(T0.plusSeconds(1));
            case FAILED -> session.fail(T0.plusSeconds(1));
        }
        assertThat(session.getStatus()).isEqualTo(status);
        return session;
    }

    static Stream<Arguments> everyStateAndOp() {
        return Stream.of(StreamSessionStatus.values())
                .flatMap(status -> Stream.of(Op.values()).map(op -> Arguments.of(status, op)));
    }

    @ParameterizedTest(name = "{0} + {1}")
    @MethodSource("everyStateAndOp")
    void onlyTransitionsInTheTableChangeState(StreamSessionStatus from, Op op) {
        StreamSession session = sessionIn(from);
        StreamSessionStatus target = allowedTarget(from, op);

        SessionTransitionOutcome outcome = op.action.apply(session);

        if (target == null) {
            assertThat(outcome).isEqualTo(SessionTransitionOutcome.REJECTED);
            assertThat(session.getStatus()).isEqualTo(from);
        } else {
            assertThat(outcome).isEqualTo(SessionTransitionOutcome.CHANGED);
            assertThat(session.getStatus()).isEqualTo(target);
        }
    }

    @Test
    void prepareStartsInPreparingWithoutConnectionOrTimes() {
        StreamSession session = StreamSession.prepare(ID, 10L, 20L, HASH, EXPIRES);

        assertThat(session.getId()).isEqualTo(ID);
        assertThat(session.getBroadcastId()).isEqualTo(10L);
        assertThat(session.getPublisherId()).isEqualTo(20L);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(session.getCredentialHash()).isEqualTo(HASH);
        assertThat(session.getCredentialExpiresAt()).isEqualTo(EXPIRES.truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(session.getConnectionId()).isNull();
        assertThat(session.getStartedAt()).isNull();
        assertThat(session.getEndedAt()).isNull();
        assertThat(session.isValid()).isTrue();
    }

    @Test
    void transitionsRecordConnectionAndTimes() {
        StreamSession session = sessionIn(StreamSessionStatus.STOPPING);

        session.close(T0.plusSeconds(5));

        assertThat(session.getConnectionId()).isEqualTo("conn-1");
        assertThat(session.getStartedAt()).isEqualTo(T0.plusSeconds(1).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(session.getEndedAt()).isEqualTo(T0.plusSeconds(5).truncatedTo(java.time.temporal.ChronoUnit.MICROS));
        assertThat(session.isValid()).isFalse();
    }

    @Test
    void closeBeforeStartIsRejectedWithoutChangingTheSession() {
        StreamSession session = sessionIn(StreamSessionStatus.ACTIVE);
        Instant startedAt = session.getStartedAt();

        assertThatThrownBy(() -> session.close(startedAt.minusNanos(1000)))
                .isInstanceOf(IllegalArgumentException.class);

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(session.getStartedAt()).isEqualTo(startedAt);
        assertThat(session.getEndedAt()).isNull();
    }

    @Test
    void closeAtTheStartInstantIsAllowed() {
        StreamSession session = sessionIn(StreamSessionStatus.ACTIVE);
        Instant startedAt = session.getStartedAt();

        assertThat(session.close(startedAt)).isEqualTo(SessionTransitionOutcome.CHANGED);

        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.CLOSED);
        assertThat(session.getEndedAt()).isEqualTo(startedAt);
    }

    @Test
    void stoppingStaysStoppingWhenStopConfirmationFails() {
        StreamSession session = sessionIn(StreamSessionStatus.STOPPING);

        assertThat(session.fail(T0.plusSeconds(5))).isEqualTo(SessionTransitionOutcome.REJECTED);
        assertThat(session.markActive(T0.plusSeconds(5))).isEqualTo(SessionTransitionOutcome.REJECTED);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.STOPPING);
    }

    @EnumSource(value = StreamSessionStatus.class)
    @ParameterizedTest
    void validMeansNotTerminal(StreamSessionStatus status) {
        boolean terminal = status == StreamSessionStatus.CLOSED || status == StreamSessionStatus.FAILED;

        assertThat(status.isValid()).isEqualTo(!terminal);
        assertThat(sessionIn(status).isValid()).isEqualTo(!terminal);
    }

    @Test
    void credentialExpiresAtTheBoundaryInstant() {
        StreamSession session = StreamSession.prepare(ID, 10L, 20L, HASH, EXPIRES);

        assertThat(session.isCredentialExpired(EXPIRES.minusNanos(1000))).isFalse();
        assertThat(session.isCredentialExpired(EXPIRES)).isTrue();
        assertThat(session.isCredentialExpired(EXPIRES.plusNanos(1000))).isTrue();
    }

    @Test
    void credentialExpiryDoesNotEndAnActiveSession() {
        StreamSession session = sessionIn(StreamSessionStatus.ACTIVE);

        assertThat(session.isCredentialExpired(EXPIRES.plusSeconds(60))).isTrue();
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.ACTIVE);
        assertThat(session.isValid()).isTrue();
    }

    @Test
    void prepareRejectsMalformedCredentialHash() {
        assertThatThrownBy(() -> StreamSession.prepare(ID, 10L, 20L, "A".repeat(64), EXPIRES))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StreamSession.prepare(ID, 10L, 20L, "a".repeat(63), EXPIRES))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> StreamSession.prepare(ID, 10L, 20L, null, EXPIRES))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void markConnectingRequiresConnectionId() {
        StreamSession session = sessionIn(StreamSessionStatus.PREPARING);

        assertThatThrownBy(() -> session.markConnecting(" ")).isInstanceOf(IllegalArgumentException.class);
        assertThat(session.getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
    }
}
