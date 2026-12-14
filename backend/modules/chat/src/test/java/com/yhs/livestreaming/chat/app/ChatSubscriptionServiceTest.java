package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** CH-T009(구독 대상 몫): 방송 상태와 관계없이 있는 방송만 구독할 수 있다. 없는 방송과 삭제된 방송은 같다(CH-D017 (1)). */
class ChatSubscriptionServiceTest {

    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final ChatSubscriptionService service = new ChatSubscriptionService(broadcasts);

    @Test
    void existingBroadcastIsSubscribable() {
        given(broadcasts.findStatus(7L)).willReturn(Optional.of(mock(BroadcastStatusView.class)));

        assertThat(service.isSubscribable(7L)).isTrue();
    }

    @Test
    void missingOrDeletedBroadcastIsNotSubscribable() {
        given(broadcasts.findStatus(8L)).willReturn(Optional.empty());

        assertThat(service.isSubscribable(8L)).isFalse();
    }
}
