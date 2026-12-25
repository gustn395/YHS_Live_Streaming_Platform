package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.MessageType;
import com.yhs.livestreaming.chat.out.ChatMessageRepositoryAdapter;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 후원 메시지 저장의 실제 트랜잭션 경계와 동시성(CH-T030·CH-T031, CH-D074). 커밋을 붙잡거나 실패시키는 일은 커밋 때 실행되는 지연 제약
 * 트리거로 한다. 순서는 잠금 대기 확인과 대역으로 고정하고 시간 지연에 기대지 않는다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate", "chat.message.lock-timeout=30s"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class ChatDonationPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final long WAIT_SECONDS = 10;
    private static final Duration PERIOD = Duration.ofDays(30);
    private static final Instant T0 = Instant.parse("2026-12-25T09:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long DONOR = 20L;
    private static final long COMMIT_GATE = 987_654_321L;

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);
    private final AtomicReference<Instant> now = new AtomicReference<>(T0);
    private final List<Long> visibleRowsAtPublish = new CopyOnWriteArrayList<>();
    private final ExecutorService executor = Executors.newFixedThreadPool(3);

    @BeforeEach
    void setUp() {
        given(broadcasts.findStatus(anyLong())).willReturn(Optional.of(
                new BroadcastStatusView(BROADCAST, 1L, BroadcastState.LIVE, null, "a".repeat(32))));
        given(members.findById(DONOR)).willReturn(Optional.of(
                new MemberSummary(DONOR, "후원자01", "USER", MemberAccountStatus.ACTIVE)));
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        assertThat(executor.awaitTermination(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        jdbc.execute("DROP TRIGGER IF EXISTS test_on_commit ON chat_messages");
        jdbc.execute("DROP FUNCTION IF EXISTS test_on_commit()");
        jdbc.update("DELETE FROM chat_messages");
    }

    private ChatDonationService service(ChatMessageRepository messages) {
        Clock clock = new Clock() {
            @Override
            public Instant instant() {
                return now.get();
            }

            @Override
            public java.time.ZoneId getZone() {
                return ZoneOffset.UTC;
            }

            @Override
            public Clock withZone(java.time.ZoneId zone) {
                throw new UnsupportedOperationException();
            }
        };
        // 발행은 트랜잭션 밖이라 다른 연결에서 행 수를 센다. 커밋 전이면 0이다
        return new ChatDonationService(messages, broadcasts, members, item -> visibleRowsAtPublish.add(count()),
                new ChatRetentionProperties(PERIOD), transactionManager, clock);
    }

    private static DonationCompletedEvent event(long donationId, Instant occurredAt) {
        return new DonationCompletedEvent(UUID.randomUUID(), donationId, UUID.randomUUID(), BROADCAST, DONOR, 1L, 5_000,
                "응원", occurredAt);
    }

    private long count() {
        return jdbc.queryForObject("SELECT count(*) FROM chat_messages", Long.class);
    }

    /** 저장 트랜잭션의 COMMIT이 처리되는 동안 {@code body}를 실행한다. */
    private void onCommit(String body) {
        jdbc.execute("CREATE FUNCTION test_on_commit() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN " + body
                + " RETURN NULL; END $$");
        jdbc.execute("CREATE CONSTRAINT TRIGGER test_on_commit AFTER INSERT ON chat_messages "
                + "DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION test_on_commit()");
    }

    private void awaitAdvisoryWaiters(int count) throws InterruptedException {
        long limit = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_SECONDS);
        while (System.nanoTime() < limit) {
            if (jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                    + "AND wait_event = 'advisory'", Long.class) >= count) {
                return;
            }
            Thread.sleep(10); // 상태 확인 간격일 뿐 순서는 대기 확인으로 정한다
        }
        throw new IllegalStateException("잠금 대기 확인 제한 시간 초과");
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(WAIT_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("대기 제한 시간 초과");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** 다른 트랜잭션이 {@code work}의 잠금을 {@code release}까지 쥐고 있게 한다. */
    private CompletableFuture<Void> hold(Runnable work, CountDownLatch release) {
        CountDownLatch held = new CountDownLatch(1);
        CompletableFuture<Void> holder = CompletableFuture.runAsync(() ->
                new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
                    work.run();
                    held.countDown();
                    await(release);
                }), executor);
        await(held);
        return holder;
    }

    // ---- 커밋 경계 (CH-T030) ----

    @Test
    void successIsNotReturnedOrPublishedWhileTheCommitIsStillRunning() throws Exception {
        onCommit("PERFORM pg_advisory_xact_lock(" + COMMIT_GATE + ");");
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = hold(() -> jdbc.queryForList("SELECT pg_advisory_xact_lock(" + COMMIT_GATE
                + ")"), release);

        CompletableFuture<DonationDeliveryResult> result = CompletableFuture.supplyAsync(
                () -> service(repository).consume(event(1L, T0)), executor);
        awaitAdvisoryWaiters(1); // INSERT는 끝났고 COMMIT이 멈춰 있다

        assertThat(result).isNotDone();
        assertThat(count()).isZero();
        assertThat(visibleRowsAtPublish).isEmpty();

        release.countDown();
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);
        assertThat(result.get(WAIT_SECONDS, TimeUnit.SECONDS)).isEqualTo(DonationDeliveryResult.CREATED);
        assertThat(visibleRowsAtPublish).containsExactly(1L); // 발행할 때 이미 커밋돼 다른 연결에서 보인다
    }

    @Test
    void commitFailureIsThrownInsteadOfSuccessAndNextDeliveryStores() {
        onCommit("RAISE EXCEPTION 'commit refused';");

        assertThatThrownBy(() -> service(repository).consume(event(1L, T0))).isInstanceOf(RuntimeException.class);
        assertThat(count()).isZero();
        assertThat(visibleRowsAtPublish).isEmpty();

        jdbc.execute("DROP TRIGGER test_on_commit ON chat_messages");
        assertThat(service(repository).consume(event(1L, T0))).isEqualTo(DonationDeliveryResult.CREATED);
    }

    @Test
    void storesDonorAmountAndContent() {
        service(repository).consume(event(1L, T0.minusSeconds(5)));

        assertThat(repository.findByDonationId(1L)).hasValueSatisfying(message -> {
            assertThat(message.getMessageType()).isEqualTo(MessageType.DONATION);
            assertThat(message.getSenderId()).isEqualTo(DONOR);
            assertThat(message.getDonationAmount()).isEqualTo(5_000L);
            assertThat(message.visibleContent()).contains("응원");
            assertThat(message.getCreatedAt()).isEqualTo(T0);
        });
    }

    // ---- 멱등·만료 (CH-T031) ----

    @Test
    void concurrentDeliveriesOfTheSameDonationStoreAndPublishOnce() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CompletableFuture<Void> holder = hold(() -> repository.lockBroadcast(BROADCAST), release);
        CompletableFuture<DonationDeliveryResult> first = CompletableFuture.supplyAsync(
                () -> service(repository).consume(event(1L, T0)), executor);
        CompletableFuture<DonationDeliveryResult> second = CompletableFuture.supplyAsync(
                () -> service(repository).consume(event(1L, T0)), executor);
        awaitAdvisoryWaiters(2); // 두 전달이 모두 방송 잠금을 기다린다
        release.countDown();
        holder.get(WAIT_SECONDS, TimeUnit.SECONDS);

        assertThat(List.of(first.get(WAIT_SECONDS, TimeUnit.SECONDS), second.get(WAIT_SECONDS, TimeUnit.SECONDS)))
                .containsExactlyInAnyOrder(DonationDeliveryResult.CREATED, DonationDeliveryResult.ALREADY_EXISTS);
        assertThat(count()).isEqualTo(1);
        assertThat(visibleRowsAtPublish).hasSize(1);
    }

    @Test
    void logicallyDeletedMessageIsNotRevived() {
        service(repository).consume(event(1L, T0));
        long id = repository.findByDonationId(1L).orElseThrow().getId();
        new TransactionTemplate(transactionManager).executeWithoutResult(
                status -> repository.markDeleted(BROADCAST, id, T0));

        assertThat(service(repository).consume(event(1L, T0))).isEqualTo(DonationDeliveryResult.ALREADY_EXISTS);
        assertThat(repository.findByDonationId(1L).orElseThrow().isDeleted()).isTrue();
        assertThat(count()).isEqualTo(1);
    }

    @Test
    void messageRemovedByExpiryJustBeforeTheLookupIsNotRecreated() {
        service(repository).consume(event(1L, T0));
        now.set(T0.plus(PERIOD).minusNanos(1_000)); // 시각을 조회보다 먼저 읽으면 아직 만료가 아니다
        ChatMessageRepository expiringBeforeLookup = (ChatMessageRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{ChatMessageRepository.class}, (proxy, method, args) -> {
                    if (method.getName().equals("findByDonationId")) {
                        now.set(T0.plus(PERIOD));
                        CompletableFuture.runAsync(() -> new TransactionTemplate(transactionManager)
                                .executeWithoutResult(status -> repository.deleteExpired(T0, 10)), executor)
                                .get(WAIT_SECONDS, TimeUnit.SECONDS);
                    }
                    try {
                        return method.invoke(repository, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });

        assertThat(service(expiringBeforeLookup).consume(event(1L, T0))).isEqualTo(DonationDeliveryResult.REJECTED);
        assertThat(count()).isZero();
    }
}
