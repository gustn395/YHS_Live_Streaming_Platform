package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DueLookup;
import com.yhs.livestreaming.donation.app.DuplicateDonationRequestException;
import com.yhs.livestreaming.donation.app.DuplicatePaymentKeyException;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.LookupRequest;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import com.yhs.livestreaming.donation.domain.DonationOrderStatus;
import jakarta.persistence.EntityManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link DonationOrderRepository}의 JPA·PostgreSQL 구현. PostgreSQL 전용 오류 판정은 이 계층에만 둔다. */
@Repository
public class DonationOrderRepositoryAdapter implements DonationOrderRepository {

    static final String IDEMPOTENCY_CONSTRAINT = "uk_donation_orders_donor_client_request";
    private static final String PAYMENT_KEY_CONSTRAINT = "uk_donation_orders_payment_key";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String CLAIM = """
            UPDATE donation_orders SET status = 'APPROVING', payment_key = ?, updated_at = ?
            WHERE order_id = ? AND donor_id = ? AND status = 'PENDING' AND expires_at > ?
            """;
    private static final String MARK_CLAIMED_AT = """
            UPDATE donation_orders SET updated_at = ? WHERE order_id = ? AND status = 'APPROVING'
            """;
    private static final String COMPLETE = """
            UPDATE donation_orders SET status = 'COMPLETED', next_lookup_at = ?, lookup_count = 0, updated_at = ?
            WHERE order_id = ? AND status IN ('APPROVING', 'UNKNOWN') AND partial_canceled_at IS NULL
            """;
    private static final String MARK_APPROVING_UNKNOWN = """
            UPDATE donation_orders SET status = 'UNKNOWN', unknown_since = ?, next_lookup_at = ?, updated_at = ?
            WHERE order_id = ? AND status = 'APPROVING'
            """;
    private static final String FAIL_UNKNOWN = """
            UPDATE donation_orders SET status = 'FAILED', lookup_failure_status = ?, next_lookup_at = NULL,
                webhook_first_received_at = NULL, updated_at = ?
            WHERE order_id = ? AND status = 'UNKNOWN' AND partial_canceled_at IS NULL
            """;
    private static final String REFUND = """
            UPDATE donation_orders SET status = 'REFUNDED', next_lookup_at = NULL, webhook_first_received_at = NULL,
                updated_at = ?
            WHERE order_id = ? AND status IN ('UNKNOWN', 'COMPLETED')
            """;
    private static final String MARK_PARTIALLY_CANCELED = """
            UPDATE donation_orders SET partial_canceled_at = ?
            WHERE order_id = ? AND status IN ('UNKNOWN', 'COMPLETED') AND partial_canceled_at IS NULL
            """;
    /** 처리할 행을 먼저 잠그고 개수를 제한한다. 승인 요청이 잠근 행은 기다리지 않고 다음 주기로 넘긴다. */
    private static final String EXPIRE_PENDING = """
            WITH due AS MATERIALIZED (
                SELECT id FROM donation_orders WHERE status = 'PENDING' AND expires_at <= ?
                ORDER BY expires_at LIMIT ? FOR UPDATE SKIP LOCKED)
            UPDATE donation_orders o SET status = 'EXPIRED', updated_at = ? FROM due WHERE o.id = due.id
            """;
    private static final String MARK_STUCK_UNKNOWN = """
            WITH due AS MATERIALIZED (
                SELECT id FROM donation_orders WHERE status = 'APPROVING' AND updated_at <= ?
                ORDER BY updated_at LIMIT ? FOR UPDATE SKIP LOCKED)
            UPDATE donation_orders o SET status = 'UNKNOWN', unknown_since = ?, next_lookup_at = ?, updated_at = ?
            FROM due WHERE o.id = due.id
            """;
    private static final String MARK_UNRESOLVED_LOGGED = """
            WITH due AS MATERIALIZED (
                SELECT id FROM donation_orders
                WHERE status = 'UNKNOWN' AND unresolved_logged_at IS NULL AND unknown_since <= ?
                ORDER BY unknown_since LIMIT ? FOR UPDATE SKIP LOCKED)
            UPDATE donation_orders o SET unresolved_logged_at = ? FROM due WHERE o.id = due.id RETURNING o.order_id
            """;
    private static final String FIND_DUE_LOOKUPS = """
            SELECT o.order_id, o.payment_key, o.lookup_count, d.completed_at
            FROM donation_orders o LEFT JOIN donations d ON d.order_id = o.id
            WHERE o.status = ? AND o.next_lookup_at <= ? AND o.payment_key IS NOT NULL
            ORDER BY o.next_lookup_at, o.id LIMIT ?
            """;
    private static final String SCHEDULE_NEXT_LOOKUP = """
            UPDATE donation_orders SET next_lookup_at = ?, lookup_count = lookup_count + 1
            WHERE order_id = ? AND status = ? AND next_lookup_at IS NOT NULL
            """;
    private static final String STOP_LOOKUP = """
            UPDATE donation_orders SET next_lookup_at = NULL, webhook_first_received_at = NULL
            WHERE order_id = ? AND status = 'UNKNOWN' AND next_lookup_at IS NOT NULL
            """;
    /** PG를 조회해도 되는 주문(DN-D055 (7)). UNKNOWN은 정기 일정이 없으면 조회를 멈춘 주문이다(DN-D041). */
    private static final String LOOKUP_ALLOWED =
            "(status = 'COMPLETED' OR status = 'UNKNOWN' AND next_lookup_at IS NOT NULL)";
    private static final String REQUEST_LOOKUP = """
            UPDATE donation_orders SET webhook_receipt_no = webhook_receipt_no + 1,
                webhook_first_received_at = COALESCE(webhook_first_received_at, ?),
                webhook_lookup_allowed_at = CASE WHEN webhook_first_received_at IS NULL
                    THEN GREATEST(webhook_lookup_allowed_at, ?) ELSE webhook_lookup_allowed_at END
            WHERE order_id = ? AND payment_key = ? AND (status = 'UNKNOWN' OR ?) AND\s""" + LOOKUP_ALLOWED;
    private static final String FIND_REQUESTED_LOOKUPS = """
            SELECT o.order_id, o.payment_key, o.lookup_count, d.completed_at
            FROM donation_orders o LEFT JOIN donations d ON d.order_id = o.id
            WHERE o.webhook_first_received_at IS NOT NULL AND o.webhook_lookup_allowed_at <= ? AND\s"""
            + LOOKUP_ALLOWED + " ORDER BY o.webhook_lookup_allowed_at, o.id LIMIT ?";
    private static final String START_REQUESTED_LOOKUP = """
            UPDATE donation_orders SET webhook_lookup_allowed_at = ?
            WHERE order_id = ? AND webhook_first_received_at IS NOT NULL
                AND webhook_lookup_allowed_at <= COALESCE(CAST(? AS TIMESTAMPTZ), 'infinity') AND\s"""
            + LOOKUP_ALLOWED + " RETURNING webhook_receipt_no";
    private static final String FIND_LOOKUP_REQUEST = """
            SELECT o.webhook_first_received_at, o.webhook_lookup_allowed_at, o.webhook_receipt_no, o.next_lookup_at,
                d.completed_at
            FROM donation_orders o LEFT JOIN donations d ON d.order_id = o.id
            WHERE o.order_id = ? AND o.webhook_first_received_at IS NOT NULL FOR UPDATE OF o
            """;
    private static final String REPLACE_LOOKUP_REQUEST = """
            UPDATE donation_orders SET webhook_first_received_at = ? WHERE order_id = ?
            """;

