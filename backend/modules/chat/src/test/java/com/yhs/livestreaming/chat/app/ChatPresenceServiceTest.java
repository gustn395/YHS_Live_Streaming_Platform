package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.app.ChatPresenceTracker.Connection;
import com.yhs.livestreaming.global.error.BusinessException;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** CH-T027(조회·신호 몫): 모든 방송 상태에서 실제 값, 없는 방송 404, 집계 불가 null(CH-D047·CH-D048). */
class ChatPresenceServiceTest {

    private final ChatPresenceTracker tracker = new ChatPresenceTracker();
    private final ChatPresenceSynchronizer synchronizer = mock(ChatPresenceSynchronizer.class);
    private final ChatPresenceStore store = mock(ChatPresenceStore.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final ChatPresenceService service = new ChatPresenceService(tracker, synchronizer, store, broadcasts);

    @ParameterizedTest
    @EnumSource(BroadcastState.class)
    void countsInEveryBroadcastState(BroadcastState state) {
        given(broadcasts.findStatus(10)).willReturn(Optional.of(new BroadcastStatusView(10, 1, state, null, "p")));
        given(store.count(10)).willReturn(3L);

        assertThat(service.count(10)).isEqualTo(new ChatConnectionCount(10, 3L));
    }

    @Test
    void missingBroadcastIsNotFoundWithoutReadingTheStore() {
        given(broadcasts.findStatus(10)).willReturn(Optional.empty());

        assertThatThrownBy(() -> service.count(10)).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(ChatErrorCode.BROADCAST_NOT_FOUND));
        verifyNoInteractions(store);
    }

    @Test
    void unavailableStoreGivesNullNotZero() {
        given(broadcasts.findStatus(10)).willReturn(Optional.of(mock(BroadcastStatusView.class)));
        given(store.count(10)).willThrow(new ChatPresenceUnavailableException("down"));

        assertThat(service.count(10)).isEqualTo(new ChatConnectionCount(10, null));
    }

    @Test
    void onlyRealChangesSignalTheWorker() {
        Connection connection = new Connection("c-1");
        service.subscribed(connection, "a", 10, (broadcastId, id) -> true);
        service.subscribed(connection, "b", 10, (broadcastId, id) -> true);
        verify(synchronizer).markChanged(10);
        service.subscribed(connection, "c", 11, (broadcastId, id) -> true);
        verify(synchronizer).markChanged(11);
        service.unsubscribed(connection, "a", (broadcastId, id) -> false);
        verifyNoMoreInteractions(synchronizer);

        service.broadcastDeleted(11);
        verify(synchronizer, org.mockito.Mockito.times(2)).markChanged(11);
        service.broadcastDeleted(11);
        service.broadcastDeleted(12);
        service.ended(connection);
        verify(synchronizer, org.mockito.Mockito.times(2)).markChanged(10);
        service.requestRefresh();
        verify(synchronizer).requestRefresh();
        verifyNoMoreInteractions(synchronizer);
    }
}
