package com.yhs.livestreaming.streaming.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastTransitionResult;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.global.persistence.GlobalJpaConfig;
import com.yhs.livestreaming.streaming.app.MediaKickResult;
import com.yhs.livestreaming.streaming.app.MediaMtxAuthRequest;
import com.yhs.livestreaming.streaming.app.MediaMtxAuthResult;
import com.yhs.livestreaming.streaming.app.MediaSessionKicker;
import com.yhs.livestreaming.streaming.app.MediaSessionReader;
import com.yhs.livestreaming.streaming.app.PublishAuthorizationService;
import com.yhs.livestreaming.streaming.app.PublishSessionState;
import com.yhs.livestreaming.streaming.app.PublishSignalService;
import com.yhs.livestreaming.streaming.app.StreamReconciliationService;
import com.yhs.livestreaming.streaming.app.StreamSessionService;
import com.yhs.livestreaming.streaming.app.StreamStartService;
import com.yhs.livestreaming.streaming.app.StreamStopService;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 세션 조회가 끝나면 DB 연결을 반환하는지 실제 PostgreSQL·HikariCP로 확인한다(ST-D059): ST-T063(조회·쓰기 트랜잭션 참여), ST-T065(시작·재연결·
 * 송출 인증), ST-T066(대사). 스케줄러가 없는 모듈 테스트라 풀을 쓰는 것은 이 테스트뿐이다. 풀이 1개라 연결을 쥔 채 두 번째 연결을 요구하면
 * 동시 요청이 없어도 진행하지 못한다. 방송 조회와 MediaMTX는 대역이고, 불린 순간 풀에서 쓰는 연결 수를 남긴다.
 */
@DataJpaTest(properties = {"spring.jpa.hibernate.ddl-auto=validate",
        "spring.datasource.hikari.maximum-pool-size=1", "spring.datasource.hikari.connection-timeout=3000",
        "streaming.publish.auth-secret=auth-secret-0123456789abcdefghijk",
        "streaming.publish.api-secret=api-secret-0123456789abcdefghijklm"})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import({StreamSessionRepositoryAdapter.class, GlobalJpaConfig.class, StreamStartService.class, StreamSessionService.class,
        PublishAuthorizationService.class, PublishSignalService.class, StreamStopService.class,
        StreamReconciliationService.class, StreamSessionConnectionReleaseTest.Fixtures.class})
