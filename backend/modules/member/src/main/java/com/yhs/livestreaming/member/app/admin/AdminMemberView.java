package com.yhs.livestreaming.member.app.admin;

import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Instant;

/**
 * 관리자 응답에 쓰는 회원 정보(MB-D036 ⑤). 비밀번호 해시·OAuth sub·인증 토큰·세션 정보는 담지 않는다. GOOGLE 회원의
 * username은 null이다. 이메일이 들어 있으므로 로그에 남기지 않는다({@code toString}에서 이메일을 뺀다).
 */
public record AdminMemberView(long memberId, AccountType accountType, String username, String email,
                              boolean emailVerified, String nickname, MemberRole role, AccountStatus accountStatus,
                              Instant createdAt, Instant updatedAt) {

    public static AdminMemberView of(Member member) {
        return new AdminMemberView(member.getId(), member.getAccountType(), member.getUsername(), member.getEmail(),
                member.isEmailVerified(), member.getNickname(), member.getRole(), member.getAccountStatus(),
                member.getCreatedAt(), member.getUpdatedAt());
    }

    @Override
    public String toString() {
        return "AdminMemberView[memberId=" + memberId + ", accountType=" + accountType + ", role=" + role
                + ", accountStatus=" + accountStatus + "]";
    }
}
