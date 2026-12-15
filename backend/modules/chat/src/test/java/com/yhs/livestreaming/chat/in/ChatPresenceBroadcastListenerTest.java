package com.yhs.livestreaming.chat.in;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.chat.app.ChatPresenceService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** CH-T027(삭제 몫): 접속 집계 정리가 실패해도 방송 삭제 명령의 호출자에게 전파하지 않는다(CH-D047 (4)). */
class ChatPresenceBroadcastListenerTest {

    @Test
    void cleanupFailureDoesNotReachTheBroadcastCommand() {
        ChatPresenceService presence = mock(ChatPresenceService.class);
        doThrow(new IllegalStateException("bug")).when(presence).broadcastDeleted(10);
        ChatPresenceBroadcastListener listener = new ChatPresenceBroadcastListener(presence);

        assertThatCode(() -> listener.onDeleted(new BroadcastDeletedEvent(UUID.randomUUID(), 10, 1, null,
                Instant.now()))).doesNotThrowAnyException();
        verify(presence).broadcastDeleted(10);
    }
}
