package com.yhs.livestreaming.global.scheduling;

import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * 스케줄링 활성화(G-D016). 앱 전체에 한 번만 켠다. 각 작업의 자동 실행 여부는 그 모듈의 설정값이 정하고(예:
 * {@code member.cleanup.enabled}), 단일 인스턴스 배포를 전제로 분산 잠금은 두지 않는다.
 *
 * <p>공용 스케줄러 {@code taskScheduler}를 직접 등록한다. Boot 자동 구성은 다른 {@code TaskScheduler} 빈이 하나라도 있으면
 * 공용 스케줄러를 만들지 않는데, STOMP 브로커({@code @EnableWebSocketMessageBroker})는 {@code messageBrokerTaskScheduler}를
 * 늘 등록한다. 그대로 두면 정기 작업이 브로커 스케줄러에서 돈다(CH-BE-03에서 확인). Boot가 만든
 * {@link ThreadPoolTaskSchedulerBuilder}로 만들어 {@code spring.task.scheduling.*} 설정은 그대로 적용된다. 가상 스레드
 * 스케줄러({@code spring.threads.virtual.enabled})는 쓰지 않는다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class GlobalSchedulingConfig {

    @Bean(name = "taskScheduler")
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.build();
    }
}
