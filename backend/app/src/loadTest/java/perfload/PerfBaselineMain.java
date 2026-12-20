package perfload;

import chatload.LatencyHistogram;
import chatload.LoadEnvironment;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.member.in.MemberAuthCookies;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.testcontainers.containers.GenericContainer;

/**
 * RF-01 BE 성능 기준선(RF-D011). 측정 전용 Postgres·Redis·Mailpit을 띄우고, perf 프로파일 서버에 정해진 데이터를 넣은 뒤 경로별 응답 시간
 * p50/p95와 요청당 SQL 수, 관리 포트의 HikariCP·Lettuce 지표를 남긴다. 보고서에는 커밋 SHA와 실행 조건을 함께 적는다.
 *
 * <p>측정 원칙(RF-D006·RF-D011 (3)):
 * <ul>
 *   <li>응답 시간은 한 클라이언트가 요청을 하나씩 보내 잰다. SQL 수는 따로, 주기 작업을 끈 서버에서 요청 전후 Statistics 차이로 잰다.
 *   <li>로그인·OTP·Refresh는 운영 정책(CSRF·OTP 메일·IP 요청 제한)을 그대로 거친다. 제한 안에서 측정하고, 정상·실패(401·429)를 나눠 센다.
 * </ul>
 *
 * <p>실행: {@code ./gradlew :app:perfBaseline --args="--warmup=50 --measure=300"}. {@code --serve=초}는 측정 없이 서버만 띄워 둔다(노출
 * 경계 실측·FE 측정용, 포트는 표준 출력의 {@code ##perfload-serving} 줄). 서버 환경을 덧붙일 때는
 * {@code --server-env=KEY=VALUE}(여러 번, 허용 목록만, {@link #serverEnv}). 보고서는 {@code app/build/perf/}에 남는다.
 */
public final class PerfBaselineMain {

    /*
     * {@code --server-env}로 덧붙일 수 있는 서버 환경(RF-D017 (3)). 관리 포트·DB·Redis·SMTP·프로파일처럼 측정 격리를 정하는 설정은
     * 두 목록에 없으므로 덮어쓸 수 없다. 서버를 띄우기 전에 거부한다. 키는 대소문자까지 정확히 같아야 한다.
     */
    /** 값을 제한하지 않는 키. */
    private static final Set<String> SERVER_ENV_ANY_VALUE = Set.of("CHAT_WEBSOCKET_ALLOWED_ORIGINS");
    /** 정해진 값만 받는 키: 이 PC의 SMTP 인사·Message-ID용 호스트 이름. 발송 대상(SPRING_MAIL_HOST·PORT)은 바꾸지 못한다. */
    private static final Map<String, String> SERVER_ENV_FIXED_VALUE = Map.of(
            "SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST", "localhost",
            "SPRING_MAIL_PROPERTIES_MAIL_HOST", "localhost");

    private static final String MAILPIT_IMAGE = "axllent/mailpit:v1.21.0";
    private static final String PASSWORD = "perf-baseline-password-01";
    private static final int OWNERS = 100;
    private static final int BROADCASTS = 1_000;
    private static final int LIVE = 900;
    private static final int INTERRUPTED = 50;
    private static final int COMMENTS_PER_BROADCAST = 200;
    private static final int CHAT_MESSAGES = 2_000;
    /** IP별 고정 창 기본값(MemberLimitProperties): login 30/10분, refresh 120/10분. 이 안에서 잰다. */
    private static final int LOGIN_WARMUP = 3;
    private static final int LOGIN_MEASURE = 25;
    private static final int REFRESH_WARMUP = 10;
    private static final int REFRESH_MEASURE = 100;
    private static final int SQL_SAMPLES = 5;
    private static final Pattern OTP_LINE = Pattern.compile("로그인 인증 번호: (\\d{4})");
    private static final Pattern MAIL_ID = Pattern.compile("\"ID\":\"([^\"]+)\"");
    private static final Pattern COMMAND_STAT = Pattern.compile("cmdstat_([\\w|]+):calls=(\\d+),usec=\\d+,usec_per_call=([0-9.]+)");
    private static final Pattern MEASUREMENT = Pattern.compile("\"statistic\":\"(\\w+)\",\"value\":([-0-9.Ee+]+)");

