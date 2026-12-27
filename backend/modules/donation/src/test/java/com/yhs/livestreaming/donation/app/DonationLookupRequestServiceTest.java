package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** DN-T069: 조회 예약의 동시 처리 한도(DN-D060). 저장 중인 요청을 세워 두고, 거부와 반환이 한도를 바꾸지 않는지 본다. */
class DonationLookupRequestServiceTest {

    private static final int DEFAULT_LIMIT = 2;

    private enum Failure { NONE, BEGIN, STORE, COMMIT }

    private final DonationOrderRepository orders = mock(DonationOrderRepository.class);
    private final AtomicInteger transactions = new AtomicInteger();
    private final Semaphore storing = new Semaphore(0);
    private final Semaphore mayFinish = new Semaphore(0);
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private volatile boolean hold;
    private volatile Failure failure = Failure.NONE;

    DonationLookupRequestServiceTest() {
        doAnswer(call -> {
            boolean held = hold; // 신호를 보낸 뒤에 읽으면 테스트가 먼저 hold를 꺼서 멈추지 않을 수 있다
            storing.release();
            if (held) {
                assertThat(mayFinish.tryAcquire(10, TimeUnit.SECONDS)).isTrue();
            }
            if (failure == Failure.STORE) {
                throw new QueryTimeoutException("잠금 대기");
            }
            return null;
        }).when(orders).requestLookup(any(), anyString(), anyBoolean(), any());
    }

    @AfterEach
    void stop() {
        mayFinish.release(100);
        pool.shutdownNow();
    }

    private final PlatformTransactionManager manager = new PlatformTransactionManager() {
        @Override
        public TransactionStatus getTransaction(TransactionDefinition definition) {
            transactions.incrementAndGet();
            if (failure == Failure.BEGIN) {
                throw new CannotCreateTransactionException("연결 없음");
            }
            return new SimpleTransactionStatus();
        }

        @Override
        public void commit(TransactionStatus status) {
            if (failure == Failure.COMMIT) {
                throw new TransactionSystemException("커밋 실패");
            }
        }

        @Override
        public void rollback(TransactionStatus status) {
        }
    };

    private DonationLookupRequestService service(Integer limit) {
        return new DonationLookupRequestService(orders, new DonationWebhookProperties(null, limit), manager,
                Clock.systemUTC());
    }

    private static WebhookNotice notice() {
        return new WebhookNotice(UUID.randomUUID().toString(), "tgen_key", "CANCELED");
    }

    /** 저장하는 도중에 멈춘 요청 {@code count}개를 만든다. */
    private List<Future<?>> occupy(DonationLookupRequestService service, int count) throws InterruptedException {
        hold = true;
        storing.drainPermits();
        List<Future<?>> running = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            running.add(pool.submit(() -> service.request(notice())));
        }
        assertThat(storing.tryAcquire(count, 10, TimeUnit.SECONDS)).as("동시에 저장 중인 요청 " + count + "개").isTrue();
        return running;
    }

    private void finish(List<Future<?>> running) throws Exception {
        mayFinish.release(running.size());
        for (Future<?> request : running) {
            request.get(10, TimeUnit.SECONDS);
        }
        hold = false;
    }

    /** 지금 정확히 {@code limit}개까지만 받는다. */
    private void assertAcceptsExactly(int limit, DonationLookupRequestService service) throws Exception {
        List<Future<?>> running = occupy(service, limit);
        int before = transactions.get();
        hold = false; // 한도를 지키지 않으면 멈추지 않고 저장돼 바로 드러난다
        for (int i = 0; i < 20; i++) {
            assertThatThrownBy(() -> service.request(notice())).as("거부 %d회 뒤", i)
                    .isInstanceOf(LookupRequestBusyException.class);
        }
        assertThat(transactions).as("거부된 요청은 트랜잭션을 시작하지 않는다").hasValue(before);
        finish(running);
    }

    @Test
    void theDefaultLimitIsTwoAndRejectionsNeverRaiseIt() throws Exception {
        DonationLookupRequestService service = service(null);

        assertAcceptsExactly(DEFAULT_LIMIT, service);
        assertAcceptsExactly(DEFAULT_LIMIT, service);
    }

    @Test
    void theLimitIsConfigurable() throws Exception {
        assertAcceptsExactly(1, service(1));
        assertAcceptsExactly(5, service(5));
    }

    @ParameterizedTest
    @EnumSource(Failure.class)
    void everyOutcomeReturnsThePermitOnce(Failure outcome) throws Exception {
        DonationLookupRequestService service = service(null);
        failure = outcome;
        for (int i = 0; i < 5; i++) {
            if (outcome == Failure.NONE) {
                service.request(notice());
            } else {
                assertThatThrownBy(() -> service.request(notice())).isNotInstanceOf(LookupRequestBusyException.class);
            }
        }
        failure = Failure.NONE;

        assertAcceptsExactly(DEFAULT_LIMIT, service);
    }

    /** 저장된 주문과 같을 수 없는 값은 한도가 찼어도 지금처럼 무시하고, DB를 쓰지 않는다. */
    @Test
    void identifiersThatCannotMatchNeedNeitherAPermitNorATransaction() throws Exception {
        DonationLookupRequestService service = service(null);
        List<Future<?>> running = occupy(service, DEFAULT_LIMIT);
        int before = transactions.get();

        service.request(new WebhookNotice("MC4wNjY3NDk2", "tgen_key", "CANCELED"));
        service.request(new WebhookNotice(UUID.randomUUID().toString(), "tgen key", "CANCELED"));

        assertThat(transactions).hasValue(before);
        finish(running);
    }
}
