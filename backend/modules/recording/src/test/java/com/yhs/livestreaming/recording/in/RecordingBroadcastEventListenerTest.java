package com.yhs.livestreaming.recording.in;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import com.yhs.livestreaming.broadcast.app.api.BroadcastDeletedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastEndedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastInterruptedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastResumedEvent;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStartedEvent;
import com.yhs.livestreaming.recording.app.RecordingDeletionService;
import com.yhs.livestreaming.recording.app.RecordingInspectionService;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;
import org.springframework.transaction.support.AbstractPlatformTransactionManager;
import org.springframework.transaction.support.DefaultTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

/** 방송 이벤트는 커밋된 뒤에만, 확인할 방송을 알리고 검사를 앞당기는 데만 쓴다. 실패해도 방송 쪽으로 번지지 않는다(RC-D026 (1)). */
class RecordingBroadcastEventListenerTest {

    private static final UUID ID = UUID.randomUUID();
    private static final Instant AT = Instant.parse("2026-12-27T09:00:00Z");

    private final RecordingInspectionService service = mock(RecordingInspectionService.class);
    private final RecordingDeletionService deletions = mock(RecordingDeletionService.class);
    private final RecordingInspectionRunner runner = mock(RecordingInspectionRunner.class);
    private final TransactionTemplate transaction = new TransactionTemplate(new NoTransactionManager());
    private AnnotationConfigApplicationContext context;

    @Configuration(proxyBeanMethods = false)
    @EnableTransactionManagement
    static class Config {
    }

    @BeforeEach
    void setUp() {
        context = new AnnotationConfigApplicationContext();
        context.register(Config.class);
        context.registerBean(RecordingBroadcastEventListener.class,
                () -> new RecordingBroadcastEventListener(service, deletions, runner));
        context.refresh();
    }

    @AfterEach
    void close() {
        context.close();
    }

    private void publish(Object event) {
        transaction.executeWithoutResult(status -> context.publishEvent(event));
    }

    @Test
    void startedAndResumedBroadcastsAreWatched() {
        publish(new BroadcastStartedEvent(ID, 10, 20, ID, AT));
        publish(new BroadcastResumedEvent(ID, 11, 20, ID, AT));

        verify(service).watch(10);
        verify(service).watch(11);
        verify(runner, times(2)).wake();
    }

    @Test
    void otherChangesOnlyBringTheInspectionForward() {
        publish(new BroadcastInterruptedEvent(ID, 10, 20, ID, AT));
        publish(new BroadcastEndedEvent(ID, 10, 20, ID, AT));
        publish(new BroadcastDeletedEvent(ID, 10, 20, null, AT));

        verify(service, never()).watch(anyLong());
        verify(runner, times(3)).wake();
    }

    @Test
    void onlyADeletionIsHandedOverForConfirmation() {
        publish(new BroadcastEndedEvent(ID, 10, 20, ID, AT));
        verify(deletions, never()).request(anyLong());
        publish(new BroadcastDeletedEvent(ID, 10, 20, null, AT));
        verify(deletions).request(10);
    }

    @Test
    void rolledBackChangesAreIgnored() {
        transaction.executeWithoutResult(status -> {
            context.publishEvent(new BroadcastStartedEvent(ID, 10, 20, ID, AT));
            verify(service, never()).watch(anyLong());
            status.setRollbackOnly();
        });

        verify(service, never()).watch(anyLong());
        verify(runner, never()).wake();
    }

    @Test
    void failuresStayHere() {
        doThrow(new IllegalStateException("boom")).when(runner).wake();

        assertThatCode(() -> publish(new BroadcastEndedEvent(ID, 10, 20, ID, AT))).doesNotThrowAnyException();
        verify(runner).wake();
    }

    private static final class NoTransactionManager extends AbstractPlatformTransactionManager {
        @Override
        protected Object doGetTransaction() {
            return new Object();
        }

        @Override
        protected void doBegin(Object transaction, TransactionDefinition definition) {
        }

        @Override
        protected void doCommit(DefaultTransactionStatus status) {
        }

        @Override
        protected void doRollback(DefaultTransactionStatus status) {
        }
    }
}
