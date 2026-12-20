package com.yhs.livestreaming.global.error;

import java.util.List;
import java.util.Map;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/**
 * 오류 응답(G-D003: ProblemDetail + {@code code} + 입력 오류의 {@code errors[]})을 만드는 공개 팩토리(RF-02 F04). 모듈의 지역
 * {@code @ExceptionHandler}와 global 처리기가 같은 형식을 쓰도록 한 곳에서 만든다. 상태·detail·{@code code} 밖의 필드는 더하지
 * 않는다. 오류 코드의 의미와 어떤 예외를 어떤 코드로 바꿀지는 쓰는 모듈이 정한다. detail에는 민감 정보를 넣지 않는다.
 */
public final class ProblemResponses {

    static final String CODE = "code";
    static final String ERRORS = "errors";
    static final String INVALID_INPUT_DETAIL = "요청 값이 올바르지 않습니다.";

    private ProblemResponses() {
    }

    /** {@code errorCode}의 상태와 코드, 주어진 detail로 응답을 만든다. */
    public static ResponseEntity<ProblemDetail> of(ErrorCode errorCode, String detail) {
        return ResponseEntity.status(errorCode.status()).body(body(errorCode, detail));
    }

    /**
     * 400 {@code COMMON_INVALID_INPUT}과 필드 오류 목록. 항목은 {@code field}·{@code message} 두 키를 가진다. 입력 원문은 넣지 않는다.
     */
    public static ResponseEntity<ProblemDetail> invalidInput(List<Map<String, String>> errors) {
        ResponseEntity<ProblemDetail> response = of(CommonErrorCode.INVALID_INPUT, INVALID_INPUT_DETAIL);
        response.getBody().setProperty(ERRORS, errors);
        return response;
    }

    static ProblemDetail body(ErrorCode errorCode, String detail) {
        ProblemDetail body = ProblemDetail.forStatusAndDetail(errorCode.status(), detail);
        body.setProperty(CODE, errorCode.code());
        return body;
    }
}
