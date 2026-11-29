package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import java.time.Clock;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 관리자 회원 관리 구성(MB-D036, MB-D037). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(MemberAdminProperties.class)
public class MemberAdminConfig {

    @Bean
    AdminMemberChangeService adminMemberChangeService(AdminMemberChangeRepository members,
                                                      MemberAuthStateRevoker revoker,
                                                      MemberAdminProperties properties, Clock clock) {
        return new AdminMemberChangeService(members, revoker, properties.lockTimeout(), clock);
    }

    @Bean
    AdminMemberQueryService adminMemberQueryService(AdminMemberQueryRepository members) {
        return new AdminMemberQueryService(members);
    }
}
