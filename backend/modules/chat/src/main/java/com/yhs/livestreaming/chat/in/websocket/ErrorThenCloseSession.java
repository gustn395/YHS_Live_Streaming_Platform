package com.yhs.livestreaming.chat.in.websocket;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.ConcurrentWebSocketSessionDecorator;
import org.springframework.web.socket.handler.SessionLimitExceededException;
import org.springframework.web.socket.handler.WebSocketSessionDecorator;

/**
 * ERROR 프레임을 소켓에 쓴 뒤에 연결을 닫는다(CH-D070). Spring은 ERROR 전송을 부르자마자 1002로 닫는데, 다른 스레드가 앞 프레임을 보내는
 * 중이면 ERROR는 버퍼에만 있고 닫으면서 버려진다. 그래서 ERROR 뒤의 1002 종료 요청을 받아들이지 않고, 아래 중 먼저 온 것이 한 번만 닫는다.
 *
 * <ul>
 *   <li>ERROR를 다 썼다: 쓴 스레드가 1002로 닫는다. 그때 마감이 지났으면 4500이다.
 *   <li>마감이 지났다: 4500(느린 연결, CH-D064)으로 닫는다. 마감은 첫 ERROR 때 진행 중이던 전송의 시작부터 전송 시간 한도만큼이고(없으면
 *       그때부터) 다시 정하지 않는다. {@link ChatSessionCloser}가 닫고, 그것이 밀리면 이 연결에 쓰던 스레드가 다음 프레임을 쓰기 전에 닫는다.
 *   <li>쓰기가 실패했거나 버퍼 한도를 넘었다: 4500으로 닫는다.
 *   <li>다른 이유의 종료(서버 종료 등)나 클라이언트의 단절이 먼저 왔다.
 * </ul>
 *
 * <p>ERROR를 요청받은 뒤 새로 생긴 프레임은 보내지 않는다. 확인과 겹쳐 ERROR 뒤 순서로 버퍼에 들어간 프레임은 실제로 쓰는 곳
 * ({@link Transport}, 한 번에 한 스레드)에서 막는다.
 */
final class ErrorThenCloseSession extends ConcurrentWebSocketSessionDecorator {

    private static final Logger log = LoggerFactory.getLogger(ErrorThenCloseSession.class);

    /** WebSocket 세션 속성 이름. 인바운드 메시지에서 이 연결의 상태를 찾는 데 쓴다. */
    private static final String ATTRIBUTE = ErrorThenCloseSession.class.getName();
    private static final String ERROR_COMMAND = "ERROR\n";

    private final ChatSessionCloser closer;
    /** 쓰기에 실패한 적이 있다. ERROR 요청과 겹쳐도 둘 중 한 스레드는 상대가 쓴 값을 보고 닫는다. */
    private volatile boolean writeFailed;
    /** {@link #errorRequested}보다 먼저 쓴다. */
    private long deadlineNanos;
    private volatile boolean errorRequested;
    private boolean ended;
    private ChatSessionCloser.Reservation reservation;

    private ErrorThenCloseSession(Transport transport, int sendTimeLimit, int bufferSizeLimit,
                                  ChatSessionCloser closer) {
        super(transport, sendTimeLimit, bufferSizeLimit);
        this.closer = closer;
        transport.session = this;
    }

    static ErrorThenCloseSession decorate(WebSocketSession session, int sendTimeLimit, int bufferSizeLimit,
                                          ChatSessionCloser closer) {
        ErrorThenCloseSession decorated = new ErrorThenCloseSession(new Transport(session), sendTimeLimit,
                bufferSizeLimit, closer);
        session.getAttributes().put(ATTRIBUTE, decorated);
        return decorated;
    }

    /** 소켓이 닫혔다. 남은 종료 예약을 없앤다. */
    static void connectionClosed(WebSocketSession session) {
        if (session.getAttributes().get(ATTRIBUTE) instanceof ErrorThenCloseSession decorated) {
            decorated.end();
        }
    }

