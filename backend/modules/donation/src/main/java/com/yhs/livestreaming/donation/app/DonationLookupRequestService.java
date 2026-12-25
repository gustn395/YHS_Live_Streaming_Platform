package com.yhs.livestreaming.donation.app;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Webhook 조회 예약(DN-D055, DN-D057). 알림은 예약만 저장하고, PG 조회와 반영은 대사({@link DonationReconciliationService})가 한다.
 *
 * <p>조회를 시작하는 {@link #start}는 예약을 끝내지 않는다. 예약은 {@link #finish}와, 주문이 끝나거나 조회가 중단될 때만 끝난다. 그 전에 서버가
 * 꺼지면 예약이 남아 다시 조회한다.
 */
@Service
@EnableConfigurationProperties(DonationWebhookProperties.class)
public class DonationLookupRequestService {

    private static final Logger log = LoggerFactory.getLogger(DonationLookupRequestService.class);
    /** Toss는 10초 안에 응답을 받아야 한다. */
    private static final int REQUEST_TIMEOUT_SECONDS = 5;

    private final DonationOrderRepository orders;
    private final DonationWebhookProperties properties;
    private final Semaphore permits;
    private final TransactionTemplate requestTransaction;
    private final Clock clock;

    public DonationLookupRequestService(DonationOrderRepository orders, DonationWebhookProperties properties,
                                        PlatformTransactionManager transactions, Clock clock) {
        this.orders = orders;
        this.properties = properties;
        this.permits = new Semaphore(properties.maxConcurrent());
        this.requestTransaction = new TransactionTemplate(transactions);
        this.requestTransaction.setTimeout(REQUEST_TIMEOUT_SECONDS);
        this.clock = clock;
    }

    /**
     * 알림이 가리키는 주문의 조회를 예약한다. 맞는 주문이 없거나 조회할 필요가 없으면 아무것도 하지 않는다. 호출자에게 어느 쪽인지 알리지 않는다(DN-D054
     * (5)). 정상으로 돌아오면 커밋된 것이다.
     *
     * <p>누구나 보낼 수 있는 알림이 결제와 함께 쓰는 DB 연결을 모두 차지하지 않게 동시에 저장하는 수를 제한하고, 넘으면 기다리지 않고 거부한다(DN-D060).
     * 트랜잭션을 시작하면 연결을 쥐므로 허가를 먼저 얻는다. 그래서 이 메서드에 {@code @Transactional}을 붙이지 않고, 트랜잭션 안에서 부르지 않는다.
     *
     * @throws LookupRequestBusyException 동시 처리 한도 초과
     */
    public void request(WebhookNotice notice) {
        UUID orderId = orderIdOf(notice.orderId());
        if (orderId == null || !DonationConfirmService.isWellFormedPaymentKey(notice.paymentKey())) {
            return; // 저장된 주문과 같을 수 없는 값이다. DB가 거부하는 문자가 조회까지 가지 않게 한다
        }
        // 승인이 끝났다는 알림은 이미 확정한 주문에는 새 정보가 아니다(DN-D054 (4))
        boolean completedToo = !GatewayPaymentStatus.DONE.name().equals(notice.status());
        if (!permits.tryAcquire()) {
            throw new LookupRequestBusyException();
        }
        try {
            requestTransaction.executeWithoutResult(
                    status -> orders.requestLookup(orderId, notice.paymentKey(), completedToo, now()));
        } finally {
            permits.release();
        }
    }

    /**
     * PG를 부르기 직전에 이 조회를 예약 조회 시도로 남긴다. 다음 예약 조회는 최소 간격이 지나야 한다. 호출자 트랜잭션 안에서 부르고, 커밋한 뒤에 조회한다.
     *
     * @param regular 정기 조회와 함께 처리하면 true. 정기 조회는 최소 간격을 기다리지 않는다(DN-D056 (3))
     * @return {@link #finish}에 넘길 수신 번호. 처리할 예약이 없으면 null
     */
    public Long start(UUID orderId, boolean regular) {
        Instant now = now();
        return orders.startRequestedLookup(orderId, regular ? null : now, now.plus(properties.lookupInterval()))
                .orElse(null);
    }

    /**
     * 조회 결과로 예약을 끝내거나 이어 간다. 조회하는 동안 온 알림이 있으면 끝낼 예약을 새 예약으로 바꾼다. 호출자 트랜잭션 안에서 부른다.
     *
     * @param receiptNo {@link #start}가 돌려준 번호
     * @param failure   다시 조회할 만한 실패의 원인 종류. 판정이 끝났으면 null
     */
    public void finish(UUID orderId, long receiptNo, String failure) {
        LookupRequest request = orders.findLookupRequestForUpdate(orderId).orElse(null);
        if (request == null) {
            return; // 주문이 끝나거나 조회가 중단되면서 예약도 끝났다
        }
        Instant now = now();
        boolean receivedMeanwhile = request.receiptNo() != receiptNo;
        if (failure != null) {
            boolean expired = !request.allowedAt().isBefore(
                    request.firstReceivedAt().plus(DonationWebhookProperties.RETRY_PERIOD));
            boolean leftToRegularLookup = hasRegularLookup(request, now);
            if (!expired && (receivedMeanwhile || !leftToRegularLookup)) {
                return; // 첫 수신 시각을 그대로 두어 기한을 늘리지 않는다
            }
            if (!leftToRegularLookup) {
                // 커밋하기 전에 남긴다. 그사이 서버가 꺼지면 예약이 남아 다시 남긴다
                log.error("예약한 결제 조회가 기한까지 실패했다. 외부 취소 여부를 직접 확인해야 한다: orderId={}, 원인={}", orderId, failure);
            }
        }
        orders.replaceLookupRequest(orderId, receivedMeanwhile ? now : null);
    }

    /** 확정 뒤 30일이 지난 거래는 일정이 저장돼 있어도 정기 조회를 하지 않는다. */
    private static boolean hasRegularLookup(LookupRequest request, Instant now) {
        return request.nextLookupAt() != null && (request.completedAt() == null
                || !LookupSchedule.isCompletedPeriodOver(request.completedAt(), now));
    }

    /** 서버가 만든 표기와 정확히 같을 때만 주문 ID로 본다. {@link UUID#fromString}은 줄여 쓴 값도 받는다. */
    private static UUID orderIdOf(String value) {
        try {
            UUID orderId = UUID.fromString(value);
            return orderId.toString().equals(value) ? orderId : null;
        } catch (IllegalArgumentException malformed) {
            return null;
        }
    }

    /** DB(TIMESTAMPTZ) 정밀도. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
