package com.yhs.livestreaming.global.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/**
 * GL-T023: 인증 결과 details의 토큰 만료 시각(G-D023). 만료 시각만 담고 원본 JWT·쿠키·다른 클레임은 담지 않는다.
 */
class AccessTokenExpiryTest {

    @Test
    void holdsOnlyExpiresAt() {
        assertThat(Arrays.stream(AccessTokenExpiry.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("expiresAt");
    }

    @Test
    void rejectsNullExpiresAt() {
        assertThatThrownBy(() -> new AccessTokenExpiry(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void toStringShowsOnlyExpiresAt() {
        Instant expiresAt = Instant.parse("2026-12-14T10:15:00Z");

        assertThat(new AccessTokenExpiry(expiresAt)).hasToString("AccessTokenExpiry[expiresAt=" + expiresAt + "]");
    }
}
