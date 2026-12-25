package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 후원 확정 이벤트를 Outbox에서 꺼내 소비자에게 전달한다(DN-D042~DN-D047). 전달은 기한 안에서 at-least-once다.
 *
 * <p>소비자는 트랜잭션 밖에서 부른다. 이 클래스에 {@code @Transactional}을 달지 않는다. 시도 기록을 먼저 커밋하므로, 그 뒤에 무엇이 실패하거나
 * 서버가 꺼져도 행은 PENDING으로 남아 다음 시도 시각에 다시 전달된다. 전용 스레드 하나에서만 부른다고 가정한다.
 *
 * <p>페이로드와 소비자 예외에는 후원 메시지가 들어 있을 수 있어 로그에 남기지 않는다. 예외는 클래스 이름만, 읽을 수 없는 페이로드는 형식 버전과 필드 이름까지만
 * 남긴다(DN-D047 (3)).
 */
@Service
@EnableConfigurationProperties(DonationOutboxProperties.class)
public class DonationOutboxDispatchService {

    private static final Logger log = LoggerFactory.getLogger(DonationOutboxDispatchService.class);
    /** 새 시도를 시작할 수 있는 기간(DN-D044 (2)). Chat 보관기간보다 충분히 짧아야 한다(DN-D014 (5)). */
    private static final Duration DELIVERY_PERIOD = Duration.ofHours(24);
    /** 재시도 1건 앞에 처리하는 신규 건수(DN-D045 (3)). */
    private static final int FIRST_ATTEMPTS_PER_RETRY = 4;

    private final DonationOutboxRepository outbox;
    private final ObjectProvider<DonationCompletedConsumer> consumers;
    private final DonationOutboxProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;

    /** 마지막 재시도 뒤에 처리한 신규 건수. 주기마다 초기화하면 느린 호출이 이어질 때 재시도 차례가 오지 않는다. */
    private int firstAttemptsInARow;

