package com.yhs.livestreaming.member.in;

import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 클라이언트 IP 판정기 구성(MB-D050, MB-D051). global 설정·forward-headers는 쓰지 않는다. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MemberClientIpProperties.class)
class MemberClientIpConfig {

    @Bean
    ClientIpResolver clientIpResolver(MemberClientIpProperties properties, Clock clock) {
        return new ClientIpResolver(properties, clock);
    }
}
