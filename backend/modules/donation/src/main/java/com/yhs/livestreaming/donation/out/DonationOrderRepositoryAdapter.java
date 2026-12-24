package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationOrderRepository;
import com.yhs.livestreaming.donation.app.DuplicateDonationRequestException;
import com.yhs.livestreaming.donation.domain.DonationOrder;
import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** {@link DonationOrderRepository}의 JPA·PostgreSQL 구현. PostgreSQL 전용 오류 판정은 이 계층에만 둔다. */
@Repository
public class DonationOrderRepositoryAdapter implements DonationOrderRepository {

    static final String IDEMPOTENCY_CONSTRAINT = "uk_donation_orders_donor_client_request";
    private static final String UNIQUE_VIOLATION = "23505";

    private final DonationOrderJpaRepository jpa;
    private final EntityManager entityManager;

    DonationOrderRepositoryAdapter(DonationOrderJpaRepository jpa, EntityManager entityManager) {
        this.jpa = jpa;
        this.entityManager = entityManager;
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
