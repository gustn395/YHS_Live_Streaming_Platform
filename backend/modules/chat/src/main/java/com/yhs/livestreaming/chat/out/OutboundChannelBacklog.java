package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatDeliveryBacklog;
import com.yhs.livestreaming.chat.app.ChatOutboundProperties;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.support.AbstractSubscribableChannel;
import org.springframework.messaging.support.ExecutorSubscribableChannel;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.stereotype.Component;

/**
 * STOMP outbound 채널 실행기의 대기열 길이를 읽는다(CH-D062 (6)).
 *
 * <p>채널이 다른 실행기를 쓰면 대기 수가 항상 0으로 보이고 상한도 없어져, 보호가 오류 없이 꺼진다(예: Spring Boot는 공용
 * {@code applicationTaskExecutor}가 있으면 채널에 그것을 넣는다). 그래서 기동할 때 이 객체가 읽는 실행기가 채널이 실제로 쓰는 실행기인지, 대기열
 * 용량이 설정과 같고 스레드가 기본 수보다 늘지 않는지 확인하고 다르면 기동에 실패한다.
 */
@Component
class OutboundChannelBacklog implements ChatDeliveryBacklog, SmartInitializingSingleton {

    private final Executor executor;
    private final AbstractSubscribableChannel channel;
    private final int queueCapacity;

    OutboundChannelBacklog(@Qualifier("clientOutboundChannelExecutor") Executor executor,
                           @Qualifier("clientOutboundChannel") AbstractSubscribableChannel channel,
                           ChatOutboundProperties properties) {
        this.executor = executor;
        this.channel = channel;
        this.queueCapacity = properties.queueCapacity();
    }

    @Override
    public int pendingDeliveries() {
        return pool().getQueue().size();
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (!(channel instanceof ExecutorSubscribableChannel used) || used.getExecutor() != executor) {
            throw new IllegalStateException("채팅 outbound 채널이 대기 수를 읽는 실행기와 다른 실행기를 쓴다");
        }
        ThreadPoolExecutor pool = pool();
        int capacity = pool.getQueue().size() + pool.getQueue().remainingCapacity();
        if (capacity != queueCapacity || pool.getMaximumPoolSize() != pool.getCorePoolSize()) {
            throw new IllegalStateException("채팅 outbound 실행기의 상한이 설정과 다르다: 대기열 " + capacity + "(설정 " + queueCapacity
                    + "), 스레드 기본 " + pool.getCorePoolSize() + "·최대 " + pool.getMaximumPoolSize());
        }
    }

    private ThreadPoolExecutor pool() {
        if (executor instanceof ThreadPoolTaskExecutor threadPool) {
            return threadPool.getThreadPoolExecutor();
        }
        throw new IllegalStateException("채팅 outbound 실행기가 ThreadPoolTaskExecutor가 아니다: "
                + executor.getClass().getName());
    }
}
