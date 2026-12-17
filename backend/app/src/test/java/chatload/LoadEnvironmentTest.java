package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Collections;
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

    /** Lua도 앞 명령을 되돌리지 않는다. 비운 뒤 표지를 적지 못한 환경은 다시 쓰지 않아야 한다. */
    @Test
    void environmentWhoseMarkerWasLostDuringResetIsNotReused() throws Exception {
        environment.redis("ACL", "SETUSER", "default", "-set");
        assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class);
        environment.redis("ACL", "SETUSER", "default", "+set");
        assertThat(environment.redis("EXISTS", LoadEnvironment.REDIS_MARKER)).isEqualTo("0");

        seed();
        assertThatThrownBy(environment::reset).isInstanceOf(IllegalStateException.class).hasMessageContaining("표지");
        assertDataKept();
    }

    /** 초기화는 서버가 한 번에 실행하는 명령 하나다. 비우기와 표지 사이에서 도구가 멈춰도 표지가 빠지지 않는다. */
    @Test
    void resetClearsRedisAndWritesTheMarkerInOneCommand() {
        environment.redis("CONFIG", "RESETSTAT");
        environment.reset();

        assertThat(environment.redis("INFO", "commandstats")).contains("cmdstat_eval:calls=1");
        assertThat(environment.redis("EXISTS", LoadEnvironment.REDIS_MARKER)).isEqualTo("1");
    }

    @Test
    void redisIsReachableOnlyFromThisMachine() throws Exception {
        int port = Integer.parseInt(environment.serverVariables().get("SPRING_DATA_REDIS_PORT"));
        // 자동 배정 포트는 다른 컨테이너가 모든 주소로 쓰는 포트와 겹쳐 기동에 실패할 수 있다
        assertThat(port).isEqualTo(26_379);
        try (Socket local = new Socket()) {
            local.connect(new InetSocketAddress("127.0.0.1", port), 2_000);
        }
        for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            for (InetAddress address : Collections.list(network.getInetAddresses())) {
                if (address instanceof Inet4Address && !address.isLoopbackAddress() && network.isUp()) {
                    assertThatThrownBy(() -> {
                        try (Socket other = new Socket()) {
                            other.connect(new InetSocketAddress(address, port), 2_000);
                        }
                    }).isInstanceOf(IOException.class);
                }
            }
        }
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
