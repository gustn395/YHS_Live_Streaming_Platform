package com.yhs.livestreaming.global.paging;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** GL-T025: 페이지 인자 검증(RF-02 F02). 기본값·한도는 쓰는 모듈이 넘기고, 검증 규칙과 오류는 한 곳에 있다. */
class PageArgsTest {

    private static final String DETAIL =
            "페이지 번호는 0 이상, 크기는 1~100이고 번호×크기는 2147483647 이하여야 합니다.";

    @Test
    void missingValuesUseZeroAndTheModuleDefaultSize() {
        PageArgs args = PageArgs.of(null, null, 20, 100);

        assertThat(args.page()).isZero();
        assertThat(args.size()).isEqualTo(20);
    }

    @ParameterizedTest
    @CsvSource({"0,1", "0,100", "21474836,100", "2147483647,1"})
    void boundaryValuesInsideTheLimitsAreAccepted(int page, int size) {
        PageArgs args = PageArgs.of(page, size, 20, 100);

        assertThat(args.page()).isEqualTo(page);
        assertThat(args.size()).isEqualTo(size);
    }

    @ParameterizedTest
    @CsvSource({"-1,20", "0,0", "0,101", "21474837,100", "2147483647,2"})
    void valuesOutsideTheLimitsAreRejectedAsInvalidInput(int page, int size) {
        assertThatThrownBy(() -> PageArgs.of(page, size, 20, 100))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(CommonErrorCode.INVALID_INPUT);
                    assertThat(e.getMessage()).isEqualTo(DETAIL);
                });
    }
}
