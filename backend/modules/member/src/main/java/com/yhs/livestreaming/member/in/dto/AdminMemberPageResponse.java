package com.yhs.livestreaming.member.in.dto;

import com.yhs.livestreaming.member.app.admin.AdminMemberPage;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;

/** 관리자 회원 목록 한 페이지(MB-D036 ③). memberId 내림차순. */
@Schema(description = "관리자 회원 목록 한 페이지(memberId 내림차순)")
public record AdminMemberPageResponse(
        @Schema(description = "이 페이지의 회원") List<AdminMemberResponse> items,
        @Schema(description = "페이지 번호(0부터)", example = "0") int page,
        @Schema(description = "페이지 크기(1~100)", example = "20") int size,
        @Schema(description = "조건에 맞는 전체 회원 수", example = "41") long totalElements,
        @Schema(description = "전체 페이지 수", example = "3") int totalPages) {

    public static AdminMemberPageResponse from(AdminMemberPage page) {
        return new AdminMemberPageResponse(page.items().stream().map(AdminMemberResponse::from).toList(), page.page(),
                page.size(), page.totalElements(), page.totalPages());
    }
}