@Testcontainers
class StreamSessionConnectionReleaseTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final Instant NOW = Instant.parse("2027-01-01T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final String TOKEN = "t".repeat(43);

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean
        Clock clock() {
            return Clock.fixed(NOW, ZoneOffset.UTC);
        }
    }

    @Autowired
    private StreamSessionJpaRepository jpa;
    @Autowired
    private StreamStartService starts;
    @Autowired
    private PublishAuthorizationService authorization;
    @Autowired
    private StreamReconciliationService reconciliation;
    @MockitoBean
    private BroadcastQueryApi broadcasts;
    @MockitoBean
    private BroadcastTransitionApi transitions;
    @MockitoBean
    private MediaSessionReader reader;
    @MockitoBean
    private MediaSessionKicker kicker;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private DataSource dataSource;

    /** 대역이 불린 순서와 그때 풀에서 쓰고 있던 연결 수. */
    private final List<String> calls = new ArrayList<>();
    private HikariPoolMXBean pool;

    @BeforeEach
    void setUp() throws Exception {
        HikariDataSource hikari = dataSource.unwrap(HikariDataSource.class);
        assertThat(hikari.getMaximumPoolSize()).isEqualTo(1);
        pool = hikari.getHikariPoolMXBean();
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM stream_sessions");
    }

    // ---- 조회 (ST-T063) ----

    /** 직접 선언한 조회를 모두 찾는다. 새 조회에 트랜잭션을 빠뜨려도 여기서 걸린다. */
    static Stream<Method> declaredQueries() {
        return Arrays.stream(StreamSessionJpaRepository.class.getDeclaredMethods()).filter(method -> !method.isSynthetic());
    }

    @ParameterizedTest
    @MethodSource("declaredQueries")
    void queryReturnsItsConnectionAndTheNextTransactionProceeds(Method query) {
        outsideTransaction().executeWithoutResult(outside -> {
            invoke(query);
            assertThat(pool.getActiveConnections()).as("조회가 끝난 뒤 쓰는 연결").isZero();

            new TransactionTemplate(transactionManager).executeWithoutResult(next -> {
                assertThat(jdbc.queryForObject("SELECT 1", Integer.class)).isEqualTo(1);
                assertThat(pool.getActiveConnections()).isEqualTo(1);
                assertThat(pool.getThreadsAwaitingConnection()).as("연결을 기다리는 스레드").isZero();
            });
            assertThat(pool.getActiveConnections()).isZero();
        });
    }

    /** 풀이 1개이므로 조회가 새 트랜잭션을 열면 연결을 얻지 못해 실패한다. 읽기 전용이 바깥 쓰기를 막지도 않는다. */
    @Test
    void queryJoinsTheWriteTransactionAndKeepsDirtyChecking() {
        String connection = UUID.randomUUID().toString();
        UUID id = connecting(connection, NOW.plusSeconds(300));

        new TransactionTemplate(transactionManager).executeWithoutResult(write -> {
            StreamSession session = jpa.findByConnectionId(connection).get(0);
            assertThat(jpa.findByBroadcastIdAndStatusIn(BROADCAST, StreamSessionStatus.VALID))
                    .as("같은 영속성 컨텍스트").containsSame(session);
            session.markActive(NOW); // 저장을 부르지 않는다
        });

        assertThat(status(id)).isEqualTo("ACTIVE");
        assertThat(pool.getActiveConnections()).isZero();
    }

    // ---- 시작·재연결·송출 인증 (ST-T065) ----

    @Test
    void startHoldsNoConnectionWhileAskingTheMediaServer() {
        UUID old = connecting(UUID.randomUUID().toString(), NOW.minusSeconds(1));
        broadcastIs(BroadcastState.READY, PublishAllowance.ALLOWED);
        when(reader.findPublishSession(any())).thenAnswer(call -> record("findPublishSession", PublishSessionState.ABSENT));

        UUID created = starts.start(BROADCAST, OWNER).streamSessionId();

        assertThat(calls).containsExactly("checkPublishAllowance:0", "findStatus:0", "findPublishSession:0");
        assertThat(status(old)).isEqualTo("FAILED");
        assertThat(status(created)).isEqualTo("PREPARING");
    }

    @Test
    void reconnectHoldsNoConnectionWhileAskingTheMediaServerAndTheBroadcastAgain() {
        UUID old = active(UUID.randomUUID().toString());
        broadcastIs(BroadcastState.INTERRUPTED, PublishAllowance.ALLOWED);
        when(reader.findPublishSession(any())).thenAnswer(call -> record("findPublishSession", PublishSessionState.ABSENT));

        UUID created = starts.reconnect(BROADCAST, OWNER).streamSessionId();

        assertThat(calls).containsExactly("checkPublishAllowance:0", "findStatus:0", "findPublishSession:0",
                "checkPublishAllowance:0", "findStatus:0");
        assertThat(status(old)).isEqualTo("CLOSED");
        assertThat(status(created)).isEqualTo("PREPARING");
    }

    @Test
    void publishAuthorizationHoldsNoConnectionWhileReadingTheBroadcast() throws Exception {
        UUID id = UUID.randomUUID();
        jpa.saveAndFlush(StreamSession.prepare(id, BROADCAST, OWNER, sha256(TOKEN), NOW.plusSeconds(300)));
        broadcastIs(BroadcastState.READY, PublishAllowance.ALLOWED);

        MediaMtxAuthResult result = authorization.authorize(new MediaMtxAuthRequest("127.0.0.1", "", "", TOKEN, "publish",
                "live/" + PATH_ID, UUID.randomUUID().toString()));

        assertThat(calls).containsExactly("findStatus:0", "checkPublishAllowance:0");
        assertThat(result).isEqualTo(MediaMtxAuthResult.ALLOWED);
        assertThat(status(id)).isEqualTo("CONNECTING");
    }

    // ---- 대사 (ST-T066) ----

    /** 한 주기가 MediaMTX를 부르는 네 가지 호출 모두에서 연결을 쥐지 않고, 정리·보정·차단 결과는 그대로다. */
    @Test
    void reconciliationHoldsNoConnectionWhileAskingTheMediaServer() {
        UUID expired = UUID.randomUUID();
        jpa.saveAndFlush(StreamSession.prepare(expired, BROADCAST + 1, OWNER, hash(), NOW.minusSeconds(1)));
        UUID connection = UUID.randomUUID();
        UUID publishing = connecting(connection.toString(), NOW.plusSeconds(300));
        UUID unknown = UUID.randomUUID();
        broadcastIs(BroadcastState.READY, PublishAllowance.ALLOWED);
        when(broadcasts.findLiveBroadcasts(anyLong(), anyInt())).thenReturn(List.of());
        when(transitions.confirmPublish(anyLong(), anyLong(), any())).thenReturn(BroadcastTransitionResult.CHANGED);
        when(reader.findPublishSession(any()))
                .thenAnswer(call -> record("findPublishSession", PublishSessionState.PUBLISHING));
        when(reader.findPathPublisher(anyString(), any()))
                .thenAnswer(call -> record("findPathPublisher", PublishSessionState.PUBLISHING));
        when(reader.findPublishingConnections())
                .thenAnswer(call -> record("findPublishingConnections", Optional.of(List.of(connection, unknown))));
        when(kicker.kick(unknown)).thenAnswer(call -> record("kick", MediaKickResult.STOPPED));

        reconciliation.reconcile();

        assertThat(calls).contains("findPublishSession:0", "findPathPublisher:0", "findPublishingConnections:0", "kick:0")
                .allMatch(call -> call.endsWith(":0"));
        assertThat(status(expired)).isEqualTo("FAILED");
        assertThat(status(publishing)).isEqualTo("ACTIVE");
    }

    // ---- 도우미 ----

    private <T> T record(String call, T result) {
        calls.add(call + ":" + pool.getActiveConnections());
        return result;
    }

    private void broadcastIs(BroadcastState state, PublishAllowance allowance) {
        BroadcastStatusView view = new BroadcastStatusView(BROADCAST, OWNER, state,
                state == BroadcastState.INTERRUPTED ? NOW.plusSeconds(60) : null, PATH_ID);
        when(broadcasts.findStatus(BROADCAST)).thenAnswer(call -> record("findStatus", Optional.of(view)));
        when(broadcasts.checkPublishAllowance(BROADCAST, OWNER))
                .thenAnswer(call -> record("checkPublishAllowance", allowance));
    }

    /** 서비스의 {@code NEVER}와 같은 범위: 트랜잭션은 없고 동기화만 켜진다. */
    private TransactionTemplate outsideTransaction() {
        TransactionTemplate template = new TransactionTemplate(transactionManager);
        template.setPropagationBehavior(TransactionDefinition.PROPAGATION_NEVER);
        return template;
    }

    private void invoke(Method query) {
        Map<Class<?>, Object> values = Map.of(Long.class, BROADCAST, String.class, "none", UUID.class, new UUID(0, 0),
                Instant.class, NOW, Limit.class, Limit.of(1), Collection.class, Set.of(StreamSessionStatus.ACTIVE),
                StreamSessionStatus.class, StreamSessionStatus.PREPARING);
        Object[] arguments = Arrays.stream(query.getParameterTypes()).map(type -> {
            assertThat(values).as("새 조회의 인자 형식을 이 테스트에 더한다").containsKey(type);
            return values.get(type);
        }).toArray();
        try {
            query.invoke(jpa, arguments);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private UUID connecting(String connection, Instant expiresAt) {
        UUID id = UUID.randomUUID();
        StreamSession session = StreamSession.prepare(id, BROADCAST, OWNER, hash(), expiresAt);
        session.markConnecting(connection);
        jpa.saveAndFlush(session);
        return id;
    }

    private UUID active(String connection) {
        UUID id = UUID.randomUUID();
        StreamSession session = StreamSession.prepare(id, BROADCAST, OWNER, hash(), NOW.plusSeconds(300));
        session.markConnecting(connection);
        session.markActive(NOW);
        jpa.saveAndFlush(session);
        return id;
    }

    private String status(UUID id) {
        return jdbc.queryForObject("SELECT status FROM stream_sessions WHERE id = ?", String.class, id);
    }

    private static String hash() {
        return UUID.randomUUID().toString().replace("-", "").repeat(2);
    }

    private static String sha256(String value) throws Exception {
        return HexFormat.of().formatHex(
                MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
    }
}
