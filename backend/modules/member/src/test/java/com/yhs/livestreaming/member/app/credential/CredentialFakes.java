package com.yhs.livestreaming.member.app.credential;

import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter.FailureOutcome;
import com.yhs.livestreaming.member.app.password.BreachedPasswordChecker;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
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

/** 비밀번호 변경·재설정 서비스 단위 테스트 대역(외부 인프라 없음, G-D009). */
final class CredentialFakes {

    private CredentialFakes() {
    }

    static Member local(long id, String username, String passwordHash, AccountStatus status) {
        Member member = Member.registerLocal(username, passwordHash, username + "@example.com", "닉네임");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "accountStatus", status);
        ReflectionTestUtils.setField(member, "createdAt", Instant.parse("2026-11-01T00:00:00Z"));
        return member;
    }

    static Member google(long id) {
        Member member = Member.registerGoogle("g" + id + "@example.com", "구글");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "accountStatus", AccountStatus.ACTIVE);
        return member;
    }

    /** 잠금 안에서 실행된 일과 해시 변경을 기록한다. {@code onLock}으로 잠금 직전 경합을 흉내 낸다. */
    static final class Members implements MemberRepository {
        final Map<Long, Member> byId = new HashMap<>();
        final List<String> updates = new ArrayList<>();
        Runnable onLock;
        boolean locked;
        int forcedUpdateRows = -1;

        void add(Member member) {
            byId.put(member.getId(), member);
        }

        @Override
        public Optional<Member> findById(long id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public <T> T withLockedMember(long id, Function<Optional<Member>, T> work) {
            if (onLock != null) {
                onLock.run();
            }
            locked = true;
            try {
                return work.apply(findById(id));
            } finally {
                locked = false;
            }
        }

        @Override
        public int updatePasswordHash(long id, String expectedHash, String newHash, Instant now) {
            if (forcedUpdateRows >= 0) {
                return forcedUpdateRows;
            }
            Member member = byId.get(id);
            if (member == null || !expectedHash.equals(member.getPasswordHash())) {
                return 0;
            }
            ReflectionTestUtils.setField(member, "passwordHash", newHash);
            updates.add(newHash + (locked ? "@locked" : "@unlocked"));
            return 1;
        }

        @Override
        public Optional<Member> findLocalByEmail(String email) {
            return byId.values().stream()
                    .filter(m -> m.getAccountType() == com.yhs.livestreaming.member.domain.AccountType.LOCAL
                            && email.equals(m.getEmail()))
                    .findFirst();
        }

        @Override
        public Optional<Member> findByUsername(String username) {
            return byId.values().stream().filter(m -> username.equals(m.getUsername())).findFirst();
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

    /** "pw:<원문>" 형식 해시. */
    static final class Hasher implements PasswordHasher {
        final List<String> matched = new ArrayList<>();

        @Override
        public String hash(String rawPassword) {
            return "pw:" + rawPassword;
        }

        @Override
        public boolean matches(String rawPassword, String storedHash) {
            matched.add(storedHash);
            return storedHash.equals("pw:" + rawPassword);
        }

        @Override
        public boolean needsRehash(String storedHash) {
            return false;
        }
    }

    static final class Breached implements BreachedPasswordChecker {
        Result result = Result.NOT_BREACHED;
        final List<String> checked = new ArrayList<>();

        @Override
        public Result check(String rawPassword) {
            checked.add(rawPassword);
            return result;
        }
    }

    static final class Attempts implements PasswordChangeAttemptLimiter {
        final Map<Long, Integer> failures = new HashMap<>();
        final List<Long> successes = new ArrayList<>();
        Duration blocked;

        @Override
        public Optional<Duration> blockedFor(long memberId) {
            return Optional.ofNullable(blocked);
        }

        @Override
        public FailureOutcome recordFailure(long memberId) {
            int count = failures.merge(memberId, 1, Integer::sum);
            return count >= 10 ? new FailureOutcome(true, Duration.ofMinutes(15))
                    : new FailureOutcome(false, Duration.ZERO);
        }

        @Override
        public void recordSuccess(long memberId) {
            successes.add(memberId);
            failures.remove(memberId);
        }
    }

    /** 자격 Lua 대역. 호출 시점의 잠금 여부를 기록하고 결과·장애를 주입한다. */
    static final class Credentials implements CredentialChangeStore {
        final List<String> calls = new ArrayList<>();
        Result next = Result.APPLIED;
        RuntimeException failure;
        Members members;

        @Override
        public Result applyChange(long memberId, String keepSessionId) {
            return record("change:" + memberId + ":" + keepSessionId);
        }

        @Override
        public Result applyReset(long memberId, String resetTokenHash) {
            return record("reset:" + memberId + ":" + resetTokenHash);
        }

        private Result record(String call) {
            calls.add(call + (members != null && members.locked ? "@locked" : "@unlocked"));
            if (failure != null) {
                throw failure;
            }
            return next;
        }
    }
}
