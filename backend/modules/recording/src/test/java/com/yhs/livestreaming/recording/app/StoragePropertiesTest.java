package com.yhs.livestreaming.recording.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class StoragePropertiesTest {

    @Test
    void namesWhatIsMissingWithoutFailing() {
        StorageProperties empty = new StorageProperties("", "", " ", null, null);
        assertThat(empty.isEmpty()).isTrue();
        assertThat(empty.problems()).containsExactly("endpoint", "bucket", "access-key", "secret-key");

        StorageProperties partial = new StorageProperties("https://s3.example.com", "replays", "a", "", null);
        assertThat(partial.isEmpty()).isFalse();
        assertThat(partial.problems()).containsExactly("secret-key");
    }

    @ParameterizedTest
    @CsvSource({"https://s3.example.com, true", "http://127.0.0.1:8333, true", "s3.example.com, false",
            "ftp://s3.example.com, false", "https://user:pw@s3.example.com, false", "'http://a b', false"})
    void acceptsOnlyPlainHttpAddresses(String endpoint, boolean valid) {
        assertThat(new StorageProperties(endpoint, "replays", "a", "b", null).problems().isEmpty())
                .isEqualTo(valid);
    }

    @Test
    void hidesTheKeys() {
        assertThat(new StorageProperties("https://s3.example.com", "replays", "KEYVALUE", "SECRETVALUE", null)
                .toString()).doesNotContain("KEYVALUE").doesNotContain("SECRETVALUE");
    }

    @Test
    void limitsAtTenDecimalGigabytesByDefault() {
        assertThat(new StorageProperties(null, null, null, null, null).admissionThresholdBytes())
                .isEqualTo(10_000_000_000L);
        assertThatThrownBy(() -> new StorageProperties(null, null, null, null, 0L))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
