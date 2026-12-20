package com.yhs.livestreaming.broadcast.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.broadcast.domain.Broadcast;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberStatusLockApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.Page;

/**
 * BC-T070·BC-T073 판정 부분(BC-D068·BC-D069): 생성은 저장 전에 소유자 회원 행 공유 잠금으로 상태를 읽고 판정한다. 실제 잠금·경쟁은
 * app 통합 테스트(BroadcastMemberStatusRaceIntegrationTest)가 맡는다.
 * BC-T079(서비스): 예상 memberId가 인증 주체와 다르면 잠금·저장 전에 409로 끝난다(BC-D077).
 */
class BroadcastServiceCreateTest {

    private static final long OWNER = 11L;

    private final List<String> calls = new ArrayList<>();
    private final FakeRepository repository = new FakeRepository();
    private final FakeLocks locks = new FakeLocks();

    @Test
    void activeOwnerCreatesAfterTakingTheShareLock() {
        locks.status = Optional.of(MemberAccountStatus.ACTIVE);

        BroadcastDetail created = service().create(OWNER, OWNER, "방송", null);

        assertThat(created.ownerNickname()).isEqualTo("닉");
        assertThat(calls).containsExactly("lock:" + OWNER, "save");
    }

    @Test
    void mismatchedExpectedMemberIsRejectedBeforeTheShareLock() { // BC-T079, BC-D077 (1)·(3)
        locks.status = Optional.of(MemberAccountStatus.ACTIVE);

        assertThatThrownBy(() -> service().create(OWNER, OWNER + 1, "방송", null))
                .isInstanceOfSatisfying(BusinessException.class, e -> {
                    assertThat(e.errorCode()).isEqualTo(BroadcastErrorCode.EXPECTED_MEMBER_MISMATCH);
                    assertThat(e.errorCode().status().value()).isEqualTo(409);
                    assertThat(e.errorCode().code()).isEqualTo("MEMBER_EXPECTED_MEMBER_MISMATCH");
                });
        assertThat(calls).isEmpty(); // 회원 행 잠금(BC-D068)·저장 전에 끝난다
    }

    @ParameterizedTest
    @EnumSource(value = MemberAccountStatus.class, names = {"PENDING", "DISABLED", "WITHDRAWN"})
    void inactiveOwnerIsDeniedWithoutSaving(MemberAccountStatus status) {
        locks.status = Optional.of(status);

        assertThatThrownBy(() -> service().create(OWNER, OWNER, "방송", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(CommonErrorCode.ACCESS_DENIED));
        assertThat(calls).containsExactly("lock:" + OWNER);
    }

    @Test
    void missingOwnerIsAServerErrorWithoutSaving() { // BC-D027
        locks.status = Optional.empty();

        assertThatThrownBy(() -> service().create(OWNER, OWNER, "방송", null)).isInstanceOf(IllegalStateException.class);
        assertThat(calls).containsExactly("lock:" + OWNER);
    }

    @Test
    void shareLockWaitTimeoutIsAChangeConflictWithoutSaving() { // BC-D069 (1)
        // 실제 체인(MB-T134): CannotAcquireLockException -> Hibernate LockTimeoutException -> PSQLException(55P03)
        locks.failure = lockFailure("lock timeout", new SQLException("canceling statement due to lock timeout", "55P03"));

        assertThatThrownBy(() -> service().create(OWNER, OWNER, "방송", null))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.errorCode()).isEqualTo(BroadcastErrorCode.BROADCAST_CHANGE_CONFLICT))
                .hasMessage("회원 상태 변경과 겹쳐 방송을 만들지 못했습니다. 잠시 뒤 다시 시도하세요.");
        assertThat(calls).containsExactly("lock:" + OWNER);
    }

    @ParameterizedTest
    @MethodSource("lockFailuresOtherThanWaitTimeout")
    void lockFailuresOtherThanWaitTimeoutPropagateUnchanged(CannotAcquireLockException failure) { // BC-D069 (1)
        locks.failure = failure;

        assertThatThrownBy(() -> service().create(OWNER, OWNER, "방송", null)).isSameAs(failure);
        assertThat(calls).containsExactly("lock:" + OWNER);
    }

    static Stream<Arguments> lockFailuresOtherThanWaitTimeout() {
        return Stream.of(
                Arguments.of(Named.of("40P01 교착", lockFailure("deadlock", new SQLException("deadlock detected", "40P01")))),
                Arguments.of(Named.of("40001 직렬화 실패",
                        lockFailure("serialization", new SQLException("could not serialize access", "40001")))),
                Arguments.of(Named.of("원인 없음(SQLState 확인 불가)", new CannotAcquireLockException("no cause"))),
                Arguments.of(Named.of("SQLState 없음", lockFailure("no state", new SQLException("unknown")))));
    }

    /** Hibernate 예외 자리를 일반 예외로 둔 실제와 같은 깊이의 원인 체인. */
    private static CannotAcquireLockException lockFailure(String message, SQLException root) {
        return new CannotAcquireLockException(message, new RuntimeException("jdbc", root));
    }

    @Test
    void unrelatedDatabaseErrorIsNotTurnedIntoAConflict() { // BC-D069 (1)
        DataAccessResourceFailureException down = new DataAccessResourceFailureException("connection lost");
        locks.failure = down;

        assertThatThrownBy(() -> service().create(OWNER, OWNER, "방송", null)).isSameAs(down);
        assertThat(calls).containsExactly("lock:" + OWNER);
    }

    private BroadcastService service() {
        return new BroadcastService(repository, new StreamPathIdGenerator(), new FakeMembers(), locks,
                Clock.fixed(Instant.parse("2026-12-06T06:00:00Z"), ZoneOffset.UTC), event -> { });
    }

    private final class FakeLocks implements MemberStatusLockApi {
        Optional<MemberAccountStatus> status = Optional.empty();
        RuntimeException failure;

        @Override
        public Optional<MemberAccountStatus> lockStatusForShare(long memberId) {
            calls.add("lock:" + memberId);
            if (failure != null) {
                throw failure;
            }
            return status;
        }
    }

    private final class FakeRepository implements BroadcastRepository {
        @Override
        public Broadcast save(Broadcast broadcast) {
            calls.add("save");
            return broadcast;
        }

        @Override
        public Optional<Broadcast> findActiveById(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findActiveByStreamPathId(String streamPathId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findActiveWithSessionsById(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<Broadcast> findById(Long id) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Page<Broadcast> findActiveByOwner(Long ownerId, int page, int size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Page<Broadcast> findPublic(String keyword, int page, int size) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ExpiryTarget> findExpiredInterrupted(Instant now, ExpiryTarget after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ExpiryTarget> findInterruptedAmong(Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveAfter(long afterId, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveTargets() {
            throw new UnsupportedOperationException();
        }

        @Override
        public List<ReconcileTarget> findLiveAmong(Collection<Long> ids) {
            throw new UnsupportedOperationException();
        }
    }

    private static final class FakeMembers implements MemberQueryApi {
        @Override
        public Optional<MemberSummary> findById(long memberId) {
            return Optional.of(new MemberSummary(memberId, "닉", "USER", MemberAccountStatus.ACTIVE));
        }

        @Override
        public List<MemberSummary> findAllByIds(Collection<Long> memberIds) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isActive(long memberId) {
            throw new UnsupportedOperationException();
        }
    }
}
