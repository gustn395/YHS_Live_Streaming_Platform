package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** CH-T027(설정 몫): 접속 기록 TTL·갱신 주기의 기본값과 기동 시 거부(CH-D045 (2)). */
class ChatPresencePropertiesTest {

    @Test
    void defaultsAre60SecondsAnd20Seconds() {
        ChatPresenceProperties properties = new ChatPresenceProperties(null, null);

        assertThat(properties.ttl()).isEqualTo(Duration.ofSeconds(60));
        assertThat(properties.refreshInterval()).isEqualTo(Duration.ofSeconds(20));
    }

    @Test
    void refreshIntervalJustBelowTtlIsAccepted() {
        ChatPresenceProperties properties = new ChatPresenceProperties(Duration.ofMillis(2), Duration.ofMillis(1));

        assertThat(properties.refreshInterval()).isLessThan(properties.ttl());
    }

    @ParameterizedTest
    @CsvSource({"PT0S,PT1S", "PT-1S,PT1S", "PT60S,PT0S", "PT60S,PT-1S", "PT20S,PT20S", "PT20S,PT21S",
        "PT0.0000001S,PT1S", "PT60S,PT0.0000001S", "PT0.0020009S,PT0.0020001S", "PT9223372036854775807S,PT20S"})
    void invalidValuesAreRejected(Duration ttl, Duration refreshInterval) {
        assertThatThrownBy(() -> new ChatPresenceProperties(ttl, refreshInterval))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chat.presence");
    }
}
