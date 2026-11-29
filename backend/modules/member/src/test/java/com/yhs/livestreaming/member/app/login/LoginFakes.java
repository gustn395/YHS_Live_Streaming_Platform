package com.yhs.livestreaming.member.app.login;

import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.limit.LoginAttemptLimiter;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.Member;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.test.util.ReflectionTestUtils;

/** 로그인 서비스 단위 테스트 대역(외부 인프라 없음, G-D009). */
final class LoginFakes {

    private LoginFakes() {
    }

    static Member member(long id, String username, String passwordHash, AccountStatus status, Instant createdAt) {
        Member member = Member.registerLocal(username, passwordHash, username + "@example.com", "닉네임");
        ReflectionTestUtils.setField(member, "id", id);
        ReflectionTestUtils.setField(member, "accountStatus", status);
        ReflectionTestUtils.setField(member, "createdAt", createdAt);
        return member;
    }

    static final class Members implements MemberRepository {
        final Map<String, Member> byUsername = new HashMap<>();
        final Map<Long, Member> byId = new HashMap<>();
        final List<String> rehashed = new ArrayList<>();
        RuntimeException rehashFailure;
        int rehashRows = 1;
        int lockCalls;
        boolean locked;
        RuntimeException findFailure;
        Runnable onFind;
        int activateRows = -1; // -1: 실제처럼 PENDING·만료 전이면 1
        int activateCalls;
        Runnable onActivate;
        final List<Boolean> lockedAtActivate = new ArrayList<>();
        Runnable onLockedRead;
        /** 잠금 트랜잭션의 커밋 실패(work는 끝났지만 커밋 예외) 흉내. */
        RuntimeException commitFailure;

        void add(Member member) {
            byUsername.put(member.getUsername(), member);
            byId.put(member.getId(), member);
        }

        @Override
        public boolean isUsernameTaken(String username, Instant expiredAtOrBefore) {
            return byUsername.containsKey(username);
        }

        @Override
        public boolean isLocalEmailTaken(String email, Instant expiredAtOrBefore) {
            return false;
        }

        @Override
        public Member saveReclaimingExpired(Member member, Instant expiredAtOrBefore) {
            return member;
        }

        @Override
        public Member save(Member member) {
            return member;
        }

        @Override
        public Optional<Member> findByUsername(String username) {
            return Optional.ofNullable(byUsername.get(username));
        }

        @Override
        public Optional<Member> findById(long id) {
            if (findFailure != null) {
                throw findFailure;
            }
            if (onFind != null) {
                onFind.run();
            }
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public int updatePasswordHash(long id, String expectedHash, String newHash, Instant now) {
            if (rehashFailure != null) {
                throw rehashFailure;
            }
            if (rehashRows == 1) {
                rehashed.add(newHash);
            }
            return rehashRows;
        }

        @Override
        public int activatePending(long id, Instant createdAfter, Instant now) {
            activateCalls++;
            lockedAtActivate.add(locked);
            Member member = byId.get(id);
            if (onActivate != null) {
                onActivate.run();
            }
            if (activateRows >= 0) {
                return activateRows;
            }
            if (member != null && member.getAccountStatus() == AccountStatus.PENDING
                    && member.getCreatedAt().isAfter(createdAfter)) {
                ReflectionTestUtils.setField(member, "accountStatus", AccountStatus.ACTIVE);
                ReflectionTestUtils.setField(member, "emailVerified", true);
                return 1;
            }
            return 0;
        }

        @Override
        public java.util.Optional<com.yhs.livestreaming.member.domain.Member> findLocalByEmail(String email) {
            throw new UnsupportedOperationException();
        }

        @Override
        public <T> T withLockedMember(long id, java.util.function.Function<Optional<Member>, T> work) {
            lockCalls++;
            if (onLockedRead != null) {
                onLockedRead.run();
            }
            locked = true;
            try {
                T result = work.apply(findById(id));
                if (commitFailure != null) {
                    throw commitFailure;
                }
                return result;
            } finally {
                locked = false;
            }
        }

        @Override
        public java.util.List<Member> findAllByIds(java.util.Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public int updateNicknameOfActive(long id, String nickname, Instant now) {
            throw new UnsupportedOperationException();
        }
    }

    /** "pw:<원문>" 형식 해시. 호출을 기록한다. */
    static final class Hasher implements PasswordHasher {
        final List<String> matched = new ArrayList<>();
        boolean needsRehash;

        @Override
        public String hash(String rawPassword) {
            return "pw2:" + rawPassword;
        }

        @Override
        public boolean matches(String rawPassword, String storedHash) {
            matched.add(storedHash);
            return storedHash.equals("pw:" + rawPassword) || storedHash.equals("pw2:" + rawPassword);
        }

        @Override
        public boolean needsRehash(String storedHash) {
            return needsRehash;
        }
    }

    static final class Attempts implements LoginAttemptLimiter {
        final Map<String, Integer> failures = new HashMap<>();
        final List<String> successes = new ArrayList<>();
        Duration blocked;
        Duration blockedOnSuccess;

        @Override
        public Optional<Duration> blockedFor(String username) {
            return Optional.ofNullable(blocked);
        }

        @Override
        public FailureOutcome recordFailure(String username) {
            int count = failures.merge(username, 1, Integer::sum);
            return count >= 10 ? new FailureOutcome(true, Duration.ofMinutes(15))
                    : new FailureOutcome(false, Duration.ZERO);
        }

        @Override
        public void clear(String username) {
            failures.remove(username);
            blocked = null;
        }

        @Override
        public Optional<Duration> recordSuccess(String username) {
            if (blockedOnSuccess != null) {
                return Optional.of(blockedOnSuccess);
            }
            successes.add(username);
            failures.remove(username);
            return Optional.empty();
        }
    }
}
