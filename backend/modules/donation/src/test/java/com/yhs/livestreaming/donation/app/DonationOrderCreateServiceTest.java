package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willAnswer;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.donation.app.InvalidDonationOrderException.Violation;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 주문 생성 유스케이스의 판정 순서와 멱등 처리(DN-D022~DN-D024, DN-T001·T003·T004·T039·T040·T041의 서비스 수준). 다른 모듈 계약과 저장소는
 * 대역이고 호출 순서를 목록에 남긴다. 실제 DB 경합은 app {@code DonationOrderConcurrencyIntegrationTest}가 본다.
 */
class DonationOrderCreateServiceTest {

    private static final long DONOR = 42;
    private static final long OWNER = 9;
    private static final long BROADCAST = 7;
    private static final UUID REQUEST = UUID.fromString("5d0c8a52-2f0b-4b52-8d0e-6a3f1f0c9b11");
    private static final Instant NOW = Instant.parse("2026-12-24T08:00:00.123456Z");

    private final List<String> calls = new ArrayList<>();
    private final DonationOrderRepository orders = mock(DonationOrderRepository.class);
    private final DonationOrderRateLimiter rateLimiter = mock(DonationOrderRateLimiter.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);

    private final AbstractPlatformTransactionManager transactions = new AbstractPlatformTransactionManager() {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
            calls.add("begin");
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
            calls.add("commit");
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
            calls.add("rollback");
        }
    };

    private final DonationOrderCreateService service = new DonationOrderCreateService(orders, rateLimiter, members,
            broadcasts, new DonationOrderProperties(Duration.ofMinutes(30), null), transactions,
            Clock.fixed(NOW, ZoneOffset.UTC));

    private MemberAccountStatus donorStatus = MemberAccountStatus.ACTIVE;
    private BroadcastState broadcastState = BroadcastState.LIVE;
    private long ownerId = OWNER;
    private boolean ownerActive = true;
    private Optional<DonationOrder> existing = Optional.empty();

    @BeforeEach
    void setUp() {
        willAnswer(call -> calls.add("limit")).given(rateLimiter).acquire(DONOR);
        given(orders.findByDonorAndClientRequestId(DONOR, REQUEST)).willAnswer(call -> {
            calls.add("existing");
            return existing;
        });
        given(members.findById(DONOR)).willAnswer(call -> {
            calls.add("donor");
            return donorStatus == null ? Optional.empty()
                    : Optional.of(new MemberSummary(DONOR, "후원자", "USER", donorStatus));
        });
        given(broadcasts.findStatus(BROADCAST)).willAnswer(call -> {
            calls.add("broadcast");
            return broadcastState == null ? Optional.empty()
                    : Optional.of(new BroadcastStatusView(BROADCAST, ownerId, broadcastState, null, "a".repeat(32)));
        });
        given(members.isActive(anyLong())).willAnswer(call -> {
            calls.add("recipient:" + call.getArgument(0));
            return ownerActive;
        });
        given(orders.append(any())).willAnswer(call -> {
            calls.add("append");
            return call.getArgument(0);
        });
    }

    private static DonationOrderCommand command(Long amount, String message) {
        return new DonationOrderCommand(DONOR, DONOR, BROADCAST, amount, message, REQUEST);
    }

    private static DonationOrder order(long amount, String message, Instant placedAt) {
        return DonationOrder.place(UUID.randomUUID(), REQUEST, BROADCAST, DONOR, OWNER, new DonationAmount(amount),
                DonationMessage.of(message), placedAt, Duration.ofMinutes(30));
    }

    private void assertRejected(DonationOrderCommand command, ErrorCode code) {
        assertThat(catchThrowable(() -> service.create(command))).isInstanceOfSatisfying(BusinessException.class,
                e -> assertThat(e.errorCode()).isEqualTo(code));
        assertThat(calls).doesNotContain("append");
    }

    private void assertInvalid(DonationOrderCommand command, Violation... violations) {
        assertThat(catchThrowable(() -> service.create(command))).isInstanceOfSatisfying(
                InvalidDonationOrderException.class, e -> assertThat(e.violations()).containsExactly(violations));
        assertThat(calls).as("요청 횟수도 세지 않는다").isEmpty();
    }

    @Test
    void createsAPendingOrderForTheBroadcastOwnerInTheDecidedOrder() {
        DonationOrderPlacement placement = service.create(command(5_000L, " 응원합니다 "));

        assertThat(calls).containsExactly("limit", "begin", "existing", "donor", "broadcast", "recipient:9", "append",
                "commit");
        assertThat(placement.created()).isTrue();
        DonationOrderView view = placement.order();
        assertThat(view.orderId()).isNotNull().isNotEqualTo(REQUEST);
        assertThat(view.broadcastId()).isEqualTo(BROADCAST);
        assertThat(view.amount()).isEqualTo(5_000);
        assertThat(view.message()).isEqualTo("응원합니다");
        assertThat(view.status()).isEqualTo(DonationOrderStatus.PENDING);
        assertThat(view.expiresAt()).isEqualTo(NOW.plus(Duration.ofMinutes(30)));
    }

    @Test
    void expectedMemberMismatchIsReportedBeforeTheInputRules() {
        assertRejected(new DonationOrderCommand(DONOR, DONOR + 1, null, null, "\n", null),
                DonationErrorCode.EXPECTED_MEMBER_MISMATCH);
        assertThat(calls).isEmpty();
    }

    @Test
    void reportsEveryMissingField() {
        assertInvalid(new DonationOrderCommand(DONOR, DONOR, null, null, null, null), Violation.BROADCAST_ID_INVALID,
                Violation.AMOUNT_MISSING, Violation.CLIENT_REQUEST_ID_MISSING);
        assertInvalid(new DonationOrderCommand(DONOR, DONOR, 0L, 5_000L, null, REQUEST), Violation.BROADCAST_ID_INVALID);
    }

    @ParameterizedTest
    @ValueSource(longs = {999, 1_000_001, 0, -5_000, Long.MIN_VALUE, Long.MAX_VALUE})
    void amountOutOfRangeIsInvalid(long amount) {
        assertInvalid(command(amount, null), Violation.AMOUNT_OUT_OF_RANGE);
    }

    @Test
    void brokenMessagesAreInvalid() {
        assertInvalid(command(5_000L, "안\n녕"), Violation.MESSAGE_CONTROL_CHARACTER);
        assertInvalid(command(5_000L, "\uD83D"), Violation.MESSAGE_MALFORMED);
        assertInvalid(command(5_000L, "가".repeat(301)), Violation.MESSAGE_TOO_LONG);
    }

    @Test
    void rateLimitRejectionStopsBeforeTheDatabase() {
        willAnswer(call -> {
            throw new BusinessException(CommonErrorCode.RATE_LIMIT_UNAVAILABLE, "x");
        }).given(rateLimiter).acquire(DONOR);

        assertRejected(command(5_000L, null), CommonErrorCode.RATE_LIMIT_UNAVAILABLE);
        assertThat(calls).isEmpty();
    }

    @Test
    void missingDonorIsUnauthenticated() {
        donorStatus = null;
        assertRejected(command(5_000L, null), CommonErrorCode.UNAUTHENTICATED);
        assertThat(calls).containsExactly("limit", "begin", "existing", "donor", "rollback");
    }

    @ParameterizedTest
    @EnumSource(value = MemberAccountStatus.class, mode = EnumSource.Mode.EXCLUDE, names = "ACTIVE")
    void inactiveDonorIsDenied(MemberAccountStatus status) {
        donorStatus = status;
        assertRejected(command(5_000L, null), CommonErrorCode.ACCESS_DENIED);
        assertThat(calls).doesNotContain("broadcast");
    }

    @Test
    void missingBroadcastIsNotFound() {
        broadcastState = null;
        assertRejected(command(5_000L, null), DonationErrorCode.BROADCAST_NOT_FOUND);
    }

    /** 본인 방송이고 수신자도 비활성이지만 LIVE 판정이 먼저다. */
    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, mode = EnumSource.Mode.EXCLUDE, names = "LIVE")
    void broadcastThatIsNotLiveIsRejectedFirst(BroadcastState state) {
        broadcastState = state;
        ownerId = DONOR;
        ownerActive = false;
        assertRejected(command(5_000L, null), DonationErrorCode.BROADCAST_NOT_LIVE);
    }

    @Test
    void ownBroadcastIsRejectedBeforeTheRecipientCheck() {
        ownerId = DONOR;
        ownerActive = false;
        assertRejected(command(5_000L, null), DonationErrorCode.SELF_NOT_ALLOWED);
        assertThat(calls).noneMatch(call -> call.startsWith("recipient"));
    }

    @Test
    void inactiveRecipientIsRejected() {
        ownerActive = false;
        assertRejected(command(5_000L, null), DonationErrorCode.RECIPIENT_UNAVAILABLE);
    }

    @Test
    void sameRequestReturnsTheExistingOrderWithoutCheckingEligibilityAgain() {
        donorStatus = MemberAccountStatus.DISABLED;
        broadcastState = BroadcastState.ENDED;
        existing = Optional.of(order(5_000, "응원", NOW));

        DonationOrderPlacement placement = service.create(command(5_000L, " 응원 "));

        assertThat(placement.created()).isFalse();
        assertThat(placement.order().orderId()).isEqualTo(existing.get().getOrderId());
        assertThat(calls).containsExactly("limit", "begin", "existing", "commit");
    }

    @Test
    void sameRequestForAnExpiredOrderReturnsItAsExpired() {
        existing = Optional.of(order(5_000, null, NOW.minus(Duration.ofMinutes(30))));

        DonationOrderPlacement placement = service.create(command(5_000L, null));

        assertThat(placement.created()).isFalse();
        assertThat(placement.order().status()).isEqualTo(DonationOrderStatus.EXPIRED);
        assertThat(calls).doesNotContain("append");
    }

    @Test
    void differentContentWithTheSameRequestIdIsAConflict() {
        existing = Optional.of(order(5_000, "응원", NOW));

        assertRejected(command(6_000L, "응원"), DonationErrorCode.REQUEST_ID_CONFLICT);
        assertRejected(command(5_000L, null), DonationErrorCode.REQUEST_ID_CONFLICT);
    }

    /** 조회와 INSERT 사이에 같은 요청이 먼저 커밋됐다. */
    private void raceWith(DonationOrder winner) {
        willAnswer(call -> {
            calls.add("append");
            existing = Optional.ofNullable(winner);
            throw new DuplicateDonationRequestException();
        }).given(orders).append(any());
    }

    @Test
    void losingTheRaceRollsBackAndReturnsTheWinnersOrderFromANewTransaction() {
        DonationOrder winner = order(5_000, null, NOW);
        raceWith(winner);

        DonationOrderPlacement placement = service.create(command(5_000L, null));

        assertThat(placement.created()).isFalse();
        assertThat(placement.order().orderId()).isEqualTo(winner.getOrderId());
        assertThat(calls).containsExactly("limit", "begin", "existing", "donor", "broadcast", "recipient:9", "append",
                "rollback", "begin", "existing", "commit");
    }

    @Test
    void losingTheRaceToDifferentContentIsAConflict() {
        raceWith(order(9_000, null, NOW));

        assertThat(catchThrowable(() -> service.create(command(5_000L, null)))).isInstanceOfSatisfying(
                BusinessException.class, e -> assertThat(e.errorCode()).isEqualTo(DonationErrorCode.REQUEST_ID_CONFLICT));
    }

    @Test
    void otherDatabaseErrorsAreNotTurnedIntoARetryLookup() {
        DataIntegrityViolationException failure = new DataIntegrityViolationException("other");
        willAnswer(call -> {
            throw failure;
        }).given(orders).append(any());

        assertThatThrownBy(() -> service.create(command(5_000L, null))).isSameAs(failure);
        assertThat(calls).filteredOn("existing"::equals).hasSize(1);
    }

    @Test
    void refusesToRunInsideACallersTransaction() {
        assertThatThrownBy(() -> new TransactionTemplate(transactions)
                .execute(status -> service.create(command(5_000L, null))))
                .isInstanceOf(IllegalTransactionStateException.class);
        assertThat(calls).doesNotContain("limit");
    }
}
