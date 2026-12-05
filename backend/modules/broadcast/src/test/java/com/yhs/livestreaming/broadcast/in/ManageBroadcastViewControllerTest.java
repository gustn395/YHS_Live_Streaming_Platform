package com.yhs.livestreaming.broadcast.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.app.BroadcastErrorCode;
import com.yhs.livestreaming.global.error.BusinessException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * BC-T051(BC-D042 (6)): 관리 화면 경로 방송 ID의 경계. 정상 범위는 1~{@code Long.MAX_VALUE}이고 나머지는 404 업무 예외다.
 * {@link Long#parseLong}은 유니코드 숫자(예: 전각 "１")도 숫자로 읽는다. 같은 방송 ID를 다르게 쓴 것일 뿐이고 존재·소유권 판정은
 * 그대로라 따로 막지 않는다.
 */
class ManageBroadcastViewControllerTest {

    @ParameterizedTest
    @ValueSource(strings = {"1", "42", "9223372036854775807"})
    void validIdsAreParsed(String raw) {
        assertThat(ManageBroadcastViewController.parseId(raw)).isEqualTo(Long.parseLong(raw));
    }

    /** S6-Q2=a: 부호·앞자리 0은 같은 ID로 읽는다(존재·소유권 판정은 그대로). */
    @ParameterizedTest
    @CsvSource({"+5, 5", "007, 7"})
    void signedOrZeroPaddedIdsAreReadAsSameId(String raw, long expected) {
        assertThat(ManageBroadcastViewController.parseId(raw)).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "-9223372036854775808", "9223372036854775808", "1.5", "1e3", "abc", "", " 1",
            "0x10"})
    void invalidIdsAreNotFound(String raw) {
        assertThatThrownBy(() -> ManageBroadcastViewController.parseId(raw))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(BroadcastErrorCode.BROADCAST_NOT_FOUND));
    }
}