    /** 그 메시지의 연결이 ERROR를 보내고 닫히는 중인지. */
    static boolean closing(Message<?> message) {
        Map<String, Object> attributes = SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders());
        return attributes != null && closing(attributes);
    }

    static boolean closing(WebSocketSession session) {
        return closing(session.getAttributes());
    }

    private static boolean closing(Map<String, Object> attributes) {
        return attributes.get(ATTRIBUTE) instanceof ErrorThenCloseSession session && session.errorRequested;
    }

    @Override
    public void sendMessage(WebSocketMessage<?> message) throws IOException {
        if (!isError(message)) {
            if (!errorRequested) {
                super.sendMessage(message);
            }
            return;
        }
        long left = getSendTimeLimit() - getTimeSinceSendStarted();
        if (!requestError(left)) {
            return;
        }
        if (left <= 0 || writeFailed) {
            close(CloseStatus.SESSION_NOT_RELIABLE);
            return;
        }
        try {
            super.sendMessage(message);
        } catch (SessionLimitExceededException exceeded) {
            close(exceeded.getStatus());
        }
    }

    @Override
    public void close(CloseStatus status) throws IOException {
        if (errorRequested && status.getCode() == CloseStatus.PROTOCOL_ERROR.getCode()) {
            return; // ERROR를 다 쓴 뒤 closeAfterError()가 닫는다
        }
        closeOnce(status);
    }

    /** 첫 ERROR면 마감을 정하고 참을 돌려준다. */
    private synchronized boolean requestError(long leftMillis) {
        if (errorRequested || ended) {
            return false;
        }
        deadlineNanos = System.nanoTime() + Duration.ofMillis(leftMillis).toNanos();
        errorRequested = true;
        if (leftMillis > 0) {
            reservation = closer.reserve(Duration.ofMillis(leftMillis), this::closeUnreliable);
        }
        return true;
    }

    private boolean overdue() {
        return errorRequested && System.nanoTime() - deadlineNanos >= 0;
    }

    /**
     * ERROR를 다 쓴 뒤 닫는다. 마감이 지났으면 늦은 전송이므로 4500이다. 종료할 권리를 얻은 뒤에 확인해, 권리를 기다리는 동안 지난 마감도
     * 놓치지 않는다.
     */
    private void closeAfterError() throws IOException {
        if (end()) {
            super.close(overdue() ? CloseStatus.SESSION_NOT_RELIABLE : CloseStatus.PROTOCOL_ERROR);
        }
    }

    private void closeUnreliable() {
        try {
            closeOnce(CloseStatus.SESSION_NOT_RELIABLE);
        } catch (IOException | RuntimeException failure) { // 이미 끊긴 소켓
            log.debug("chat session close failed: {}", failure.getClass().getSimpleName());
        }
    }

    private void closeOnce(CloseStatus status) throws IOException {
        if (end()) {
            super.close(status);
        }
    }

    /** 종료를 시작할 권리를 한 번만 준다. 소켓을 닫는 동안에는 잠그지 않는다. */
    private synchronized boolean end() {
        if (ended) {
            return false;
        }
        ended = true;
        if (reservation != null) {
            reservation.cancel();
        }
        return true;
    }

    private static boolean isError(WebSocketMessage<?> message) {
        return message.getPayload() instanceof String frame && frame.startsWith(ERROR_COMMAND);
    }

    /** 실제 소켓. 바깥 데코레이터의 전송 잠금 안에서만 불리므로 한 번에 한 스레드가 쓴다. */
    private static final class Transport extends WebSocketSessionDecorator {

        private ErrorThenCloseSession session;
        private boolean errorWritten;

        private Transport(WebSocketSession delegate) {
            super(delegate);
        }

        @Override
        public void sendMessage(WebSocketMessage<?> message) throws IOException {
            if (errorWritten) {
                return;
            }
            if (session.overdue()) {
                session.closeUnreliable();
                return;
            }
            try {
                super.sendMessage(message);
            } catch (IOException | RuntimeException | Error failure) { // Error도 남기지 않으면 닫을 스레드가 없다
                session.writeFailed = true;
                if (session.errorRequested) {
                    closeKeeping(failure);
                }
                throw failure;
            }
            if (isError(message)) {
                errorWritten = true;
                session.closeAfterError();
            }
        }

        /** 연결을 닫는다. 닫다가 난 오류가 원래의 쓰기 실패를 덮지 않게 덧붙이기만 한다. */
        private void closeKeeping(Throwable failure) {
            try {
                session.closeUnreliable();
            } catch (Error closeFailure) {
                if (closeFailure != failure) {
                    failure.addSuppressed(closeFailure);
                }
            }
        }
    }
}
