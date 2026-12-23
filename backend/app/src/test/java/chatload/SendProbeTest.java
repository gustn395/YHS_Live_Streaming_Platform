package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.chat.app.ChatPresenceStore;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;

/** JDBC 계측이 호출을 그대로 넘기면서 실행만 세는지 본다. DB 대신 호출을 적는 대역을 쓴다. */
class SendProbeTest {

    private final List<String> calls = new ArrayList<>();
    private SQLException failure;

    @SuppressWarnings("unchecked")
    private <T> T stub(Class<T> type) {
        return (T) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            calls.add(method.getName());
            if (failure != null) {
                throw failure;
            }
            if (method.getName().equals("getConnection")) {
                return stub(Connection.class);
            }
            if (method.getName().equals("prepareStatement")) {
                return stub(PreparedStatement.class);
            }
            return method.getReturnType() == int.class ? 1 : method.getReturnType() == boolean.class ? true : null;
        });
    }

    @Test
    void recordsOnlyExecutionsOfTheTracedThread() throws Exception {
        DataSource source = SendProbe.timed(stub(DataSource.class));
        SendTrace trace = new SendTrace("id", System.nanoTime());
        SendProbe.CURRENT.set(trace);
        try (Connection db = source.getConnection();
                PreparedStatement sql = db.prepareStatement("select pg_advisory_xact_lock(?, ?)")) {
            sql.setInt(1, 7);
            sql.execute();
            db.commit();
        } finally {
            SendProbe.CURRENT.remove();
        }
        try (Connection db = source.getConnection(); PreparedStatement sql = db.prepareStatement("select 1")) {
            sql.execute();
        }

        SendTrace.Row row = trace.end("SENT", System.nanoTime());
        assertThat(row.statements()).isEqualTo(1);
        assertThat(row.firstLockMicros()).isNotNegative();
        assertThat(row.connectionMicros()).isNotNegative();
        assertThat(row.commitMicros()).isNotNegative();
        assertThat(calls).contains("setInt", "execute", "commit", "close");
    }

    @Test
    void failedLockIsNotRecordedAsAcquired() throws Exception {
        DataSource source = SendProbe.timed(stub(DataSource.class));
        SendTrace trace = new SendTrace("id", System.nanoTime());
        SendProbe.CURRENT.set(trace);
        try (Connection db = source.getConnection()) {
            PreparedStatement sql = db.prepareStatement("select pg_advisory_xact_lock(?, ?)");
            failure = new SQLException("canceling statement due to lock timeout", "55P03");
            assertThatThrownBy(sql::execute).isSameAs(failure);
            failure = null;
            db.rollback();
        } finally {
            SendProbe.CURRENT.remove();
        }

        SendTrace.Row row = trace.end("CHAT_SEND_BUSY", System.nanoTime());
        assertThat(row.statements()).isEqualTo(1);
        assertThat(row.failedLockMicros()).isNotNegative();
        assertThat(row.lockHeldMicros()).isEqualTo(-1);
    }

    /** 서버는 방송 확인 SQL이 실패해도 기록을 쓰므로 따로 세야 한다. */
    @Test
    void failedPresenceQueryIsCountedApart() throws Exception {
        DataSource source = SendProbe.timed(stub(DataSource.class));
        SendProbe.REFRESH.reset();
        FutureTask<Void> queries = new FutureTask<>(() -> {
            try (Connection db = source.getConnection()) {
                PreparedStatement sql = db.prepareStatement("select 1");
                sql.execute();
                failure = new SQLException("broken");
                assertThatThrownBy(sql::execute).isSameAs(failure);
                failure = null;
            }
            return null;
        });
        Thread presence = new Thread(queries, SendProbe.PRESENCE_THREAD);
        presence.setDaemon(true);
        presence.start();
        try {
            queries.get(5, TimeUnit.SECONDS); // 작업 스레드의 단언 실패와 예외를 여기서 던진다
        } finally {
            presence.interrupt();
            presence.join(5_000);
        }

        RefreshResult result = SendProbe.REFRESH.await(0);
        assertThat(result.statements()).isEqualTo(2);
        assertThat(result.failedStatements()).isEqualTo(1);
    }

    /** 실패한 쓰기는 완료로 세지 않고 원래 예외를 그대로 던진다. */
    @Test
    void failedPresenceWriteIsCountedApart() throws Exception {
        IllegalStateException broken = new IllegalStateException("redis");
        ChatPresenceStore store = (ChatPresenceStore) new SendProbe().postProcessAfterInitialization(
                Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {ChatPresenceStore.class},
                        (proxy, method, args) -> {
                            if (args[0].equals(2L)) {
                                throw broken;
                            }
                            return null;
                        }), "store");
        SendProbe.REFRESH.reset();
        store.replace(1, List.of());
        assertThatThrownBy(() -> store.replace(2, List.of())).isSameAs(broken);

        long start = System.nanoTime();
        RefreshResult result = SendProbe.REFRESH.await(2);
        assertThat(result.written()).isEqualTo(1);
        assertThat(result.failedWrites()).isEqualTo(1);
        assertThat(System.nanoTime() - start).as("실패하면 남은 시간을 기다리지 않는다").isLessThan(5_000_000_000L);
    }

    @Test
    void passesTheOriginalExceptionAndCountsAcquireTimeouts() {
        long before = SendProbe.acquireTimeouts();
        DataSource source = SendProbe.timed(stub(DataSource.class));
        failure = new SQLTransientConnectionException("Connection is not available");

        assertThatThrownBy(source::getConnection).isSameAs(failure);
        assertThat(SendProbe.acquireTimeouts() - before).isEqualTo(1);
    }
}
