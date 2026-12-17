package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** 초기화가 측정 전용 환경에서만 되는지(CH-BE-11 ④ 조건). 이 테스트가 만든 컨테이너만 쓴다. */
class LoadEnvironmentTest {

    private final LoadEnvironment environment = new LoadEnvironment();

    @AfterEach
    void stop() {
        environment.close();
    }

    @Test
    void resetClearsOnlyAnEnvironmentThatCarriesItsMarkerInBothStores() throws Exception {
        seed();
        environment.reset();
        assertThat(userTableExists()).isFalse();
        assertThat(environment.redis("EXISTS", "user:data")).isEqualTo("0");

        seed(); // 초기화한 뒤에도 같은 환경으로 알아본다. 이제 Redis 표지가 다르면 DB도 지우지 않는다
        environment.redis("SET", LoadEnvironment.REDIS_MARKER, "other");
        assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class);
        assertDataKept();

        environment.redis("DEL", LoadEnvironment.REDIS_MARKER);
        assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class);
        assertDataKept();
    }

    @Test
    void resetRefusesADatabaseWithoutTheMarker() throws Exception {
        seed();
        execute("DROP SCHEMA chatload_marker CASCADE");

        assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class);
        assertDataKept();
    }

    @Test
    void failedResetKeepsTheSchemaAndAFailedRedisCommandIsNotIgnored() throws Exception {
        seed();
        execute("CREATE FUNCTION chatload_marker.refuse() RETURNS event_trigger LANGUAGE plpgsql AS "
                + "$$ BEGIN RAISE EXCEPTION 'refused'; END $$");
        execute("CREATE EVENT TRIGGER refuse ON ddl_command_start WHEN TAG IN ('CREATE SCHEMA') "
                + "EXECUTE FUNCTION chatload_marker.refuse()");

        assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class);
        assertDataKept();

        assertThatThrownBy(() -> environment.redis("INCR", LoadEnvironment.REDIS_MARKER))
                .isInstanceOf(IllegalStateException.class); // 서버가 오류로 답한 명령
    }

    private void seed() throws Exception {
        execute("CREATE TABLE public.user_data (id int)");
        environment.redis("SET", "user:data", "1");
    }

    private void assertDataKept() throws Exception {
        assertThat(userTableExists()).isTrue();
        assertThat(environment.redis("EXISTS", "user:data")).isEqualTo("1");
    }

    private boolean userTableExists() throws Exception {
        try (Connection db = environment.connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery("SELECT to_regclass('public.user_data') IS NOT NULL")) {
            row.next();
            return row.getBoolean(1);
        }
    }

    private void execute(String statement) throws Exception {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute(statement);
        }
    }
}
