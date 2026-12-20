package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * ST-T061: 연결 ID 정규화(RF-02 F14). 세 서비스에 따로 있던 판정을 하나로 합쳤다. 허용·거부 조건과 정규화 결과는 합치기 전과 같다:
 * 8-4-4-4-12 hex 표기만 받고(대소문자 무관), 소문자 표기로 돌려준다. {@code UUID.fromString}이 받는 짧은 구획·긴 구획은 거부한다.
 */
class ConnectionIdsTest {

    private static final String LOWER = "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b";

    @Test
    void canonicalLowercaseIsAccepted() {
        assertThat(ConnectionIds.canonical(LOWER)).contains(UUID.fromString(LOWER));
        assertThat(ConnectionIds.canonical(LOWER).orElseThrow().toString()).isEqualTo(LOWER);
    }

    @Test
    void uppercaseIsAcceptedAndNormalizedToLowercase() {
        assertThat(ConnectionIds.canonical(LOWER.toUpperCase()).orElseThrow().toString()).isEqualTo(LOWER);
        assertThat(ConnectionIds.canonical("6B1F2A3C-4d5e-4F60-8a7b-9C0D1E2F3A4B").orElseThrow().toString())
                .isEqualTo(LOWER);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "not-a-uuid", "abc", "1-1-1-1-1", "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4",
            "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b0", "{6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b}",
            "6b1f2a3c4d5e4f608a7b9c0d1e2f3a4b", " 6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b",
            "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b ", "06b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b",
            "6b1f2a3c-04d5e-4f60-8a7b-9c0d1e2f3a4b", "6b1f2a3g-4d5e-4f60-8a7b-9c0d1e2f3a4b"})
    void nonCanonicalIsRejected(String value) {
        assertThat(ConnectionIds.canonical(value)).isEmpty();
    }
}
