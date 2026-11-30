package com.yhs.livestreaming.member.domain;

import java.util.Locale;

/**
 * 예약 이메일 도메인(MB-D045 ⑦). {@code .invalid} 최상위 도메인(RFC 6761)은 실제로 존재할 수 없어 탈퇴 익명화 주소
 * ({@code withdrawn-<memberId>@withdrawn.invalid})에 쓰고, 사용자 입력으로는 받지 않는다.
 */
public final class ReservedEmails {

    /** 가입 요청 DTO의 {@code @Pattern}에 쓰는 같은 규칙(정규화 뒤 소문자 값에 적용). */
    public static final String NOT_RESERVED_REGEXP = "^(?!.*@(?:[^@]*\\.)?invalid$).*$";
    public static final String MESSAGE = "사용할 수 없는 이메일 주소입니다.";

    private ReservedEmails() {
    }

    /** 도메인 부분이 {@code invalid}이거나 {@code .invalid}로 끝나면 참이다(대소문자·앞뒤 공백 무시). */
    public static boolean isReserved(String email) {
        if (email == null) {
            return false;
        }
        String normalized = email.strip().toLowerCase(Locale.ROOT);
        int at = normalized.lastIndexOf('@');
        String domain = at < 0 ? normalized : normalized.substring(at + 1);
        return domain.equals("invalid") || domain.endsWith(".invalid");
    }
}
