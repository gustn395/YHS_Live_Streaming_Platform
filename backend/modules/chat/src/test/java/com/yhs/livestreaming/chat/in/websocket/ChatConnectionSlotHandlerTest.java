package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.chat.in.websocket.ChatConnectionLimiter.Slot;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;

/** CH-T051(연결 몫): 연결이 성립하면 자리를 유지하고 끝나면 한 번 반환한다. 자리가 없는 연결은 쓰지 못한다(CH-D055 (5)). */
class ChatConnectionSlotHandlerTest {

    private static final String IP = "198.51.100.23";

    private final WebSocketHandler delegate = mock(WebSocketHandler.class);
    private final ChatConnectionSlotHandler handler = new ChatConnectionSlotHandler(delegate);
    private final WebSocketSession session = mock(WebSocketSession.class);
    private final Map<String, Object> attributes = new HashMap<>();
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private ChatConnectionLimiter limiter;
    private Slot slot;

    @BeforeEach
    void setUp() {
        scheduler.initialize();
        limiter = new ChatConnectionLimiter(1, scheduler, Duration.ofMinutes(5),
                new ChatLimitWarnings(Clock.systemUTC()));
        slot = limiter.tryAcquire(IP).orElseThrow();
        attributes.put(ChatConnectionLimitInterceptor.SLOT, slot);
        given(session.getAttributes()).willReturn(attributes);
    }

    @AfterEach
    void tearDown() {
        scheduler.shutdown();
    }

    @Test
    void establishedConnectionHoldsItsSlotUntilItIsClosed() throws Exception {
        handler.afterConnectionEstablished(session);
        handler.handleMessage(session, new TextMessage("x"));
        assertThat(limiter.inUse(IP)).isEqualTo(1);

        handler.afterConnectionClosed(session, CloseStatus.NORMAL);
        handler.afterConnectionClosed(session, CloseStatus.NORMAL); // 중복 통지

        assertThat(limiter.trackedSubjects()).isZero();
        verify(delegate).afterConnectionEstablished(session);
        verify(delegate).handleMessage(any(), any());
    }

    @Test
    void slotIsReleasedEvenIfTheDelegateFailsOnClose() throws Exception {
        willThrow(new IllegalStateException("x")).given(delegate).afterConnectionClosed(any(), any());
        handler.afterConnectionEstablished(session);
        assertThat(limiter.inUse(IP)).isEqualTo(1);

        assertThatThrownBy(() -> handler.afterConnectionClosed(session, CloseStatus.NORMAL))
                .isInstanceOf(IllegalStateException.class);

        assertThat(limiter.trackedSubjects()).isZero();
    }

    @Test
    void connectionEstablishedAfterItsSlotWasReleasedIsClosedWithoutReachingStomp() throws Exception {
        slot.release();

        handler.afterConnectionEstablished(session);
        handler.handleMessage(session, new TextMessage("CONNECT"));
        handler.handleTransportError(session, new IllegalStateException("x"));
        handler.afterConnectionClosed(session, CloseStatus.SERVICE_OVERLOAD);

        verify(session).close(CloseStatus.SERVICE_OVERLOAD);
        verifyNoInteractions(delegate);
        assertThat(limiter.trackedSubjects()).isZero();
    }

    @Test
    void connectionWithoutASlotIsClosed() throws Exception { // 자리 속성이 없다는 이유로 제한을 건너뛰지 않는다
        attributes.clear();

        handler.afterConnectionEstablished(session);
        handler.handleMessage(session, new TextMessage("CONNECT"));
        handler.afterConnectionClosed(session, CloseStatus.SERVICE_OVERLOAD);

        verify(session).close(CloseStatus.SERVICE_OVERLOAD);
        verifyNoInteractions(delegate);
    }
}
