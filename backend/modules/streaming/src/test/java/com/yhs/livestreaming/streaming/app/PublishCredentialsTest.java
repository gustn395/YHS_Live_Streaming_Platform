package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** ST-T003: 자격증명은 256비트 base64url(콜론 없음), 저장은 SHA-256 소문자 hex만(ST-D014·ST-D020 (1)). */
class PublishCredentialsTest {

    @Test
    void issuedValueIs256BitBase64UrlWithoutPaddingOrColon() {
        PublishCredentials.Issued issued = PublishCredentials.issue();

        assertThat(issued.value()).matches("[A-Za-z0-9_-]{43}").doesNotContain(":");
        assertThat(java.util.Base64.getUrlDecoder().decode(issued.value())).hasSize(32);
    }

    @Test
    void issuedHashIsSha256LowercaseHexOfValue() throws Exception {
        PublishCredentials.Issued issued = PublishCredentials.issue();

        String expected = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(issued.value().getBytes(StandardCharsets.US_ASCII)));
        assertThat(issued.hash()).isEqualTo(expected).matches("[0-9a-f]{64}");
        assertThat(PublishCredentials.hashOf(issued.value())).contains(expected);
    }

    @Test
    void issuedValuesDoNotRepeat() {
        Set<String> values = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            values.add(PublishCredentials.issue().value());
        }
        assertThat(values).hasSize(200);
    }

    @Test
    void toStringDoesNotExposeValue() {
        PublishCredentials.Issued issued = PublishCredentials.issue();

        assertThat(issued.toString()).doesNotContain(issued.value());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "abc", "user:pass", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA+", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA/",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA",
            "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA:"})
    void malformedPresentedValueIsNotHashed(String presented) {
        assertThat(PublishCredentials.hashOf(presented)).isEmpty();
    }
}
