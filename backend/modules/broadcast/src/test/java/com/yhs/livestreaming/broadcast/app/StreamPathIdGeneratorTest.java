package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** BC-T036: 송출 경로 식별자 형식(BC-D018). */
class StreamPathIdGeneratorTest {

    private final StreamPathIdGenerator generator = new StreamPathIdGenerator();

    @Test
    void generatesLowercaseHex32FromUuidV4() {
        String id = generator.generate();

        assertThat(id).matches("^[0-9a-f]{32}$");
        assertThat(id.charAt(12)).isEqualTo('4');
    }

    @Test
    void generatesDistinctValues() {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < 1000; i++) {
            ids.add(generator.generate());
        }

        assertThat(ids).hasSize(1000);
    }
}
