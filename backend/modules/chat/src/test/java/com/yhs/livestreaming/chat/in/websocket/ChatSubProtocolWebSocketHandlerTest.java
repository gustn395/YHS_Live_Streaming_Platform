package com.yhs.livestreaming.chat.in.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.BDDMockito;
import org.springframework.messaging.SubscribableChannel;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.messaging.SubProtocolHandler;

/** CH-T054 (3)·(5): 닫히는 중인 연결의 새 요청을 STOMP 처리(인가 검사 포함) 전에 버리고, 연결이 끝나면 예약을 없앤다(CH-D070). */
class ChatSubProtocolWebSocketHandlerTest {

    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
    private final SubProtocolHandler stomp = mock(SubProtocolHandler.class);
    private final WebSocketSession socket = mock(WebSocketSession.class);
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private final CountDownLatch gate = new CountDownLatch(1);
    private ChatSessionCloser closer;
    private ChatSubProtocolWebSocketHandler handler;
    private WebSocketSession session;

    @BeforeEach
    void setUp() throws Exception {
        scheduler.setRemoveOnCancelPolicy(true);
        scheduler.initialize();
        closer = new ChatSessionCloser(scheduler, new ChatLimitWarnings(Clock.systemUTC()));
        given(stomp.getSupportedProtocols()).willReturn(List.of("v12.stomp"));
        given(socket.getId()).willReturn("s1");
        given(socket.getAcceptedProtocol()).willReturn("v12.stomp");
        given(socket.getAttributes()).willReturn(attributes);
        given(socket.isOpen()).willReturn(true);
        handler = new ChatSubProtocolWebSocketHandler(mock(SubscribableChannel.class),
                mock(SubscribableChannel.class), closer);
        handler.addProtocolHandler(stomp);
        handler.start();
        handler.afterConnectionEstablished(socket);
        ArgumentCaptor<WebSocketSession> decorated = ArgumentCaptor.forClass(WebSocketSession.class);
        verify(stomp).afterSessionStarted(decorated.capture(), any());
        session = decorated.getValue();
    }

    @AfterEach
    void tearDown() {
        gate.countDown();
        closer.destroy();
        scheduler.shutdown();
    }

    @Test
    void newRequestsAreDroppedBeforeStompHandlingOnceTheErrorIsRequested() throws Exception {
        handler.handleMessage(socket, new TextMessage("SEND\n\n\0"));
        verify(stomp).handleMessageFromClient(any(), any(), any());
        clearInvocations(stomp);
        requestErrorWhileAFrameIsBeingSent();

        handler.handleMessage(socket, new TextMessage("SEND\n\n\0"));

        verify(stomp, never()).handleMessageFromClient(any(), any(), any());
    }

    @Test
    void closedConnectionLeavesNoTimerAndIsStillCleanedUp() throws Exception {
        requestErrorWhileAFrameIsBeingSent();
        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).hasSize(1);

        handler.afterConnectionClosed(socket, CloseStatus.NO_CLOSE_FRAME);

        assertThat(scheduler.getScheduledThreadPoolExecutor().getQueue()).isEmpty();
        verify(stomp).afterSessionEnded(any(), any(), any()); // 구독 정리는 그대로 한다
    }

    private void requestErrorWhileAFrameIsBeingSent() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        BDDMockito.willAnswer(call -> {
            entered.countDown();
            gate.await(20, TimeUnit.SECONDS);
            return null;
        }).given(socket).sendMessage(any());
        Thread sending = new Thread(() -> {
            try {
                session.sendMessage(new TextMessage("MESSAGE\n\n\0"));
            } catch (Exception ignored) {
                // 테스트가 끝나며 닫힌다
            }
        });
        sending.setDaemon(true);
        sending.start();
        assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
        session.sendMessage(new TextMessage("ERROR\n\n\0"));
    }
}
