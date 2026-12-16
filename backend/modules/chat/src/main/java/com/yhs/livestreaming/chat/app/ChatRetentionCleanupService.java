package com.yhs.livestreaming.chat.app;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.IllegalTransactionStateException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 보관기간이 지난 메시지의 물리 삭제(CH-D051·CH-D052). 실행 시각과 스레드는 호출자가 정한다.
 *
 * <ul>
 *   <li>만료 기준 시각은 시작할 때 한 번 정하고 모든 묶음과 재시도에서 바꾸지 않는다.</li>
 *   <li>묶음마다 트랜잭션 하나로 지우고 0건이 될 때까지 반복한다. 지운 수가 묶음 크기보다 작은 것은 끝 신호로 쓰지 않는다. 기준 시각이
 *       고정이고 묶음마다 한 건 이상 줄어들므로 반복은 끝난다.</li>
 *   <li>실패한 묶음은 간격을 두고 다시 시도하고, 성공하면 횟수를 되돌린다. 대기는 트랜잭션 밖이라 커넥션을 쥐지 않는다.</li>
 *   <li>스레드가 중단되면(애플리케이션 종료) 남은 재시도와 다음 묶음을 시작하지 않는다. 이미 실행 중인 SQL은 중단으로 멈추지 않는다.</li>
 *   <li>남은 대상은 다음 실행이 DB에서 다시 찾으므로 진행 위치를 저장하지 않는다.</li>
 * </ul>
 *
 * <p>로그에는 확인된 삭제 수·소요 시간·예외 종류만 남긴다. 예외 메시지에는 내부 정보가 섞일 수 있어 남기지 않는다.
 */
@Service
@EnableConfigurationProperties(ChatRetentionCleanupProperties.class)
public class ChatRetentionCleanupService {

    /**
     * 묶음 트랜잭션 제한 시간. 잠금 대기나 느린 DELETE를 취소한다. DB에 취소를 요청하는 방식이라 DB와 통신이 끊긴 경우까지 막지는
     * 못한다(소켓 제한 시간은 앱 공통 커넥션 설정의 몫). 실측이 아닌 초기 안전 제한값이다.
     */
    static final Duration BATCH_TIMEOUT = Duration.ofSeconds(30);

    private static final Logger log = LoggerFactory.getLogger(ChatRetentionCleanupService.class);

    private final ChatMessageRepository messages;
    private final ChatRetentionProperties retention;
    private final ChatRetentionCleanupProperties properties;
    private final TransactionTemplate transaction;
    private final Clock clock;
    private final RetryWait retryWait;

    @Autowired
    public ChatRetentionCleanupService(ChatMessageRepository messages, ChatRetentionProperties retention,
                                       ChatRetentionCleanupProperties properties,
                                       PlatformTransactionManager transactions, Clock clock) {
        this(messages, retention, properties, transactions, clock, BATCH_TIMEOUT,
                Thread::sleep);
    }

    ChatRetentionCleanupService(ChatMessageRepository messages, ChatRetentionProperties retention,
                                ChatRetentionCleanupProperties properties, PlatformTransactionManager transactions,
                                Clock clock, Duration batchTimeout, RetryWait retryWait) {
        this.messages = messages;
        this.retention = retention;
        this.properties = properties;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setTimeout((int) batchTimeout.toSeconds());
        this.clock = clock;
        this.retryWait = retryWait;
    }

    /**
     * 만료 메시지를 모두 지우거나, 재시도를 다 쓰거나, 스레드가 중단될 때까지 돈다.
     *
     * @throws IllegalTransactionStateException 이미 트랜잭션 안에서 불렀을 때(묶음이 하나의 트랜잭션으로 합쳐진다)
     */
    public Result cleanup() {
        if (TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalTransactionStateException("ChatRetentionCleanupService.cleanup은 트랜잭션 밖에서 불러야 한다");
        }
        long started = System.nanoTime();
        Instant expiryCutoff = retention.expiryCutoff(clock.instant());
        Result result = deleteAll(expiryCutoff);
        long elapsedMs = Duration.ofNanos(System.nanoTime() - started).toMillis();
        if (result.outcome() == Outcome.FAILED) {
            log.warn("chat retention cleanup gave up until next run: deleted={}, elapsedMs={}", result.deleted(),
                    elapsedMs);
        } else {
            log.info("chat retention cleanup finished: outcome={}, deleted={}, elapsedMs={}", result.outcome(),
                    result.deleted(), elapsedMs);
        }
        return result;
    }

    private Result deleteAll(Instant expiryCutoff) {
        long deleted = 0;
        int retries = 0;
        while (!Thread.currentThread().isInterrupted()) {
            int batch;
            try {
                batch = deleteBatch(expiryCutoff);
            } catch (RuntimeException failure) {
                log.warn("chat retention cleanup batch failed: retries={}/{}, error={}", retries,
                        properties.maxRetries(), failure.getClass().getSimpleName());
                if (Thread.currentThread().isInterrupted()) {
                    break;
                }
                if (retries == properties.maxRetries()) {
                    return new Result(deleted, Outcome.FAILED);
                }
                retries++;
                if (!waitForRetry()) {
                    break;
                }
                continue;
            }
            if (batch == 0) {
                return new Result(deleted, Outcome.COMPLETED);
            }
            deleted += batch;
            retries = 0;
        }
        return new Result(deleted, Outcome.CANCELLED);
    }

    private int deleteBatch(Instant expiryCutoff) {
        Integer batch = transaction.execute(status -> messages.deleteExpired(expiryCutoff, properties.batchSize()));
        return batch == null ? 0 : batch;
    }

    /** @return 기다린 뒤 다시 시도해도 되면 참, 대기 중 중단됐으면 거짓(중단 표시는 되돌려 둔다) */
    private boolean waitForRetry() {
        try {
            Duration interval = properties.retryInterval();
            retryWait.await(interval.toMillis(), interval.toNanosPart() % 1_000_000);
            return true;
        } catch (InterruptedException cancelled) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public enum Outcome {
        /** 만료 메시지가 남지 않았다. */
        COMPLETED,
        /** 재시도를 다 썼다. 남은 대상은 다음 실행이 지운다. */
        FAILED,
        /** 종료로 중단됐다. 남은 대상은 다음 실행이 지운다. */
        CANCELLED
    }

    /** @param deleted 커밋이 확인된 묶음의 삭제 수 */
    public record Result(long deleted, Outcome outcome) {
    }

    /** {@link Thread#sleep(long, int)}과 같은 형태다. */
    @FunctionalInterface
    interface RetryWait {
        void await(long millis, int nanos) throws InterruptedException;
    }
}
