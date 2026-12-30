package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;

/** 다시보기로 공개할 수 있는 방송(RC-D013·RC-D058 (5)·RC-D064 (4)). 조회의 공개 자격(RC-D080)과 같다. */
@ExtendWith(OutputCaptureExtension.class)
class ReplayEligibilityTest {

    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");

    private final BroadcastInfoQueryApi broadcasts = mock(BroadcastInfoQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final ReplayEligibility eligibility =
            new ReplayEligibility(broadcasts, members, Clock.fixed(NOW, ZoneOffset.UTC));

    @BeforeEach
    void activeOwner() {
        owner(MemberAccountStatus.ACTIVE);
    }

    private void owner(MemberAccountStatus status) {
        given(members.findById(20)).willReturn(Optional.of(new MemberSummary(20, "n", "USER", status)));
    }

    private void endedAt(Instant at) {
        given(broadcasts.findOverview(1)).willReturn(Optional.of(new BroadcastOverview(1, "t", NOW, at)));
    }

    @Test
    void lastsThirtyDaysAfterTheBroadcastEnded() {
        endedAt(null);
        assertThat(eligibility.isPublishable(1, 20)).isTrue();
        endedAt(NOW.minus(Duration.ofDays(30)).plusMillis(1));
        assertThat(eligibility.isPublishable(1, 20)).isTrue();
        endedAt(NOW.minus(Duration.ofDays(30)));
        assertThat(eligibility.isPublishable(1, 20)).isFalse();
    }

    @Test
    void aDeletedBroadcastIsNotPublishable() {
        given(broadcasts.findOverview(1)).willReturn(Optional.empty());
        assertThat(eligibility.isPublishable(1, 20)).isFalse();
    }

    /** 정지는 풀릴 수 있어 막지 않는다. */
    @Test
    void onlyWithdrawalOfTheOwnerBlocks() {
        endedAt(NOW);
        for (MemberAccountStatus status : MemberAccountStatus.values()) {
            owner(status);
            assertThat(eligibility.isPublishable(1, 20)).as(status.name())
                    .isEqualTo(status != MemberAccountStatus.WITHDRAWN);
        }
    }

    /** 업로드가 같은 녹화를 되풀이해 물으므로 녹화마다 한 번만 알린다. */
    @Test
    void anUnknownOwnerIsNotPublishableAndIsReportedOncePerRecording(CapturedOutput output) {
        endedAt(NOW);
        given(members.findById(20)).willReturn(Optional.empty());
        assertThat(eligibility.isPublishable(1, 20)).isFalse();
        assertThat(eligibility.isPublishable(1, 20)).isFalse();
        given(broadcasts.findOverview(2)).willReturn(Optional.of(new BroadcastOverview(2, "t", NOW, NOW)));
        assertThat(eligibility.isPublishable(2, 20)).isFalse();
        assertThat(output.getOut().split("방송자를 찾을 수 없", -1)).hasSize(3);
        assertThat(output.getOut()).contains("broadcastId=1").contains("broadcastId=2");
    }

    @Test
    void aFailedMemberLookupIsNotAnAnswer() {
        endedAt(NOW);
        given(members.findById(20)).willThrow(new DataAccessResourceFailureException("test"));
        assertThatThrownBy(() -> eligibility.isPublishable(1, 20))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void aFailedLookupIsNotAnAnswer() {
        given(broadcasts.findOverview(1)).willThrow(new DataAccessResourceFailureException("test"));
        assertThatThrownBy(() -> eligibility.isPublishable(1, 20)).isInstanceOf(DataAccessResourceFailureException.class);
    }
}
