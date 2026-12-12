package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.Duration;
import org.junit.jupiter.api.Test;

/** 시청자 수 캐시 설정 기본값(ST-D046): 성공 5초, 실패 1초, 상한 1,024개. 0 이하는 기동 실패다. */
class ViewerCountPropertiesTest {

    @Test
    void defaults() {
        assertThat(new ViewerCountProperties(null, null, null))
                .isEqualTo(new ViewerCountProperties(Duration.ofSeconds(5), Duration.ofSeconds(1), 1024));
    }

    @Test
    void rejectsNonPositiveValues() {
        assertThatIllegalArgumentException().isThrownBy(() -> new ViewerCountProperties(Duration.ZERO, null, null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ViewerCountProperties(null, Duration.ofSeconds(-1), null));
        assertThatIllegalArgumentException().isThrownBy(() -> new ViewerCountProperties(null, null, 0));
    }
}
