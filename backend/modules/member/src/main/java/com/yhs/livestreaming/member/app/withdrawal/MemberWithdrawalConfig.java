package com.yhs.livestreaming.member.app.withdrawal;

import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.admin.MemberAdminProperties;
import com.yhs.livestreaming.member.app.credential.PasswordChangeAttemptLimiter;
import com.yhs.livestreaming.member.app.otp.OtpCodes;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 회원 탈퇴 구성(MB-D045, MB-D046). 잠금 대기 상한은 관리자 변경과 같은 설정값({@code member.admin.lock-timeout}, MB-D037)이다.
 */
@Configuration(proxyBeanMethods = false)
public class MemberWithdrawalConfig {

    @Bean
    WithdrawalService withdrawalService(MemberRepository members, LoginSessionStore sessions,
                                        WithdrawalRepository withdrawals, WithdrawalOtpStore otps, OtpCodes codes,
                                        WithdrawalOtpMailSender mail, PasswordHasher hasher,
                                        PasswordChangeAttemptLimiter attempts, MemberAuthStateRevoker revoker,
                                        MemberAdminProperties adminProperties, Clock clock) {
        return new WithdrawalService(members, sessions, withdrawals, otps, codes, mail, hasher, attempts, revoker,
                adminProperties.lockTimeout(), clock);
    }
}
