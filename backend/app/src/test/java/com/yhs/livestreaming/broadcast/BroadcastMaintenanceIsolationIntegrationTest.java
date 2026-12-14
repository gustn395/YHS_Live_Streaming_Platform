package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.ActiveStreamLookup;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.in.BroadcastAutoEndScheduler;
import com.yhs.livestreaming.broadcast.in.BroadcastReconciliationRunner;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationStartedEvent;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.TaskScheduler;
import testsupport.AppIntegrationTest;

/**
 * BC-T069(BC-D064 (4)): 기동 LIVE 대사가 포트 조회에서 기다리는 동안에도 공용 스케줄러의 자동 종료가 마감 지난 방송을 끝낸다. 기동
 * 완료 전({@link ApplicationStartedEvent})에 LIVE 방송을 하나 두어, 실제 대사 실행기가 그 방송의 포트 조회에서 latch로 멈추게 한다.
 * 자동 종료·대사 자동 실행을 모두 켜므로, 공용 스케줄러 유지와 기동 뒤 전용 실행기 시작도 여기서 확인한다(BC-W10
 * CodeRabbit R2). STOMP 브로커가 {@code messageBrokerTaskScheduler}를 더한 뒤(CH-BE-03)에도 공용 스케줄러가 따로 있고 자동 종료가
 * 실제로 공용 스케줄러 스레드에서 도는지 종료 이벤트를 받은 스레드로 확인한다(GL-T024). 테스트 자동 롤백을 쓰지 않는다.
 */
@SpringBootTest(properties = {"broadcast.auto-end.enabled=true", "broadcast.reconciliation.enabled=true"})
@AppIntegrationTest
@Import(BroadcastMaintenanceIsolationIntegrationTest.SeedConfiguration.class)
class BroadcastMaintenanceIsolationIntegrationTest {

    private static final int WAIT_SECONDS = 20;

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private BlockingPort port;
    @Autowired
    private ApplicationContext context;
    @Autowired
    private EndedThreadRecorder endedThreads;

    @AfterEach
    void cleanUp() {
        port.release.countDown();
        jdbc.update("DELETE FROM broadcast_stream_sessions");
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
    }

    @Test
    void autoEndCompletesWhileReconciliationWaitsOnPort() throws Exception {
        assertThat(port.lookupStarted.await(WAIT_SECONDS, TimeUnit.SECONDS)).isTrue();
        assertThat(port.lookupThread).startsWith("broadcast-reconcile-"); // 기동 뒤 전용 실행기가 대사를 시작했다
        assertThat(context.getBeansOfType(BroadcastAutoEndScheduler.class)).hasSize(1);
        assertThat(context.getBeansOfType(BroadcastReconciliationRunner.class)).hasSize(1);
        // 공용 스케줄러와 STOMP 브로커 스케줄러는 서로 다른 빈이다(GL-T024)
        assertThat(context.getBeansOfType(TaskScheduler.class))
                .containsOnlyKeys("taskScheduler", "messageBrokerTaskScheduler");
        assertThat(context.getBean("taskScheduler")).isNotSameAs(context.getBean("messageBrokerTaskScheduler"));
        long owner = jdbc.queryForObject("SELECT owner_id FROM broadcasts WHERE status = 'LIVE'", Long.class);
        long expired = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, "
                + "active_stream_session_id, started_at, interrupted_at, reconnect_deadline_at, version, created_at, "
                + "updated_at) VALUES (?, '만료', ?, 'INTERRUPTED', ?, now() - interval '1 hour', "
                + "now() - interval '240 seconds', now() - interval '60 seconds', 0, now(), now()) RETURNING id",
                Long.class, owner, UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID());

        Instant limit = Instant.now().plus(Duration.ofSeconds(WAIT_SECONDS));
        while (!"ENDED".equals(status(expired)) && Instant.now().isBefore(limit)) {
            Thread.sleep(200);
        }

        assertThat(status(expired)).isEqualTo("ENDED"); // 공용 스케줄러(5초 fixed delay)가 끝냄
        assertThat(endedThreads.byBroadcast).containsKey(expired);
        assertThat(endedThreads.byBroadcast.get(expired))
                .startsWith("scheduling-") // Boot 공용 스케줄러 기본 접두어(spring.task.scheduling.thread-name-prefix)
                .doesNotStartWith("MessageBroker-");
        assertThat(port.release.getCount()).isOne(); // 그동안 대사는 계속 포트에서 기다림
    }

    private String status(long id) {
        return jdbc.queryForObject("SELECT status FROM broadcasts WHERE id = ?", String.class, id);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class SeedConfiguration {

        @Bean
        @Primary // ST-D017로 Streaming 실제 구현체도 등록되므로 이 테스트의 대역을 우선한다
        BlockingPort blockingPort() {
            return new BlockingPort();
        }

        @Bean
        LiveSeeder liveSeeder(JdbcTemplate jdbc) {
            return new LiveSeeder(jdbc);
        }

        @Bean
        EndedThreadRecorder endedThreadRecorder() {
            return new EndedThreadRecorder();
        }
    }

    /** 종료 이벤트는 종료 전이와 같은 스레드에서 동기로 발행되므로, 받은 스레드가 자동 종료를 실행한 스레드다. */
    static class EndedThreadRecorder {
        final Map<Long, String> byBroadcast = new ConcurrentHashMap<>();

        @EventListener
        public void onEnded(BroadcastEndedEvent event) {
            byBroadcast.put(event.broadcastId(), Thread.currentThread().getName());
        }
    }

    /** 기동 완료(대사 시작) 전에 LIVE 방송 하나를 둔다. Flyway 마이그레이션은 컨텍스트 refresh 안에서 이미 끝났다. */
    static class LiveSeeder {
        private final JdbcTemplate jdbc;

        LiveSeeder(JdbcTemplate jdbc) {
            this.jdbc = jdbc;
        }

        @EventListener(ApplicationStartedEvent.class)
        public void seed() {
            long owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, "
                    + "nickname, role, account_type, account_status, created_at, updated_at) VALUES ('seed01', 'x', "
                    + "'seed@example.com', true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id",
                    Long.class);
            jdbc.update("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, active_stream_session_id, "
                    + "started_at, version, created_at, updated_at) VALUES (?, '대사', ?, 'LIVE', ?, now(), 0, now(), "
                    + "now())", owner, UUID.randomUUID().toString().replace("-", ""), UUID.randomUUID());
        }
    }

    /** 첫 조회에서 테스트가 풀어 줄 때까지 기다리는 포트 대역. */
    static class BlockingPort implements ActiveStreamLookup {
        final CountDownLatch lookupStarted = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile String lookupThread;

        @Override
        public ActiveStreamStatus findActiveStream(long broadcastId, UUID streamSessionId) {
            lookupThread = Thread.currentThread().getName();
            lookupStarted.countDown();
            try {
                release.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return ActiveStreamStatus.ACTIVE;
        }
    }
}