    public DonationOutboxDispatchService(DonationOutboxRepository outbox,
                                         ObjectProvider<DonationCompletedConsumer> consumers,
                                         DonationOutboxProperties properties, PlatformTransactionManager transactions,
                                         Clock clock) {
        this.outbox = outbox;
        this.consumers = consumers;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactions);
        this.clock = clock;
    }

    /** 소비 포트 구현체가 있는지. 없으면 전달을 보류한다(DN-D042). */
    public boolean hasConsumer() {
        return consumers.getIfAvailable() != null;
    }

    /** 전달 한 주기. 소비자가 없으면 아무것도 바꾸지 않는다. */
    public void dispatch() {
        DonationCompletedConsumer consumer = consumers.getIfAvailable();
        if (consumer == null) {
            return;
        }
        Instant start = clock.instant();
        int limit = properties.batchSize();
        endExpired(limit);

        Instant now = now();
        Instant createdAfter = now.minus(DELIVERY_PERIOD);
        Queue<DueDelivery> firstAttempts = new ArrayDeque<>(inTransaction("신규 대상 선정", List.<DueDelivery>of(),
                () -> outbox.findDueFirstAttempts(now, createdAfter, limit)));
        Queue<DueDelivery> retries = new ArrayDeque<>(inTransaction("재시도 대상 선정", List.<DueDelivery>of(),
                () -> outbox.findDueRetries(now, createdAfter, limit)));

        for (int handled = 0; handled < limit && !(firstAttempts.isEmpty() && retries.isEmpty()); handled++) {
            boolean overTime = Duration.between(start, clock.instant()).compareTo(properties.maxCycleTime()) >= 0;
            if (Thread.currentThread().isInterrupted() || handled > 0 && overTime) {
                return;
            }
            deliver(next(firstAttempts, retries), consumer);
        }
    }

    /** 다음 시도 시각이 아직 오지 않은 행도 끝낸다. 전달 대상만 보면 백오프나 신규 우선순위 때문에 종결이 밀린다(DN-D044 (4)). */
    private void endExpired(int limit) {
        inTransaction("기한 종결", null, () -> {
            outbox.endExpired(now().minus(DELIVERY_PERIOD), limit)
                    .forEach(ended -> logEnded(ended.eventId(), ended.reason()));
            return null;
        });
    }

    private DueDelivery next(Queue<DueDelivery> firstAttempts, Queue<DueDelivery> retries) {
        boolean retryTurn = firstAttemptsInARow >= FIRST_ATTEMPTS_PER_RETRY && !retries.isEmpty();
        if (firstAttempts.isEmpty() || retryTurn) {
            firstAttemptsInARow = 0;
            return retries.remove();
        }
        firstAttemptsInARow = Math.min(firstAttemptsInARow + 1, FIRST_ATTEMPTS_PER_RETRY);
        return firstAttempts.remove();
    }

    private void deliver(DueDelivery due, DonationCompletedConsumer consumer) {
        UUID eventId = due.eventId();
        if (!inTransaction("시도 기록", false, () -> begin(due))) {
            return;
        }
        // 시도 횟수가 2의 거듭제곱일 때만 남겨, 같은 행의 로그가 기한까지 쌓이지 않게 한다(DN-D047 (4))
        boolean logged = Integer.bitCount(due.attemptCount() + 1) == 1;
        DonationCompletedEvent event;
        try {
            event = outbox.read(eventId);
        } catch (UnreadableDonationEventException ex) {
            if (logged) {
                log.error("읽을 수 없는 후원 확정 이벤트라 다시 시도한다: {}", ex.getMessage());
            }
            return;
        } catch (RuntimeException ex) {
            if (logged) {
                log.error("후원 확정 이벤트 조회 실패, 다시 시도한다: eventId={}, type={}", eventId, ex.getClass().getName());
            }
            return;
        }
        // 시도를 기록하고 읽는 동안에도 기한이 지날 수 있다(DN-D044 (2))
        if (isExpired(due)) {
            inTransaction("기한 종결", false, () -> end(eventId, OutboxFailureReason.EXPIRED));
            return;
        }
        DonationDeliveryResult result;
        try {
            result = consumer.consume(event);
        } catch (Throwable ex) { // Error도 여기서 막아야 다음 이벤트로 이어지고, 스케줄러가 예외 메시지를 로그에 남기지 않는다
            if (logged) {
                log.warn("후원 확정 이벤트 전달 실패, 다시 시도한다: eventId={}, 시도={}, type={}", eventId,
                        due.attemptCount() + 1, ex.getClass().getName());
            }
            return;
        }
        if (result == null) {
            if (logged) {
                log.error("소비 포트 계약 위반(결과가 null), 다시 시도한다: eventId={}, 시도={}", eventId, due.attemptCount() + 1);
            }
            return;
        }
        inTransaction("전달 결과 저장", false, () -> switch (result) {
            case CREATED, ALREADY_EXISTS -> outbox.markSent(eventId, now());
            case REJECTED -> end(eventId, OutboxFailureReason.REJECTED);
        });
    }

    /** 전달하지 않을 행이면 끝내고, 아니면 시도 횟수와 다음 시도 시각을 기록한다. @return 소비자를 불러도 되는지 */
    private boolean begin(DueDelivery due) {
        if (outbox.failIfCanceled(due.eventId())) {
            logEnded(due.eventId(), OutboxFailureReason.CANCELED);
            return false;
        }
        if (isExpired(due)) {
            end(due.eventId(), OutboxFailureReason.EXPIRED);
            return false;
        }
        Duration backoff = OutboxBackoff.afterAttempt(due.attemptCount(), properties.initialBackoff(),
                properties.maxBackoff());
        return outbox.reserveAttempt(due.eventId(), due.attemptCount(), now().plus(backoff));
    }

    private boolean end(UUID eventId, OutboxFailureReason reason) {
        boolean ended = outbox.markFailed(eventId, reason);
        if (ended) {
            logEnded(eventId, reason);
        }
        return ended;
    }

    /** 커밋하기 전에 남긴다. 커밋이 실패하면 다음 주기에 다시 끝내고 다시 남긴다. */
    private static void logEnded(UUID eventId, OutboxFailureReason reason) {
        log.warn("후원 확정 이벤트 전달을 끝낸다: eventId={}, 사유={}", eventId, reason);
    }

    private boolean isExpired(DueDelivery due) {
        return !clock.instant().isBefore(due.createdAt().plus(DELIVERY_PERIOD));
    }

    private <T> T inTransaction(String task, T fallback, Supplier<T> work) {
        try {
            return transaction.execute(status -> work.get());
        } catch (RuntimeException ex) {
            log.error("후원 확정 이벤트 전달 작업 실패: task={}, type={}", task, ex.getClass().getName());
            return fallback;
        }
    }

    /** DB(TIMESTAMPTZ) 정밀도. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
