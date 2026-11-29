package com.yhs.livestreaming.member.domain;

/** 회원 역할. 가입 기본값은 USER다(명세 M-01). ADMIN은 회원 조회·정지·역할 변경을 한다(MB-D036). */
public enum MemberRole {
    USER,
    ADMIN
}
