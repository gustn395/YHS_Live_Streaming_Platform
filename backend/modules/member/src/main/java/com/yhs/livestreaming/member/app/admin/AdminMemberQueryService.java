package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import java.util.Locale;

/**
 * 관리자 회원 조회(MB-D036 ③⑤). 목록 입력을 검증·정규화한다: page 0 이상(page×size가 int 범위 안), size 1~100(기본 20),
 * username·email은 MB-D008 정규화(앞뒤 공백 제거·소문자)만 한 뒤 2자 이상(username 최대 20자, email 최대 255자). 빈 검색어는
 * 조건이 아니다. 범위를 벗어나면 400 {@code COMMON_INVALID_INPUT}이다. 회원가입의 형식 검증은 검색어에 강제하지 않는다. 검색어는
 * 로그·예외 메시지에 넣지 않는다.
 */
public class AdminMemberQueryService {

    static final int DEFAULT_SIZE = 20;
    static final int MAX_SIZE = 100;
    static final int MIN_TERM = 2;
    static final int MAX_USERNAME_TERM = 20;
    static final int MAX_EMAIL_TERM = 255;

    private final AdminMemberQueryRepository members;

    public AdminMemberQueryService(AdminMemberQueryRepository members) {
        this.members = members;
    }

    public AdminMemberView get(long memberId) {
        return members.findById(memberId).map(AdminMemberView::of).orElseThrow(() -> new BusinessException(
                MemberErrorCode.MEMBER_NOT_FOUND, MemberErrorCode.MEMBER_NOT_FOUND.detail()));
    }

    public AdminMemberPage search(AdminMemberSearch search) {
        int page = search.page() == null ? 0 : search.page();
        int size = search.size() == null ? DEFAULT_SIZE : search.size();
        if (page < 0 || size < 1 || size > MAX_SIZE || (long) page * size > Integer.MAX_VALUE) {
            throw invalid("페이지 번호는 0 이상, 크기는 1~" + MAX_SIZE + "여야 합니다.");
        }
        AdminMemberCriteria criteria = new AdminMemberCriteria(page, size, search.status(), search.role(),
                search.accountType(), term(search.username(), MAX_USERNAME_TERM),
                term(search.email(), MAX_EMAIL_TERM));
        AdminMemberQueryRepository.Result result = members.search(criteria);
        int totalPages = (int) ((result.totalElements() + size - 1) / size);
        return new AdminMemberPage(result.members().stream().map(AdminMemberView::of).toList(), page, size,
                result.totalElements(), totalPages);
    }

    private static String term(String raw, int max) {
        if (raw == null) {
            return null;
        }
        String normalized = raw.strip().toLowerCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return null;
        }
        if (normalized.length() < MIN_TERM || normalized.length() > max) {
            throw invalid("검색어는 " + MIN_TERM + "자 이상 " + max + "자 이하여야 합니다.");
        }
        return normalized;
    }

    private static BusinessException invalid(String detail) {
        return new BusinessException(CommonErrorCode.INVALID_INPUT, detail);
    }
}