    /** OTP 메일을 기다리는 시간. */
    private static final Duration OTP_WAIT = Duration.ofSeconds(30);
    /** 앱 포트 요청의 응답 제한 시간(본문까지). */
    private static final Duration APP_REQUEST_TIMEOUT = Duration.ofSeconds(30);
    /** Mailpit·관리 포트 요청의 응답 제한 시간(본문까지, {@link #sendWithin}). 넘으면 예외로 측정을 끝내고 서버·컨테이너를 정리한다. */
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final StringBuilder report = new StringBuilder();
    private final int warmup;
    private final int measure;
    /** 0보다 크면 측정하지 않고 데이터를 넣은 서버를 이 시간(초) 동안 띄워 둔다. 노출 경계 실측(RF-D012 (5))용이다. */
    private final int serveSeconds;
    private PerfServer server;
    private String mailpitApi;
    private String accessToken;

    private PerfBaselineMain(int warmup, int measure, int serveSeconds) {
        this.serveSeconds = serveSeconds;
        this.warmup = warmup;
        this.measure = measure;
    }

    public static void main(String[] args) throws Exception {
        int warmup = 50;
        int measure = 300;
        int serveSeconds = 0;
        String heap = "1g";
        Map<String, String> extraEnv = new LinkedHashMap<>();
        for (String arg : args) {
            if (arg.startsWith("--warmup=")) {
                warmup = Integer.parseInt(arg.substring(9));
            } else if (arg.startsWith("--measure=")) {
                measure = Integer.parseInt(arg.substring(10));
            } else if (arg.startsWith("--serve=")) {
                serveSeconds = Integer.parseInt(arg.substring(8));
            } else if (arg.startsWith("--heap=")) {
                heap = arg.substring(7);
            } else if (arg.startsWith("--server-env=")) {
                Map.Entry<String, String> pair = serverEnv(arg.substring(13));
                extraEnv.put(pair.getKey(), pair.getValue());
            } else {
                throw new IllegalArgumentException("알 수 없는 인자: " + arg);
            }
        }
        new PerfBaselineMain(warmup, measure, serveSeconds).run(heap, extraEnv);
    }

    static Map.Entry<String, String> serverEnv(String pair) {
        int equals = pair.indexOf('=');
        if (equals <= 0) {
            throw new IllegalArgumentException("--server-env는 KEY=VALUE 형식이어야 한다: " + pair);
        }
        String key = pair.substring(0, equals);
        String value = pair.substring(equals + 1);
        if (SERVER_ENV_ANY_VALUE.contains(key)) {
            return Map.entry(key, value);
        }
        String fixed = SERVER_ENV_FIXED_VALUE.get(key);
        if (fixed == null) {
            Set<String> allowed = new TreeSet<>(SERVER_ENV_ANY_VALUE);
            allowed.addAll(SERVER_ENV_FIXED_VALUE.keySet());
            throw new IllegalArgumentException("--server-env로 바꿀 수 없는 설정이다(허용: "
                    + String.join(", ", allowed) + "): " + key);
        }
        if (!fixed.equals(value)) {
            throw new IllegalArgumentException("--server-env " + key + "는 " + fixed + "만 받는다");
        }
        return Map.entry(key, value);
    }

