package com.yhs.livestreaming.broadcast;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static testsupport.TestAuthentications.member;

import com.yhs.livestreaming.broadcast.app.BroadcastRepository;
import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import java.sql.Timestamp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;
import testsupport.AppIntegrationTest;
import testsupport.RealCsrf;

/**
 * BC-T014·T041: 실제 트랜잭션 종료와 동일 version 경쟁을 검증한다. 자동 롤백 테스트가 아니다. 관리 화면(JSP) 수정·삭제의
 * 같은 경로(BC-T050·T051, BC-D044)도 여기서 확인한다.
 */
@SpringBootTest
@AutoConfigureMockMvc
@AppIntegrationTest
@Import(BroadcastMutationTransactionIntegrationTest.EventTestConfiguration.class)
class BroadcastMutationTransactionIntegrationTest {

    private static final String ERROR_VIEW = "/WEB-INF/views/error/manage-error.jsp";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;
    @Autowired
    private DeletionProbe probe;

    // 조회·저장을 대체하지 않는다. 실제 SELECT 직후 대기시켜 두 요청이 같은 version을 읽게 한다.
    @MockitoSpyBean
    private BroadcastRepository broadcasts;

    private String csrf;
    private long owner;
    private long id;

    @BeforeEach
    void setUp() throws Exception {
        probe.events.clear();
        probe.failPublishing = false;
        probe.failConsuming = false;
        csrf = RealCsrf.issue(mockMvc);
        owner = jdbc.queryForObject("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES ('owner01', 'x', 'owner@example.com', "
                + "true, '방송자', 'USER', 'LOCAL', 'ACTIVE', now(), now()) RETURNING id", Long.class);
        id = jdbc.queryForObject("INSERT INTO broadcasts (owner_id, title, stream_path_id, status, version, created_at, "
                + "updated_at) VALUES (?, '원본', ?, 'READY', 0, now(), now()) RETURNING id", Long.class,
                owner, UUID.randomUUID().toString().replace("-", ""));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM broadcasts");
        jdbc.update("DELETE FROM members");
        probe.events.clear();
    }

    @Test
    void deletionIsConsumedOnceOnlyAfterRealCommit() {
        TransactionTemplate transaction = new TransactionTemplate(transactionManager);
        transaction.executeWithoutResult(tx -> {
            perform("DELETE", 204);
            assertThat(probe.events).isEmpty();
        });

        assertThat(probe.events).hasSize(1);
        BroadcastDeletedEvent event = probe.events.get(0);
        assertThat(event.eventId()).isNotNull();
        assertThat(event.broadcastId()).isEqualTo(id);
        assertThat(event.ownerId()).isEqualTo(owner);
        assertThat(event.streamSessionId()).isNull();
        assertThat(event.occurredAt()).isEqualTo(((Timestamp) row().get("deleted_at")).toInstant());
        perform("DELETE", 404);
        assertThat(probe.events).hasSize(1);
    }

    @Test
    void endedDeletionCarriesLastStreamSession() {
        UUID sessionId = UUID.randomUUID();
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', active_stream_session_id = ?, "
                + "started_at = now(), ended_at = now() WHERE id = ?", sessionId, id);

        perform("DELETE", 204);

