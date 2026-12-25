package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.willThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.error.ErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionSystemException;

/** DN-T022~T024·T068의 서비스 수준: 판정 순서, 페이지 경계, 닉네임(DN-D048~DN-D052), 합계 동시 실행 제한(DN-D059). 다른 모듈 계약과 저장소는 대역이다. */
@ExtendWith(OutputCaptureExtension.class)
class PublicDonationServiceTest {

    private static final long BROADCAST = 7;
    private static final Instant TIME = Instant.parse("2026-12-25T08:00:00.123456Z");

    private final PublicDonationRepository donations = mock(PublicDonationRepository.class);
    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final PublicDonationService service = new PublicDonationService(donations, broadcasts, members,
            new DonationSummaryProperties(2), transactions);

    /** 회원 조회 한 번마다 넘어온 ID(중복이 있으면 그대로 보인다). */
    private final List<List<Long>> memberLookups = new ArrayList<>();
    private List<MemberSummary> foundMembers = List.of();

    @BeforeEach
    void setUp() {
        given(broadcasts.findStatus(BROADCAST)).willReturn(Optional.of(
                new BroadcastStatusView(BROADCAST, 1, BroadcastState.ENDED, null, "a".repeat(32))));
        given(members.findAllByIds(any())).willAnswer(call -> {
            memberLookups.add(List.copyOf(call.<Collection<Long>>getArgument(0)));
            return foundMembers;
        });
    }

    /** 저장소가 후원자 순서대로 후원을 돌려준다. 후원 ID는 100부터 줄어들고 확정 시각은 모두 같다. */
    private void givenDonations(long... donorIds) {
        List<PublicDonation> rows = new ArrayList<>();
        for (long donorId : donorIds) {
            rows.add(new PublicDonation(100 - rows.size(), donorId, 5_000, null, TIME));
        }
        given(donations.findPage(anyLong(), any(), anyInt())).willReturn(rows);
    }

    private void givenMembers(long... ids) {
        foundMembers = Arrays.stream(ids)
                .mapToObj(id -> new MemberSummary(id, "회원" + id, "USER", MemberAccountStatus.ACTIVE)).toList();
    }

    private static List<String> nicknames(PublicDonationPage page) {
        return page.items().stream().map(PublicDonationItem::donorNickname).toList();
    }

    /** 캡처에는 같은 JVM의 다른 로그도 섞이므로 이 서비스의 로그만 센다. */
    private static List<String> errorLines(CapturedOutput output) {
        return output.getAll().lines()
                .filter(line -> line.contains("ERROR") && line.contains("PublicDonationService ")).toList();
    }

    private static void assertRejected(ThrowingCallable call, ErrorCode expected) {
        assertThatThrownBy(call).isInstanceOfSatisfying(BusinessException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(expected));
    }

    @Test
    void readsOneMoreThanTheDefaultSizeFromTheStart() {
        givenDonations();

        service.list(BROADCAST, null, null);

        verify(donations).findPage(BROADCAST, null, 21);
    }

    @Test
    void passesTheCursorPositionAndTheLargestSize() {
        givenDonations();
        DonationCursor cursor = new DonationCursor(TIME, 5);

        service.list(BROADCAST, cursor.encode(), 100);

        verify(donations).findPage(BROADCAST, cursor, 101);
    }

    @Test
    void nextCursorIsTheLastReturnedDonationNotTheExtraRow() {
        givenDonations(1, 1, 1);
        givenMembers(1);

        PublicDonationPage page = service.list(BROADCAST, null, 2);

        assertThat(page.items()).extracting(item -> item.donation().donationId()).containsExactly(100L, 99L);
        assertThat(page.hasNext()).isTrue();
        assertThat(DonationCursor.parse(page.nextCursor())).isEqualTo(new DonationCursor(TIME, 99));
    }

    @Test
    void aPageFilledExactlyIsTheLastPage() {
        givenDonations(1, 1);
        givenMembers(1);

        PublicDonationPage page = service.list(BROADCAST, null, 2);

        assertThat(page.items()).hasSize(2);
        assertThat(page.hasNext()).isFalse();
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void anEmptyPageSkipsTheMemberLookup() {
        givenDonations();

        assertThat(service.list(BROADCAST, null, null)).isEqualTo(new PublicDonationPage(List.of(), null, false));
        verifyNoInteractions(members);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101, Integer.MAX_VALUE})
    void sizeOutOfRangeIsRejectedBeforeTheBroadcastLookup(int size) {
        assertRejected(() -> service.list(BROADCAST, null, size), CommonErrorCode.INVALID_INPUT);
        verifyNoInteractions(broadcasts, donations);
    }

    @Test
    void aBadCursorIsRejectedBeforeTheBroadcastLookup() {
        assertRejected(() -> service.list(BROADCAST, "", null), CommonErrorCode.INVALID_INPUT);
        verifyNoInteractions(broadcasts, donations);
    }

    @Test
    void aMissingBroadcastIsNotFoundBeforeReadingDonations() { // DN-T024
        given(broadcasts.findStatus(8)).willReturn(Optional.empty());

        assertRejected(() -> service.list(8, null, null), DonationErrorCode.BROADCAST_NOT_FOUND);
        assertRejected(() -> service.summarize(8), DonationErrorCode.BROADCAST_NOT_FOUND);
        verifyNoInteractions(donations);
    }

