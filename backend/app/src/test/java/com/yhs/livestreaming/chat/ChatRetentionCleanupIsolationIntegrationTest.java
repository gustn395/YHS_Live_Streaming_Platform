package com.yhs.livestreaming.chat;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import testsupport.AppIntegrationTest;

/**
 * CH-T028(격리 몫): 실제로 예약된 만료 삭제가 DELETE에서 오래 기다리는 동안에도 공용 스케줄러 작업이 바로 돈다. 전용 실행기는 빈이 아니라서
 * 스케줄러 빈 구성도 그대로다. DELETE는 다른 연결이 잡은 테이블 잠금으로 멈춘다.
 */
@SpringBootTest(properties = {"chat.retention.cleanup.enabled=true", "chat.retention.cleanup.cron=* * * * * *"})
@AppIntegrationTest
class ChatRetentionCleanupIsolationIntegrationTest {

    private static final Duration WAIT = Duration.ofSeconds(15);

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;
    @Autowired
    private ApplicationContext context;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM chat_messages");
    }

    @Test
    void sharedSchedulerRunsWhileTheCleanupWaits() throws Exception {
        try (Connection lock = dataSource.getConnection()) {
            lock.setAutoCommit(false);
            try (var insert = lock.prepareStatement("INSERT INTO chat_messages (broadcast_id, sender_id, "
                    + "client_message_id, message_type, content, created_at) VALUES (1, 1, ?, 'TEXT', '본문', ?)")) {
                insert.setObject(1, UUID.randomUUID());
                insert.setTimestamp(2, Timestamp.from(Instant.now().minus(Duration.ofDays(31))));
                insert.executeUpdate();
            }
            lock.commit();
            // 커밋과 잠금 사이에 예약 실행이 먼저 지울 수 있어, 테이블 잠금으로 멈추게 한 뒤 대기를 확인한다
            lock.createStatement().execute("LOCK TABLE chat_messages IN SHARE MODE");
            awaitBlockedDelete();

            ThreadPoolTaskScheduler shared = context.getBean("taskScheduler", ThreadPoolTaskScheduler.class);
            String thread = shared.submit(() -> Thread.currentThread().getName()).get(2, TimeUnit.SECONDS);

            assertThat(thread).startsWith("scheduling-");
            Thread.sleep(1_500);
            assertThat(blockedDeletes()).isOne(); // 다음 실행 시각(매초)이 지나가도 하나만 기다린다
            assertThat(context.getBeansOfType(TaskScheduler.class))
                    .containsOnlyKeys("taskScheduler", "messageBrokerTaskScheduler");
            lock.rollback();
            lock.setAutoCommit(true);
        }

        Instant limit = Instant.now().plus(WAIT);
        while (count() > 0 && Instant.now().isBefore(limit)) {
            Thread.sleep(50);
        }
        assertThat(count()).isZero(); // 잠금이 풀리면 예약된 작업이 스스로 끝낸다
    }

    private void awaitBlockedDelete() throws InterruptedException {
        Instant limit = Instant.now().plus(WAIT);
        while (blockedDeletes() == 0) {
            assertThat(Instant.now()).as("만료 삭제가 잠금에서 기다리기 시작").isBefore(limit);
            Thread.sleep(50);
        }
    }

    private int blockedDeletes() {
        return jdbc.queryForObject("SELECT count(*) FROM pg_stat_activity WHERE wait_event_type = 'Lock' "
                + "AND query ILIKE 'delete from chat_messages%'", Integer.class);
    }

    private int count() {
        return jdbc.queryForObject("SELECT count(*) FROM chat_messages", Integer.class);
    }
}
