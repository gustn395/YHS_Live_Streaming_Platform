package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastInfoQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastOverview;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import com.yhs.livestreaming.recording.domain.StopReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;

/** 공개 자격(RC-D080, RC-T029·RC-T030·RC-T035·RC-T080). 만료의 SQL 조건은 ReplayPersistenceTest가 본다. */
class ReplayQueryServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-30T00:00:00Z");
    private static final Instant STARTED = Instant.parse("2026-12-19T22:00:00Z");
    private static final Instant ENDED = Instant.parse("2026-12-20T00:00:00Z");

    private final ReplayRepository replays = mock(ReplayRepository.class);
    private final BroadcastInfoQueryApi broadcasts = mock(BroadcastInfoQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final ReplayQueryService service =
            new ReplayQueryService(replays, broadcasts, members, Clock.fixed(NOW, ZoneOffset.UTC));

    private static ReplayRow row(long id, long ownerId, StopReason stop) {
        return new ReplayRow(id, id * 10, ownerId, ENDED, 5000, stop, "recordings/" + id);
    }

    private static BroadcastOverview broadcast(long id) {
        return new BroadcastOverview(id, "제목" + id, STARTED, ENDED);
    }

    private static MemberSummary member(long id, MemberAccountStatus status) {
        return new MemberSummary(id, "닉" + id, "USER", status);
    }

    private void page(int page, int size, long total, ReplayRow... rows) {
        when(replays.findPublished(any(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(rows), PageRequest.of(page, size), total));
    }

    @BeforeEach
    void everyoneIsActive() {
        when(broadcasts.findOverviews(anyCollection())).thenReturn(List.of(broadcast(10), broadcast(20)));
        when(members.findAllByIds(anyCollection())).thenReturn(List.of(member(1, MemberAccountStatus.ACTIVE),
                member(2, MemberAccountStatus.ACTIVE)));
    }

    private static RecordingErrorCode codeOf(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        BusinessException ex = catchThrowableOfType(BusinessException.class, call);
        assertThat(ex).as("거부됐다").isNotNull();
        return (RecordingErrorCode) ex.errorCode();
    }

    @Test
    void listsWithTheTitleAndNicknameOfThePresent() {
        page(0, 20, 2, row(1, 1, null), row(2, 2, StopReason.SIZE_LIMIT));

        ReplayPage found = service.list(null, null);

        assertThat(found.items()).containsExactly(new Replay(row(1, 1, null), "제목10", STARTED, "닉1"),
                new Replay(row(2, 2, StopReason.SIZE_LIMIT), "제목20", STARTED, "닉2"));
        assertThat(found.items()).extracting(Replay::isPartial).containsExactly(false, true);
        assertThat(found.items().get(0).expiresAt()).isEqualTo(ENDED.plus(Duration.ofDays(30)));
        verify(replays).findPublished(NOW.minus(Duration.ofDays(30)), 0, 20);
    }

    /** 페이지가 커도 계약은 한 번씩만 부르고, 같은 방송자는 한 번만 묻는다. */
    @Test
    void asksEachContractOnceForAPage() {
        page(0, 20, 2, row(1, 1, null), row(2, 1, null));

        service.list(0, 20);

        verify(broadcasts, times(1)).findOverviews(Set.of(10L, 20L));
        verify(members, times(1)).findAllByIds(Set.of(1L));
    }

    @Test
    void keepsTheMetadataWhenEveryItemOfThePageIsFilteredOut() {
        page(1, 2, 7, row(1, 1, null), row(2, 2, null));
        when(broadcasts.findOverviews(anyCollection())).thenReturn(List.of());

        ReplayPage found = service.list(1, 2);

        assertThat(found.items()).isEmpty();
        assertThat(found).extracting(ReplayPage::page, ReplayPage::size, ReplayPage::totalElements,
                ReplayPage::totalPages).containsExactly(1, 2, 7L, 4);
        verify(members, never()).findAllByIds(anyCollection());
    }

    @Test
    void hidesDeletedBroadcastsAndWithdrawnOwnersButKeepsDisabledOnes() {
        page(0, 20, 3, row(1, 1, null), row(2, 2, null), row(3, 3, null));
        when(broadcasts.findOverviews(anyCollection())).thenReturn(List.of(broadcast(10), broadcast(20)));
        when(members.findAllByIds(anyCollection())).thenReturn(List.of(member(1, MemberAccountStatus.WITHDRAWN),
                member(2, MemberAccountStatus.DISABLED)));

        ReplayPage found = service.list(0, 20);

        assertThat(found.items()).extracting(item -> item.row().recordingId()).containsExactly(2L);
        assertThat(found.totalElements()).isEqualTo(3);
    }

    /** 데이터 손상으로 방송자를 찾지 못한 하나 때문에 목록 전체가 실패하지 않는다. */
    @Test
    void hidesOnlyTheRecordingWhoseOwnerIsMissing() {
        page(0, 20, 2, row(1, 1, null), row(2, 2, null));
        when(members.findAllByIds(anyCollection())).thenReturn(List.of(member(2, MemberAccountStatus.ACTIVE)));

        assertThat(service.list(0, 20).items()).extracting(item -> item.row().recordingId()).containsExactly(2L);
    }

    @Test
    void aFailedContractIsAnErrorNotAnEmptyList() {
        page(0, 20, 1, row(1, 1, null));
        when(members.findAllByIds(anyCollection())).thenThrow(new IllegalStateException("member"));
        assertThatThrownBy(() -> service.list(0, 20)).hasMessage("member");

        when(broadcasts.findOverviews(anyCollection())).thenThrow(new IllegalStateException("broadcast"));
        assertThatThrownBy(() -> service.list(0, 20)).hasMessage("broadcast");
    }

    @ParameterizedTest
    @CsvSource({"-1, 20", "0, 0", "0, 101", "2147483647, 2"})
    void rejectsPagesOutOfRangeBeforeReading(int page, int size) {
        BusinessException ex = catchThrowableOfType(BusinessException.class, () -> service.list(page, size));
        assertThat(ex.errorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT);
        assertThat(catchThrowableOfType(BusinessException.class, () -> service.listByBroadcast(10, page, size))
                .errorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT);
        verifyNoInteractions(replays, broadcasts, members);
    }

    @Test
    void listsTheReplayOfABroadcast() {
        when(broadcasts.findOverview(10)).thenReturn(Optional.of(broadcast(10)));
        when(replays.findPublishedByBroadcast(anyLong(), any(), anyInt(), anyInt()))
                .thenReturn(new PageImpl<>(List.of(row(1, 1, null)), PageRequest.of(0, 20), 1));

        assertThat(service.listByBroadcast(10, null, null).items()).extracting(Replay::title).containsExactly("제목10");
        verify(replays).findPublishedByBroadcast(10, NOW.minus(Duration.ofDays(30)), 0, 20);
    }

    @Test
    void aMissingBroadcastIsNotAnEmptyList() {
        when(broadcasts.findOverview(10)).thenReturn(Optional.empty());
        assertThat(codeOf(() -> service.listByBroadcast(10, 0, 20))).isEqualTo(RecordingErrorCode.BROADCAST_NOT_FOUND);
        verifyNoInteractions(replays);
    }

    @Test
    void readsTheDetailOnlyWhenVisible() {
        when(replays.findPublishedById(1, NOW.minus(Duration.ofDays(30)))).thenReturn(Optional.of(row(1, 1, null)));
        assertThat(service.get(1).replay().title()).isEqualTo("제목10");

        when(members.findAllByIds(anyCollection())).thenReturn(List.of(member(1, MemberAccountStatus.WITHDRAWN)));
        assertThat(codeOf(() -> service.get(1))).isEqualTo(RecordingErrorCode.NOT_FOUND);
        when(members.findAllByIds(anyCollection())).thenReturn(List.of());
        assertThat(codeOf(() -> service.get(1))).isEqualTo(RecordingErrorCode.NOT_FOUND);
        when(broadcasts.findOverviews(anyCollection())).thenReturn(List.of());
        assertThat(codeOf(() -> service.getVisible(1))).isEqualTo(RecordingErrorCode.NOT_FOUND);
        assertThat(codeOf(() -> service.getVisible(2))).as("없는 녹화").isEqualTo(RecordingErrorCode.NOT_FOUND);
    }
}
