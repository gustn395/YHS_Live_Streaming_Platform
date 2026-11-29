package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 비밀번호 재설정 구성(MB-D034). 재설정 메일 작업은 member 전용 실행기(스레드 1~2개, 큐 100)에서 돌고, 큐가 가득 차면 거부해서
 * 요청 스레드를 붙잡지 않는다(거부돼도 응답은 같은 202).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MemberPasswordResetProperties.class)
public class MemberCredentialConfig {

    static final int CORE_THREADS = 1;
    static final int MAX_THREADS = 2;
    static final int QUEUE_CAPACITY = 100;

    @Bean(destroyMethod = "shutdown")
    ThreadPoolTaskExecutor memberPasswordResetExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(CORE_THREADS);
        executor.setMaxPoolSize(MAX_THREADS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        executor.setThreadNamePrefix("member-pwreset-");
        executor.initialize();
        return executor;
    }

    @Bean
    PasswordResetDispatcher passwordResetDispatcher(ThreadPoolTaskExecutor memberPasswordResetExecutor) {
        return memberPasswordResetExecutor::execute;
    }

    @Bean
    PasswordResetService passwordResetService(MemberRepository members, PasswordHasher hasher,
                                              NewPasswordCheck newPasswords, CredentialChangeStore credentials,
                                              PasswordResetTokenStore tokens, PasswordResetMailSender mail,
                                              PasswordResetDispatcher passwordResetDispatcher,
                                              LoginAttemptLimiter loginAttempts,
                                              MemberPasswordResetProperties properties, Clock clock) {
        return new PasswordResetService(members, hasher, newPasswords, credentials, tokens, mail,
                passwordResetDispatcher, loginAttempts, properties, RandomTokens::newToken, clock);
    }
}