    private static final RowMapper<DueLookup> DUE_LOOKUP = (row, index) -> new DueLookup(
            row.getObject("order_id", UUID.class), row.getString("payment_key"), row.getInt("lookup_count"),
            instant(row, "completed_at"));

    private final DonationOrderJpaRepository jpa;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    DonationOrderRepositoryAdapter(DonationOrderJpaRepository jpa, EntityManager entityManager, JdbcTemplate jdbc) {
        this.jpa = jpa;
        this.entityManager = entityManager;
        this.jdbc = jdbc;
    }

    /** INSERT 뒤 이 주문만 다시 읽어 감사 시각을 DB 정밀도(마이크로초)로 맞춘다. 다시 읽지 않으면 첫 응답과 재요청 응답의 시각이 다르다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public DonationOrder append(DonationOrder order) {
        DonationOrder saved;
        try {
            saved = jpa.saveAndFlush(order);
        } catch (DataIntegrityViolationException violation) {
            if (isIdempotencyKeyViolation(violation)) {
                throw new DuplicateDonationRequestException();
            }
            throw violation;
        }
        entityManager.refresh(saved);
        return saved;
    }

    @Override
    public Optional<DonationOrder> findByDonorAndClientRequestId(long donorId, UUID clientRequestId) {
        return jpa.findByDonorIdAndClientRequestId(donorId, clientRequestId);
    }

    @Override
    public Optional<DonationOrder> findByOrderIdAndDonor(UUID orderId, long donorId) {
        return jpa.findByOrderIdAndDonorId(orderId, donorId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean cancelPending(UUID orderId, long donorId, Instant now) {
        return jpa.cancelPending(orderId, donorId, now) == 1;
    }

    @Override
    public Optional<DonationOrder> findByOrderId(UUID orderId) {
        return jpa.findByOrderId(orderId);
    }

    /**
     * JPQL이 아니라 JDBC로 실행한다. PostgreSQL의 제약 위반 상세에는 {@code paymentKey} 값이 들어 있어, Hibernate의 SQL 오류 로그 설정과
     * 관계없이 로그에 남지 않게 한다. 같은 이유로 위반 예외를 원인으로 달지 않는다(DN-D027 (2)).
     */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean claimApproval(UUID orderId, long donorId, String paymentKey, Instant now) {
        OffsetDateTime at = now.atOffset(ZoneOffset.UTC);
        int claimed;
        try {
            claimed = jdbc.update(CLAIM, paymentKey, at, orderId, donorId, at);
        } catch (DataIntegrityViolationException violation) {
            if (isPaymentKeyViolation(violation)) {
                throw new DuplicatePaymentKeyException();
            }
            throw new DataIntegrityViolationException("후원 주문의 승인 선점이 DB 제약을 어겼다: SQLSTATE="
                    + sqlStateOf(violation));
        }
        entityManager.clear(); // JDBC로 바꾼 값을 같은 트랜잭션의 다음 조회가 읽게 한다
        return claimed == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void markClaimedAt(UUID orderId, Instant claimedAt) {
        update(MARK_CLAIMED_AT, at(claimedAt), orderId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean complete(UUID orderId, Instant nextLookupAt, Instant now) {
        return update(COMPLETE, at(nextLookupAt), at(now), orderId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean failApproving(UUID orderId, String failureCode, Instant now) {
        return jpa.failApproving(orderId, failureCode, now) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markApprovingUnknown(UUID orderId, Instant now) {
        return update(MARK_APPROVING_UNKNOWN, at(now), at(now), at(now), orderId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<DonationOrder> findByOrderIdForUpdate(UUID orderId) {
        return jpa.findByOrderIdForUpdate(orderId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean failUnknown(UUID orderId, GatewayPaymentStatus paymentStatus, Instant now) {
        return update(FAIL_UNKNOWN, paymentStatus.name(), at(now), orderId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean refund(UUID orderId, Instant now) {
        return update(REFUND, at(now), orderId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markPartiallyCanceled(UUID orderId, Instant now) {
        return update(MARK_PARTIALLY_CANCELED, at(now), orderId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int expirePending(Instant now, int limit) {
        return update(EXPIRE_PENDING, at(now), limit, at(now));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int markStuckUnknown(Instant claimedBefore, Instant now, int limit) {
        return update(MARK_STUCK_UNKNOWN, at(claimedBefore), limit, at(now), at(now), at(now));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public List<UUID> markUnresolvedLogged(Instant unknownBefore, Instant now, int limit) {
        List<UUID> marked = jdbc.queryForList(MARK_UNRESOLVED_LOGGED, UUID.class, at(unknownBefore), limit, at(now));
        entityManager.clear();
        return marked;
    }

    @Override
    public List<DueLookup> findDueLookups(DonationOrderStatus status, Instant now, int limit) {
        return jdbc.query(FIND_DUE_LOOKUPS, DUE_LOOKUP, status.name(), at(now), limit);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean scheduleNextLookup(UUID orderId, DonationOrderStatus status, Instant nextLookupAt) {
        return update(SCHEDULE_NEXT_LOOKUP, at(nextLookupAt), orderId, status.name()) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean stopLookup(UUID orderId) {
        return update(STOP_LOOKUP, orderId) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void requestLookup(UUID orderId, String paymentKey, boolean completedToo, Instant now) {
        update(REQUEST_LOOKUP, at(now), at(now), orderId, paymentKey, completedToo);
    }

    @Override
    public List<DueLookup> findRequestedLookups(Instant now, int limit) {
        return jdbc.query(FIND_REQUESTED_LOOKUPS, DUE_LOOKUP, at(now), limit);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<Long> startRequestedLookup(UUID orderId, Instant allowedBy, Instant nextAllowedAt) {
        List<Long> receiptNo = jdbc.queryForList(START_REQUESTED_LOOKUP, Long.class, at(nextAllowedAt), orderId,
                at(allowedBy));
        entityManager.clear();
        return receiptNo.stream().findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<LookupRequest> findLookupRequestForUpdate(UUID orderId) {
        return jdbc.query(FIND_LOOKUP_REQUEST, (row, index) -> new LookupRequest(
                instant(row, "webhook_first_received_at"), instant(row, "webhook_lookup_allowed_at"),
                row.getLong("webhook_receipt_no"), instant(row, "next_lookup_at"), instant(row, "completed_at")),
                orderId).stream().findFirst();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void replaceLookupRequest(UUID orderId, Instant firstReceivedAt) {
        update(REPLACE_LOOKUP_REQUEST, at(firstReceivedAt), orderId);
    }

    /** 대사 컬럼은 엔티티에 두지 않고 JDBC로만 다룬다. 바꾼 값을 같은 트랜잭션의 다음 조회가 읽게 1차 캐시를 비운다. */
    private int update(String sql, Object... parameters) {
        int updated = jdbc.update(sql, parameters);
        entityManager.clear();
        return updated;
    }

    private static Instant instant(ResultSet row, String column) throws SQLException {
        OffsetDateTime value = row.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime at(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    /** 위반한 제약 이름은 오류 메시지 첫 줄에 있다. 다음 줄(상세)에는 사용자가 보낸 값이 있어 보지 않는다. */
    private static boolean isPaymentKeyViolation(DataIntegrityViolationException violation) {
        return UNIQUE_VIOLATION.equals(sqlStateOf(violation)) && violation.getMostSpecificCause().getMessage().lines()
                .findFirst().orElse("").contains('"' + PAYMENT_KEY_CONSTRAINT + '"');
    }

    private static String sqlStateOf(DataIntegrityViolationException violation) {
        return violation.getMostSpecificCause() instanceof SQLException sql ? sql.getSQLState() : null;
    }

    /** UNIQUE 위반(23505)이고 위반한 제약이 멱등 키 제약일 때만 참이다. 이름을 알 수 없으면 거짓이다(그대로 던진다). */
    private static boolean isIdempotencyKeyViolation(Throwable failure) {
        return causes(failure).anyMatch(t -> t instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState()))
                && causes(failure).anyMatch(t -> t instanceof ConstraintViolationException violation
                        && IDEMPOTENCY_CONSTRAINT.equalsIgnoreCase(violation.getConstraintName()));
    }

    /** 원인 사슬(자기 자신부터). 자기 참조 원인에서 멈춘다. */
    private static Stream<Throwable> causes(Throwable failure) {
        return Stream.iterate(failure, t -> t != null, t -> t.getCause() == t ? null : t.getCause());
    }
}
