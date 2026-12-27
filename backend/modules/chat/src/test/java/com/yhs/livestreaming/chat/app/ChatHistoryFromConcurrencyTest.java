package com.yhs.livestreaming.chat.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.chat.domain.MessageContent;
import com.yhs.livestreaming.chat.out.ChatMessageRepositoryAdapter;
import com.yhs.livestreaming.member.app.api.MemberAccountStatus;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 시각 기준 조회의 두 SQL 사이에 메시지가 지워지는 경우(CH-D082 (3)(4), CH-T061 (2)). 시작 위치를 찾은 직후 다른 트랜잭션이 커밋하도록 저장소를
 * 감싸 순서를 고정한다. 서비스는 운영과 같은 읽기 전용·기본 격리 수준 트랜잭션에서 부른다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Import(ChatMessageRepositoryAdapter.class)
@Testcontainers
class ChatHistoryFromConcurrencyTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String LOGICAL = "UPDATE chat_messages SET deleted_at = now() WHERE id = ?";
    private static final String PHYSICAL = "DELETE FROM chat_messages WHERE id = ?";
    private static final long BROADCAST = 10L;
    private static final long SENDER = 20L;
    private static final Instant FROM = Instant.parse("2026-12-27T09:00:00Z");

    @Autowired
    private ChatMessageRepositoryAdapter repository;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private final BroadcastQueryApi broadcasts = mock(BroadcastQueryApi.class);
    private final MemberQueryApi members = mock(MemberQueryApi.class);

    @BeforeEach
    void setUp() {
        given(broadcasts.findStatus(anyLong())).willReturn(Optional.of(
                new BroadcastStatusView(BROADCAST, 1L, BroadcastState.ENDED, null, "a".repeat(32))));
        given(members.findAllByIds(anyCollection())).willReturn(List.of(
                new MemberSummary(SENDER, "시청자01", "USER", MemberAccountStatus.ACTIVE)));
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM chat_messages");
    }

    private long append(Instant createdAt) {
        ChatMessage message = ChatMessage.text(BROADCAST, SENDER, UUID.randomUUID(), MessageContent.of("메시지"), createdAt);
        return new TransactionTemplate(transactionManager).execute(status -> repository.append(message)).getId();
    }

    /** 시작 위치를 찾은 직후 {@code sql}을 별도 트랜잭션으로 커밋하고 나머지 조회를 이어 간다. */
    private List<Long> idsFromWhileDeleting(String sql, long messageId) {
        AtomicInteger interrupted = new AtomicInteger();
        TransactionTemplate other = new TransactionTemplate(transactionManager);
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        ChatMessageRepository wrapped = (ChatMessageRepository) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {ChatMessageRepository.class}, (proxy, method, args) -> {
                    try {
                        Object result = method.invoke(repository, args);
                        if (method.getName().equals("findFirstVisibleIdFrom")) {
                            interrupted.incrementAndGet();
                            assertThat(other.<Integer>execute(status -> jdbc.update(sql, messageId))).isEqualTo(1);
                        }
                        return result;
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
        ChatHistoryService service = new ChatHistoryService(wrapped, broadcasts, members,
                new ChatRetentionProperties(Duration.ofDays(30)), Clock.fixed(FROM.plusSeconds(3600), ZoneOffset.UTC));
        TransactionTemplate request = new TransactionTemplate(transactionManager);
        request.setReadOnly(true);

        ChatHistoryPage page = request.execute(status -> service.findHistoryFrom(BROADCAST, FROM, null));

        assertThat(interrupted).hasValue(1);
        return page.items().stream().map(ChatHistoryItem::messageId).toList();
    }

    @ParameterizedTest
    @ValueSource(strings = {LOGICAL, PHYSICAL})
    void deletedStartIsExcludedAndLaterMessagesRemain(String sql) {
        long start = append(FROM);
        long second = append(FROM.plusSeconds(1));
        long third = append(FROM.plusSeconds(2));

        assertThat(idsFromWhileDeleting(sql, start)).containsExactly(second, third);
    }

    @ParameterizedTest
    @ValueSource(strings = {LOGICAL, PHYSICAL})
    void deletedLaterMessageIsExcluded(String sql) {
        long start = append(FROM);
        long second = append(FROM.plusSeconds(1));
        long third = append(FROM.plusSeconds(2));

        assertThat(idsFromWhileDeleting(sql, second)).containsExactly(start, third);
    }

    /** 시작 위치는 첫 SQL 시점 기준이라 다시 찾지 않는다. 그래서 from보다 이른 역전 메시지가 맨 앞에 올 수 있다(CH-D080 (4)의 한계). */
    @ParameterizedTest
    @ValueSource(strings = {LOGICAL, PHYSICAL})
    void deletedStartWithClockGoneBackKeepsEveryLaterMessage(String sql) {
        long start = append(FROM.plusSeconds(10));
        long earlier = append(FROM.minusSeconds(5));
        long valid = append(FROM.plusSeconds(1));

        assertThat(idsFromWhileDeleting(sql, start)).containsExactly(earlier, valid);
    }

    @Test
    void deletingTheOnlyMessageLeavesAnEmptyPage() {
        assertThat(idsFromWhileDeleting(LOGICAL, append(FROM))).isEmpty();
    }
}
