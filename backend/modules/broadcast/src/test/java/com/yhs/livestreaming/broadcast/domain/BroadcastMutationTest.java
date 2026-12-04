package com.yhs.livestreaming.broadcast.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** BC-D028·D029: 허용 상태·반복 삭제·시각 정밀도와 삭제 뒤 수정 거부를 검증한다. */
class BroadcastMutationTest {

    private static final Instant START = Instant.parse("2026-12-03T00:00:00Z");

    @ParameterizedTest
    @EnumSource(BroadcastStatus.class)
    void updatesDetailsWithoutChangingBroadcastState(BroadcastStatus state) {
        Broadcast broadcast = fixture(state);
        UUID session = broadcast.getActiveStreamSessionId();

        broadcast.updateDetails("수정", null);

        assertThat(broadcast.getTitle()).isEqualTo("수정");
        assertThat(broadcast.getDescription()).isNull();
        assertThat(broadcast.getStatus()).isEqualTo(state);
        assertThat(broadcast.getOwnerId()).isEqualTo(1L);
        assertThat(broadcast.getActiveStreamSessionId()).isEqualTo(session);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastStatus.class, names = {"READY", "ENDED"})
    void softDeletePreservesFirstTimestampAtDatabasePrecision(BroadcastStatus state) {
        Broadcast broadcast = fixture(state);
        Instant deletion = START.plusSeconds(60).plusNanos(123456789);

        assertThat(broadcast.softDelete(deletion)).isEqualTo(TransitionOutcome.CHANGED);
        assertThat(broadcast.softDelete(deletion.plusSeconds(1))).isEqualTo(TransitionOutcome.ALREADY_APPLIED);

        assertThat(broadcast.getDeletedAt()).isEqualTo(deletion.truncatedTo(ChronoUnit.MICROS));
        assertThat(broadcast.getStatus()).isEqualTo(state);
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastStatus.class, names = {"LIVE", "INTERRUPTED"})
    void cannotSoftDeleteBroadcastingStates(BroadcastStatus state) {
        Broadcast broadcast = fixture(state);

        assertThat(broadcast.softDelete(START.plusSeconds(60))).isEqualTo(TransitionOutcome.REJECTED);

        assertThat(broadcast.getDeletedAt()).isNull();
        assertThat(broadcast.getStatus()).isEqualTo(state);
    }

    @Test
    void deletedBroadcastCannotBeUpdated() {
        Broadcast broadcast = fixture(BroadcastStatus.READY);
        broadcast.softDelete(START);

        assertThatThrownBy(() -> broadcast.updateDetails("수정", null)).isInstanceOf(IllegalStateException.class);

        assertThat(broadcast.getTitle()).isEqualTo("원본");
        assertThat(broadcast.getDescription()).isEqualTo("설명");
    }

    private Broadcast fixture(BroadcastStatus state) {
        Broadcast broadcast = Broadcast.create(1L, "원본", "설명", "a".repeat(32));
        UUID session = UUID.randomUUID();
        if (state != BroadcastStatus.READY) {
            broadcast.start(session, START);
        }
        if (state == BroadcastStatus.INTERRUPTED) {
            broadcast.interrupt(session, START.plusSeconds(10));
        }
        if (state == BroadcastStatus.ENDED) {
            broadcast.end(START.plusSeconds(30));
        }
        return broadcast;
    }
}
