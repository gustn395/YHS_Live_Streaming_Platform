package com.yhs.livestreaming.chat.in.websocket;

import java.util.List;
import java.util.Map;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;

/**
 * 채팅 Topic 구독의 등록 확인(CH-D041). {@code receipt} 헤더가 있는 SUBSCRIBE를 Simple Broker가 처리한 뒤, 그 세션의 그 구독 ID가 그
 * Destination에 실제로 등록돼 있을 때만 요청한 WebSocket 세션에 RECEIPT를 보낸다. Simple Broker는 구독 RECEIPT를 지원하지 않는다.
 *
 * <p>인바운드 채널은 처리기마다 다른 스레드에서 돌 수 있어, 프레임을 받았다는 사실이나 {@code SessionSubscribeEvent}로는 등록을 알 수
 * 없다. 브로커는 멈춰 있거나 구독 ID가 이미 쓰이고 있으면 예외 없이 프레임을 무시하므로 처리 완료만으로도 부족하다. 그래서 브로커 처리
 * 뒤에 구독 registry를 확인한다. 확인하지 못하면 아무것도 보내지 않는다. 인가에서 거부된 프레임은 브로커까지 오지 않는다.
 *
 * <p><b>구독 ID는 연결마다 처음 쓴 한 번만 확인한다.</b> 두 가지 때문에 registry 조회만으로는 다시 쓴 ID를 가려내지 못한다. (1) registry는
 * 이미 쓰는 ID의 새 구독을 등록하지 않지만 그 Destination의 조회 캐시가 있으면 캐시에는 넣는다(spring-messaging 7.0.11에서 확인).
 * (2) 프레임 처리 순서가 보장되지 않아, 먼저 보낸 UNSUBSCRIBE가 늦게 처리되면 확인한 구독을 지운다. 그래서 {@code receipt} 유무와
 * Destination에 관계없이 ID 사용을, 프레임을 처리기들에 넘기기 <b>전에</b> 세션 속성의 {@link SubscriptionIdHistory}에 적고, 두 번 이상
 * 쓰인 ID는 연결이 끝날 때까지 확인하지 않는다. 브로커 작업 직전에 적으면 늦다. 개인 오류 큐는 다른 처리기가 등록하기 때문이다. 같은 ID의
 * 두 구독이 엇갈려 처리되면 둘 다 확인받지 못할 수 있다. 이력은 세션 속성에만 있어 연결이 어떻게 끝나든 세션과 함께 사라진다.
 */
class ChatSubscriptionReceiptInterceptor implements ExecutorChannelInterceptor {

    /** 세션 속성 이름. 값은 {@link SubscriptionIdHistory}. */
    private static final String ID_HISTORY = ChatSubscriptionReceiptInterceptor.class.getName() + ".ID_HISTORY";

    @Override
    public Message<?> preSend(Message<?> message, MessageChannel channel) {
        if (SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) == SimpMessageType.SUBSCRIBE) {
            String subscriptionId = SimpMessageHeaderAccessor.getSubscriptionId(message.getHeaders());
            if (subscriptionId != null) {
                idHistory(message).recordUse(subscriptionId);
            }
        }
        return message;
    }

    @Override
    public void afterMessageHandled(Message<?> message, MessageChannel channel, MessageHandler handler,
                                    Exception failure) {
        if (failure != null || !(handler instanceof SimpleBrokerMessageHandler broker)
                || SimpMessageHeaderAccessor.getMessageType(message.getHeaders()) != SimpMessageType.SUBSCRIBE) {
            return;
        }
        StompHeaderAccessor subscribe = StompHeaderAccessor.wrap(message);
        String destination = subscribe.getDestination();
        String subscriptionId = subscribe.getSubscriptionId();
        if (subscribe.getReceipt() == null || subscriptionId == null || destination == null
                || !ChatMessageAuthorizationManager.TOPIC.matcher(destination).matches()) {
            return;
        }
        if (registered(broker, destination, subscribe.getSessionId(), subscriptionId)) {
            idHistory(message).confirmIfUsedOnce(subscriptionId, () -> sendReceipt(
                    broker.getClientOutboundChannel(), subscribe.getSessionId(), subscribe.getReceipt()));
        }
    }

    private static SubscriptionIdHistory idHistory(Message<?> message) {
        Map<String, Object> session = SimpMessageHeaderAccessor.getSessionAttributes(message.getHeaders());
        if (session == null) {
            throw new IllegalStateException("session attributes missing");
        }
        return (SubscriptionIdHistory) session.computeIfAbsent(ID_HISTORY, key -> new SubscriptionIdHistory());
    }

    private static boolean registered(SimpleBrokerMessageHandler broker, String destination, String sessionId,
                                      String subscriptionId) {
        SimpMessageHeaderAccessor lookup = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        lookup.setDestination(destination);
        List<String> subscriptionIds = broker.getSubscriptionRegistry()
                .findSubscriptions(MessageBuilder.createMessage(new byte[0], lookup.getMessageHeaders()))
                .get(sessionId);
        return subscriptionIds != null && subscriptionIds.contains(subscriptionId);
    }

    private static void sendReceipt(MessageChannel clientOutbound, String sessionId, String receipt) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.RECEIPT);
        accessor.setReceiptId(receipt);
        accessor.setSessionId(sessionId);
        accessor.setLeaveMutable(true);
        clientOutbound.send(MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders()));
    }
}
