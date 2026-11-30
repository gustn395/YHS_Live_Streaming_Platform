package com.yhs.livestreaming.member.domain;

/**
 * 계정 상태(MB-D003, MB-D045). PENDING: 가입 직후 첫 OTP 전, ACTIVE: 사용 가능, DISABLED: 사용 중지,
 * WITHDRAWN: 탈퇴(개인정보 익명화, 되돌릴 수 없음).
 */
public enum AccountStatus {
    PENDING,
    ACTIVE,
    DISABLED,
    WITHDRAWN
}
