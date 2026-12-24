package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.donation.app.InvalidDonationOrderException.Violation;
import com.yhs.livestreaming.donation.domain.DonationAmount;
import com.yhs.livestreaming.donation.domain.DonationMessage;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.InvalidDonationMessageException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 후원 주문 생성(DN-W03). 판정 순서는 DN-D024 (3)이다: 예상 회원 일치 → 입력 규칙 → 요청 제한 → 기존 주문 → 후원자 → 방송 존재·LIVE → 본인 방송
 * → 수신자 → 저장. 앞에서 거부되면 뒤를 하지 않는다.
 *
 * <ul>
 *   <li>요청 제한은 DB 트랜잭션 밖에서 한 번 센다. 뒤에서 거부돼도 되돌리지 않는다(DN-D022).</li>
 *   <li>같은 요청의 기존 주문이 있으면 자격을 다시 검사하지 않고 돌려준다. 만료됐거나 취소된 주문이어도 새로 만들지 않는다(DN-D023).</li>
 *   <li>회원·방송은 잠그지 않는다. 기준은 확인 시점에 커밋된 상태이고, 확인 뒤 방송이 끝난 주문은 허용한다(DN-D007).</li>
 *   <li>겹친 같은 요청은 UNIQUE 제약이 하나만 통과시킨다. 진 쪽은 롤백한 뒤 새 트랜잭션에서 이긴 주문을 읽는다. PostgreSQL은 제약을 위반한
 *       트랜잭션에서 더 조회할 수 없어 트랜잭션 경계를 이 유스케이스가 직접 가진다.</li>
 * </ul>
 */
@Service
public class DonationOrderCreateService {

    private final DonationOrderRepository orders;
    private final DonationOrderRateLimiter rateLimiter;
    private final MemberQueryApi members;
    private final BroadcastQueryApi broadcasts;
    private final DonationOrderProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public DonationOrderCreateService(DonationOrderRepository orders, DonationOrderRateLimiter rateLimiter,
                                      MemberQueryApi members, BroadcastQueryApi broadcasts,
                                      DonationOrderProperties properties, PlatformTransactionManager transactions,
                                      Clock clock) {
        this.orders = orders;
        this.rateLimiter = rateLimiter;
        this.members = members;
        this.broadcasts = broadcasts;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /**
     * 주문을 만들거나 같은 요청의 기존 주문을 돌려준다. 정상 반환은 커밋이 끝났다는 뜻이다.
     *
     * @throws InvalidDonationOrderException 입력 규칙 위반(400)
     * @throws BusinessException 예상 회원 불일치·멱등 키 충돌·LIVE 아님·본인 방송·수신자 비활성(409), 요청 제한(429·503), 후원자 없음(401)·비활성(403),
     *                           없거나 삭제된 방송(404)
     * @throws IllegalTransactionStateException 이미 트랜잭션 안에서 불렀을 때
     */
    public DonationOrderPlacement create(DonationOrderCommand command) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("DonationOrderCreateService.create는 트랜잭션 밖에서 불러야 한다");
        }
        if (command.expectedMemberId() != command.donorId()) {
            throw DonationErrorCode.EXPECTED_MEMBER_MISMATCH.toException();
        }
        Request request = validate(command);
        rateLimiter.acquire(request.donorId());
        try {
            return transaction.execute(status -> findExisting(request).orElseGet(() -> place(request)));
        } catch (DuplicateDonationRequestException lostRace) {
            return transaction.execute(status -> findExisting(request)
                    .orElseThrow(() -> new IllegalStateException("중복으로 판정된 주문이 없다", lostRace)));
        }
    }

    /** 규칙을 통과한 요청. */
    private record Request(long donorId, long broadcastId, DonationAmount amount, DonationMessage message,
                           UUID clientRequestId) {
    }

    private static Request validate(DonationOrderCommand command) {
        List<Violation> violations = new ArrayList<>();
        if (command.broadcastId() == null || command.broadcastId() <= 0) {
            violations.add(Violation.BROADCAST_ID_INVALID);
        }
        if (command.amount() == null) {
            violations.add(Violation.AMOUNT_MISSING);
        } else if (!DonationAmount.isAllowed(command.amount())) {
            violations.add(Violation.AMOUNT_OUT_OF_RANGE);
        }
        if (command.clientRequestId() == null) {
            violations.add(Violation.CLIENT_REQUEST_ID_MISSING);
        }
        DonationMessage message = null;
        try {
            message = DonationMessage.of(command.message());
        } catch (InvalidDonationMessageException invalid) {
            violations.add(switch (invalid.reason()) {
                case CONTROL_CHARACTER -> Violation.MESSAGE_CONTROL_CHARACTER;
                case MALFORMED_SURROGATE -> Violation.MESSAGE_MALFORMED;
                case TOO_LONG -> Violation.MESSAGE_TOO_LONG;
                case NOT_NORMALIZED -> throw invalid; // 입력이 아니라 코드의 오류다
            });
        }
        if (!violations.isEmpty()) {
            throw new InvalidDonationOrderException(violations);
        }
        return new Request(command.donorId(), command.broadcastId(), new DonationAmount(command.amount()), message,
                command.clientRequestId());
    }

    private Optional<DonationOrderPlacement> findExisting(Request request) {
        return orders.findByDonorAndClientRequestId(request.donorId(), request.clientRequestId()).map(order -> {
            if (!order.isSameRequest(request.broadcastId(), request.amount(), request.message())) {
                throw DonationErrorCode.REQUEST_ID_CONFLICT.toException();
            }
            return new DonationOrderPlacement(DonationOrderView.of(order, clock.instant()), false);
        });
    }

    private DonationOrderPlacement place(Request request) {
        requireActiveDonor(request.donorId());
        long recipientId = recipientOf(request);
        Instant now = clock.instant();
        DonationOrder order = orders.append(DonationOrder.place(UUID.randomUUID(), request.clientRequestId(),
                request.broadcastId(), request.donorId(), recipientId, request.amount(), request.message(), now,
                properties.ttl()));
        return new DonationOrderPlacement(DonationOrderView.of(order, now), true);
    }

    private void requireActiveDonor(long donorId) {
        MemberSummary donor = members.findById(donorId)
                .orElseThrow(() -> new BusinessException(CommonErrorCode.UNAUTHENTICATED, "인증이 필요합니다."));
        if (donor.accountStatus() != MemberAccountStatus.ACTIVE) {
            throw new BusinessException(CommonErrorCode.ACCESS_DENIED, "후원할 수 없는 회원 상태입니다.");
        }
    }

    private long recipientOf(Request request) {
        BroadcastStatusView broadcast = broadcasts.findStatus(request.broadcastId())
                .orElseThrow(() -> DonationErrorCode.BROADCAST_NOT_FOUND.toException());
        if (broadcast.status() != BroadcastState.LIVE) {
            throw DonationErrorCode.BROADCAST_NOT_LIVE.toException();
        }
        if (broadcast.ownerId() == request.donorId()) {
            throw DonationErrorCode.SELF_NOT_ALLOWED.toException();
        }
        if (!members.isActive(broadcast.ownerId())) {
            throw DonationErrorCode.RECIPIENT_UNAVAILABLE.toException();
        }
        return broadcast.ownerId();
    }
}
