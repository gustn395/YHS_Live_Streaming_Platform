package com.yhs.livestreaming.donation;

import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** 후원 주문 통합 테스트 데이터. 도메인을 거치지 않고 SQL로 넣고, 각 테스트가 끝나면 지운다. 회원마다 요청 제한이 따로라 테스트끼리 섞이지 않는다. */
final class DonationFixtures {

    private final JdbcTemplate jdbc;
    private int sequence;

    DonationFixtures(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void cleanUp() {
        jdbc.update("DELETE FROM donation_outbox");
        jdbc.update("DELETE FROM donations");
        jdbc.update("DELETE FROM donation_orders");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    long member(String status) {
        String username = "donation" + (++sequence);
        return jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "?, now(), now()) RETURNING id", Long.class, username, username + "@example.com", "회원" + sequence, status);
    }

    long broadcast(long ownerId, String status) {
        return jdbc.queryForObject("""
                INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, started_at,
                    interrupted_at, reconnect_deadline_at, ended_at, version, created_at, updated_at)
                SELECT ?, '방송', ?, s, CASE WHEN s = 'READY' THEN NULL ELSE gen_random_uuid() END,
                       CASE WHEN s = 'READY' THEN NULL ELSE t END,
                       CASE WHEN s = 'INTERRUPTED' THEN t + interval '1 second' END,
                       CASE WHEN s = 'INTERRUPTED' THEN now() + interval '1 hour' END,
                       CASE WHEN s = 'ENDED' THEN t + interval '1 second' END, 0, now(), now()
                FROM (SELECT ?::varchar AS s, now() - interval '1 hour' AS t) x
                RETURNING id
                """, Long.class, ownerId, String.format("%032d", ++sequence), status);
    }

    /** 앱을 거치지 않은 주문. {@code message} 없음, 금액 5,000원, 30분 유효. */
    UUID order(long donorId, long recipientId, long broadcastId, UUID clientRequestId, String status) {
        UUID orderId = UUID.randomUUID();
        jdbc.update("INSERT INTO donation_orders (order_id, client_request_id, broadcast_id, donor_id, recipient_id, "
                + "amount, status, expires_at, created_at, updated_at) VALUES (?, ?, ?, ?, ?, 5000, ?, "
                + "now() + interval '30 minutes', now(), now())", orderId, clientRequestId, broadcastId, donorId,
                recipientId, status);
        return orderId;
    }

    void expire(UUID orderId) {
        jdbc.update("UPDATE donation_orders SET expires_at = now() - interval '1 second' WHERE order_id = ?", orderId);
    }

    int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    int orderCount() {
        return count("donation_orders");
    }

    Map<String, Object> row(UUID orderId) {
        return jdbc.queryForMap("SELECT * FROM donation_orders WHERE order_id = ?", orderId);
    }
}
