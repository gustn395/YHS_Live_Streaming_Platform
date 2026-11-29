package com.yhs.livestreaming.member.app.admin;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 관리자 변경 설정(MB-D037 ①). 비밀 값이 아니라 기본값을 둔다: 잠금 대기 상한 3초({@code MEMBER_ADMIN_LOCK_TIMEOUT}). 밀리초
 * 단위로 전달하므로 1ms 미만이면 기동에 실패한다(0ms는 PostgreSQL에서 무기한 대기다).
 */
@ConfigurationProperties("member.admin")
public record MemberAdminProperties(Duration lockTimeout) {

    public MemberAdminProperties {
        lockTimeout = lockTimeout == null ? Duration.ofSeconds(3) : lockTimeout;
        if (lockTimeout.toMillis() < 1) {
            throw new IllegalArgumentException("member.admin.lock-timeout은 1ms 이상이어야 한다");
        }
    }
}
