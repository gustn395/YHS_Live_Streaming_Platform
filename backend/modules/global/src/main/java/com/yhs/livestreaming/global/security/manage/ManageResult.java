package com.yhs.livestreaming.global.security.manage;

import java.util.Arrays;
import java.util.Optional;

/**
 * 관리 화면 PRG 결과 코드의 허용 목록(BC-D035). 리다이렉트 주소에는 {@link #code()}만 넣고, 화면 문구는 서버가 코드로
 * 고른다. 목록에 없는 코드는 무시한다. 화면이 새 결과를 쓰게 되면 그 화면 작업에서 값을 더한다.
 */
public enum ManageResult {

    SAVED("saved", "저장했습니다."),
    /** 방송 등록 성공(BC-D039). */
    CREATED("created", "방송을 등록했습니다."),
    /** 방송 수정 성공(BC-D042). */
    UPDATED("updated", "방송을 수정했습니다."),
    /** 방송 삭제 성공(BC-D043). */
    DELETED("deleted", "방송을 삭제했습니다.");

    private final String code;
    private final String message;

    ManageResult(String code, String message) {
        this.code = code;
        this.message = message;
    }

    public String code() {
        return code;
    }

    public String message() {
        return message;
    }

    /** JSP EL에서 읽는 이름. */
    public String getCode() {
        return code;
    }

    /** JSP EL에서 읽는 이름. */
    public String getMessage() {
        return message;
    }

    public static Optional<ManageResult> fromCode(String code) {
        return Arrays.stream(values()).filter(result -> result.code.equals(code)).findFirst();
    }
}
