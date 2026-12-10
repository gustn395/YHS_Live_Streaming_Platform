package com.yhs.livestreaming.streaming.app;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * 송출 자격증명 발급·해시(ST-D014·ST-D020 (1)). 원문은 256비트 난수의 base64url(패딩 없음, 43자, 콜론 없음)이고 저장·조회에는
 * SHA-256 소문자 hex만 쓴다. 제시된 값은 길이·문자 집합을 먼저 확인하고 맞을 때만 해시한다. 원문을 로그·예외 메시지에 넣지 않는다.
 */
final class PublishCredentials {

    private static final int VALUE_BYTES = 32;
    private static final Pattern VALUE = Pattern.compile("[A-Za-z0-9_-]{43}");
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();

    private PublishCredentials() {
    }

    static Issued issue() {
        byte[] bytes = new byte[VALUE_BYTES];
        RANDOM.nextBytes(bytes);
        String value = ENCODER.encodeToString(bytes);
        return new Issued(value, sha256(value));
    }

    /** 형식(base64url 43자)에 맞으면 해시, 아니면 비어 있다. */
    static Optional<String> hashOf(String presented) {
        if (presented == null || !VALUE.matcher(presented).matches()) {
            return Optional.empty();
        }
        return Optional.of(sha256(presented));
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256을 쓸 수 없다", ex);
        }
    }

    /** 발급한 원문과 해시. 원문은 송출 준비 응답 본문에만 둔다. */
    record Issued(String value, String hash) {

        @Override
        public String toString() {
            return "Issued[value=***, hash=" + hash + "]";
        }
    }
}
