package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import org.junit.jupiter.api.Test;

class MultipartDigestTest {

    /** 기대값은 다른 도구(sha256sum·md5sum)로 구했다. */
    @Test
    void hashesTheWholeAndEachPart() {
        MultipartDigest digest = new MultipartDigest();
        byte[] first = "hello XXXX".getBytes(StandardCharsets.US_ASCII);

        assertThat(Base64.getEncoder().encodeToString(digest.add(first, 6))).isEqualTo("+BSJN3e8wilf/wXwDlCNpg==");
        digest.add("world".getBytes(StandardCharsets.US_ASCII), 5);

        assertThat(digest.size()).isEqualTo(11);
        assertThat(digest.sha256()).isEqualTo("b94d27b9934d3e08a52e52d7da7dabfac484efe37a5380ee9088f7ace2efcde9");
        assertThat(digest.etag()).isEqualTo("e09e4fd6265b36115fe3db32df945d84-2");
    }
}
