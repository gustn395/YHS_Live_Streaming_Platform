package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.ArrayList;
import java.util.List;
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
    void passesTheOriginalExceptionAndCountsAcquireTimeouts() {
        long before = SendProbe.acquireTimeouts();
        DataSource source = SendProbe.timed(stub(DataSource.class));
        failure = new SQLTransientConnectionException("Connection is not available");

        assertThatThrownBy(source::getConnection).isSameAs(failure);
        assertThat(SendProbe.acquireTimeouts() - before).isEqualTo(1);
    }
}
