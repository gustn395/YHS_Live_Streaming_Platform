package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DuplicateDonationRequestException;
import com.yhs.livestreaming.donation.app.DuplicatePaymentKeyException;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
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
     * 다른 UPDATE와 달리 JDBC로 실행한다. PostgreSQL의 제약 위반 상세에는 {@code paymentKey} 값이 들어 있어, Hibernate의 SQL 오류 로그 설정과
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
    public boolean complete(UUID orderId, Instant now) {
        return jpa.complete(orderId, now) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean failApproving(UUID orderId, String failureCode, Instant now) {
        return jpa.failApproving(orderId, failureCode, now) == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markApprovingUnknown(UUID orderId, Instant now) {
        return jpa.markApprovingUnknown(orderId, now) == 1;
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