        assertThat(probe.events).singleElement().satisfies(event -> {
            assertThat(event.streamSessionId()).isEqualTo(sessionId);
            assertThat(event.broadcastId()).isEqualTo(id);
        });
    }

    @Test
    void explicitRollbackRestoresDataAndNeverConsumesDeletion() {
        Map<String, Object> before = row();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            perform("DELETE", 204);
            assertThat(probe.events).isEmpty();
            tx.setRollbackOnly();
        });

        assertThat(row()).isEqualTo(before);
        assertThat(probe.events).isEmpty();
    }

    @Test
    void updateDoesNotProduceDeletionEvent() {
        perform("PATCH", 204);
        assertThat(row().get("title")).isEqualTo("수정");
        assertThat(probe.events).isEmpty();
    }

    @Test
    void publishingFailureRollsBackDeletionAndNeverConsumesEvent() {
        Map<String, Object> before = row();
        probe.failPublishing = true;

        perform("DELETE", 500);

        assertThat(row()).isEqualTo(before);
        assertThat(probe.events).isEmpty();
    }

    @Test
    void consumerFailureCannotUndoCommittedDeletion() {
        probe.failConsuming = true;

        perform("DELETE", 204);

        assertThat(row().get("deleted_at")).isNotNull();
        assertThat(row().get("version")).isEqualTo(1L);
        assertThat(probe.events).hasSize(1);
    }

    @Test
    void rejectedRequestsNeverConsumeDeletion() throws Exception {
        for (String method : List.of("PATCH", "DELETE")) {
            mockMvc.perform(request(method, "수정").with(member(owner + 1000)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(request(method, "수정").with(member(owner)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(request(method, "수정").with(RealCsrf.token(csrf)))
                    .andExpect(status().isUnauthorized());
            mockMvc.perform(request(method, id + 1000).with(member(owner)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isNotFound());
        }
        jdbc.update("UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = ?, started_at = now() "
                + "WHERE id = ?", UUID.randomUUID(), id);
        perform("DELETE", 409);
        jdbc.update("UPDATE broadcasts SET status = 'ENDED', ended_at = now(), deleted_at = now() WHERE id = ?", id);
        for (String method : List.of("PATCH", "DELETE")) {
            perform(method, 404);
        }
        assertThat(probe.events).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"PATCH,PATCH", "PATCH,DELETE", "DELETE,PATCH", "DELETE,DELETE"})
    void staleRequestConflictsAndOnlyCommittedDeletionIsConsumed(String loser, String winner) throws Exception {
        MvcResult failed = raceStaleAgainst(loser, winner);

        assertThat(failed.getResponse().getStatus()).isEqualTo(409);
        assertThat(failed.getResponse().getContentAsString()).contains("BROADCAST_CHANGE_CONFLICT");
        assertThat(MediaType.parseMediaType(failed.getResponse().getContentType()))
                .matches(type -> type.isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)); // RF-02 F04 형식 유지
        assertCommittedWinnerOnly(loser, winner);
    }

    /**
     * BC-T050·BC-T051(BC-D044): 관리 화면 수정·삭제도 같은 app 서비스 트랜잭션의 실제 낙관적 잠금 실패를 409 HTML 오류 화면으로
     * 응답하고 롤백한다(500 아님). 이긴 요청은 REST다.
     */
    @ParameterizedTest
    @CsvSource({"JSP_EDIT,PATCH", "JSP_EDIT,DELETE", "JSP_DELETE,PATCH", "JSP_DELETE,DELETE"})
    void staleManageScreenRequestRendersConflictErrorPage(String loser, String winner) throws Exception {
        MvcResult failed = raceStaleAgainst(loser, winner);

        assertThat(failed.getResponse().getStatus()).isEqualTo(409);
        assertThat(failed.getResponse().getForwardedUrl()).isEqualTo(ERROR_VIEW);
        assertThat(failed.getRequest().getAttribute("errorStatus")).isEqualTo(409);
        assertCommittedWinnerOnly(loser, winner);
    }

    @Test
    void manageScreenDeletionIsConsumedOnceOnlyAfterRealCommit() {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            perform("JSP_DELETE", 303);
            assertThat(probe.events).isEmpty();
        });

        assertThat(probe.events).hasSize(1);
        assertThat(probe.events.get(0).broadcastId()).isEqualTo(id);
        perform("JSP_DELETE", 404);
        assertThat(probe.events).hasSize(1);
    }

    /** 진 요청이 실제 SELECT 직후 기다리는 동안 이긴 요청이 같은 version으로 커밋한다. 진 요청의 결과를 돌려준다. */
    private MvcResult raceStaleAgainst(String loser, String winner) throws Exception {
        CountDownLatch staleRead = new CountDownLatch(1);
        CountDownLatch winnerCommitted = new CountDownLatch(1);
        AtomicReference<Thread> staleThread = new AtomicReference<>();
        AtomicInteger staleReads = new AtomicInteger();
        doAnswer(invocation -> {
            Object found = invocation.callRealMethod();
            if (Thread.currentThread() == staleThread.get()) {
                staleReads.incrementAndGet();
                staleRead.countDown();
                if (!winnerCommitted.await(15, TimeUnit.SECONDS)) {
                    throw new AssertionError("winning request did not finish");
                }
            }
            return found;
        }).when(broadcasts).findActiveById(eq(id));

        ExecutorService executor = Executors.newSingleThreadExecutor();
        try {
            Future<MvcResult> stale = executor.submit(() -> {
                staleThread.set(Thread.currentThread());
                return mockMvc.perform(request(loser, "실패 수정").with(member(owner)).with(RealCsrf.token(csrf)))
                        .andReturn();
            });
            assertThat(staleRead.await(15, TimeUnit.SECONDS)).isTrue();
            mockMvc.perform(request(winner, "커밋 수정").with(member(owner)).with(RealCsrf.token(csrf)))
                    .andExpect(status().isNoContent());
            winnerCommitted.countDown();

            MvcResult failed = stale.get(15, TimeUnit.SECONDS);
            assertThat(staleReads.get()).isEqualTo(1);
            return failed;
        } finally {
            winnerCommitted.countDown();
            executor.shutdownNow();
            assertThat(executor.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void assertCommittedWinnerOnly(String loser, String winner) {
        Map<String, Object> current = row();
        assertThat(current.get("version")).isEqualTo(1L);
        assertThat(current.get("title")).isEqualTo(winner.equals("PATCH") ? "커밋 수정" : "원본");
        if (winner.equals("DELETE")) {
            assertThat(current.get("deleted_at")).isNotNull();
            assertThat(probe.events).hasSize(1);
            perform(loser, 404); // 삭제 후 새 조회는 충돌이 아닌 404다.
        } else {
            assertThat(current.get("deleted_at")).isNull();
            assertThat(probe.events).isEmpty();
        }
    }

    private void perform(String method, int expectedStatus) {
        try {
            mockMvc.perform(request(method, "수정").with(member(owner)).with(RealCsrf.token(csrf)))
                    .andExpect(status().is(expectedStatus));
        } catch (Exception ex) {
            throw new AssertionError(ex);
        }
    }

    private MockHttpServletRequestBuilder request(String method, String title) {
        return request(method, id, title);
    }

    private MockHttpServletRequestBuilder request(String method, long target) {
        return request(method, target, "수정");
    }

    private MockHttpServletRequestBuilder request(String method, long target, String title) {
        String path = "/api/v1/broadcasts/" + target;
        String manage = "/manage/broadcasts/" + target;
        return switch (method) {
            case "DELETE" -> delete(path);
            case "JSP_EDIT" -> post(manage + "/edit").contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .param("title", title);
            case "JSP_DELETE" -> post(manage + "/delete");
            default -> patch(path).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + title + "\"}");
        };
    }

    private Map<String, Object> row() {
        return jdbc.queryForMap("SELECT * FROM broadcasts WHERE id = ?", id);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class EventTestConfiguration {
        @Bean
        DeletionProbe deletionProbe() {
            return new DeletionProbe();
        }
    }

    static class DeletionProbe {
        final List<BroadcastDeletedEvent> events = new CopyOnWriteArrayList<>();
        volatile boolean failPublishing;
        volatile boolean failConsuming;

        /** 테스트 전용 발행 장애 주입. 커밋 전 업무 처리를 하는 소비자가 아니다. */
        @EventListener
        public void failPublicationWhenRequested(BroadcastDeletedEvent event) {
            if (failPublishing) {
                throw new IllegalStateException("test publication failure");
            }
        }

        @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
        public void consume(BroadcastDeletedEvent event) {
            events.add(event);
            if (failConsuming) {
                throw new IllegalStateException("test consumer failure");
            }
        }
    }
}
