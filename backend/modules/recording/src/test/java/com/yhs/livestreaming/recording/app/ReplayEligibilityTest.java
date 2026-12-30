package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** 다시보기로 공개할 수 있는 방송(RC-D013·RC-D058 (5)·RC-D064 (4)). 탈퇴 회원의 조건은 아직 없다(RC-D066 (2)). */
class ReplayEligibilityTest {

    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");

    private final BroadcastInfoQueryApi broadcasts = mock(BroadcastInfoQueryApi.class);
    private final ReplayEligibility eligibility =
            new ReplayEligibility(broadcasts, Clock.fixed(NOW, ZoneOffset.UTC));

    private void endedAt(Instant at) {
        given(broadcasts.findOverview(1)).willReturn(Optional.of(new BroadcastOverview(1, "t", NOW, at)));
    }

    @Test
    void lastsThirtyDaysAfterTheBroadcastEnded() {
        endedAt(null);
        assertThat(eligibility.isPublishable(1)).isTrue();
        endedAt(NOW.minus(Duration.ofDays(30)).plusMillis(1));
        assertThat(eligibility.isPublishable(1)).isTrue();
        endedAt(NOW.minus(Duration.ofDays(30)));
        assertThat(eligibility.isPublishable(1)).isFalse();
    }

    @Test
    void aDeletedBroadcastIsNotPublishable() {
        given(broadcasts.findOverview(1)).willReturn(Optional.empty());
        assertThat(eligibility.isPublishable(1)).isFalse();
    }

    @Test
    void aFailedLookupIsNotAnAnswer() {
        given(broadcasts.findOverview(1)).willThrow(new DataAccessResourceFailureException("test"));
        assertThatThrownBy(() -> eligibility.isPublishable(1)).isInstanceOf(DataAccessResourceFailureException.class);
    }
}
