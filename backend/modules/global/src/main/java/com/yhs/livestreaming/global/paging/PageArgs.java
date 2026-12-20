package com.yhs.livestreaming.global.paging;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;

/**
 * 목록 API의 페이지 인자(RF-02 F02, RF-D005). 기술적 인자 검증만 맡고, 기본 크기와 최대 크기는 쓰는 모듈의 결정을 따라 넘겨받는다.
 * 없으면 0과 기본 크기, page ≥ 0, size 1~최대, page×size ≤ {@link Integer#MAX_VALUE}이고 벗어나면 400
 * {@code COMMON_INVALID_INPUT}이다.
 */
public record PageArgs(int page, int size) {

    public static PageArgs of(Integer page, Integer size, int defaultSize, int maxSize) {
        int pageNumber = page == null ? 0 : page;
        int pageSize = size == null ? defaultSize : size;
        // int로 곱하면 오버플로한 값이 한도 안으로 보일 수 있어 long으로 바꾼 뒤 곱한다
        if (pageNumber < 0 || pageSize < 1 || pageSize > maxSize
                || (long) pageNumber * pageSize > Integer.MAX_VALUE) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "페이지 번호는 0 이상, 크기는 1~" + maxSize + "이고 번호×크기는 " + Integer.MAX_VALUE + " 이하여야 합니다.");
        }
        return new PageArgs(pageNumber, pageSize);
    }
}
