package com.yhs.livestreaming.donation.out;

import com.yhs.livestreaming.donation.app.DonationOutboxRepository;
import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link DonationOutboxRepository}의 PostgreSQL 구현. 페이로드 JSON은 DB 함수로 만들어 JSON 라이브러리 버전에 기대지 않는다. 필드 이름은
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

    private final JdbcTemplate jdbc;

    DonationOutboxRepositoryAdapter(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** 생성 시각과 첫 시도 시각은 후원 확정 시각이다. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void append(DonationCompletedEvent event) {
        OffsetDateTime createdAt = event.occurredAt().atOffset(ZoneOffset.UTC);
        jdbc.update(INSERT, event.eventId(), DonationCompletedEvent.class.getSimpleName(),
                DonationCompletedEvent.PAYLOAD_VERSION, event.donationId(),
                event.eventId().toString(), event.donationId(), event.orderId().toString(), event.broadcastId(),
                event.donorId(), event.recipientId(), event.amount(), event.message(), event.occurredAt().toString(),
                createdAt, createdAt);
    }
}
