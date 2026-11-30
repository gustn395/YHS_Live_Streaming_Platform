package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.credential.PasswordResetTokenStore.IssueResult;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.ReservedEmails;
import java.time.Clock;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 비밀번호 재설정(MB-W17, MB-D034, MB-D035 ①).
 * <ul>
 *     <li>요청: 입력 계층은 IP 제한 뒤 {@link #submit}만 부르고 항상 202다. 회원 조회·회원 단위 제한·토큰 저장·메일 발송은
 *     실행기에서 {@link #request}가 하고, 어떤 실패도 응답을 바꾸지 않는다(WARN만, 이메일·토큰 없음).</li>
 *     <li>확정: 토큰 형식·조회 → 회원 재확인(ACTIVE LOCAL이 아니면 토큰을 지우고 토큰 무효) → 새 비밀번호 정책·HIBP(실패해도 토큰
 *     유지) → 회원 행 잠금 트랜잭션에서 조건부 UPDATE와 자격 Lua(토큰 소비 + 모든 세션 폐기). 커밋 뒤 로그인 실패 카운터를
 *     지운다.</li>
 * </ul>
 */
public class PasswordResetService {

    private static final Logger log = LoggerFactory.getLogger(PasswordResetService.class);

    private final MemberRepository members;
    private final PasswordHasher hasher;
    private final NewPasswordCheck newPasswords;
    private final CredentialChangeStore credentials;
    private final PasswordResetTokenStore tokens;
    private final PasswordResetMailSender mail;
    private final PasswordResetDispatcher dispatcher;
    private final LoginAttemptLimiter loginAttempts;
    private final MemberPasswordResetProperties properties;
    private final Supplier<String> newToken;
    private final Clock clock;

    public PasswordResetService(MemberRepository members, PasswordHasher hasher, NewPasswordCheck newPasswords,
                                CredentialChangeStore credentials, PasswordResetTokenStore tokens,
                                PasswordResetMailSender mail, PasswordResetDispatcher dispatcher,
                                LoginAttemptLimiter loginAttempts, MemberPasswordResetProperties properties,
                                Supplier<String> newToken, Clock clock) {
        this.members = members;
        this.hasher = hasher;
        this.newPasswords = newPasswords;
        this.credentials = credentials;
        this.tokens = tokens;
        this.mail = mail;
        this.dispatcher = dispatcher;
        this.loginAttempts = loginAttempts;
        this.properties = properties;
        this.newToken = newToken;
        this.clock = clock;
    }

    /** 요청 스레드에서 부른다. 작업을 넘기지 못해도 던지지 않는다(응답은 같은 202). */
    public void submit(String email) {
        try {
            dispatcher.dispatch(() -> request(email));
        } catch (RuntimeException ex) {
            log.warn("비밀번호 재설정 요청 작업을 넘기지 못했다(응답은 그대로 202): cause={}", ex.getClass().getSimpleName());
        }
    }

    /** 실행기에서 부른다. 어떤 실패도 던지지 않는다. */
    public void request(String rawEmail) {
        try {
            String email = rawEmail == null ? "" : rawEmail.strip().toLowerCase(Locale.ROOT);
            if (ReservedEmails.isReserved(email)) {
                return; // 예약 도메인(.invalid)은 보내지 않는다. 기존 행이 있어도 바꾸지 않는다(MB-D045 ⑦)
            }
            Optional<Member> found = members.findLocalByEmail(email)
                    .filter(member -> member.getAccountStatus() == AccountStatus.ACTIVE)
                    .filter(member -> member.getPasswordHash() != null);
            if (found.isEmpty()) {
                return;
            }
            Member member = found.get();
            String token = newToken.get();
            if (tokens.issue(member.getId(), RandomTokens.sha256Hex(token)) != IssueResult.ISSUED) {
                log.warn("비밀번호 재설정 메일을 회원 단위 제한으로 보내지 않았다(응답은 그대로 202)");
                return;
            }
            mail.send(member.getEmail(), properties.linkFor(token));
        } catch (RuntimeException ex) {
            // 이메일·토큰·예외 메시지는 남기지 않는다(MB-D034)
            log.warn("비밀번호 재설정 메일 처리에 실패했다(응답은 그대로 202): cause={}", ex.getClass().getSimpleName());
        }
    }

    public void confirm(String token, String newPassword) {
        if (!RandomTokens.isWellFormed(token)) {
            throw invalidToken();
        }
        String tokenHash = RandomTokens.sha256Hex(token);
        long memberId = tokens.findMember(tokenHash).orElseThrow(PasswordResetService::invalidToken);
        Member member = members.findById(memberId).orElse(null);
        if (!resettable(member)) {
            tokens.discard(tokenHash);
            throw invalidToken();
        }
        newPasswords.verify(newPassword, member.getUsername());
        String expectedHash = member.getPasswordHash();
        String newHash = hasher.hash(newPassword);

        members.withLockedMember(memberId, locked -> {
            if (locked.isEmpty() || !resettable(locked.get()) || !expectedHash.equals(locked.get().getPasswordHash())
                    || members.updatePasswordHash(memberId, expectedHash, newHash, clock.instant()) != 1) {
                throw invalidToken();
            }
            if (credentials.applyReset(memberId, tokenHash) != CredentialChangeStore.Result.APPLIED) {
                throw invalidToken();
            }
            return null;
        });
        try {
            loginAttempts.clear(member.getUsername());
        } catch (RuntimeException ex) {
            // 비밀번호는 이미 바뀌었다. 남은 카운터·차단은 TTL로 사라진다
            log.warn("재설정 뒤 로그인 실패 카운터를 지우지 못했다: cause={}", ex.getClass().getSimpleName());
        }
    }

    private static boolean resettable(Member member) {
        return member != null && member.getAccountType() == AccountType.LOCAL
                && member.getAccountStatus() == AccountStatus.ACTIVE && member.getPasswordHash() != null;
    }

    private static BusinessException invalidToken() {
        MemberErrorCode code = MemberErrorCode.PASSWORD_RESET_TOKEN_INVALID;
        return new BusinessException(code, code.detail());
    }
}
