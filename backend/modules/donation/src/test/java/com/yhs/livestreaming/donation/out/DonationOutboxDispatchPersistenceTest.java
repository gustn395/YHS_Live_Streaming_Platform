package com.yhs.livestreaming.donation.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.donation.app.DonationOutboxDispatchService;
import com.yhs.livestreaming.donation.app.DonationOutboxProperties;
import com.yhs.livestreaming.donation.app.DonationOutboxRepository;
import com.yhs.livestreaming.donation.app.UnreadableDonationEventException;
import com.yhs.livestreaming.donation.app.api.DonationCompletedConsumer;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import com.yhs.livestreaming.donation.app.api.DonationDeliveryResult;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * DN-T016·T025·T026·T028·T056~T060: Outbox 전달을 실제 PostgreSQL과 소비자 대역으로 본다. 시계를 직접 움직이고, 재시작은 전달 서비스를 새로 만들어
 * 흉내 낸다(상태가 DB에만 있어야 이어진다).
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(DonationOutboxRepositoryAdapter.class)
@Testcontainers
@ExtendWith(OutputCaptureExtension.class)
class DonationOutboxDispatchPersistenceTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant START = Instant.parse("2026-12-25T03:00:00.123456Z");
    private static final Duration DAY = Duration.ofHours(24);
    private static final String SECRET = "비밀 후원 메시지";

    @Autowired
    private DonationOutboxRepository outbox;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private Instant now = START;
    private final Clock clock = ((InstantSource) () -> now).withZone(ZoneOffset.UTC);
    private final List<DonationCompletedEvent> consumed = new ArrayList<>();
    private Function<DonationCompletedEvent, DonationDeliveryResult> behavior = event -> DonationDeliveryResult.CREATED;
    private DonationOutboxDispatchService dispatcher;

    @AfterEach
    void cleanUp() {
        jdbc.execute("ALTER TABLE donation_outbox DROP CONSTRAINT IF EXISTS test_no_sent");
        jdbc.update("DELETE FROM donation_outbox");
        jdbc.update("DELETE FROM donations");
        jdbc.update("DELETE FROM donation_orders");
    }

    private DonationOutboxDispatchService newDispatcher(Integer batchSize, boolean withConsumer) {
        return newDispatcher(outbox, batchSize, withConsumer);
    }

    private DonationOutboxDispatchService newDispatcher(DonationOutboxRepository repository, Integer batchSize,
                                                        boolean withConsumer) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (withConsumer) {
            beans.addBean("consumer", (DonationCompletedConsumer) event -> {
                consumed.add(event);
                return behavior.apply(event);
            });
        }
        return new DonationOutboxDispatchService(repository, beans.getBeanProvider(DonationCompletedConsumer.class),
                new DonationOutboxProperties(null, batchSize, null, null, null), transactions, clock);
    }

    private void dispatch() {
        if (dispatcher == null) {
            dispatcher = newDispatcher(null, true);
        }
        dispatcher.dispatch();
    }

    /** 실제 저장소에 넘기는 대역. 일부 메서드만 바꿔 특정 시점의 장애를 만든다. */
    private DonationOutboxRepository interceptedOutbox() {
        return mock(DonationOutboxRepository.class, delegatesTo(outbox));
    }

    private void restart() {
        dispatcher = newDispatcher(null, true);
    }

    /** 지금 확정된 후원의 이벤트. */
    private DonationCompletedEvent event() {
        return event(now);
    }

    private DonationCompletedEvent event(Instant completedAt) {
        UUID orderId = UUID.randomUUID();
        OffsetDateTime at = completedAt.atOffset(ZoneOffset.UTC);
        Long orderPk = jdbc.queryForObject("INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, "
                + "donor_id, recipient_id, amount, message, status, expires_at, created_at, updated_at) VALUES "
                + "(?, gen_random_uuid(), 7, 42, 9, 5000, ?, 'COMPLETED', ?, ?, ?) RETURNING id", Long.class, orderId,
                SECRET, at, at, at);
        Long donationId = jdbc.queryForObject("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, "
                + "amount, message, completed_at) VALUES (?, 7, 42, 9, 5000, ?, ?) RETURNING id", Long.class, orderPk,
                SECRET, at);
        DonationCompletedEvent event = new DonationCompletedEvent(UUID.randomUUID(), donationId, orderId, 7, 42, 9,
                5_000, SECRET, completedAt);
        new TransactionTemplate(transactions).executeWithoutResult(status -> outbox.append(event));
        return event;
    }

    private Map<String, Object> row(DonationCompletedEvent event) {
        return jdbc.queryForMap("SELECT status, attempt_count, failure_reason, sent_at IS NOT NULL AS sent, "
                + "extract(epoch FROM next_attempt_at - created_at)::bigint AS next_after FROM donation_outbox "
                + "WHERE id = ?", event.eventId());
    }

    private String status(DonationCompletedEvent event) {
        return (String) row(event).get("status");
    }

    private void assertFailed(DonationCompletedEvent event, String reason) {
        assertThat(row(event)).containsEntry("status", "FAILED").containsEntry("failure_reason", reason)
                .containsEntry("sent", false);
    }

    private void failing() {
        behavior = event -> {
            throw new IllegalStateException(event.message());
        };
    }

    private static int count(CapturedOutput output, String text) {
        return output.getAll().split(java.util.regex.Pattern.quote(text), -1).length - 1;
    }

    // ── 결과 처리(DN-T025) ──

    @ParameterizedTest
    @EnumSource(value = DonationDeliveryResult.class, names = {"CREATED", "ALREADY_EXISTS"})
    void confirmedDeliveryBecomesSentAndIsNotDeliveredAgain(DonationDeliveryResult result) {
        DonationCompletedEvent event = event();
        behavior = received -> result;

        dispatch();
        now = now.plus(Duration.ofHours(1));
        dispatch();

        assertThat(consumed).containsExactly(event);
        assertThat(row(event)).containsEntry("status", "SENT").containsEntry("sent", true)
                .containsEntry("attempt_count", 1).containsEntry("failure_reason", null);
    }

    @Test
    void anEventWithoutAMessageIsDeliveredAsNull() {
        DonationCompletedEvent event = event();
        jdbc.update("UPDATE donation_outbox SET payload = jsonb_set(payload, '{message}', 'null')");

        dispatch();

        assertThat(consumed).singleElement().satisfies(received -> {
            assertThat(received.eventId()).isEqualTo(event.eventId());
            assertThat(received.message()).isNull();
        });
    }

    @Test
    void anExceptionKeepsTheRowPendingWithoutLeakingTheMessage(CapturedOutput output) {
        DonationCompletedEvent event = event();
        failing();

        dispatch();

        assertThat(row(event)).containsEntry("status", "PENDING").containsEntry("attempt_count", 1)
                .containsEntry("next_after", 5L);
        assertThat(output.getAll()).contains(event.eventId().toString(), "IllegalStateException").doesNotContain(SECRET);
    }

    @Test
    void aNullResultIsRetriedAndLoggedAsAContractViolation(CapturedOutput output) {
        DonationCompletedEvent event = event();
        behavior = received -> null;

        dispatch();

        assertThat(status(event)).isEqualTo("PENDING");
        assertThat(output.getAll()).contains("계약 위반", event.eventId().toString());

        behavior = received -> DonationDeliveryResult.CREATED;
        now = now.plusSeconds(5);
        dispatch();
        assertThat(status(event)).isEqualTo("SENT");
    }

    @Test
    void rejectionEndsTheDelivery(CapturedOutput output) {
        DonationCompletedEvent event = event();
        behavior = received -> DonationDeliveryResult.REJECTED;

        dispatch();
        now = now.plus(Duration.ofHours(1));
        dispatch();

        assertThat(consumed).hasSize(1);
        assertFailed(event, "REJECTED");
        assertThat(output.getAll()).contains("WARN", "REJECTED", event.eventId().toString());
    }

    /** 호출하는 동안 다른 연결이 같은 행을 바로 잠글 수 있고, 시도 기록은 이미 커밋돼 있다. */
    @Test
    void theConsumerIsCalledWithoutATransactionOrARowLock() {
        DonationCompletedEvent event = event();
        List<Object> seen = new ArrayList<>();
        behavior = received -> {
            seen.add(TransactionSynchronizationManager.isActualTransactionActive());
            seen.add(jdbc.queryForObject("SELECT attempt_count FROM donation_outbox WHERE id = ? FOR UPDATE NOWAIT",
                    Integer.class, event.eventId()));
            return DonationDeliveryResult.CREATED;
        };

        dispatch();

        assertThat(seen).containsExactly(false, 1);
        assertThat(status(event)).isEqualTo("SENT");
    }

    /** 소비자는 저장했는데 SENT 저장만 실패한 경우. */
    @Test
    void aFailureToSaveSentIsRedeliveredAndEndsWithAlreadyExists() {
        DonationCompletedEvent event = event();
        jdbc.execute("ALTER TABLE donation_outbox ADD CONSTRAINT test_no_sent CHECK (status <> 'SENT')");
        dispatch();
        assertThat(status(event)).isEqualTo("PENDING");

        jdbc.execute("ALTER TABLE donation_outbox DROP CONSTRAINT test_no_sent");
        behavior = received -> DonationDeliveryResult.ALREADY_EXISTS;
        now = now.plusSeconds(5);
        dispatch();

        assertThat(consumed).containsExactly(event, event);
        assertThat(status(event)).isEqualTo("SENT");
    }

    /** 소비자가 끝난 직후 서버가 꺼진 경우. 결과 저장에서 난 Error는 전달기가 잡지 않으므로 그 자리에서 끊긴다. */
    @Test
    void aCrashDuringDeliveryIsRedeliveredAfterRestart() {
        DonationCompletedEvent event = event();
        DonationOutboxRepository crashing = interceptedOutbox();
        doThrow(new AssertionError("서버 종료")).when(crashing).markSent(any(), any());
        dispatcher = newDispatcher(crashing, null, true);
        assertThatThrownBy(this::dispatch).isInstanceOf(AssertionError.class);
        assertThat(row(event)).containsEntry("status", "PENDING").containsEntry("attempt_count", 1);

        restart();
        behavior = received -> DonationDeliveryResult.ALREADY_EXISTS;
        now = now.plusSeconds(5);
        dispatch();

        assertThat(status(event)).isEqualTo("SENT");
    }

    // ── 재시도와 기한(DN-T016·T026·T056) ──

    @Test
    void retriesBackOffAndSurviveARestart() {
        DonationCompletedEvent event = event();
        failing();
        dispatch();
        now = now.plusSeconds(4);
        dispatch();
        assertThat(consumed).hasSize(1);

        restart();
        dispatch();
        assertThat(consumed).hasSize(1);
        now = now.plusSeconds(1);
        dispatch();

        assertThat(consumed).hasSize(2);
        assertThat(row(event)).containsEntry("attempt_count", 2).containsEntry("next_after", 15L);
    }

    @Test
    void theDeadlineCountsFromCreationEvenAfterRetriesAndRestart(CapturedOutput output) {
        DonationCompletedEvent event = event();
        failing();
        dispatch();

        now = START.plus(DAY).minusMillis(1);
        restart();
        dispatch();
        assertThat(consumed).hasSize(2);

        now = START.plus(DAY);
        dispatch(); // 다음 시도 시각은 아직 오지 않았다
        assertThat(consumed).hasSize(2);
        assertFailed(event, "EXPIRED");
        assertThat(output.getAll()).contains("WARN", "EXPIRED", event.eventId().toString()).doesNotContain(SECRET);
    }

    /** 대상을 고른 뒤 앞 이벤트가 오래 걸려 기한이 지난 경우. */
    @Test
    void anEventThatExpiresAfterSelectionIsNotDelivered() {
        DonationCompletedEvent first = event(START.minus(DAY).plusSeconds(1));
        DonationCompletedEvent second = event(START.minus(DAY).plusSeconds(2));
        behavior = received -> {
            now = now.plusSeconds(3);
            return DonationDeliveryResult.CREATED;
        };

        dispatch();

        assertThat(consumed).containsExactly(first);
        assertThat(status(first)).isEqualTo("SENT"); // 기한 안에 시작했으므로 기한 뒤에 끝나도 성공이다
        assertFailed(second, "EXPIRED");
    }

    /** 시도를 기록한 뒤 페이로드를 읽는 동안 기한이 지난 경우. 호출 직전 검사만 막을 수 있다. */
    @Test
    void anEventThatExpiresWhileBeingReadIsNotDelivered() {
        DonationCompletedEvent event = event(START.minus(DAY).plusSeconds(1));
        DonationOutboxRepository slow = interceptedOutbox();
        doAnswer(call -> {
            now = now.plusSeconds(1);
            return outbox.read(event.eventId());
        }).when(slow).read(event.eventId());
        dispatcher = newDispatcher(slow, null, true);

        dispatch();

        assertThat(consumed).isEmpty();
        assertFailed(event, "EXPIRED");
    }

    /** 같은 행의 조회 실패 로그도 시도 횟수가 2의 거듭제곱일 때만 남는다. */
    @Test
    void repeatedReadFailuresAreRetriedWithoutFloodingTheLog(CapturedOutput output) {
        DonationCompletedEvent event = event();
        DonationOutboxRepository broken = interceptedOutbox();
        doThrow(new IllegalStateException(SECRET)).when(broken).read(event.eventId());
        dispatcher = newDispatcher(broken, null, true);

        for (int i = 0; i < 3; i++) {
            dispatch();
            now = now.plusSeconds(60);
        }

        assertThat(consumed).isEmpty();
        assertThat(row(event)).containsEntry("status", "PENDING").containsEntry("attempt_count", 3);
        assertThat(output.getAll().split("이벤트 조회 실패", -1)).as("1·2번째만").hasSize(3);
        assertThat(output.getAll()).doesNotContain(SECRET);
    }

    @Test
    void expiredRowsEndEvenWhenNewEventsFillTheBatch() {
        dispatcher = newDispatcher(2, true);
        List<DonationCompletedEvent> expired = List.of(event(START.minus(DAY)), event(START.minus(DAY.plusHours(1))));
        jdbc.update("UPDATE donation_outbox SET attempt_count = 9, next_attempt_at = ?",
                START.plus(DAY).atOffset(ZoneOffset.UTC));
        List<DonationCompletedEvent> fresh = List.of(event(), event(), event());

        dispatch();

        assertThat(expired).allSatisfy(event -> assertFailed(event, "EXPIRED"));
        assertThat(consumed).hasSize(2).isSubsetOf(fresh);
    }

    // ── 순서·상한·격리(DN-T057) ──

    @Test
    void oneFailureDoesNotStopTheOthers() {
        DonationCompletedEvent bad = event();
        List<DonationCompletedEvent> good = List.of(event(), event());
        behavior = received -> {
            if (received.equals(bad)) {
                throw new IllegalStateException("boom");
            }
            return DonationDeliveryResult.CREATED;
        };

        dispatch();

        assertThat(good).allSatisfy(event -> assertThat(status(event)).isEqualTo("SENT"));
        assertThat(status(bad)).isEqualTo("PENDING");
    }

    /** 소비자가 던진 Error도 그 이벤트만 실패시키고, 메시지를 로그에 남기지 않는다. */
    @Test
    void anErrorFromTheConsumerDoesNotStopTheOthers(CapturedOutput output) {
        DonationCompletedEvent bad = event();
        DonationCompletedEvent good = event();
        behavior = received -> {
            if (received.equals(bad)) {
                throw new NoClassDefFoundError(SECRET);
            }
            return DonationDeliveryResult.CREATED;
        };

        dispatch();

        assertThat(status(good)).isEqualTo("SENT");
        assertThat(row(bad)).containsEntry("status", "PENDING").containsEntry("attempt_count", 1);
        assertThat(output.getAll()).contains("NoClassDefFoundError").doesNotContain(SECRET);
    }

    @Test
    void newEventsUseTheWholeCycleWhenThereAreNoRetries() {
        for (int i = 0; i < 6; i++) {
            event();
        }

        dispatch();

        assertThat(consumed).hasSize(6);
    }

    @Test
    void newEventsGoFirstButEveryFifthTurnIsARetry() {
        List<DonationCompletedEvent> retries = List.of(event(), event());
        failing();
        dispatch();
        consumed.clear();
        now = now.plusSeconds(5);
        for (int i = 0; i < 6; i++) {
            event();
        }
        restart(); // 순번을 처음부터 센다
        behavior = received -> DonationDeliveryResult.CREATED;

        dispatch();

        // 신규 4, 재시도 1, 신규 2, 그리고 신규가 끝나 남은 재시도 1
        assertThat(consumed.stream().map(retries::contains))
                .containsExactly(false, false, false, false, true, false, false, true);
    }

    @Test
    void theBatchLimitCoversNewEventsAndRetriesTogether() {
        for (int i = 0; i < 3; i++) {
            event();
        }
        failing();
        dispatch();
        consumed.clear();
        now = now.plusSeconds(5);
        for (int i = 0; i < 3; i++) {
            event();
        }
        dispatcher = newDispatcher(4, true);

        dispatch();

        assertThat(consumed).hasSize(4);
    }

    @Test
    void aCycleStartsNoNewDeliveryAfterTheTimeLimit() {
        for (int i = 0; i < 5; i++) {
            event();
        }
        behavior = received -> {
            now = now.plusSeconds(5);
            return DonationDeliveryResult.CREATED;
        };

        dispatch();

        assertThat(consumed).hasSize(2);
    }

    /** 호출이 느려 한 주기에 1건만 처리하고 신규가 끊임없이 들어와도 재시도 차례가 온다. */
    @Test
    void retriesAreNotStarvedByAContinuousStreamOfNewEvents() {
        DonationCompletedEvent retry = event();
        failing();
        dispatch();
        event();
        event();
        behavior = received -> {
            now = now.plusSeconds(11);
            event();
            return DonationDeliveryResult.CREATED;
        };
        now = now.plusSeconds(5);

        for (int cycle = 0; cycle < 5; cycle++) {
            dispatch();
        }

        assertThat(status(retry)).isEqualTo("SENT");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM donation_outbox WHERE status = 'PENDING' AND "
                + "attempt_count = 0", Integer.class)).isPositive(); // 신규가 바닥나서 온 차례가 아니다
    }

    // ── 취소(DN-T058) ──

    @ParameterizedTest
    @ValueSource(strings = {"UPDATE donations SET canceled_at = now()",
            "UPDATE donation_orders SET status = 'REFUNDED'",
            "UPDATE donation_orders SET partial_canceled_at = now()"})
    void aCanceledDonationIsNotDelivered(String cancel, CapturedOutput output) {
        DonationCompletedEvent event = event();
        jdbc.update(cancel);

        dispatch();

        assertThat(consumed).isEmpty();
        assertFailed(event, "CANCELED");
        assertThat(output.getAll()).contains("WARN", "CANCELED", event.eventId().toString());
    }

    @Test
    void cancellationIsTheReasonWhenTheDeadlineHasAlsoPassed() {
        DonationCompletedEvent canceled = event();
        jdbc.update("UPDATE donation_orders SET partial_canceled_at = now()");
        DonationCompletedEvent expired = event();
        now = now.plus(DAY);

        dispatch();

        assertFailed(canceled, "CANCELED");
        assertFailed(expired, "EXPIRED");
    }

    @Test
    void cancellationAfterDeliveryDoesNotChangeASentRow() {
        DonationCompletedEvent event = event();
        dispatch();
        jdbc.update("UPDATE donation_orders SET status = 'REFUNDED'");
        now = now.plus(DAY);

        dispatch();

        assertThat(status(event)).isEqualTo("SENT");
    }

    /** DN-T028 */
    @Test
    void deliveryOutcomesNeverChangeTheOrderOrTheDonation() {
        event();
        String snapshot = "SELECT (SELECT json_agg(o) FROM donation_orders o)::text || (SELECT json_agg(d) FROM donations d)::text";
        String before = jdbc.queryForObject(snapshot, String.class);
        failing();
        dispatch();
        now = now.plus(DAY);
        dispatch();

        assertThat(jdbc.queryForObject(snapshot, String.class)).isEqualTo(before);
    }

    // ── 소비자가 없을 때(DN-T059) ──

    @Test
    void withoutAConsumerNothingChangesAndDeliveryResumesOnceItExists() {
        DonationCompletedEvent old = event();
        now = now.plus(DAY);
        DonationCompletedEvent recent = event();
        DonationOutboxDispatchService held = newDispatcher(null, false);

        held.dispatch();

        assertThat(held.hasConsumer()).isFalse();
        assertThat(List.of(old, recent)).allSatisfy(event -> assertThat(row(event)).containsEntry("status", "PENDING")
                .containsEntry("attempt_count", 0).containsEntry("next_after", 0L));

        restart();
        assertThat(dispatcher.hasConsumer()).isTrue();
        dispatch();
        assertFailed(old, "EXPIRED");
        assertThat(status(recent)).isEqualTo("SENT");
    }

    // ── 읽을 수 없는 페이로드(DN-T060) ──

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE donation_outbox SET payload_version = 2",
            "UPDATE donation_outbox SET event_type = 'Other'",
            "UPDATE donation_outbox SET payload = payload - 'amount'",
            "UPDATE donation_outbox SET payload = payload - 'message'",
            "UPDATE donation_outbox SET payload = jsonb_set(payload, '{amount}', '\"비밀 후원 메시지\"')",
            "UPDATE donation_outbox SET payload = jsonb_set(payload, '{orderId}', '\"비밀 후원 메시지\"')",
            "UPDATE donation_outbox SET payload = jsonb_set(payload, '{occurredAt}', '\"비밀 후원 메시지\"')",
            "UPDATE donation_outbox SET payload = jsonb_set(payload, '{message}', '{\"a\": \"비밀 후원 메시지\"}')",
            "UPDATE donation_outbox SET payload = jsonb_set(payload, '{eventId}', to_jsonb(gen_random_uuid()::text))",
            "UPDATE donation_outbox SET payload = '[\"비밀 후원 메시지\"]'"})
    void anUnreadablePayloadIsRetriedWithoutCallingTheConsumerOrLeakingIt(String corrupt, CapturedOutput output) {
        DonationCompletedEvent event = event();
        String original = jdbc.queryForObject("SELECT payload::text FROM donation_outbox", String.class);
        jdbc.update(corrupt);
        DonationCompletedEvent healthy = event();

        dispatch();

        assertThat(consumed).containsExactly(healthy);
        // 일정과 횟수는 읽기 실패와 관계없이 남는다
        assertThat(row(event)).containsEntry("status", "PENDING").containsEntry("attempt_count", 1)
                .containsEntry("next_after", 5L);
        assertThat(output.getAll()).contains("ERROR", event.eventId().toString()).doesNotContain(SECRET);
        assertThatThrownBy(() -> outbox.read(event.eventId())).isInstanceOf(UnreadableDonationEventException.class)
                .hasNoCause().hasMessageNotContaining(SECRET);

        jdbc.update("UPDATE donation_outbox SET payload_version = 1, event_type = 'DonationCompletedEvent', "
                + "payload = ?::jsonb WHERE id = ?", original, event.eventId());
        now = now.plusSeconds(5);
        dispatch();
        assertThat(consumed).containsExactly(healthy, event);
    }

    @Test
    void anUnreadablePayloadEndsAtTheDeadlineWithFewErrorLogs(CapturedOutput output) {
        DonationCompletedEvent event = event();
        jdbc.update("UPDATE donation_outbox SET payload_version = 2");

        for (; now.isBefore(START.plus(DAY)); now = now.plusSeconds(600)) {
            dispatch();
        }
        dispatch();

        assertFailed(event, "EXPIRED");
        assertThat((Integer) row(event).get("attempt_count")).isGreaterThan(100);
        assertThat(count(output, "읽을 수 없는")).isBetween(1, 8);
    }

    // ── 스키마 ──

    @ParameterizedTest
    @ValueSource(strings = {"SET status = 'FAILED'", "SET failure_reason = 'EXPIRED'",
            "SET status = 'FAILED', failure_reason = 'OTHER'", "SET status = 'SENT'", "SET sent_at = now()"})
    void theSchemaRejectsInconsistentDeliveryStates(String change) {
        event();

        assertThatThrownBy(() -> jdbc.update("UPDATE donation_outbox " + change))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
