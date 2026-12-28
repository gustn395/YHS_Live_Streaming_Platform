package chatload;

import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.io.IOException;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * 측정 전용 PostgreSQL·Redis(Testcontainers)와 서버 환경변수. 외부 접속 정보를 받지 않고 여기서 만든 컨테이너에만 연결한다. 비밀값은 실행마다
 * 임의로 만들고 파일에 남기지 않는다.
 */
public final class LoadEnvironment implements AutoCloseable {

    public static final String ORIGIN = "https://load.test";
    static final String REDIS_MARKER = "chatload:environment";

    private static final SecureRandom RANDOM = new SecureRandom();
    /**
     * auto_explain을 올린 PostgreSQL 실행 명령. fsync=off는 Testcontainers 기본값을 그대로 둔다. log_min_duration은 여기 두지
     * 않는다: 명령줄 값은 ALTER SYSTEM보다 우선해 {@link #planLogging(boolean)}이 듣지 않는다(기본값 -1 = 꺼짐).
     */
    static final List<String> PLAN_LOGGING_COMMAND = List.of("postgres", "-c", "fsync=off",
            "-c", "shared_preload_libraries=auto_explain", "-c", "auto_explain.log_analyze=on", "-c", "auto_explain.log_buffers=on", "-c", "auto_explain.log_timing=on",
            "-c", "auto_explain.log_format=json", "-c", "auto_explain.log_parameter_max_length=0",
            "-c", "log_parameter_max_length=0", "-c", "log_parameter_max_length_on_error=0");

    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine")
            .withDatabaseName("chatload").withUsername("chatload").withPassword(hex());
    private final GenericContainer<?> redis = new GenericContainer<>("redis:7.4-alpine").withExposedPorts(6379)
            // 비밀번호가 없으므로 이 PC에서만 연결할 수 있게 한다
            // 포트를 자동 배정에 맡기면 다른 컨테이너가 모든 주소로 쓰는 포트와 겹칠 수 있어 하나로 고정한다(동시에 두 환경을 띄울 수 없다)
            .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                    new PortBinding(Ports.Binding.bindIpAndPort("127.0.0.1", 26_379), ExposedPort.tcp(6379))));
    /** 이 환경을 만들 때 DB(별도 스키마)와 Redis에 남기는 표지. 초기화 전에 둘 다 확인한다. */
    private final String marker = hex();
    /** 이 환경에 마지막으로 연결한 서버 프로세스. */
    private volatile Process server;
    private final Map<String, String> secrets = new LinkedHashMap<>();

    public LoadEnvironment() {
        this(false);
    }

    /**
     * {@code planLogging}이 참이면 PostgreSQL에 auto_explain을 올려 둔다(RF-04 ④ 설계 DQ3). 처음에는 꺼진 상태(log_min_duration -1)라
     * 계측 비용이 없고 {@link #planLogging(boolean)}으로 켜고 끈다. 바인딩 값은 계획·오류 로그 어디에도 남기지 않는다.
     */
    public LoadEnvironment(boolean planLogging) {
        if (planLogging) {
            postgres.withCommand(PLAN_LOGGING_COMMAND.toArray(String[]::new));
        }
        try {
            postgres.start();
            redis.start();
            mark();
        } catch (RuntimeException failed) { // 호출자는 이 객체를 받지 못하므로 시작한 컨테이너를 여기서 멈춘다
            try {
                close();
            } catch (RuntimeException alsoFailed) {
                failed.addSuppressed(alsoFailed);
            }
            throw failed;
        }
        for (String key : new String[] {"MEMBER_PASSWORD_PEPPER_KEY", "AUTH_JWT_KEY", "MEMBER_OTP_HMAC_KEY"}) {
            byte[] value = new byte[32];
            RANDOM.nextBytes(value);
            secrets.put(key, Base64.getEncoder().encodeToString(value));
        }
        for (String key : new String[] {"GOOGLE_CLIENT_SECRET", "STREAMING_MEDIAMTX_AUTH_SECRET",
                "STREAMING_MEDIAMTX_API_SECRET", "RECORDING_MEDIAMTX_HOOK_SECRET"}) {
            secrets.put(key, hex());
        }
        // 형식만 맞는 가짜 키. 부하 도구는 Toss를 부르지 않는다(DN-D019)
        secrets.put("TOSS_PAYMENTS_SECRET_KEY", "test_gsk_" + hex());
    }

    private void mark() {
        try (Connection db = connect(); Statement sql = db.createStatement()) {
            sql.execute("CREATE SCHEMA chatload_marker");
            sql.execute("CREATE TABLE chatload_marker.environment (token text NOT NULL)");
            sql.execute("INSERT INTO chatload_marker.environment VALUES ('" + marker + "')");
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        redis("SET", REDIS_MARKER, marker);
    }

    public Connection connect() throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    /** 서버 프로세스의 환경변수. 채팅 제한은 넣지 않아 운영 기본값이 쓰인다. 신뢰 프록시는 이 PC(도구)뿐이다. */
    public Map<String, String> serverVariables() {
        Map<String, String> env = new LinkedHashMap<>(secrets);
        env.put("SPRING_DATASOURCE_URL", postgres.getJdbcUrl());
        env.put("SPRING_DATASOURCE_USERNAME", postgres.getUsername());
        env.put("SPRING_DATASOURCE_PASSWORD", postgres.getPassword());
        env.put("SPRING_DATA_REDIS_HOST", redis.getHost());
        env.put("SPRING_DATA_REDIS_PORT", String.valueOf(redis.getMappedPort(6379)));
        env.put("MEMBER_PASSWORD_PEPPER_KEY_ID", "load");
        env.put("AUTH_JWT_KEY_ID", "load");
        env.put("MEMBER_OTP_HMAC_KEY_ID", "load");
        env.put("MEMBER_OTP_MAIL_FROM", "load@example.com");
        env.put("SPRING_MAIL_HOST", "localhost");
        env.put("MEMBER_SMTP_AUTH", "false");
        env.put("MEMBER_SMTP_STARTTLS", "false");
        env.put("GOOGLE_CLIENT_ID", "load");
        env.put("MEMBER_OAUTH_PUBLIC_BASE_URL", ORIGIN);
        env.put("MEMBER_PASSWORD_RESET_LINK_BASE_URL", ORIGIN);
        env.put("CHAT_WEBSOCKET_ALLOWED_ORIGINS", ORIGIN);
        env.put("MEMBER_CLIENTIP_TRUSTEDPROXIES", "127.0.0.1/32");
        return env;
    }

    void startedServer(Process process) {
        server = process;
    }

    /**
     * DB와 Redis를 비운다. 서버가 떠 있지 않을 때만 부른다(다음 기동의 Flyway가 스키마를 다시 만든다). 이 객체가 만든 측정 전용 환경이 아니면
     * 아무것도 지우지 않고 실패한다.
     */
    public void reset() {
        if (server != null && server.isAlive()) { // 종료를 확인하지 못한 서버가 아직 쓰고 있을 수 있다
            throw new IllegalStateException("이 환경의 서버가 아직 살아 있어 초기화하지 않았다: pid=" + server.pid());
        }
        requireOwnEnvironment();
        try (Connection db = connect(); Statement sql = db.createStatement()) {
            db.setAutoCommit(false); // 다시 만들지 못하면 삭제도 되돌린다
            sql.execute("DROP SCHEMA public CASCADE");
            sql.execute("CREATE SCHEMA public");
            db.commit();
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        // 한 번에 실행하지만 되돌리지는 않는다. 비운 뒤 실패하면 표지가 없으므로 다음 초기화가 거부된다
        redis("EVAL", "redis.call('FLUSHALL') return redis.call('SET', KEYS[1], ARGV[1])", "1", REDIS_MARKER, marker);
    }

    private void requireOwnEnvironment() {
        boolean database;
        try (Connection db = connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery("SELECT token FROM chatload_marker.environment")) {
            database = row.next() && marker.equals(row.getString(1));
        } catch (SQLException ex) {
            throw new IllegalStateException("측정 전용 DB인지 확인하지 못해 초기화하지 않았다", ex);
        }
        if (!database || !marker.equals(redis("GET", REDIS_MARKER))) {
            throw new IllegalStateException("측정 전용 환경의 표지가 없어 초기화하지 않았다");
        }
    }

    /** 컨테이너 안에서 redis-cli 명령 하나를 실행하고 출력을 돌려준다. 서버가 오류로 답하면 예외다({@code -e}). */
    public String redis(String... command) {
        String[] full = new String[command.length + 2];
        full[0] = "redis-cli";
        full[1] = "-e";
        System.arraycopy(command, 0, full, 2, command.length);
        return exec(redis, full);
    }

    /**
     * auto_explain을 켜고 끈다(서버 설정 다시 읽기). {@code pg_reload_conf()}는 신호만 보내고 돌아오므로, 새 연결에서 새 값이 보일 때까지
     * 기다린다. 서버는 설정을 다시 읽은 뒤 기존 연결에 신호를 보내고 나서 새 연결을 받으므로, 그때부터 열려 있는 연결도 다음 문장부터
     * 새 값을 따른다. 호출자는 요청을 보내 계획 로그가 생기는지로 한 번 더 확인한다.
     */
    public void planLogging(boolean enabled) {
        String value = enabled ? "0" : "-1";
        try (Connection db = connect(); Statement sql = db.createStatement()) {
            sql.execute("ALTER SYSTEM SET auto_explain.log_min_duration = " + value);
            sql.execute("SELECT pg_reload_conf()");
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (!value.equals(minDuration())) {
            if (System.nanoTime() > deadline) {
                throw new IllegalStateException("auto_explain 설정이 5초 안에 반영되지 않았다: " + value);
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(ex);
            }
        }
    }

    private String minDuration() {
        try (Connection db = connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery("SELECT setting FROM pg_settings "
                        + "WHERE name = 'auto_explain.log_min_duration'")) {
            row.next();
            return row.getString(1);
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    /** PostgreSQL 컨테이너 로그 전체. 원문은 파일로 남기지 않고 호출자가 요약만 쓴다. */
    public String postgresLog() {
        return postgres.getLogs();
    }

    /** 컨테이너가 지금까지 쓴 CPU 시간(마이크로초). 앞뒤 차이로 본다. */
    public long postgresCpuMicros() {
        return cpuMicros(postgres);
    }

    public long redisCpuMicros() {
        return cpuMicros(redis);
    }

    private static long cpuMicros(GenericContainer<?> container) {
        return exec(container, "cat", "/sys/fs/cgroup/cpu.stat").lines().filter(line -> line.startsWith("usage_usec "))
                .mapToLong(line -> Long.parseLong(line.substring("usage_usec ".length()).trim())).findFirst()
                .orElseThrow(() -> new IllegalStateException("cgroup cpu.stat에 usage_usec이 없다"));
    }

    private static String exec(GenericContainer<?> container, String... command) {
        try {
            ExecResult result = container.execInContainer(command);
            if (result.getExitCode() != 0) {
                throw new IllegalStateException("컨테이너 명령 실패: " + command[0] + " exit=" + result.getExitCode());
            }
            return result.getStdout().trim();
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private static String hex() {
        byte[] value = new byte[24];
        RANDOM.nextBytes(value);
        return HexFormat.of().formatHex(value);
    }

    @Override
    public void close() {
        try {
            redis.stop();
        } catch (RuntimeException failed) {
            try {
                postgres.stop();
            } catch (RuntimeException alsoFailed) {
                failed.addSuppressed(alsoFailed);
            }
            throw failed;
        }
        postgres.stop();
    }

    // ---- 데이터 ----

    /** ACTIVE 회원을 만들고 ID를 돌려준다. */
    public long member(String username) {
        return insert("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                + "account_type, account_status, created_at, updated_at) VALUES (?, 'x', ?, true, ?, 'USER', 'LOCAL', "
                + "'ACTIVE', now(), now()) RETURNING id", username, username + "@example.com", username);
    }

    /** LIVE 방송을 만들고 ID를 돌려준다. */
    public long liveBroadcast(long ownerId) {
        return insert("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                + "active_stream_session_id, started_at, version, created_at, updated_at) VALUES (?, '부하 측정', '', "
                + "md5(random()::text), 'LIVE', gen_random_uuid(), now() - interval '1 hour', 0, now(), now()) "
                + "RETURNING id", ownerId);
    }

    /** 방송에 이미 쌓인 메시지 {@code count}건을 넣고 통계를 갱신한다. */
    public void existingMessages(long broadcastId, long senderId, int count) {
        try (Connection db = connect(); Statement sql = db.createStatement()) {
            sql.execute("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                    + "created_at) SELECT " + broadcastId + ", " + senderId + ", gen_random_uuid(), 'TEXT', "
                    + "'이미 저장된 채팅 메시지 ' || n, now() - interval '30 minutes' FROM generate_series(1, " + count + ") n");
            sql.execute("VACUUM ANALYZE chat_messages");
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private long insert(String statement, Object... values) {
        try (Connection db = connect(); PreparedStatement sql = db.prepareStatement(statement)) {
            for (int i = 0; i < values.length; i++) {
                sql.setObject(i + 1, values[i]);
            }
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                return row.getLong(1);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
