package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationOutboxRepository;
import com.yhs.livestreaming.donation.app.DueDelivery;
import com.yhs.livestreaming.donation.app.EndedDelivery;
import com.yhs.livestreaming.donation.app.OutboxFailureReason;
import com.yhs.livestreaming.donation.app.UnreadableDonationEventException;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link DonationOutboxRepository}의 PostgreSQL 구현. 페이로드 JSON은 DB 함수로 만들고 읽어 JSON 라이브러리 버전에 기대지 않는다. 필드 이름은
 * {@link DonationCompletedEvent}와 같고, 바꾸면 {@link DonationCompletedEvent#PAYLOAD_VERSION}을 올린다.
 */
@Repository
public class DonationOutboxRepositoryAdapter implements DonationOutboxRepository {

    private static final String INSERT = """
            INSERT INTO donation_outbox (id, event_type, payload_version, donation_id, payload, status, attempt_count,
                                         next_attempt_at, created_at)
            VALUES (?, ?, ?, ?,
                    jsonb_build_object(
                        'eventId', CAST(? AS text), 'donationId', CAST(? AS bigint), 'orderId', CAST(? AS text),
                        'broadcastId', CAST(? AS bigint), 'donorId', CAST(? AS bigint),
                        'recipientId', CAST(? AS bigint), 'amount', CAST(? AS bigint), 'message', CAST(? AS text),
                        'occurredAt', CAST(? AS text)),
                    'PENDING', 0, ?, ?)
            """;

    private static final String EVENT_TYPE = DonationCompletedEvent.class.getSimpleName();
    /** 전액 취소(후원 취소 시각·주문 REFUNDED)나 부분 취소가 감지된 후원(DN-D046 (1)). */
    private static final String CANCELED = """
            (d.canceled_at IS NOT NULL OR o.status = 'REFUNDED' OR o.partial_canceled_at IS NOT NULL)""";
    private static final String END_EXPIRED = """
            WITH due AS MATERIALIZED (
                SELECT id FROM donation_outbox WHERE status = 'PENDING' AND created_at <= ?
                ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED)
            UPDATE donation_outbox x
            SET status = 'FAILED', failure_reason = CASE WHEN %s THEN 'CANCELED' ELSE 'EXPIRED' END
            FROM due, donations d, donation_orders o
            WHERE x.id = due.id AND d.id = x.donation_id AND o.id = d.order_id
            RETURNING x.id, x.failure_reason
            """.formatted(CANCELED);
    private static final String FIND_DUE = """
            SELECT id, attempt_count, created_at FROM donation_outbox
            WHERE status = 'PENDING' AND %s AND next_attempt_at <= ? AND created_at > ?
            ORDER BY next_attempt_at, id LIMIT ?
            """;
    private static final String FIND_DUE_FIRST_ATTEMPTS = FIND_DUE.formatted("attempt_count = 0");
    private static final String FIND_DUE_RETRIES = FIND_DUE.formatted("attempt_count > 0");
    private static final String FAIL_IF_CANCELED = """
            UPDATE donation_outbox x SET status = 'FAILED', failure_reason = 'CANCELED'
            FROM donations d JOIN donation_orders o ON o.id = d.order_id
            WHERE x.id = ? AND x.status = 'PENDING' AND d.id = x.donation_id AND %s
            """.formatted(CANCELED);
    private static final String RESERVE_ATTEMPT = """
            UPDATE donation_outbox SET attempt_count = attempt_count + 1, next_attempt_at = ?
            WHERE id = ? AND status = 'PENDING' AND attempt_count = ?
            """;
    private static final String READ = """
            SELECT event_type, payload_version, payload ->> 'eventId' AS "eventId",
                   payload ->> 'donationId' AS "donationId", payload ->> 'orderId' AS "orderId",
                   payload ->> 'broadcastId' AS "broadcastId", payload ->> 'donorId' AS "donorId",
                   payload ->> 'recipientId' AS "recipientId", payload ->> 'amount' AS "amount",
                   payload ->> 'message' AS "message", jsonb_typeof(payload -> 'message') AS message_type,
                   payload ->> 'occurredAt' AS "occurredAt"
            FROM donation_outbox WHERE id = ?
            """;
    private static final String MARK_SENT = """
            UPDATE donation_outbox SET status = 'SENT', sent_at = ? WHERE id = ? AND status = 'PENDING'
            """;
    private static final String MARK_FAILED = """
            UPDATE donation_outbox SET status = 'FAILED', failure_reason = ? WHERE id = ? AND status = 'PENDING'
            """;

    private final JdbcTemplate jdbc;

    DonationOutboxRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 생성 시각과 첫 시도 시각은 후원 확정 시각이다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(DonationCompletedEvent event) {
        OffsetDateTime createdAt = event.occurredAt().atOffset(ZoneOffset.UTC);
        jdbc.update(INSERT, event.eventId(), EVENT_TYPE,
                DonationCompletedEvent.PAYLOAD_VERSION, event.donationId(),
                event.eventId().toString(), event.donationId(), event.orderId().toString(), event.broadcastId(),
                event.donorId(), event.recipientId(), event.amount(), event.message(), event.occurredAt().toString(),
                createdAt, createdAt);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<EndedDelivery> endExpired(Instant createdAtOrBefore, int limit) {
        return jdbc.query(END_EXPIRED, (row, index) -> new EndedDelivery(row.getObject("id", UUID.class),
                OutboxFailureReason.valueOf(row.getString("failure_reason"))), utc(createdAtOrBefore), limit);
    }

    @Override
    public List<DueDelivery> findDueFirstAttempts(Instant now, Instant createdAfter, int limit) {
        return findDue(FIND_DUE_FIRST_ATTEMPTS, now, createdAfter, limit);
    }

    @Override
    public List<DueDelivery> findDueRetries(Instant now, Instant createdAfter, int limit) {
        return findDue(FIND_DUE_RETRIES, now, createdAfter, limit);
    }

    private List<DueDelivery> findDue(String sql, Instant now, Instant createdAfter, int limit) {
        return jdbc.query(sql, (row, index) -> new DueDelivery(row.getObject("id", UUID.class),
                row.getInt("attempt_count"), row.getObject("created_at", OffsetDateTime.class).toInstant()),
                utc(now), utc(createdAfter), limit);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean failIfCanceled(UUID eventId) {
        return jdbc.update(FAIL_IF_CANCELED, eventId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reserveAttempt(UUID eventId, int attemptCount, Instant nextAttemptAt) {
        return jdbc.update(RESERVE_ATTEMPT, utc(nextAttemptAt), eventId, attemptCount) == 1;
    }

    /** 값은 모두 문자열로 꺼내 Java에서 바꾼다. SQL에서 형변환하면 실패한 값이 DB 오류 메시지에 실린다. */
    @Override
    public DonationCompletedEvent read(UUID eventId) {
        return jdbc.queryForObject(READ, (row, index) -> {
            PayloadReader payload = new PayloadReader(eventId, row);
            if (row.getInt("payload_version") != DonationCompletedEvent.PAYLOAD_VERSION) {
                throw payload.unreadable("payload_version");
            }
            if (!EVENT_TYPE.equals(row.getString("event_type"))) {
                throw payload.unreadable("event_type");
            }
            DonationCompletedEvent event = new DonationCompletedEvent(
                    payload.required("eventId", UUID::fromString), payload.required("donationId", Long::parseLong),
                    payload.required("orderId", UUID::fromString), payload.required("broadcastId", Long::parseLong),
                    payload.required("donorId", Long::parseLong), payload.required("recipientId", Long::parseLong),
                    payload.required("amount", Long::parseLong), payload.message(),
                    payload.required("occurredAt", Instant::parse));
            if (!event.eventId().equals(eventId)) {
                throw payload.unreadable("eventId");
            }
            return event;
        }, eventId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markSent(UUID eventId, Instant sentAt) {
        return jdbc.update(MARK_SENT, utc(sentAt), eventId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markFailed(UUID eventId, OutboxFailureReason reason) {
        return jdbc.update(MARK_FAILED, reason.name(), eventId) == 1;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }

    /** 페이로드 한 행을 읽는다. 오류에는 필드 이름만 담고, 값이 든 원인 예외는 버린다(DN-D047 (3)). */
    private record PayloadReader(UUID eventId, ResultSet row) {

        private <T> T required(String field, Function<String, T> parser) throws SQLException {
            String value = row.getString(field);
            if (value == null) {
                throw unreadable(field);
            }
            try {
                return parser.apply(value);
            } catch (IllegalArgumentException | DateTimeException ex) {
                throw unreadable(field);
            }
        }

        /** 메시지가 없는 후원은 JSON null이다. 필드 자체가 없거나 문자열이 아니면 읽을 수 없는 페이로드다. */
        private String message() throws SQLException {
            String type = row.getString("message_type");
            if (!"string".equals(type) && !"null".equals(type)) {
                throw unreadable("message");
            }
            return row.getString("message");
        }

        private UnreadableDonationEventException unreadable(String field) throws SQLException {
            return new UnreadableDonationEventException(eventId, row.getInt("payload_version"), field);
        }
    }
}
