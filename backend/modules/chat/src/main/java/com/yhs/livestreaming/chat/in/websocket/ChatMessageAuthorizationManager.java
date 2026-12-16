package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.chat.app.ChatSubscriptionService;
import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import java.util.Map;
import java.util.OptionalLong;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageHeaders;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;

/**
 * STOMP 프레임 인가(CH-D017). Spring Security 메시징의 인가 인터셉터가 SecurityContext·CSRF 인터셉터 뒤에서 부른다.
 *
 * <ul>
 *     <li>CONNECT: 허용하고 세션에 "CONNECT 통과"를 표시한다. 이 인가는 CSRF 인터셉터 뒤에 실행되므로 표시는 CSRF 검증을 통과한
 *         CONNECT에만 붙는다.</li>
 *     <li>DISCONNECT·heartbeat: Destination 검사 없이 허용한다.</li>
 *     <li>그 밖의 프레임은 CONNECT 통과 뒤에만 받는다. UNSUBSCRIBE는 Destination 검사 없이 허용한다.</li>
 *     <li>SUBSCRIBE: 먼저 연결당 누적 횟수를 센다(CH-D054). 아래 검사에서 거부될 구독도 세고, 상한을 넘으면 방송을 조회하지 않는다. 그다음
 *         {@code /topic/chat/{id}}(1 이상 정수)이고 방송이 있을 때만. 비로그인 연결도 된다. 개인 오류 큐
 *         {@code /user/queue/errors}는 로그인 연결만(CH-D022 (5)).</li>
 *     <li>SEND: {@code /app/chat/{id}/send}이고 로그인 연결이며 재검증({@link ChatSendAuthenticationCheck})을 통과할 때만.</li>
 *     <li>Destination 없는 SEND·SUBSCRIBE, 개인 오류 큐 밖의 {@code /user/**}, 지원하지 않는 명령(ACK·NACK·BEGIN·COMMIT·ABORT)은
 *         거부한다.</li>
 * </ul>
 *
 * <p>거부는 {@link ChatStompRejectedException}으로 끝내 code를 정하고, ERROR 프레임·연결 종료로 이어진다(CH-D016 (3)).
 */
class ChatMessageAuthorizationManager implements AuthorizationManager<Message<?>> {

    static final String CONNECTED_ATTRIBUTE = ChatMessageAuthorizationManager.class.getName() + ".CONNECTED";

    /** 세션 속성 이름. 값은 {@link SubscriptionCounter}. */
    private static final String SUBSCRIPTION_COUNT =
            ChatMessageAuthorizationManager.class.getName() + ".SUBSCRIPTION_COUNT";

    static final String TOPIC_PREFIX = "/topic/chat/";
    /** 채팅 Topic. 구독 등록 확인({@link ChatSubscriptionReceiptInterceptor})와 접속 집계({@link ChatPresenceInterceptor})도 같은 규칙을 쓴다. */
    static final Pattern TOPIC = Pattern.compile(TOPIC_PREFIX + "([1-9][0-9]{0,18})");
    private static final Pattern SEND = Pattern.compile("/app/chat/([1-9][0-9]{0,18})/send");
    /** 개인 오류 큐(CH-D022 (5)). 정확히 이 경로만 허용하고 다른 {@code /user/**}는 거부한다. */
    static final String PERSONAL_ERRORS = "/user/queue/errors";
    private static final AuthorizationDecision GRANTED = new AuthorizationDecision(true);

    private final ChatSubscriptionService subscriptions;
    private final ChatSendAuthenticationCheck sendCheck;
    private final int maxSubscriptions;
    private final ChatLimitWarnings warnings;

    ChatMessageAuthorizationManager(ChatSubscriptionService subscriptions, ChatSendAuthenticationCheck sendCheck,
                                    int maxSubscriptions, ChatLimitWarnings warnings) {
        this.subscriptions = subscriptions;
        this.sendCheck = sendCheck;
        this.maxSubscriptions = maxSubscriptions;
        this.warnings = warnings;
    }

