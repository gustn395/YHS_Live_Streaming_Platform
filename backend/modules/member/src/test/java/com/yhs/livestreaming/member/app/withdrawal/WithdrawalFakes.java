package com.yhs.livestreaming.member.app.withdrawal;

import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.credential.PasswordChangeAttemptLimiter;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.session.RefreshRotation;
import com.yhs.livestreaming.member.app.session.RefreshTokenRecord;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import com.yhs.livestreaming.member.domain.MemberRole;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import org.springframework.test.util.ReflectionTestUtils;

/** 탈퇴 서비스 테스트 대역. */
final class WithdrawalFakes {

    private WithdrawalFakes() {
    }

    static Member local(long id, String passwordHash, AccountStatus status, MemberRole role) {
        Member member = Member.registerLocal("tester" + id, passwordHash, "tester" + id + "@example.com", "닉네임");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "accountStatus", status);
        ReflectionTestUtils.setField(member, "role", role);
        return member;
    }

    static Member google(long id, AccountStatus status) {
        Member member = Member.registerGoogle("g" + id + "@example.com", "구글");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "accountStatus", status);
        return member;
    }

    static final class Members implements MemberRepository {
        final Map<Long, Member> byId = new HashMap<>();

        void add(Member member) {
            byId.put(member.getId(), member);
        }

        AccountStatus status(long id) {
            return byId.get(id).getAccountStatus();
        }

        void setStatus(long id, AccountStatus status) {
            ReflectionTestUtils.setField(byId.get(id), "accountStatus", status);
        }

        void setPasswordHash(long id, String hash) {
            ReflectionTestUtils.setField(byId.get(id), "passwordHash", hash);
        }

        @Override
        public Optional<Member> findById(long id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public boolean isUsernameTaken(String username, Instant expiredAtOrBefore) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isLocalEmailTaken(String email, Instant expiredAtOrBefore) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Member saveReclaimingExpired(Member member, Instant expiredAtOrBefore) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Member save(Member member) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Member> findByUsername(String username) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Member> findLocalByEmail(String email) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T withLockedMember(long id, Function<Optional<Member>, T> work) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updatePasswordHash(long id, String expectedHash, String newHash, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int activatePending(long id, Instant createdAfter, Instant now) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<Member> findAllByIds(Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updateNicknameOfActive(long id, String nickname, Instant now) {
            throw new UnsupportedOperationException();
        }
    }

    /** 이 요청의 세션 폐기만 기록한다. */
    static final class Sessions implements LoginSessionStore {
        final List<String> revoked = new ArrayList<>();

        @Override
        public RevokeResult revoke(String sessionId, long memberId) {
            revoked.add(sessionId + ":" + memberId);
            return RevokeResult.REVOKED;
        }

        @Override
        public CreateResult create(NewLoginSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<RefreshTokenRecord> findRefresh(String refreshTokenHash) {
            throw new UnsupportedOperationException();
        }

        @Override
        public RotateResult rotate(RefreshRotation rotation) {
            throw new UnsupportedOperationException();
        }
    }

    /** 잠금 트랜잭션 대역: 순서를 기록하고, 예외가 나면 바꾼 상태를 되돌린다(롤백). */
    static final class Withdrawals implements WithdrawalRepository {
        final List<String> log = new ArrayList<>();
        final Members members;
        Runnable onLock;
        RuntimeException lockFailure;
        RuntimeException commitFailure;
        boolean inLock;
        boolean rolledBack;

        Withdrawals(Members members) {
            this.members = members;
        }

        @Override
        public <T> T withWithdrawalLock(long memberId, Duration lockTimeout, Function<Optional<Member>, T> work) {
            if (lockFailure != null) {
                throw lockFailure;
            }
            if (onLock != null) {
                onLock.run();
            }
            log.add("lock:" + memberId);
            Member member = members.byId.get(memberId);
            AccountStatus before = member == null ? null : member.getAccountStatus();
            inLock = true;
            try {
                T result = work.apply(Optional.ofNullable(member));
                if (commitFailure != null) {
                    throw commitFailure;
                }
                return result;
            } catch (RuntimeException ex) {
                if (member != null) {
                    ReflectionTestUtils.setField(member, "accountStatus", before);
                }
                rolledBack = true;
                throw ex;
            } finally {
                inLock = false;
            }
        }

        @Override
        public long countActiveAdminsExcept(long excludedId) {
            return members.byId.values().stream()
                    .filter(m -> m.getId() != excludedId && m.getRole() == MemberRole.ADMIN
                            && m.getAccountStatus() == AccountStatus.ACTIVE)
                    .count();
        }

        @Override
        public int anonymize(long memberId, Instant now) {
            log.add("anonymize:" + memberId);
            Member member = members.byId.get(memberId);
            if (member == null || member.getAccountStatus() != AccountStatus.ACTIVE) {
                return 0;
            }
            ReflectionTestUtils.setField(member, "accountStatus", AccountStatus.WITHDRAWN);
            return 1;
        }

        @Override
        public int deleteLinks(long memberId) {
            log.add("deleteLinks:" + memberId);
            return members.byId.get(memberId).getAccountType() == AccountType.GOOGLE ? 1 : 0;
        }
    }

    static final class Revoker implements MemberAuthStateRevoker {
        final Withdrawals withdrawals;
        RuntimeException failure;

        Revoker(Withdrawals withdrawals) {
            this.withdrawals = withdrawals;
        }

        @Override
        public void revoke(long memberId, Scope scope) {
            withdrawals.log.add("revoke:" + memberId + ":" + scope + (withdrawals.inLock ? "@locked" : "@unlocked"));
            if (failure != null) {
                throw failure;
            }
        }
    }

    /** 메모리 탈퇴 OTP 저장소: HMAC 일치로 판정한다. {@code nextVerify}로 결과를 강제할 수 있다. */
    static final class Otps implements WithdrawalOtpStore {
        NewWithdrawalOtp lastIssued;
        boolean confirmed;
        final List<String> cancelled = new ArrayList<>();
        Duration limitedFor;
        VerifyStatus nextVerify;

        @Override
        public IssueResult issue(NewWithdrawalOtp otp, Instant now) {
            if (limitedFor != null) {
                return new IssueResult(false, limitedFor);
            }
            lastIssued = otp;
            confirmed = false;
            return new IssueResult(true, Duration.ZERO);
        }

        @Override
        public Optional<String> currentIssueId(long memberId) {
            return Optional.ofNullable(lastIssued).filter(o -> o.memberId() == memberId).map(NewWithdrawalOtp::issueId);
        }

        @Override
        public void confirmDelivered(long memberId, String issueId) {
            confirmed = true;
        }

        @Override
        public void cancel(long memberId, String issueId) {
            cancelled.add(issueId);
        }

        @Override
        public VerifyResult verify(long memberId, String issueId, String sid, String inputHmac, Instant now) {
            if (nextVerify != null) {
                return new VerifyResult(nextVerify, Duration.ofMinutes(1));
            }
            if (lastIssued == null || !confirmed || !lastIssued.issueId().equals(issueId)
                    || !lastIssued.sid().equals(sid)) {
                return new VerifyResult(VerifyStatus.INVALID, Duration.ZERO);
            }
            return lastIssued.otpHmac().equals(inputHmac) ? new VerifyResult(VerifyStatus.MATCH, Duration.ZERO)
                    : new VerifyResult(VerifyStatus.MISMATCH, Duration.ZERO);
        }
    }

    static final class Mail implements WithdrawalOtpMailSender {
        record Sent(String email, String code, Instant expiresAt) {
        }

        final List<Sent> sent = new ArrayList<>();
        RuntimeException failure;

        @Override
        public void send(String email, String code, Instant expiresAt) {
            if (failure != null) {
                throw failure;
            }
            sent.add(new Sent(email, code, expiresAt));
        }
    }

    /** "pw:<원문>" 형식 해시. */
    static final class Hasher implements PasswordHasher {
        @Override
        public String hash(String rawPassword) {
            return "pw:" + rawPassword;
        }

        @Override
        public boolean matches(String rawPassword, String storedHash) {
            return storedHash != null && storedHash.equals("pw:" + rawPassword);
        }

        @Override
        public boolean needsRehash(String storedHash) {
            return false;
        }
    }

    static final class Attempts implements PasswordChangeAttemptLimiter {
        int failures;
        Duration blocked;

        @Override
        public Optional<Duration> blockedFor(long memberId) {
            return Optional.ofNullable(blocked);
        }

        @Override
        public FailureOutcome recordFailure(long memberId) {
            failures++;
            return failures >= 10 ? new FailureOutcome(true, Duration.ofMinutes(15))
                    : new FailureOutcome(false, Duration.ZERO);
        }

        @Override
        public void recordSuccess(long memberId) {
            failures = 0;
        }
    }
}
