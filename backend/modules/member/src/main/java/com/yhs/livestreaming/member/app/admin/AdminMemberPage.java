package com.yhs.livestreaming.member.app.admin;

import java.util.List;

/** 관리자 회원 목록 한 페이지(MB-D036 ③). */
public record AdminMemberPage(List<AdminMemberView> items, int page, int size, long totalElements, int totalPages) {
}