    @Override
    public AuthorizationResult authorize(Supplier<? extends Authentication> authentication, Message<?> message) {
        SimpMessageType type = SimpMessageHeaderAccessor.getMessageType(message.getHeaders());
        if (type == SimpMessageType.HEARTBEAT || type == SimpMessageType.DISCONNECT) {
            return GRANTED;
        }
        Map<String, Object> session = SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders());
        if (session == null) {
            throw denied();
        }
        if (type == SimpMessageType.CONNECT) {
            // 통과 표시보다 먼저 둔다. CONNECT를 다시 보내도 새로 세지 않는다
            session.putIfAbsent(SUBSCRIPTION_COUNT, new SubscriptionCounter());
            session.put(CONNECTED_ATTRIBUTE, Boolean.TRUE);
            return GRANTED;
        }
        if (!connected(message.getHeaders())) {
            throw denied();
        }
        String destination = SimpMessageHeaderAccessor.getDestination(message.getHeaders());
        if (type == SimpMessageType.UNSUBSCRIBE) {
            return GRANTED;
        }
        if (type == SimpMessageType.SUBSCRIBE) {
            countSubscription(session);
            if (PERSONAL_ERRORS.equals(destination)) {
                if (!loggedIn(authentication.get())) {
                    throw denied();
                }
                return GRANTED;
            }
            long broadcastId = broadcastId(TOPIC, destination).orElseThrow(ChatMessageAuthorizationManager::denied);
            if (!subscriptions.isSubscribable(broadcastId)) {
                throw denied();
            }
            return GRANTED;
        }
        if (type == SimpMessageType.MESSAGE) {
            broadcastId(SEND, destination).orElseThrow(ChatMessageAuthorizationManager::denied);
            sendCheck.verify(authentication.get());
            return GRANTED;
        }
        throw denied();
    }

    /** CONNECT를 통과한 연결에는 카운터가 반드시 있다. 없으면 셀 수 없으므로 새로 만들지 않고 거부한다. */
    private void countSubscription(Map<String, Object> session) {
        if (!(session.get(SUBSCRIPTION_COUNT) instanceof SubscriptionCounter counter)) {
            throw denied();
        }
        if (!counter.tryCount(maxSubscriptions)) {
            warnings.warn(ChatLimitWarnings.Reason.SUBSCRIPTION_LIMIT);
            throw new ChatStompRejectedException(CommonErrorCode.TOO_MANY_REQUESTS);
        }
    }

    private static OptionalLong broadcastId(Pattern pattern, String destination) {
        if (destination == null) {
            return OptionalLong.empty();
        }
        Matcher matcher = pattern.matcher(destination);
        if (!matcher.matches()) {
            return OptionalLong.empty();
        }
        try {
            return OptionalLong.of(Long.parseLong(matcher.group(1)));
        } catch (NumberFormatException overflow) {
            return OptionalLong.empty();
        }
    }

    /** 이 STOMP 세션의 CONNECT가 CSRF·인가를 통과했는지(세션 속성 표시). 오류 code 판정({@link ChatStompErrorHandler})도 쓴다. */
    static boolean connected(MessageHeaders headers) {
        Map<String, Object> session = SimpMessageHeaderAccessor.getSessionAttributes(headers);
        return session != null && Boolean.TRUE.equals(session.get(CONNECTED_ATTRIBUTE));
    }

    /** 핸드셰이크에서 서버가 검증한 로그인 연결이다. 개인 오류 큐 구독에만 쓴다(재검증은 SEND마다 한다). */
    private static boolean loggedIn(Authentication authentication) {
        return authentication != null && authentication.isAuthenticated()
                && authentication.getPrincipal() instanceof AuthenticatedMember;
    }

    private static ChatStompRejectedException denied() {
        return new ChatStompRejectedException(CommonErrorCode.ACCESS_DENIED);
    }
}