    private void run(String heap, Map<String, String> extraEnv) throws Exception {
        String started = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        Path out = Path.of("build", "perf");
        try (LoadEnvironment environment = new LoadEnvironment();
                GenericContainer<?> mailpit = new GenericContainer<>(MAILPIT_IMAGE).withExposedPorts(1025, 8025)
                        // 인증 없는 메일 서버라 이 PC에서만 연결할 수 있게 한다(포트는 자동 배정)
                        .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                                new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(1025)),
                                new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(8025))))) {
            mailpit.start();
            mailpitApi = "http://127.0.0.1:" + mailpit.getMappedPort(8025);
            Map<String, String> variables = new LinkedHashMap<>(environment.serverVariables());
            variables.put("SPRING_MAIL_HOST", "127.0.0.1");
            variables.put("SPRING_MAIL_PORT", String.valueOf(mailpit.getMappedPort(1025)));
            variables.putAll(extraEnv);
            try (PerfServer started0 = new PerfServer(variables, heap, out.resolve("server-" + started + ".log"))) {
                server = started0;
                header(heap, extraEnv);
                Seed seed = seed(environment);
                if (serveSeconds > 0) {
                    // FE 측정(로그인 상태 댓글 시나리오)이 쓸 값: 앱 포트, Mailpit API(OTP 읽기), 시드한 LIVE 방송
                    System.out.println("##perfload-serving app=" + server.port() + " management=" + server.managementPort()
                            + " mailpit=" + mailpitApi + " broadcast=" + seed.liveBroadcast() + " seconds=" + serveSeconds);
                    Thread.sleep(serveSeconds * 1_000L);
                    return;
                }
                authScenarios(seed, environment);
                publicScenarios(seed);
            }
        }
        Files.createDirectories(out);
        Path file = out.resolve("baseline-" + started + ".md");
        Files.writeString(file, report.toString());
        System.out.println(report);
        System.out.println("보고서: " + file.toAbsolutePath());
    }

    // ---- 조건 ----

    private void header(String heap, Map<String, String> extraEnv) throws Exception {
        line("# RF-01 BE 성능 기준선");
        line("");
        line("| 항목 | 값 |");
        line("| --- | --- |");
        line("| 커밋 | " + git("rev-parse", "HEAD") + (git("status", "--porcelain").isBlank() ? "" : " (작업 트리 변경 있음)") + " |");
        line("| 실행 시각 | " + LocalDateTime.now() + " |");
        line("| JVM | " + System.getProperty("java.vm.name") + " " + System.getProperty("java.version") + ", 서버 힙 " + heap
                + " |");
        line("| OS·CPU | " + System.getProperty("os.name") + " " + System.getProperty("os.version") + ", 논리 CPU "
                + Runtime.getRuntime().availableProcessors() + " |");
        line("| 저장소 | Testcontainers postgres:17-alpine, redis:7.4-alpine, " + MAILPIT_IMAGE + " |");
        line("| 서버 | perf 프로파일(관리 포트 " + server.managementPort() + ", Statistics "
                + server.statisticsEnabled() + "), 끈 주기 작업 " + String.join(" ", PerfServerMain.SCHEDULERS_OFF) + " |");
        line("| 추가 서버 환경 | " + (extraEnv.isEmpty() ? "없음" : String.join(", ", extraEnv.keySet())) + " |");
        line("| 데이터 | 방송 " + BROADCASTS + "(LIVE " + LIVE + ", INTERRUPTED " + INTERRUPTED + ", 나머지 ENDED. 공개 목록은 LIVE·INTERRUPTED), 방송당 댓글 "
                + COMMENTS_PER_BROADCAST + "(5% 삭제), 채팅 " + CHAT_MESSAGES + "(LIVE 방송 1개), 회원 " + OWNERS + " + 로그인용 |");
        line("| 요청 | 한 클라이언트가 순서대로. 공개 조회 워밍업 " + warmup + " + 측정 " + measure + ", 로그인 " + LOGIN_WARMUP + " + "
                + LOGIN_MEASURE + ", Refresh " + REFRESH_WARMUP + " + " + REFRESH_MEASURE + ", SQL 수 표본 " + SQL_SAMPLES + " |");
        line("");
    }

    private static String git(String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        process.waitFor();
        return output;
    }

    // ---- 데이터 ----

    private record Seed(long liveBroadcast, long chatMiddleId, List<String> loginUsers) {
    }

    private Seed seed(LoadEnvironment environment) throws SQLException {
        String hash = server.command("hash " + PASSWORD);
        List<String> loginUsers = new ArrayList<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                    + "account_status, created_at, updated_at) SELECT 'perf_owner_' || n, 'x', 'perf_owner_' || n || "
                    + "'@example.com', true, '방송인' || n, 'USER', 'LOCAL', 'ACTIVE', now(), now() FROM generate_series(1, "
                    + OWNERS + ") n");
            long firstOwner = single(sql, "SELECT min(id) FROM members");
            try (PreparedStatement login = db.prepareStatement("INSERT INTO members (username, password_hash, email, "
                    + "email_verified, nickname, role, account_type, account_status, created_at, updated_at) VALUES (?, ?, ?, "
                    + "true, ?, 'USER', 'LOCAL', 'ACTIVE', now(), now())")) {
                for (int i = 1; i <= LOGIN_WARMUP + LOGIN_MEASURE + 3; i++) {
                    String username = "perf_login_%02d".formatted(i);
                    login.setString(1, username);
                    login.setString(2, hash);
                    login.setString(3, username + "@example.com");
                    login.setString(4, "로그인" + i);
                    login.addBatch();
                    loginUsers.add(username);
                }
                login.executeBatch();
            }
            sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                    + "active_stream_session_id, started_at, interrupted_at, reconnect_deadline_at, ended_at, version, "
                    + "created_at, updated_at) SELECT " + firstOwner + " + (n % " + OWNERS + "), '측정 방송 ' || n || "
                    + "CASE WHEN n % 10 = 0 THEN ' 게임' ELSE ' 일상' END, '', md5('perf' || n), CASE WHEN n <= " + LIVE
                    + " THEN 'LIVE' WHEN n <= " + (LIVE + INTERRUPTED) + " THEN 'INTERRUPTED' ELSE 'ENDED' END, "
                    + "gen_random_uuid(), now() - interval '1 day' - n * interval '1 minute', CASE WHEN n > " + LIVE
                    + " AND n <= " + (LIVE + INTERRUPTED) + " THEN now() - interval '1 minute' END, CASE WHEN n > " + LIVE
                    + " AND n <= " + (LIVE + INTERRUPTED) + " THEN now() + interval '1 hour' END, CASE WHEN n > "
                    + (LIVE + INTERRUPTED) + " THEN now() - interval '1 day' - n * interval '1 minute' + interval '1 hour' "
                    + "END, 0, now() - interval '1 day' - n * interval '1 minute' - interval '10 minutes', now() "
                    + "FROM generate_series(1, " + BROADCASTS + ") n");
            sql.execute("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at, deleted_at) "
                    + "SELECT b.id, " + firstOwner + " + (c % " + OWNERS + "), '측정 댓글 ' || c, 0, now() - c * interval "
                    + "'1 second', now() - c * interval '1 second', CASE WHEN c % 20 = 0 THEN now() END FROM broadcasts b "
                    + "CROSS JOIN generate_series(1, " + COMMENTS_PER_BROADCAST + ") c");
            long live = single(sql, "SELECT min(id) FROM broadcasts WHERE status = 'LIVE'");
            environment.existingMessages(live, firstOwner, CHAT_MESSAGES);
            long middle = single(sql, "SELECT id FROM chat_messages WHERE broadcast_id = " + live
                    + " ORDER BY id OFFSET " + CHAT_MESSAGES / 2 + " LIMIT 1");
            sql.execute("VACUUM ANALYZE");
            return new Seed(live, middle, loginUsers);
        }
    }

    private static long single(Statement sql, String query) throws SQLException {
        try (ResultSet row = sql.executeQuery(query)) {
            row.next();
            return row.getLong(1);
        }
    }

    // ---- 인증 경로 ----

    private void authScenarios(Seed seed, LoadEnvironment environment) throws Exception {
        Map<String, String> visitor = new HashMap<>();
        send(visitor, "GET", "/api/v1/auth/csrf", null);
        Scenario login = new Scenario("POST /auth/login (비밀번호 확인·OTP 발급)");
        Scenario verify = new Scenario("POST /auth/otp/verify (로그인 완료)");
        Map<String, String> cookies = visitor;
        // 통계를 비우고 읽는 명령 자체가 SQL을 만들지 않는지 먼저 본다(둘 다 0이어야 한다)
        server.command("stats-reset");
        String statsSelfCheck = server.command("stats") + " → 다시 읽기 " + server.command("stats");
        List<String> loginSql = new ArrayList<>();
        List<String> verifySql = new ArrayList<>();
        int user = 0;
        for (int i = 0; i < LOGIN_WARMUP + LOGIN_MEASURE; i++) {
            boolean measured = i >= LOGIN_WARMUP;
            // 제한 창(30/10분) 안에서 재야 하므로 측정 표본의 마지막 몇 회를 요청 하나씩 SQL 수로도 잰다
            boolean sampled = i >= LOGIN_WARMUP + LOGIN_MEASURE - SQL_SAMPLES;
            // 로그인마다 처음 온 방문자(CSRF 쿠키만)로 시작한다. 이전 로그인 쿠키가 있으면 이전 세션 정리가 측정에 섞인다
            cookies = new HashMap<>(visitor);
            String username = seed.loginUsers().get(user++);
            List<String> before = mailIds(http, mailpitApi, username, REQUEST_TIMEOUT);
            if (sampled) {
                server.command("stats-reset");
            }
            HttpResponse<String> loggedIn = timed(measured ? login : null, cookies, "POST", "/api/v1/auth/login",
                    "{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}");
            if (loggedIn.statusCode() != 200) {
                throw new IllegalStateException("로그인 실패: " + loggedIn.statusCode() + " " + loggedIn.body());
            }
            if (sampled) {
                loginSql.add(settledStats());
            }
            String code = waitForOtp(http, mailpitApi, username, before, OTP_WAIT);
            if (sampled) {
                server.command("stats-reset");
            }
            HttpResponse<String> verified = timed(measured ? verify : null, cookies, "POST", "/api/v1/auth/otp/verify",
                    "{\"code\":\"" + code + "\"}");
            if (verified.statusCode() != 200) {
                throw new IllegalStateException("OTP 확인 실패: " + verified.statusCode() + " " + verified.body());
            }
            if (sampled) {
                verifySql.add(settledStats());
            }
        }
        accessToken = cookies.get(AuthCookieNames.ACCESS_TOKEN);
        // 제한 창 끝(30번째까지 허용): 틀린 비밀번호 1건(401), 정상 1건(200), 한도 초과 1건(429)
        login.extra(send(new HashMap<>(visitor), "POST", "/api/v1/auth/login",
                "{\"username\":\"" + seed.loginUsers().get(user++) + "\",\"password\":\"wrong-password-000\"}").statusCode());
        login.extra(send(new HashMap<>(visitor), "POST", "/api/v1/auth/login",
                "{\"username\":\"" + seed.loginUsers().get(user++) + "\",\"password\":\"" + PASSWORD + "\"}").statusCode());
        login.extra(send(new HashMap<>(visitor), "POST", "/api/v1/auth/login",
                "{\"username\":\"" + seed.loginUsers().get(user) + "\",\"password\":\"" + PASSWORD + "\"}").statusCode());

        Snapshot hikariBefore = hikari();
        // Redis 서버의 명령별 횟수로 요청당 Redis 왕복을 센다. 관리 포트 조회(세션 확인)가 섞이지 않게 그 사이에서 비우고 읽는다
        environment.redis("CONFIG", "RESETSTAT");
        Scenario refresh = new Scenario("POST /auth/refresh (Rotation)");
        List<String> refreshSql = new ArrayList<>();
        for (int i = 0; i < REFRESH_WARMUP + REFRESH_MEASURE; i++) {
            boolean sampled = i >= REFRESH_WARMUP + REFRESH_MEASURE - SQL_SAMPLES;
            if (sampled) {
                server.command("stats-reset");
            }
            HttpResponse<String> rotated = timed(i >= REFRESH_WARMUP ? refresh : null, cookies, "POST",
                    "/api/v1/auth/refresh", null);
            if (rotated.statusCode() != 200) {
                throw new IllegalStateException("Refresh 실패: " + rotated.statusCode() + " " + rotated.body());
            }
            if (sampled) {
                refreshSql.add(settledStats());
            }
        }
        String commandStats = environment.redis("INFO", "commandstats");
        Snapshot hikariAfter = hikari();
        // 실패 구분: 형식이 맞지만 없는 토큰 5건(401), 이어서 정상 토큰으로 한도(120)까지, 넘으면 429
        Map<String, String> unknown = new HashMap<>(cookies);
        unknown.put(MemberAuthCookies.REFRESH_TOKEN, "A".repeat(43));
        for (int i = 0; i < 5; i++) {
            refresh.extra(send(unknown, "POST", "/api/v1/auth/refresh", null).statusCode());
        }
        for (int i = 0; i < 7; i++) {
            refresh.extra(send(cookies, "POST", "/api/v1/auth/refresh", null).statusCode());
        }
        accessToken = cookies.get(AuthCookieNames.ACCESS_TOKEN);

        line("## 인증 경로");
        line("");
        tableHeader();
        login.row();
        verify.row();
        refresh.row();
        line("");
        line("- 측정 표본 밖 상태 코드는 \"추가\" 칸이다. 로그인은 IP 제한(30/10분) 끝에서 틀린 비밀번호·정상·초과를, Refresh는 없는 토큰 5건과"
                + " 한도(120/10분) 끝의 정상·초과를 순서대로 보냈다.");
        line("- Refresh 측정 구간 HikariCP: " + hikariAfter.minus(hikariBefore).describe());
        line("");
        line("### 요청당 SQL 수 (Hibernate Statistics, 정상 응답, 측정 표본의 마지막 " + SQL_SAMPLES + "회를 하나씩)");
        line("");
        line("- 통계 명령 자체의 SQL: " + statsSelfCheck + " (모두 0이어야 한다)");
        line("- 값은 응답 직후에 읽었다. 1초 뒤 다시 읽어 늘었으면 \"→ 1초 뒤\"로 함께 적는다(응답 뒤 비동기 SQL 확인).");
        line("");
        line("| 경로 | 표본별 값 |");
        line("| --- | --- |");
        line("| POST /auth/login | " + summarize(loginSql) + " |");
        line("| POST /auth/otp/verify | " + summarize(verifySql) + " |");
        line("| POST /auth/refresh | " + summarize(refreshSql) + " |");
        line("- Refresh 측정 구간 Redis 명령(워밍업 " + REFRESH_WARMUP + " + 측정 " + REFRESH_MEASURE + "회, 서버 INFO commandstats): "
                + redisCommands(commandStats, REFRESH_WARMUP + REFRESH_MEASURE));
        line("");
    }

    // ---- 공개 조회 ----

    private void publicScenarios(Seed seed) throws Exception {
        String live = "/api/v1/broadcasts/" + seed.liveBroadcast();
        Map<String, String> paths = new LinkedHashMap<>();
        paths.put("GET /broadcasts 첫 페이지", "/api/v1/broadcasts?page=0&size=20");
        paths.put("GET /broadcasts 깊은 페이지(45)", "/api/v1/broadcasts?page=45&size=20");
        paths.put("GET /broadcasts 제목 검색", "/api/v1/broadcasts?keyword=" + URLEncoder.encode("게임", StandardCharsets.UTF_8)
                + "&page=0&size=20");
        paths.put("GET /broadcasts/{id} 상세", live);
        paths.put("GET /comments 첫 페이지", live + "/comments?page=0&size=20");
        paths.put("GET /comments 마지막 페이지(9)", live + "/comments?page=9&size=20");
        paths.put("GET /chats 최신", live + "/chats");
        paths.put("GET /chats before 커서", live + "/chats?before=" + seed.chatMiddleId());

        // 주기 작업을 껐으므로 요청이 없을 때 SQL이 늘지 않아야 SQL 수를 요청에 귀속할 수 있다
        server.command("stats-reset");
        Thread.sleep(3_000);
        String idle = server.command("stats");

        line("## 공개 조회");
        line("");
        tableHeader();
        Map<String, String> sqlCounts = new LinkedHashMap<>();
        Map<String, String> pools = new LinkedHashMap<>();
        for (Map.Entry<String, String> path : paths.entrySet()) {
            Scenario scenario = new Scenario(path.getKey());
            Map<String, String> anonymous = new HashMap<>();
            for (int i = 0; i < warmup; i++) {
                send(anonymous, "GET", path.getValue(), null);
            }
            Snapshot before = hikari();
            for (int i = 0; i < measure; i++) {
                timed(scenario, anonymous, "GET", path.getValue(), null);
            }
            pools.put(path.getKey(), hikari().minus(before).describe());
            scenario.row();
            sqlCounts.put(path.getKey(), sqlPerRequest(anonymous, path.getValue()));
        }
        line("");
        line("### 요청당 SQL 수 (Hibernate Statistics, 요청 하나씩 " + SQL_SAMPLES + "회)");
        line("");
        line("- 요청이 없는 3초 동안의 변화: " + idle + " (0이어야 다른 SQL이 섞이지 않은 것이다)");
        line("");
        line("| 경로 | 표본별 값 |");
        line("| --- | --- |");
        sqlCounts.forEach((name, value) -> line("| " + name + " | " + value + " |"));
        line("");
        line("### 측정 구간 HikariCP");
        line("");
        pools.forEach((name, value) -> line("- " + name + ": " + value));
        line("");
    }

    /** 응답 직후의 통계와, 1초 뒤에도 같은지(응답 뒤 비동기 SQL이 없는지). */
    private String settledStats() throws InterruptedException {
        String now = server.command("stats");
        Thread.sleep(1_000);
        String later = server.command("stats");
        return now.equals(later) ? now : now + " → 1초 뒤 " + later;
    }

    private static String summarize(List<String> samples) {
        return samples.stream().distinct().count() == 1 ? samples.get(0) + " (" + samples.size() + "회 같음)"
                : String.join(" / ", samples);
    }

    private String sqlPerRequest(Map<String, String> cookies, String path) throws Exception {
        List<String> samples = new ArrayList<>();
        for (int i = 0; i < SQL_SAMPLES; i++) {
            server.command("stats-reset");
            send(cookies, "GET", path, null);
            samples.add(server.command("stats"));
        }
        return samples.stream().distinct().count() == 1 ? samples.get(0) + " (" + SQL_SAMPLES + "회 같음)"
                : String.join(" / ", samples);
    }

    // ---- HTTP ----

    private HttpResponse<String> timed(Scenario scenario, Map<String, String> cookies, String method, String path,
                                       String json) throws Exception {
        long start = System.nanoTime();
        HttpResponse<String> response = send(cookies, method, path, json);
        if (scenario != null) {
            scenario.record(response.statusCode(), System.nanoTime() - start);
        }
        return response;
    }

    private HttpResponse<String> send(Map<String, String> cookies, String method, String path, String json)
            throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path));
        if (json == null) {
            request.method(method, HttpRequest.BodyPublishers.noBody());
        } else {
            request.method(method, HttpRequest.BodyPublishers.ofString(json)).header("Content-Type", "application/json");
        }
        if (!"GET".equals(method) && cookies.containsKey("XSRF-TOKEN")) {
            request.header("X-XSRF-TOKEN", cookies.get("XSRF-TOKEN"));
        }
        if (!cookies.isEmpty()) {
            request.header("Cookie", String.join("; ", cookies.entrySet().stream()
                    .map(cookie -> cookie.getKey() + "=" + cookie.getValue()).toList()));
        }
        HttpResponse<String> response = sendWithin(http, request.build(), APP_REQUEST_TIMEOUT);
        for (String setCookie : response.headers().allValues("Set-Cookie")) {
            String pair = setCookie.split(";", 2)[0];
            int equals = pair.indexOf('=');
            String name = pair.substring(0, equals);
            String value = pair.substring(equals + 1);
            if (value.isEmpty() || setCookie.contains("Max-Age=0")) {
                cookies.remove(name);
            } else {
                cookies.put(name, value);
            }
        }
        return response;
    }

    // ---- Mailpit ----

    private static List<String> mailIds(HttpClient http, String mailpitApi, String username, Duration timeout)
            throws Exception {
        String query = URLEncoder.encode("to:\"" + username + "@example.com\"", StandardCharsets.UTF_8);
        String body = sendWithin(http, HttpRequest.newBuilder(URI.create(mailpitApi + "/api/v1/search?query=" + query))
                .build(), timeout).body();
        List<String> ids = new ArrayList<>();
        Matcher matcher = MAIL_ID.matcher(body);
        while (matcher.find()) {
            ids.add(matcher.group(1));
        }
        return ids;
    }

    /**
     * 응답 본문을 다 받을 때까지 {@code limit} 안에 끝나는 요청. {@code HttpRequest.timeout}은 응답 헤더까지만 기다리므로 본문이 멈추면
     * 끝나지 않는다. 넘기거나 인터럽트되면 요청을 취소하고(JDK 16+의 sendAsync 취소는 진행 중인 교환을 끊는다) 예외로 알린다. 호출자의
     * 마감 확인과 {@code run()}의 서버·컨테이너 정리가 이어진다.
     */
    static HttpResponse<String> sendWithin(HttpClient http, HttpRequest request, Duration limit)
            throws IOException, InterruptedException {
        CompletableFuture<HttpResponse<String>> response = http.sendAsync(
                HttpRequest.newBuilder(request, (name, value) -> true).timeout(limit).build(),
                HttpResponse.BodyHandlers.ofString());
        try {
            return response.get(limit.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException late) {
            response.cancel(true);
            throw new HttpTimeoutException("응답 본문이 " + limit.toMillis() + "ms 안에 끝나지 않았다: " + request.uri());
        } catch (InterruptedException interrupted) {
            response.cancel(true);
            throw interrupted;
        } catch (ExecutionException failed) {
            if (failed.getCause() instanceof IOException io) {
                throw io;
            }
            throw new IOException(failed.getCause());
        }
    }

    /** 요청 제한 시간: 기본값과 마감까지 남은 시간(최소 1ms) 중 짧은 것. */
    private static Duration timeoutUntil(long deadlineNanos) {
        Duration left = Duration.ofNanos(Math.max(deadlineNanos - System.nanoTime(), Duration.ofMillis(1).toNanos()));
        return left.compareTo(REQUEST_TIMEOUT) < 0 ? left : REQUEST_TIMEOUT;
    }

    static String waitForOtp(HttpClient http, String mailpitApi, String username, List<String> before, Duration wait)
            throws Exception {
        long deadline = System.nanoTime() + wait.toNanos();
        while (System.nanoTime() < deadline) {
            // 검색·본문 조회 모두 OTP 대기 마감을 넘기지 않는다. 요청이 제한 시간을 넘으면(요청은 취소됨) 마감을 다시 확인한다
            try {
                for (String id : mailIds(http, mailpitApi, username, timeoutUntil(deadline))) {
                    if (!before.contains(id)) {
                        String text = sendWithin(http, HttpRequest.newBuilder(URI.create(mailpitApi + "/api/v1/message/"
                                + id)).build(), timeoutUntil(deadline)).body();
                        Matcher otp = OTP_LINE.matcher(text);
                        if (!otp.find()) {
                            throw new IllegalStateException("OTP 메일 본문에서 인증 번호를 찾지 못했다");
                        }
                        return otp.group(1);
                    }
                }
            } catch (HttpTimeoutException late) {
                continue;
            }
            Thread.sleep(100);
        }
        throw new IllegalStateException("OTP 메일이 오지 않았다: " + username);
    }

    // ---- 관리 포트 지표 ----

    /** 관리 포트의 지표 하나. 관리 포트도 인증이 필요하다(RF-D012). */
    private Map<String, Double> metric(String name) throws Exception {
        HttpResponse<String> response = sendWithin(http, HttpRequest.newBuilder(URI.create("http://127.0.0.1:"
                        + server.managementPort() + "/actuator/metrics/" + name))
                .header("Cookie", AuthCookieNames.ACCESS_TOKEN + "=" + accessToken).build(), REQUEST_TIMEOUT);
        return measurements(name, response.statusCode(), response.body());
    }

    /** 지표 응답의 통계 값. 정상 응답이 아니면 측정 실패다(0으로 바꾸지 않는다, RF-D017 (1)). */
    static Map<String, Double> measurements(String name, int status, String body) {
        if (status != 200) {
            throw new IllegalStateException("관리 포트 지표를 읽지 못했다: " + name + " 상태 " + status);
        }
        Map<String, Double> values = new TreeMap<>();
        Matcher matcher = MEASUREMENT.matcher(body);
        while (matcher.find()) {
            values.put(matcher.group(1), Double.parseDouble(matcher.group(2)));
        }
        return values;
    }

    /** 필수 통계 값. 없으면 측정 실패다. */
    static double required(Map<String, Double> values, String name, String statistic) {
        Double value = values.get(statistic);
        if (value == null) {
            throw new IllegalStateException("관리 포트 지표에 필수 통계가 없다: " + name + " " + statistic);
        }
        return value;
    }

    private Snapshot hikari() throws Exception {
        String acquire = "hikaricp.connections.acquire";
        String usage = "hikaricp.connections.usage";
        String pending = "hikaricp.connections.pending";
        String max = "hikaricp.connections.max";
        Map<String, Double> acquired = metric(acquire);
        Map<String, Double> used = metric(usage);
        return new Snapshot(required(acquired, acquire, "COUNT"), required(acquired, acquire, "TOTAL_TIME"),
                required(used, usage, "COUNT"), required(used, usage, "TOTAL_TIME"),
                required(metric(pending), pending, "VALUE"), required(metric(max), max, "VALUE"));
    }

    /** {@code INFO commandstats}의 명령별 호출 수와 서버 처리 시간(요청당 평균). 명령 이름은 Redis 표기 그대로다. */
    private static String redisCommands(String commandStats, int requests) {
        Matcher matcher = COMMAND_STAT.matcher(commandStats);
        List<String> parts = new ArrayList<>();
        long total = 0;
        while (matcher.find()) {
            if (matcher.group(1).startsWith("config") || matcher.group(1).startsWith("info")) {
                continue; // 측정 도구 자신의 명령
            }
            long calls = Long.parseLong(matcher.group(2));
            total += calls;
            parts.add(matcher.group(1) + " " + calls + "회(평균 " + matcher.group(3) + "µs)");
        }
        return "요청당 " + "%.2f".formatted((double) total / requests) + "회 — " + String.join(", ", parts);
    }

    private record Snapshot(double acquireCount, double acquireSeconds, double usageCount, double usageSeconds,
                            double pending, double max) {

        Snapshot minus(Snapshot before) {
            return new Snapshot(acquireCount - before.acquireCount, acquireSeconds - before.acquireSeconds,
                    usageCount - before.usageCount, usageSeconds - before.usageSeconds, pending, max);
        }

        String describe() {
            return "연결 획득 " + (long) acquireCount + "회 평균 " + ms(acquireCount == 0 ? 0 : acquireSeconds / acquireCount)
                    + "ms, 연결 사용 평균 " + ms(usageCount == 0 ? 0 : usageSeconds / usageCount) + "ms, 대기 " + (long) pending
                    + ", 최대 풀 " + (long) max;
        }
    }

    // ---- 결과 ----

    private final class Scenario {

        private final String name;
        private final LatencyHistogram latency = new LatencyHistogram();
        private final Map<Integer, Integer> statuses = new TreeMap<>();
        private final Map<Integer, Integer> extra = new TreeMap<>();

        Scenario(String name) {
            this.name = name;
        }

        void record(int status, long nanos) {
            statuses.merge(status, 1, Integer::sum);
            if (status / 100 == 2) {
                latency.record(nanos);
            }
        }

        void extra(int status) {
            extra.merge(status, 1, Integer::sum);
        }

        void row() {
            line("| " + name + " | " + latency.count() + " | " + statuses + " | " + (extra.isEmpty() ? "-" : extra) + " | "
                    + ms(latency.percentileNanos(50) / 1e9) + " | " + ms(latency.percentileNanos(95) / 1e9) + " | "
                    + ms(latency.percentileNanos(99) / 1e9) + " | " + ms(latency.maxNanos() / 1e9) + " |");
        }
    }

    private void tableHeader() {
        line("| 경로 | 성공 표본 | 상태 코드 | 추가 | p50(ms) | p95(ms) | p99(ms) | 최대(ms) |");
        line("| --- | --- | --- | --- | --- | --- | --- | --- |");
    }

    private static String ms(double seconds) {
        return "%.2f".formatted(seconds * 1_000);
    }

    private void line(String text) {
        report.append(text).append(System.lineSeparator());
    }
}
