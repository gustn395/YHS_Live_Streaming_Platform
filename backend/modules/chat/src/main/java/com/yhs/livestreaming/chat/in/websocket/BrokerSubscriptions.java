package com.yhs.livestreaming.chat.in.websocket;

import java.util.List;
import org.springframework.messaging.simp.SimpMessageHeaderAccessor;
import org.springframework.messaging.simp.SimpMessageType;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.support.MessageBuilder;

/** Simple Broker의 구독 registry 조회. 프레임을 받거나 처리했다는 것만으로는 등록을 알 수 없다(CH-D041 (1)). */
final class BrokerSubscriptions {

    private BrokerSubscriptions() {
    }

    /** 그 세션의 그 구독 ID가 그 Destination에 지금 등록돼 있는지. */
    static boolean registered(SimpleBrokerMessageHandler broker, String destination, String sessionId,
                              String subscriptionId) {
        SimpMessageHeaderAccessor lookup = SimpMessageHeaderAccessor.create(SimpMessageType.MESSAGE);
        lookup.setDestination(destination);
        List<String> subscriptionIds = broker.getSubscriptionRegistry()
                .findSubscriptions(MessageBuilder.createMessage(new byte[0], lookup.getMessageHeaders()))
                .get(sessionId);
        return subscriptionIds != null && subscriptionIds.contains(subscriptionId);
    }
}
