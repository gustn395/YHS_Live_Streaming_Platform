package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import testsupport.AppIntegrationTest;

/**
 * DN-T059: 소비 포트 구현체가 없어도 앱이 기동하고, WARN을 한 번 남기며, 기한이 지난 행도 바꾸지 않는다(DN-D042). Chat이 구현체를 만들면(CH-W13)
 * 이 전제가 사라지므로 그 작업이 실제 연결 테스트로 바꾼다.
 */
@ExtendWith(OutputCaptureExtension.class) // 기동 로그도 잡도록 컨텍스트보다 먼저 등록한다
@SpringBootTest(properties = {"donation.outbox.enabled=true", "donation.outbox.interval=20ms"})
@AppIntegrationTest
class DonationOutboxHeldIntegrationTest {

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        new DonationFixtures(jdbc).cleanUp();
    }

    @Test
    void theAppStartsWithOneWarningAndLeavesRowsUntouched(CapturedOutput output) throws Exception {
        DonationFixtures fixtures = new DonationFixtures(jdbc);
        long donor = fixtures.member("ACTIVE");
        long owner = fixtures.member("ACTIVE");
        UUID orderId = fixtures.order(donor, owner, fixtures.broadcast(owner, "LIVE"), UUID.randomUUID(), "COMPLETED");
        jdbc.update("INSERT INTO donations (order_id, broadcast_id, donor_id, recipient_id, amount, completed_at) "
                + "SELECT id, broadcast_id, donor_id, recipient_id, amount, now() - interval '2 days' "
                + "FROM donation_orders WHERE order_id = ?", orderId);
        jdbc.update("INSERT INTO donation_outbox (id, event_type, payload_version, donation_id, payload, status, "
                + "next_attempt_at, created_at) SELECT gen_random_uuid(), 'DonationCompletedEvent', 1, id, '{}', "
                + "'PENDING', completed_at, completed_at FROM donations");

        Thread.sleep(300); // 돌고 있다면 여러 주기가 지난다

        assertThat(jdbc.queryForMap("SELECT status, attempt_count, next_attempt_at = created_at AS untouched "
                + "FROM donation_outbox")).containsEntry("status", "PENDING").containsEntry("attempt_count", 0)
                .containsEntry("untouched", true);
        assertThat(output.getAll().split("Outbox 전달을 보류한다", -1)).hasSize(2);
    }
}
