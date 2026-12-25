package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 결제 대사(DN-D031). 만료된 주문을 닫고, 결과를 모르는 결제를 PG 조회로 확정하고, 완료 거래의 외부 취소를 감지한다.
 *
 * <p>PG 조회는 트랜잭션 밖에서 한다. 이 클래스에 {@code @Transactional}을 달지 않는다. 작업과 주문은 서로 격리해, 하나가 실패해도 나머지를 계속한다.
 * 예외 메시지에는 {@code paymentKey}가 들어 있을 수 있어 로그에는 예외 클래스 이름만 남긴다.
 */
@Service
@EnableConfigurationProperties(DonationReconciliationProperties.class)
public class DonationReconciliationService {

    private static final Logger log = LoggerFactory.getLogger(DonationReconciliationService.class);
    private static final Duration UNRESOLVED_AFTER = Duration.ofHours(24);
    private static final int MAX_CONSECUTIVE_OUTAGES = 3;

    private final DonationOrderRepository orders;
    private final DonationSettlementService settlement;
    private final DonationLookupRequestService requests;
    private final PaymentGateway gateway;
    private final DonationReconciliationProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    public DonationReconciliationService(DonationOrderRepository orders, DonationSettlementService settlement,
                                         DonationLookupRequestService requests, PaymentGateway gateway,
                                         DonationReconciliationProperties properties,
                                         PlatformTransactionManager transactions, Clock clock) {
        if (properties.stuckAfter().compareTo(gateway.maxApprovalTime()) <= 0) {
            throw new IllegalStateException("donation.reconciliation.stuck-after(" + properties.stuckAfter()
                    + ")는 결제 승인의 연결·응답 타임아웃 합(" + gateway.maxApprovalTime()
                    + ")보다 길어야 한다. 짧으면 처리 중인 승인을 고착으로 본다");
        }
        this.orders = orders;
        this.settlement = settlement;
        this.requests = requests;
        this.gateway = gateway;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /** 대사 한 주기. 앞의 세 작업은 DB만 쓰므로 PG 장애와 관계없이 돈다. */
    public void reconcile() {
        int batchSize = properties.batchSize();
        Instant now = now();
        int expired = inTransaction("만료 처리", 0, () -> orders.expirePending(now, batchSize));
        int stuck = inTransaction("고착 처리", 0,
                () -> orders.markStuckUnknown(now.minus(properties.stuckAfter()), now, batchSize));
        if (expired > 0 || stuck > 0) {
            log.info("후원 주문 대사: 만료={}, 고착={}", expired, stuck);
        }
        inTransaction("장기 미해결 기록", List.<UUID>of(), () -> {
            List<UUID> unresolved = orders.markUnresolvedLogged(now.minus(UNRESOLVED_AFTER), now, batchSize);
            // 표시를 커밋하기 전에 남긴다. 그사이 서버가 꺼지거나 커밋이 실패하면 다음 주기에 다시 남긴다(DN-D039)
            unresolved.forEach(orderId -> log.error("결제 결과를 24시간 넘게 확인하지 못한 후원 주문: orderId={}", orderId));
            return unresolved;
        });

        // 시간 예산을 따로 재어, UNKNOWN이 쌓이거나 PG가 느려도 완료 거래 조회가 밀리지 않게 한다(DN-D031 (4))
        Duration completedBudget = properties.interval().dividedBy(3);
        Outages outages = new Outages();
        lookUpDue(DonationOrderStatus.UNKNOWN, completedBudget.multipliedBy(2), outages);
        lookUpDue(DonationOrderStatus.COMPLETED, completedBudget, outages);
        // 누구나 보낼 수 있는 Webhook이 정기 조회를 밀어내지 않게 마지막에, 시간을 따로 두고 한다(DN-D056)
        lookUpRequested(completedBudget, outages);
    }

    /** 한 주기에서 연달아 난 PG 장애 수. */
    private static final class Outages {
        private int consecutive;

        private void record(PaymentLookupResult result) {
            consecutive = result instanceof PaymentLookupResult.Unavailable ? consecutive + 1 : 0;
        }

        private boolean shouldStop() {
            return consecutive >= MAX_CONSECUTIVE_OUTAGES;
        }
    }

    private void lookUpDue(DonationOrderStatus status, Duration budget, Outages outages) {
        if (outages.shouldStop()) {
            return;
        }
        Instant start = clock.instant();
        boolean lookedUp = false;
        for (DueLookup due : inTransaction("조회 대상 선정", List.<DueLookup>of(),
                () -> orders.findDueLookups(status, now(), properties.batchSize()))) {
            if (isOutOfTurn(start, budget, lookedUp)) {
                return;
            }
            Instant now = now();
            Instant next = nextLookup(due, status, now);
            boolean last = next == null;
            if (!schedule(due, status, next)) {
                continue;
            }
            // DB 작업을 기다리는 동안에도 기한이 지날 수 있어 끝난 뒤의 시각으로 본다
            if (isPeriodOver(due, status)) {
                endRegularLookups(due, status, last);
                continue;
            }
            Long receiptNo = startRequested(due, true);
            if (receiptNo == null && isPeriodOver(due, status)) { // 예약이 있으면 기한이 지나도 조회한다(DN-D034 (5))
                endRegularLookups(due, status, last);
                continue;
            }
            lookedUp = true;
            if (lookUpOne(due, last, receiptNo, outages)) {
                return;
            }
        }
    }

    /** 자동 조회 기한이 지났는지. 기한은 완료 거래에만 있다(DN-D034 (4)). */
    private boolean isPeriodOver(DueLookup due, DonationOrderStatus status) {
        return status == DonationOrderStatus.COMPLETED
                && LookupSchedule.isCompletedPeriodOver(due.completedAt(), clock.instant());
    }

    /** 기한이 지난 완료 거래의 정기 조회를 끝낸다. */
    private void endRegularLookups(DueLookup due, DonationOrderStatus status, boolean last) {
        if (last || schedule(due, status, null)) { // 끝내지 못했으면 다음 주기가 끝내고 기록한다
            logLastLookupFailed(due, "기한 지남");
        }
    }

    /** Webhook으로 예약된 조회. 정기 조회의 일정과 횟수는 바꾸지 않는다(DN-D055 (1)). */
    private void lookUpRequested(Duration budget, Outages outages) {
        if (outages.shouldStop()) {
            return;
        }
        Instant start = clock.instant();
        boolean lookedUp = false;
        for (DueLookup due : inTransaction("예약 조회 대상 선정", List.<DueLookup>of(),
                () -> orders.findRequestedLookups(now(), properties.batchSize()))) {
            if (isOutOfTurn(start, budget, lookedUp)) {
                return;
            }
            Long receiptNo = startRequested(due, false);
            if (receiptNo == null) {
                continue;
            }
            lookedUp = true;
            if (lookUpOne(due, false, receiptNo, outages)) {
                return;
            }
        }
    }

    /** 이번 주기에 새 조회를 시작하지 않아야 하는지. 예산을 넘겨도 작업마다 1건은 조회한다(DN-D031 (4)). */
    private boolean isOutOfTurn(Instant start, Duration budget, boolean lookedUp) {
        boolean overBudget = Duration.between(start, clock.instant()).compareTo(budget) >= 0;
        return Thread.currentThread().isInterrupted() || lookedUp && overBudget;
    }

    /** @return 처리할 예약의 수신 번호. 예약이 없거나 저장하지 못했으면 null이고, 있던 예약은 그대로 남는다 */
    private Long startRequested(DueLookup due, boolean regular) {
        return inTransaction("예약 조회 시작", null, () -> requests.start(due.orderId(), regular));
    }

    /**
     * 조회하기 전에 다음 조회 시각을 먼저 미룬다. 조회나 반영이 실패하거나 도중에 서버가 꺼져도 같은 주문이 대상을 계속 차지하지 않는다(DN-D031 (5)).
     *
     * @return 일정을 저장했는지. 그사이 상태가 바뀌었거나 조회가 중단됐거나 저장하지 못했으면 거짓이다
     */
    private boolean schedule(DueLookup due, DonationOrderStatus status, Instant next) {
        return inTransaction("조회 일정", false, () -> orders.scheduleNextLookup(due.orderId(), status, next));
    }

    /** @return 다음 조회 시각. 이번이 마지막 자동 조회면 null이고, 완료 거래에만 있다 */
    private static Instant nextLookup(DueLookup due, DonationOrderStatus status, Instant now) {
        return status == DonationOrderStatus.UNKNOWN ? now.plus(LookupSchedule.afterUnknownLookup(due.lookupCount()))
                : LookupSchedule.nextForCompleted(due.completedAt(), now);
    }

    /** 자동으로 다시 조회하지 않으므로 사람이 PG에서 취소 여부를 확인해야 한다(DN-D038). */
    private static void logLastLookupFailed(DueLookup due, String cause) {
        log.error("완료 거래의 마지막 자동 조회에 실패했다. 외부 취소 여부를 직접 확인해야 한다: orderId={}, 원인={}", due.orderId(), cause);
    }

    /**
     * 결제를 한 번 조회해 반영하고, 함께 처리하는 예약이 있으면 결과에 따라 끝내거나 이어 간다.
     *
     * @param receiptNo 함께 처리할 예약의 수신 번호. 없으면 null
     * @return PG 장애가 이어져 이번 주기의 조회를 멈춰야 하는지
     */
    private boolean lookUpOne(DueLookup due, boolean last, Long receiptNo, Outages outages) {
        PaymentLookupResult result = gateway.findPayment(due.paymentKey());
        String failure = null;
        boolean inconclusive = false;
        if (result instanceof PaymentLookupResult.Found found) {
            try {
                inconclusive = settlement.settleLookup(due.orderId(), found.payment()) == LookupOutcome.INCONCLUSIVE;
            } catch (RuntimeException ex) {
                log.error("결제 조회 결과 반영 실패: orderId={}, type={}", due.orderId(), ex.getClass().getName());
                failure = "결과 저장 실패";
            }
        } else {
            failure = result.getClass().getSimpleName();
        }
        if (last && failure != null) {
            logLastLookupFailed(due, failure);
        }
        // 서버가 종료되면서 끊긴 조회는 실패로 치지 않는다. 예약을 남겨 재시작한 뒤 다시 조회한다(DN-D055 (5))
        boolean cutOff = failure != null && Thread.currentThread().isInterrupted();
        if (receiptNo != null && !cutOff) {
            String cause = inconclusive ? "판정 근거 부족" : failure;
            inTransaction("예약 처리", null, () -> {
                requests.finish(due.orderId(), receiptNo, cause);
                return null;
            });
        }
        outages.record(result);
        if (outages.shouldStop()) {
            log.warn("PG 장애가 이어져 이번 주기의 결제 조회를 멈춘다: 연속={}", MAX_CONSECUTIVE_OUTAGES);
        }
        return outages.shouldStop();
    }

    private <T> T inTransaction(String task, T fallback, Supplier<T> work) {
        try {
            return transaction.execute(status -> work.get());
        } catch (RuntimeException ex) {
            log.error("후원 주문 대사 작업 실패: task={}, type={}", task, ex.getClass().getName());
            return fallback;
        }
    }

    /** DB(TIMESTAMPTZ) 정밀도. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