    @Test
    void looksUpDistinctDonorsOnceWithoutTheExtraRow(CapturedOutput output) {
        givenDonations(3, 1, 3, 9); // 9는 다음 페이지가 있는지 보려고 더 읽은 행
        givenMembers(1, 3);

        PublicDonationPage page = service.list(BROADCAST, null, 3);

        assertThat(memberLookups).hasSize(1);
        assertThat(memberLookups.get(0)).containsExactlyInAnyOrder(1L, 3L);
        assertThat(nicknames(page)).containsExactly("회원3", "회원1", "회원3");
        assertThat(errorLines(output)).isEmpty();
    }

    @Test
    void missingDonorsGetTheFallbackNameAndOneErrorLine(CapturedOutput output) {
        givenDonations(3, 1, 3, 4);
        givenMembers(1);

        PublicDonationPage page = service.list(BROADCAST, null, null);

        assertThat(nicknames(page)).containsExactly("알 수 없는 회원", "회원1", "알 수 없는 회원", "알 수 없는 회원");
        assertThat(errorLines(output)).singleElement().asString()
                .contains("broadcastId=7", "memberIds=[3, 4]");
    }

    @Test
    void aMemberLookupFailureIsNotTreatedAsAMissingDonor(CapturedOutput output) {
        givenDonations(1);
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
        willThrow(failure).given(members).findAllByIds(any());

        assertThatThrownBy(() -> service.list(BROADCAST, null, null)).isSameAs(failure);
        assertThat(errorLines(output)).isEmpty();
    }

    @Test
    void theSummaryNeverAsksForMembers() { // DN-T023
        given(donations.summarize(BROADCAST)).willReturn(new DonationSummary(3_000_000_000L, 3_000));

        assertThat(service.summarize(BROADCAST)).isEqualTo(new DonationSummary(3_000_000_000L, 3_000));
        verifyNoInteractions(members);
    }

    // ---- 합계 동시 실행 제한(DN-T068) ----

    /** 합계 {@code count}건이 집계하는 도중에 {@code action}을 한 번 실행한다. 집계 안에서 다음 합계를 불러 스레드 없이 겹치게 한다. */
    private void whileSummarizing(int count, Runnable action) {
        AtomicInteger running = new AtomicInteger();
        given(donations.summarize(BROADCAST)).willAnswer(call -> {
            int order = running.incrementAndGet();
            if (order < count) {
                service.summarize(BROADCAST);
            } else if (order == count) {
                action.run();
            }
            return new DonationSummary(0, 0);
        });
        service.summarize(BROADCAST);
        assertThat(running).hasValue(count);
    }

    /** 허용 수가 정확히 두 건이다: 두 건은 겹쳐 실행되고 세 번째는 거부된다. */
    private void assertExactlyTwoAreAllowed() {
        whileSummarizing(2, () -> assertRejected(() -> service.summarize(BROADCAST), DonationErrorCode.SUMMARY_BUSY));
    }

    @Test
    void aThirdSummaryIsRejectedWithoutTouchingTheDatabase() {
        assertExactlyTwoAreAllowed();

        verify(transactions, times(2)).getTransaction(any());
        verify(broadcasts, times(2)).findStatus(anyLong());
        verify(donations, times(2)).summarize(anyLong());
    }

    @Test
    void theSummaryLimitIsSharedByAllBroadcasts() {
        whileSummarizing(2, () -> assertRejected(() -> service.summarize(8), DonationErrorCode.SUMMARY_BUSY));

        verify(broadcasts, never()).findStatus(8);
    }

    @Test
    void theSummaryReadsInOneReadOnlyTransaction() {
        given(donations.summarize(BROADCAST)).willReturn(new DonationSummary(0, 0));

        service.summarize(BROADCAST);

        var order = inOrder(transactions, broadcasts, donations);
        order.verify(transactions).getTransaction(argThat(TransactionDefinition::isReadOnly));
        order.verify(broadcasts).findStatus(BROADCAST);
        order.verify(donations).summarize(BROADCAST);
        order.verify(transactions).commit(any());
    }

    @Test
    void theListIsNotLimited() {
        givenDonations();

        whileSummarizing(2, () -> assertThat(service.list(BROADCAST, null, null).items()).isEmpty());
    }

    @Test
    void rejectionsDoNotRaiseTheLimit() {
        assertExactlyTwoAreAllowed();
        assertExactlyTwoAreAllowed();
    }

    @Test
    void aMissingBroadcastReturnsThePermit() {
        given(broadcasts.findStatus(8)).willReturn(Optional.empty());
        for (int i = 0; i < 3; i++) {
            assertRejected(() -> service.summarize(8), DonationErrorCode.BROADCAST_NOT_FOUND);
        }

        assertExactlyTwoAreAllowed();
    }

    @Test
    void aFailedQueryReturnsThePermit() {
        DataAccessResourceFailureException failure = new DataAccessResourceFailureException("db down");
        given(donations.summarize(BROADCAST)).willThrow(failure);
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.summarize(BROADCAST)).isSameAs(failure);
        }

        reset(donations);
        assertExactlyTwoAreAllowed();
    }

    @Test
    void aFailureToStartOrCommitTheTransactionReturnsThePermit() {
        given(donations.summarize(BROADCAST)).willReturn(new DonationSummary(0, 0));
        TransactionSystemException failure = new TransactionSystemException("transaction");
        willThrow(failure).given(transactions).commit(any());
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.summarize(BROADCAST)).isSameAs(failure);
        }
        reset(transactions);
        given(transactions.getTransaction(any())).willThrow(failure);
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> service.summarize(BROADCAST)).isSameAs(failure);
        }

        reset(transactions, donations);
        assertExactlyTwoAreAllowed();
    }
}
