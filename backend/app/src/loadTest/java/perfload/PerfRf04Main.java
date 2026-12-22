package perfload;

import chatload.LatencyHistogram;
import chatload.LoadEnvironment;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.Socket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;

/**
 * RF-04 BE 성능·리소스 측정(RF-D022). RF-01 측정 도구의 서버 실행({@link PerfServer})·측정 환경({@link LoadEnvironment})·지표 읽기를
 * 그대로 쓰고, RF-04 시나리오만 여기 둔다. 한 번 실행이 한 묶음(suite)·한 분포를 재고, 반복은 같은 명령을 {@code --run}만 바꿔 다시
 * 실행한다(실행마다 컨테이너·서버를 새로 띄운다). 결과는 {@code build/perf/rf04-*.md}(사람이 읽는 보고서)와 {@code rf04-*.tsv}(집계용)다.
 *
 * <p>묶음: {@code list}(공개 목록·검색, 인덱스 후보 교차, EXPLAIN, pg_trgm 추정), {@code concurrency}(동시 부하와 HikariCP),
 * {@code refresh}(Refresh Redis 명령), {@code cleanup}(대기 회원 정리, 인덱스 후보 교차), {@code scheduler}(공용 스케줄러 작업 지연),
 * {@code f52}(방송 상태 확인 SQL). {@code --aggregate}는 TSV를 모아 중앙값·사분위·증감률 표를 만든다.
 */
public final class PerfRf04Main {

    private static final String MAILPIT_IMAGE = "axllent/mailpit:v1.21.0";
    private static final String PASSWORD = "perf-rf04-password-01";
    private static final int OWNERS = 100;
    private static final int PAGE_SIZE = 20;
    private static final Duration APP_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration LOG_SETTLE = Duration.ofMillis(700);
    private static final int EXPLAIN_REQUESTS = 3;
    private static final int SQL_SAMPLES = 5;
    private static final int WRITE_ROWS = 2_000;
    private static final int WRITE_REPEATS = 3;

    /** 공개 목록 인덱스 후보(RF-D022 (5)). 측정 컨테이너에서만 만들고 지운다. 채택한 것만 Flyway 마이그레이션으로 옮긴다. */
    static final Map<String, String> LIST_CANDIDATES = new LinkedHashMap<>(Map.of(
            "c1", "CREATE INDEX rf04_c1 ON broadcasts (started_at DESC, id DESC) "
                    + "WHERE deleted_at IS NULL AND status IN ('LIVE', 'INTERRUPTED')",
            "c2", "CREATE INDEX rf04_c2 ON broadcasts ((CASE WHEN status = 'LIVE' THEN 0 ELSE 1 END), started_at DESC, "
                    + "id DESC) WHERE deleted_at IS NULL AND status IN ('LIVE', 'INTERRUPTED')"));
    /** 대기 회원 정리 인덱스 후보. */
    static final Map<String, String> CLEANUP_CANDIDATES = Map.of(
            "m1", "CREATE INDEX rf04_m1 ON members (account_type, id) WHERE account_status = 'PENDING'");
    /** RF-U03 판단용 pg_trgm 추정(측정 컨테이너 안에서만, 도입 아님, RF-D022 (6)). */
    static final String TRGM_INDEX = "CREATE INDEX rf04_trgm ON broadcasts USING gin (title gin_trgm_ops)";
    /**
     * pg_trgm 추가 측정 검색어(R3 Q2 조건). 기존 시드 제목은 한글 단어가 모두 2글자라, 공백 없는 3글자 이상은 번호 숫자로만 만든다.
     * 공백 없는 3글자 이상에서 높은 일치율(약 10%) 사례는 기존 시드로 만들 수 없다(측정 한계).
     */
    static final Map<String, String> TRGM_SEARCHES = trgmSearches();

    private static Map<String, String> trgmSearches() {
        Map<String, String> searches = new LinkedHashMap<>();
        searches.put("검색 결과 없음", "없는검색어");
        searches.put("검색 2자 낮은 일치율(희귀)", "희귀");
        searches.put("검색 2자 높은 일치율(게임)", "게임");
        searches.put("검색 공백 포함 낮은 일치율(희귀 게임)", "희귀 게임");
        searches.put("검색 공백 포함 높은 일치율(0 게임)", "0 게임");
        searches.put("검색 연속 3자 낮은 일치율(123)", "123");
        searches.put("검색 연속 3자 중간 일치율(100)", "100");
        return Collections.unmodifiableMap(searches);
    }

    private final Options options;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final StringBuilder report = new StringBuilder();
    private final List<String> rows = new ArrayList<>();
    private final String started = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    private final AtomicBoolean capturing = new AtomicBoolean();
    private LoadEnvironment environment;
    private PerfServer server;
    private String mailpitApi;
    private Map<String, String> session;
    private String sourceDigest = "";

    private PerfRf04Main(Options options) {
        this.options = options;
    }

    public static void main(String[] args) throws Exception {
        Options options = Options.parse(args);
        if (options.aggregate() != null) {
            Path file = PerfRf04Aggregate.write(Path.of(options.aggregate()));
            System.out.println("집계: " + file.toAbsolutePath());
            return;
        }
        new PerfRf04Main(options).run();
    }

    /** 실행 인자. 모르는 인자는 거부한다. */
    record Options(String suite, String dist, String scenario, int run, int warmup, int measure, List<Integer> levels,
                   int seconds, int warmSeconds, boolean quick, String heap, Map<String, String> serverEnv,
                   String aggregate) {

        static Options parse(String[] args) {
            Map<String, String> values = new LinkedHashMap<>(Map.of("suite", "", "dist", "", "scenario", "baseline",
                    "run", "1", "warmup", "50", "measure", "300", "levels", "1,5,10,20,40", "seconds", "30",
                    "warm-seconds", "10", "heap", "1g"));
            Map<String, String> serverEnv = new LinkedHashMap<>();
            boolean quick = false;
            String aggregate = null;
            for (String arg : args) {
                if (arg.equals("--quick")) {
                    quick = true;
                } else if (arg.startsWith("--aggregate=")) {
                    aggregate = arg.substring("--aggregate=".length());
                } else if (arg.startsWith("--server-env=")) {
                    Map.Entry<String, String> pair = PerfBaselineMain.serverEnv(arg.substring("--server-env=".length()));
                    serverEnv.put(pair.getKey(), pair.getValue());
                } else if (arg.startsWith("--") && arg.contains("=") && values.containsKey(arg.substring(2,
                        arg.indexOf('=')))) {
                    values.put(arg.substring(2, arg.indexOf('=')), arg.substring(arg.indexOf('=') + 1));
                } else {
                    throw new IllegalArgumentException("알 수 없는 인자: " + arg);
                }
            }
            if (aggregate == null && !List.of("list", "concurrency", "refresh", "cleanup", "scheduler", "f52", "trgm",
                    "write").contains(values.get("suite"))) {
                throw new IllegalArgumentException("--suite=list|concurrency|refresh|cleanup|scheduler|f52|trgm|write가 필요하다");
            }
            PerfServerMain.scenarioOptions(values.get("scenario"));
            List<Integer> levels = Arrays.stream(values.get("levels").split(",")).map(Integer::parseInt).toList();
            int warmup = Integer.parseInt(values.get("warmup"));
            int measure = Integer.parseInt(values.get("measure"));
            int seconds = Integer.parseInt(values.get("seconds"));
            int warmSeconds = Integer.parseInt(values.get("warm-seconds"));
            if (quick) { // 예비 실행: 절차 확인용으로 줄인다(④ 설계 추가 조건 4)
                warmup = Math.min(warmup, 5);
                measure = Math.min(measure, 20);
                seconds = Math.min(seconds, 5);
                warmSeconds = Math.min(warmSeconds, 2);
                levels = levels.subList(0, Math.min(2, levels.size()));
            }
            return new Options(values.get("suite"), values.get("dist"), values.get("scenario"),
                    Integer.parseInt(values.get("run")), warmup, measure, levels, seconds, warmSeconds, quick,
                    values.get("heap"), Map.copyOf(serverEnv), aggregate);
        }
    }

    private void run() throws Exception {
        Path out = Path.of("build", "perf");
        // 메일 대상은 PerfServer가 모든 실행에 고정하므로(RF-D018) 로그인이 없는 묶음도 같은 환경으로 띄운다
        try (LoadEnvironment env = new LoadEnvironment(true);
                GenericContainer<?> mailpit = new GenericContainer<>(MAILPIT_IMAGE).withExposedPorts(1025, 8025)
                        .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                                new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(1025)),
                                new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(8025))))) {
            environment = env;
            Map<String, String> variables = new LinkedHashMap<>(env.serverVariables());
            mailpit.start();
            mailpitApi = "http://127.0.0.1:" + mailpit.getMappedPort(8025);
            variables.put("SPRING_MAIL_HOST", "127.0.0.1");
            variables.put("SPRING_MAIL_PORT", String.valueOf(mailpit.getMappedPort(1025)));
            variables.putAll(options.serverEnv());
            String tag = options.suite() + (options.dist().isEmpty() ? "" : "-" + options.dist()) + "-" + options.scenario()
                    + "-run" + options.run();
            try (PerfServer started0 = new PerfServer(variables, options.heap(),
                    out.resolve("rf04-server-" + tag + "-" + started + ".log"), options.scenario())) {
                server = started0;
                header();
                switch (options.suite()) {
                    case "list" -> listSuite();
                    case "concurrency" -> concurrencySuite();
                    case "refresh" -> refreshSuite();
                    case "cleanup" -> cleanupSuite();
                    case "scheduler" -> schedulerSuite();
                    case "f52" -> f52Suite();
                    case "trgm" -> trgmSuite();
                    case "write" -> writeSuite();
                    default -> throw new IllegalStateException(options.suite());
                }
            }
            Files.createDirectories(out);
            Path md = out.resolve("rf04-" + tag + "-" + started + ".md");
            Path tsv = out.resolve("rf04-" + tag + "-" + started + ".tsv");
            Files.writeString(md, report.toString());
            Files.writeString(tsv, String.join(System.lineSeparator(), rows) + System.lineSeparator());
            System.out.println(report);
            System.out.println("보고서: " + md.toAbsolutePath());
        }
    }

    // ---- 측정 소스 식별(RF-D022 (9)) ----

    private void header() throws Exception {
        String top = git(null, "rev-parse", "--show-toplevel");
        String head = git(top, "rev-parse", "HEAD");
        List<String> changed = changedPaths(git(top, "status", "--porcelain", "--untracked-files=all", "--", "backend"));
        List<String> tools;
        try (Stream<Path> files = Files.list(Path.of(top, "backend/app/src/loadTest/java/perfload"))) {
            tools = new ArrayList<>(files.map(path -> "backend/app/src/loadTest/java/perfload/" + path.getFileName())
                    .sorted().toList());
        }
        tools.add("backend/app/src/loadTest/java/chatload/LoadEnvironment.java");
        Map<String, String> hashes = new TreeMap<>();
        for (String path : changed) {
            hashes.put(path, Files.exists(Path.of(top, path)) ? git(top, "hash-object", "--", path) : "(삭제)");
        }
        Map<String, String> toolHashes = new TreeMap<>();
        for (String path : tools) {
            toolHashes.put(path, git(top, "hash-object", "--", path));
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(head.getBytes(StandardCharsets.UTF_8));
        hashes.forEach((path, hash) -> digest.update((path + "=" + hash + "\n").getBytes(StandardCharsets.UTF_8)));
        sourceDigest = HexFormat.of().formatHex(digest.digest()).substring(0, 16);

        line("# RF-04 측정: " + options.suite() + (options.dist().isEmpty() ? "" : " " + options.dist()) + " (run "
                + options.run() + (options.quick() ? ", 예비 실행" : "") + ")");
        line("");
        line("| 항목 | 값 |");
        line("| --- | --- |");
        line("| 기준 커밋 | " + head + " |");
        line("| 측정 소스 요약 | " + sourceDigest + " (기준 커밋 + backend 변경 파일 blob 해시의 SHA-256 앞 16자리) |");
        line("| 실행 시각 | " + LocalDateTime.now() + " |");
        line("| JVM·OS | " + System.getProperty("java.vm.name") + " " + System.getProperty("java.version") + ", 서버 힙 "
                + options.heap() + ", " + System.getProperty("os.name") + ", 논리 CPU "
                + Runtime.getRuntime().availableProcessors() + " |");
        line("| 저장소 | Testcontainers postgres:17-alpine(auto_explain 적재, 기본 꺼짐), redis:7.4-alpine |");
        line("| 서버 시나리오 | " + options.scenario() + " → " + String.join(" ", PerfServerMain.scenarioOptions(
                options.scenario())) + " |");
        line("| 요청 | 워밍업 " + options.warmup() + " + 측정 " + options.measure() + ", 동시 단계 " + options.levels()
                + " (단계마다 " + options.warmSeconds() + "초 + " + options.seconds() + "초) |");
        line("");
        line("backend 변경 파일(기준 커밋 대비):");
        line("");
        if (hashes.isEmpty()) {
            line("- 없음");
        }
        hashes.forEach((path, hash) -> line("- `" + path + "` " + hash));
        line("");
        line("측정 도구 파일:");
        line("");
        toolHashes.forEach((path, hash) -> line("- `" + path + "` " + hash));
        line("");
    }

    /** {@code git status --porcelain} 출력에서 경로만 뽑는다(이름 바꿈은 새 경로). */
    static List<String> changedPaths(String porcelain) {
        List<String> paths = new ArrayList<>();
        for (String line : porcelain.split("\\R")) {
            if (line.length() < 4) {
                continue;
            }
            String path = line.substring(3);
            int arrow = path.indexOf(" -> ");
            paths.add(arrow >= 0 ? path.substring(arrow + 4) : path);
        }
        return paths;
    }

    /** 전후 교차 순서(④ 설계 DQ2): 홀수 실행은 주어진 순서, 짝수 실행은 거꾸로. 각 변형이 처음에 오는 횟수가 고르게 된다. */
    static List<String> rotate(List<String> variants, int run) {
        List<String> order = new ArrayList<>(variants);
        if (run % 2 == 0) {
            Collections.reverse(order);
        }
        return order;
    }

    static String git(String directory, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git"));
        if (directory != null) {
            command.addAll(List.of("-C", directory));
        }
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (process.waitFor() != 0) {
            throw new IllegalStateException("git 실패: " + String.join(" ", args) + " " + output);
        }
        return output.stripTrailing(); // 앞 공백은 status --porcelain의 상태 칸이라 지우지 않는다
    }

    // ---- 데이터 ----

    /** 방송 분포(④ 계획 2장). E1 현실형, E2 공개 다수형. 논리 삭제 5%는 삭제할 수 있는 READY·ENDED에만 둔다. */
    private record BroadcastDistribution(int total, int live, int interrupted, int ready) {

        static BroadcastDistribution of(String name) {
            return switch (name) {
                case "E1" -> new BroadcastDistribution(50_000, 1_000, 100, 1_000);
                case "E2" -> new BroadcastDistribution(50_000, 10_000, 1_000, 1_000);
                case "B0" -> new BroadcastDistribution(1_000, 900, 50, 0);
                default -> throw new IllegalArgumentException("방송 분포는 E1·E2·B0이다: " + name);
            };
        }
    }

    private long seedOwners(Statement sql) throws SQLException {
        sql.execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                + "account_status, created_at, updated_at) SELECT 'rf04_owner_' || n, 'x', 'rf04_owner_' || n || "
                + "'@example.com', true, '방송인' || n, 'USER', 'LOCAL', 'ACTIVE', now(), now() FROM generate_series(1, "
                + OWNERS + ") n");
        return single(sql, "SELECT min(id) FROM members");
    }

    /**
     * 방송 n의 상태는 번호 구간으로 정한다(LIVE → INTERRUPTED → READY → ENDED). 제목: 10%는 "게임", 0.1%는 "희귀"(검색 일치율 구분).
     * 시작 시각은 n이 클수록 이르다. INTERRUPTED 마감은 1시간 뒤(자동 종료 대상 아님).
     */
    private void seedBroadcasts(Statement sql, long firstOwner, BroadcastDistribution d) throws SQLException {
        int liveEnd = d.live();
        int interruptedEnd = liveEnd + d.interrupted();
        int readyEnd = interruptedEnd + d.ready();
        String status = "CASE WHEN n <= " + liveEnd + " THEN 'LIVE' WHEN n <= " + interruptedEnd + " THEN 'INTERRUPTED' "
                + "WHEN n <= " + readyEnd + " THEN 'READY' ELSE 'ENDED' END";
        String started = "now() - interval '1 day' - n * interval '1 minute'";
        sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, active_stream_session_id, "
                + "started_at, interrupted_at, reconnect_deadline_at, ended_at, deleted_at, version, created_at, updated_at) "
                + "SELECT " + firstOwner + " + (n % " + OWNERS + "), '측정 방송 ' || n || CASE WHEN n % 1000 = 0 THEN "
                + "' 희귀' ELSE '' END || CASE WHEN n % 10 = 0 THEN ' 게임' ELSE ' 일상' END, '', md5('rf04' || n), "
                + status + ", CASE WHEN n > " + interruptedEnd + " AND n <= " + readyEnd + " THEN NULL ELSE "
                + "gen_random_uuid() END, CASE WHEN n > " + interruptedEnd + " AND n <= " + readyEnd + " THEN NULL ELSE "
                + started + " END, CASE WHEN n > " + liveEnd + " AND n <= " + interruptedEnd + " THEN now() - interval "
                + "'1 minute' END, CASE WHEN n > " + liveEnd + " AND n <= " + interruptedEnd + " THEN now() + interval "
                + "'1 hour' END, CASE WHEN n > " + readyEnd + " THEN " + started + " + interval '1 hour' END, "
                + "CASE WHEN n > " + interruptedEnd + " AND n % 20 = 0 THEN now() END, 0, " + started
                + " - interval '10 minutes', now() FROM generate_series(1, " + d.total() + ") n");
    }

    private void vacuum(String table) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute("VACUUM ANALYZE " + table);
        }
    }

    private long publicCount() throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            return single(sql, "SELECT count(*) FROM broadcasts WHERE status IN ('LIVE', 'INTERRUPTED') "
                    + "AND deleted_at IS NULL");
        }
    }

    private static long single(Statement sql, String query) throws SQLException {
        try (ResultSet row = sql.executeQuery(query)) {
            row.next();
            return row.getLong(1);
        }
    }

    private void execute(String statement) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute(statement);
        }
    }

    // ---- 묶음 A: 공개 목록·검색 ----

    private void listSuite() throws Exception {
        BroadcastDistribution distribution = BroadcastDistribution.of(options.dist());
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            seedBroadcasts(sql, seedOwners(sql), distribution);
        }
        dropAdoptedListIndex();
        vacuum("broadcasts");
        long pages = Math.max(1, (publicCount() + PAGE_SIZE - 1) / PAGE_SIZE);
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("목록 첫(0)", "/api/v1/broadcasts?page=0&size=" + PAGE_SIZE);
        cases.put("목록 중간(" + pages / 2 + ")", "/api/v1/broadcasts?page=" + pages / 2 + "&size=" + PAGE_SIZE);
        cases.put("목록 깊은(" + (pages - 1) + ")", "/api/v1/broadcasts?page=" + (pages - 1) + "&size=" + PAGE_SIZE);
        Map<String, String> searches = new LinkedHashMap<>();
        searches.put("검색 결과 없음", search("없는검색어"));
        searches.put("검색 낮은 일치율(희귀)", search("희귀"));
        searches.put("검색 높은 일치율(게임)", search("게임"));
        cases.putAll(searches);

        line("## 공개 목록·검색 (" + options.dist() + ", 공개 대상 " + publicCount() + "건, " + pages + "쪽)");
        line("");
        line("- 분포 " + distribution + ". 후보 인덱스는 측정 컨테이너에서만 만들고 지웠다. 변형마다 ANALYZE 뒤 같은 워밍업을 다시 거쳤다.");
        line("- 변형 순서(교차): " + rotate(variantsOf(LIST_CANDIDATES), options.run()));
        int rounds = warmServer(cases);
        line("- 변형 전 서버 예열: 모든 경우를 " + rounds + "바퀴 요청(기록 안 함). 첫 변형이 JIT 예열 비용을 떠안지 않게 한다.");
        line("");
        HeapState clean = heapState("broadcasts");
        line("- 읽기 측정을 모든 변형에서 끝낸 뒤 쓰기 비용을 따로 잰다. 변형마다 힙 상태가 처음과 같은지 확인한다: " + clean);
        line("");
        List<String> order = rotate(variantsOf(LIST_CANDIDATES), options.run());
        for (String variant : order) {
            applyIndex(LIST_CANDIDATES, variant, "broadcasts");
            checkIndexes(variant);
            requireCleanHeap(variant, clean, heapState("broadcasts"));
            measureCases(variant, cases);
            explainCases(variant, cases, "broadcasts");
            dropIndex(LIST_CANDIDATES, variant, "broadcasts");
        }
        if (options.dist().equals("E2")) {
            trgmEstimate(searches, clean);
        }
        line("## 쓰기 비용 (읽기 측정 뒤)");
        line("");
        for (String variant : order) {
            if (!variant.equals("none")) {
                applyIndex(LIST_CANDIDATES, variant, "broadcasts");
                writeCost(variant, "broadcasts", indexName(variant));
                dropIndex(LIST_CANDIDATES, variant, "broadcasts");
            }
        }
        if (options.dist().equals("E2")) {
            trgmWriteCost();
        }
    }

    /** ANALYZE로 pg_class의 relpages·relallvisible을 갱신한 뒤 읽는다(VACUUM은 하지 않는다). */
    private HeapState heapState(String table) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute("ANALYZE " + table);
            try (ResultSet row = sql.executeQuery("SELECT relpages, relallvisible FROM pg_class WHERE relname = '"
                    + table + "'")) {
                if (!row.next()) {
                    throw new IllegalStateException("pg_class에 테이블이 없다: " + table);
                }
                return new HeapState(row.getLong(1), row.getLong(2));
            }
        }
    }

    /** 변형을 재기 전에 서버 전체를 예열한다(④ 설계 DQ2 조건: 실행 순서가 한쪽에 유리하지 않게). 돈 바퀴 수를 돌려준다. */
    private int warmServer(Map<String, String> cases) throws Exception {
        int rounds = options.quick() ? 10 : 100;
        Map<String, String> anonymous = new HashMap<>();
        for (int round = 0; round < rounds; round++) {
            for (String path : cases.values()) {
                send(anonymous, "GET", path, null);
            }
        }
        return rounds;
    }

    private static String search(String keyword) {
        return "/api/v1/broadcasts?keyword=" + URLEncoder.encode(keyword, StandardCharsets.UTF_8) + "&page=0&size="
                + PAGE_SIZE;
    }

    private static List<String> variantsOf(Map<String, String> candidates) {
        List<String> variants = new ArrayList<>(List.of("none"));
        variants.addAll(candidates.keySet());
        return variants;
    }

    private static String indexName(String variant) {
        return "rf04_" + variant;
    }

    /**
     * 채택한 공개 목록 인덱스(V20261221_1)를 측정 컨테이너에서만 지운다. 목록 후보·pg_trgm 묶음은 기준 변형 none을 "인덱스 없음"으로 두고 c2를
     * 후보로 다시 만들어 비교하므로, 마이그레이션이 만든 같은 인덱스가 남으면 none과 c2가 같아진다. 동시 부하 묶음은 운영과 같게 둔다.
     */
    private void dropAdoptedListIndex() throws SQLException {
        execute("DROP INDEX IF EXISTS ix_broadcasts_public_order");
    }

    private void checkIndexes(String variant) throws SQLException {
        List<String> names = new ArrayList<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement();
             ResultSet rows = sql.executeQuery("SELECT indexname FROM pg_indexes WHERE tablename = 'broadcasts' "
                     + "ORDER BY indexname")) {
            while (rows.next()) {
                names.add(rows.getString(1));
            }
        }
        requireIndexes(variant, names);
        line("- 인덱스 구성 " + variant + ": " + String.join(", ", names));
        line("");
    }

    private void applyIndex(Map<String, String> candidates, String variant, String table) throws SQLException {
        if (!variant.equals("none")) {
            execute(candidates.get(variant));
        }
        execute("ANALYZE " + table);
    }

    private void dropIndex(Map<String, String> candidates, String variant, String table) throws SQLException {
        if (!variant.equals("none") && candidates.containsKey(variant)) {
            execute("DROP INDEX " + indexName(variant));
            execute("ANALYZE " + table);
        }
    }

    /** 경우마다 워밍업 뒤 순서대로 측정한다. 응답 시간 구간에는 auto_explain이 꺼져 있다. */
    private void measureCases(String variant, Map<String, String> cases) throws Exception {
        line("### 응답 시간: " + variant);
        line("");
        line("| 경우 | 성공 | 오류 | p50 | p95 | p99 | 최대(ms) |");
        line("| --- | --- | --- | --- | --- | --- | --- |");
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            Map<String, String> anonymous = new HashMap<>();
            for (int i = 0; i < options.warmup(); i++) {
                send(anonymous, "GET", entry.getValue(), null);
            }
            LatencyHistogram latency = new LatencyHistogram();
            int errors = 0;
            for (int i = 0; i < options.measure(); i++) {
                long start = System.nanoTime();
                int status = send(anonymous, "GET", entry.getValue(), null).statusCode();
                if (status == 200) {
                    latency.record(System.nanoTime() - start);
                } else {
                    errors++;
                }
            }
            latencyRow(variant, entry.getKey(), latency, errors);
        }
        line("");
    }

    private void latencyRow(String variant, String name, LatencyHistogram latency, long errors) {
        double p50 = latency.percentileNanos(50) / 1e6;
        double p95 = latency.percentileNanos(95) / 1e6;
        double p99 = latency.percentileNanos(99) / 1e6;
        line("| " + name + " | " + latency.count() + " | " + errors + " | " + f(p50) + " | " + f(p95) + " | " + f(p99)
                + " | " + f(latency.maxNanos() / 1e6) + " |");
        row(variant, name, "p50_ms", p50);
        row(variant, name, "p95_ms", p95);
        row(variant, name, "p99_ms", p99);
        row(variant, name, "errors", errors);
    }

    /**
     * 경우마다 요청 {@value #EXPLAIN_REQUESTS}번의 실행 계획을 auto_explain으로 모은다. 켜고 끈 것이 실제 연결에 반영됐는지 요청으로
     * 확인하고, 응답 시간 측정과 구간을 나눈다(④ 설계 DQ3).
     */
    private void explainCases(String variant, Map<String, String> cases, String table) throws Exception {
        String probe = cases.values().iterator().next();
        capture(() -> {
            int before = plans(table).size();
            send(new HashMap<>(), "GET", probe, null);
            Thread.sleep(LOG_SETTLE.toMillis());
            if (plans(table).size() <= before) {
                throw new IllegalStateException("auto_explain을 켰지만 서버 연결에서 계획 로그가 생기지 않았다");
            }
            line("### 실행 계획: " + variant + " (auto_explain, 경우마다 " + EXPLAIN_REQUESTS + "회, 응답 시간 측정과 분리)");
            line("");
            line("| 경우 | 문장 | 실행 시간 중앙값(ms) | 공유 버퍼 hit / read | 필터로 버린 행 | 노드 |");
            line("| --- | --- | --- | --- | --- | --- |");
            for (Map.Entry<String, String> entry : cases.entrySet()) {
                int mark = plans(table).size();
                for (int i = 0; i < EXPLAIN_REQUESTS; i++) {
                    send(new HashMap<>(), "GET", entry.getValue(), null);
                }
                Thread.sleep(LOG_SETTLE.toMillis());
                List<PlanLog.Plan> collected = plans(table);
                planRows(variant, entry.getKey(), collected.subList(mark, collected.size()));
            }
            line("");
            return null;
        });
        int after = plans(table).size();
        send(new HashMap<>(), "GET", probe, null);
        Thread.sleep(LOG_SETTLE.toMillis());
        if (plans(table).size() != after) {
            throw new IllegalStateException("auto_explain을 껐지만 계획 로그가 계속 생긴다");
        }
    }

    /** 계획 수집 구간(④ 설계 DQ3 보완). 허용 묶음·시나리오만, 정상·예외 모두 로깅을 끈다. */
    private void capture(Callable<Void> body) throws Exception {
        PlanCapture.requireAllowed(options.suite(), options.scenario());
        PlanCapture.run(environment::planLogging, capturing, body);
    }

    private List<PlanLog.Plan> plans(String table) {
        return PlanLog.parse(environment.postgresLog()).stream()
                .filter(plan -> plan.queryText().toLowerCase().contains(" from " + table)).toList();
    }

    private void planRows(String variant, String name, List<PlanLog.Plan> plans) {
        Map<String, List<PlanLog.Plan>> byKind = new LinkedHashMap<>();
        for (PlanLog.Plan plan : plans) {
            byKind.computeIfAbsent(plan.countQuery() ? "COUNT" : "목록", kind -> new ArrayList<>()).add(plan);
        }
        byKind.forEach((kind, list) -> {
            PerfStats.Summary time = PerfStats.summarize(list.stream().map(PlanLog.Plan::totalTimeMs).toList());
            PlanLog.Plan last = list.get(list.size() - 1);
            line("| " + name + " | " + kind + " | " + f(time.median()) + " | " + last.sharedHit() + " / " + last.sharedRead()
                    + " | " + last.rowsRemovedByFilter() + " | " + String.join(" → ", last.nodes()) + " |");
            String metric = kind.equals("COUNT") ? "count" : "query";
            row(variant, name, metric + "_exec_ms", time.median());
            row(variant, name, metric + "_buffers", last.sharedHit() + last.sharedRead());
            row(variant, name, metric + "_rows_removed", last.rowsRemovedByFilter());
        });
    }

    /** 후보 인덱스의 쓰기 비용(되돌리는 트랜잭션에서 {@value #WRITE_ROWS}행 INSERT, {@value #WRITE_REPEATS}회 중앙값)과 크기. */
    private void writeCost(String variant, String table, String index) throws SQLException {
        List<Double> withIndex = insertTimes(table);
        long size;
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            size = single(sql, "SELECT pg_relation_size('" + index + "')");
            sql.execute("DROP INDEX " + index);
            List<Double> without = insertTimes(table);
            sql.execute(table.equals("broadcasts") ? LIST_CANDIDATES.getOrDefault(variant, TRGM_INDEX)
                    : CLEANUP_CANDIDATES.get(variant));
            double a = PerfStats.summarize(without).median();
            double b = PerfStats.summarize(withIndex).median();
            line("- 쓰기 비용 " + variant + ": " + WRITE_ROWS + "행 INSERT 중앙값 인덱스 없음 " + f(a) + "ms → 있음 " + f(b)
                    + "ms, 인덱스 크기 " + size / 1024 + "KiB");
            line("");
            row(variant, "쓰기", "insert_ms", b);
            row(variant, "쓰기", "insert_ms_without", a);
            row(variant, "쓰기", "index_kib", size / 1024.0);
        }
    }

    private List<Double> insertTimes(String table) throws SQLException {
        List<Double> times = new ArrayList<>();
        for (int i = 0; i < WRITE_REPEATS; i++) {
            try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
                db.setAutoCommit(false);
                long start = System.nanoTime();
                if (table.equals("broadcasts")) {
                    sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, version, "
                            + "created_at, updated_at) SELECT (SELECT min(id) FROM members), '쓰기 ' || n, '', "
                            + "md5('rf04w' || n || random()), 'READY', 0, now(), now() FROM generate_series(1, "
                            + WRITE_ROWS + ") n");
                } else {
                    sql.execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                            + "account_type, account_status, created_at, updated_at) SELECT 'rf04_w_' || n, 'x', "
                            + "'rf04_w_' || n || '@example.com', false, 'w' || n, 'USER', 'LOCAL', 'PENDING', now(), now() "
                            + "FROM generate_series(1, " + WRITE_ROWS + ") n");
                }
                times.add((System.nanoTime() - start) / 1e6);
                db.rollback();
            }
        }
        return times;
    }

    /** RF-U03 판단 자료: pg_trgm GIN 인덱스의 검색 효과·크기·쓰기 비용(측정 컨테이너 안에서만, RF-D022 (6)). */
    private void trgmEstimate(Map<String, String> searches, HeapState clean) throws Exception {
        line("## pg_trgm 추정 (RF-U03 판단 자료, 측정 컨테이너 안에서만)");
        line("");
        for (String variant : rotate(List.of("none", "trgm"), options.run())) {
            if (variant.equals("trgm")) {
                execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
                execute(TRGM_INDEX);
            }
            checkIndexes(variant);
            requireCleanHeap("trgm-" + variant, clean, heapState("broadcasts"));
            measureCases("trgm-" + variant, searches);
            explainCases("trgm-" + variant, searches, "broadcasts");
            if (variant.equals("trgm")) {
                execute("DROP INDEX rf04_trgm");
                execute("DROP EXTENSION pg_trgm");
            }
        }
    }

    /** pg_trgm 쓰기 비용. 모든 읽기 측정 뒤에 잰다. */
    private void trgmWriteCost() throws SQLException {
        execute("CREATE EXTENSION IF NOT EXISTS pg_trgm");
        execute(TRGM_INDEX);
        writeCost("trgm", "broadcasts", "rf04_trgm");
        execute("DROP INDEX rf04_trgm");
        execute("DROP EXTENSION pg_trgm");
    }

    /**
     * 전이 쓰기 비용(PR #224 리뷰 Q2, E2만): none·c2마다 같은 초기 데이터(시드 + 표식 READY {@value #WRITE_ROWS}행)에서 전이 UPDATE를
     * 문장마다 한 트랜잭션(커밋 포함)으로 잰다. 바뀐 행 수와 최종 상태를 확인하고, 반복마다 표식 행을 지우고 VACUUM해 같은 상태로 돌린다.
     * 실행 안의 {@value #WRITE_REPEATS}회는 중앙값 하나로 줄여 한 행만 남긴다. 직접 쓰기 비용만이고 VACUUM 등 이후 유지 비용은 재지 않는다.
     */
    private void writeSuite() throws Exception {
        if (!options.dist().equals("E2")) {
            throw new IllegalArgumentException("write 묶음은 --dist=E2만 받는다");
        }
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            seedBroadcasts(sql, seedOwners(sql), BroadcastDistribution.of("E2"));
        }
        dropAdoptedListIndex();
        vacuum("broadcasts");
        line("## 전이 쓰기 비용 (E2, 표식 행 " + WRITE_ROWS + "건, 문장마다 한 트랜잭션, 반복 " + WRITE_REPEATS + "회 중앙값)");
        line("");
        line("- 변형 순서(교차): " + rotate(List.of("none", "c2"), options.run()));
        line("- 직접 쓰기 비용(UPDATE + 커밋)만 잰다. VACUUM 등 이후 유지 비용은 포함하지 않는다.");
        line("");
        for (String variant : rotate(List.of("none", "c2"), options.run())) {
            applyIndex(LIST_CANDIDATES, variant, "broadcasts");
            checkIndexes(variant);
            Map<String, List<Double>> times = new LinkedHashMap<>();
            for (int i = 0; i < WRITE_REPEATS; i++) {
                execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, version, created_at, "
                        + "updated_at) SELECT (SELECT min(id) FROM members), '" + WRITE_MARKER + "' || n, '', "
                        + "md5('rf04t' || n || random()), 'READY', 0, now(), now() FROM generate_series(1, " + WRITE_ROWS
                        + ") n");
                vacuum("broadcasts");
                for (Transition transition : WRITE_TRANSITIONS) {
                    if (transition.prepare() != null) {
                        timedUpdate(transition.prepare());
                    }
                    times.computeIfAbsent(transition.metric(), key -> new ArrayList<>())
                            .add(timedUpdate(transition.statement()));
                }
                try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
                    long ended = single(sql, "SELECT count(*) FROM broadcasts WHERE title LIKE '" + WRITE_MARKER
                            + "%' AND status = 'ENDED'");
                    if (ended != WRITE_ROWS) {
                        throw new IllegalStateException("전이 뒤 ENDED 행 수가 다르다: " + ended);
                    }
                    sql.execute("DELETE FROM broadcasts WHERE title LIKE '" + WRITE_MARKER + "%'");
                }
                vacuum("broadcasts");
            }
            List<String> parts = new ArrayList<>();
            times.forEach((metric, values) -> {
                double median = PerfStats.summarize(values).median();
                parts.add(metric + " " + f(median) + "ms(" + values.stream().map(PerfRf04Main::f).toList() + ")");
                row(variant, "전이 쓰기", metric, median);
            });
            line("- " + variant + ": " + String.join(", ", parts));
            line("");
            dropIndex(LIST_CANDIDATES, variant, "broadcasts");
        }
    }

    /** 한 트랜잭션으로 실행하고 커밋까지의 시간(ms)을 돌려준다. 바뀐 행이 {@value #WRITE_ROWS}건이 아니면 실패다. */
    private double timedUpdate(String statement) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            db.setAutoCommit(false);
            long start = System.nanoTime();
            int changed = sql.executeUpdate(statement);
            db.commit();
            double elapsed = (System.nanoTime() - start) / 1e6;
            if (changed != WRITE_ROWS) {
                throw new IllegalStateException("전이 대상 행 수가 다르다(" + changed + "): " + statement);
            }
            return elapsed;
        }
    }

    /** RF-U03 추가 측정(R3 Q2): 목록 인덱스 교차 없이 E2 시드에서 검색 사례만 pg_trgm 없음·있음으로 잰다. */
    private void trgmSuite() throws Exception {
        if (!options.dist().equals("E2")) {
            throw new IllegalArgumentException("trgm 묶음은 --dist=E2만 받는다");
        }
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            seedBroadcasts(sql, seedOwners(sql), BroadcastDistribution.of("E2"));
        }
        dropAdoptedListIndex();
        vacuum("broadcasts");
        long total = publicCount();
        Map<String, String> searches = new LinkedHashMap<>();
        line("## pg_trgm 추가 측정 검색어 (E2, 공개 대상 " + total + "건)");
        line("");
        line("| 경우 | 검색어 | 글자 수 | 공백 | 일치 건수 | 일치율(%) |");
        line("| --- | --- | --- | --- | --- | --- |");
        try (Connection db = environment.connect(); PreparedStatement count = db.prepareStatement(
                "SELECT count(*) FROM broadcasts WHERE status IN ('LIVE', 'INTERRUPTED') AND deleted_at IS NULL "
                        + "AND title ILIKE ?")) {
            for (Map.Entry<String, String> entry : TRGM_SEARCHES.entrySet()) {
                count.setString(1, "%" + entry.getValue() + "%");
                long matches;
                try (ResultSet row = count.executeQuery()) {
                    row.next();
                    matches = row.getLong(1);
                }
                line("| " + entry.getKey() + " | " + entry.getValue() + " | " + entry.getValue().length() + " | "
                        + (entry.getValue().contains(" ") ? "있음" : "없음") + " | " + matches + " | "
                        + String.format(Locale.ROOT, "%.2f", 100.0 * matches / total) + " |");
                searches.put(entry.getKey(), search(entry.getValue()));
            }
        }
        line("");
        line("- 한계: 기존 시드의 한글 단어는 모두 2글자라 공백 없는 3글자 이상은 번호 숫자뿐이다. 공백 없는 3글자 이상에서 "
                + "높은 일치율(약 10%) 사례와 연속 한글 3글자 사례는 없다.");
        int rounds = warmServer(searches);
        line("- 변형 전 서버 예열: 모든 경우를 " + rounds + "바퀴 요청(기록 안 함).");
        line("");
        trgmEstimate(searches, heapState("broadcasts"));
        trgmWriteCost();
    }

    // ---- 묶음 B: 동시 부하·HikariCP ----

    private void concurrencySuite() throws Exception {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            long owner = seedOwners(sql);
            seedBroadcasts(sql, owner, BroadcastDistribution.of(options.dist().isEmpty() ? "E2" : options.dist()));
            seedLoginUsers(sql, 1);
        }
        vacuum("broadcasts");
        vacuum("members");
        login("rf04_login_1");
        Map<String, String> paths = new LinkedHashMap<>();
        paths.put("목록 첫(0)", "/api/v1/broadcasts?page=0&size=" + PAGE_SIZE);
        paths.put("검색 높은 일치율(게임)", search("게임"));
        line("## 동시 부하 (" + options.dist() + ", 서버 시나리오 " + options.scenario() + ")");
        line("");
        line("- 수치 기준(pending, 획득 p95 등)은 이 프로젝트의 측정용 판단 기준이다(④ 설계 추가 조건 3).");
        line("- 단계마다 워밍업 " + options.warmSeconds() + "초 뒤 " + options.seconds()
                + "초 고정 시간 측정. pending은 1초마다 관리 포트에서 읽은 순간값이다.");
        line("");
        line("| 경로 | 동시 | 처리량(/s) | 성공 | 오류 | p50 | p95 | p99(ms) | pending 최대·평균 | 획득 평균·최대(ms) | 획득 시간 초과 | DB CPU(코어) |");
        line("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |");
        for (Map.Entry<String, String> path : paths.entrySet()) {
            for (int level : options.levels()) {
                loadLevel(path.getKey(), path.getValue(), level);
            }
        }
        line("");
    }

    private static final String WRITE_MARKER = "rf04 전이 ";
    private static final String WRITE_TARGET = "WHERE title LIKE '" + WRITE_MARKER + "%' AND status = ";
    /** 전이 하나: 지표 이름, 측정할 UPDATE, 측정 전에 시간 밖에서 실행할 준비 문장(없으면 null). */
    record Transition(String metric, String statement, String prepare) {
    }

    /**
     * 전이 쓰기 측정(PR #224 리뷰 Q2): 측정 표식 행만 바꾼다. 상태별 열 제약(ck_broadcasts_status_columns)을 지키고, 공개 목록 부분
     * 인덱스에 들어가는(READY→LIVE)·키가 바뀌는(LIVE→INTERRUPTED)·빠지는(LIVE→ENDED) 전이를 차례로 잰다. LIVE→ENDED 전에는
     * INTERRUPTED 행을 LIVE로 되돌린다(시간 밖).
     */
    static final List<Transition> WRITE_TRANSITIONS = List.of(
            new Transition("ready_to_live_ms", "UPDATE broadcasts SET status = 'LIVE', active_stream_session_id = "
                    + "gen_random_uuid(), started_at = now(), version = version + 1, updated_at = now() " + WRITE_TARGET
                    + "'READY'", null),
            new Transition("live_to_interrupted_ms", "UPDATE broadcasts SET status = 'INTERRUPTED', interrupted_at = "
                    + "now(), reconnect_deadline_at = now() + interval '1 hour', version = version + 1, updated_at = now() "
                    + WRITE_TARGET + "'LIVE'", null),
            new Transition("live_to_ended_ms", "UPDATE broadcasts SET status = 'ENDED', ended_at = now(), "
                    + "version = version + 1, updated_at = now() " + WRITE_TARGET + "'LIVE'",
                    "UPDATE broadcasts SET status = 'LIVE', reconnect_deadline_at = NULL, version = version + 1, "
                            + "updated_at = now() " + WRITE_TARGET + "'INTERRUPTED'"));

    static Thread pendingSampler(Callable<Double> read, List<Double> samples, AtomicBoolean sampling,
                                 AtomicReference<Exception> failure, Duration interval) {
        return new Thread(() -> {
            while (sampling.get()) {
                try {
                    samples.add(read.call());
                    Thread.sleep(interval.toMillis());
                } catch (InterruptedException ex) {
                    return;
                } catch (Exception ex) {
                    failure.set(ex); // 측정 스레드가 join 뒤 requireNoFailure로 확인해 그 단계를 실패로 끝낸다
                    return;
                }
            }
        }, "rf04-pending-sampler");
    }

    static void requireNoFailure(String what, AtomicReference<Exception> failure) {
        if (failure.get() != null) {
            throw new IllegalStateException(what + "가 실패했다", failure.get());
        }
    }

    static Thread monitorReader(BufferedReader input, Consumer<String> sink, AtomicBoolean closing,
                                AtomicReference<Exception> failure) {
        return new Thread(() -> {
            try {
                for (String line = input.readLine(); line != null; line = input.readLine()) {
                    sink.accept(line.startsWith("+") ? line.substring(1) : line);
                }
                if (!closing.get()) {
                    failure.set(new IllegalStateException("MONITOR 연결이 측정 중에 끝났다(EOF)"));
                }
            } catch (IOException ex) {
                if (!closing.get()) { // 측정이 끝나 직접 닫은 경우만 정상 종료다
                    failure.set(ex);
                }
            }
        }, "rf04-redis-monitor");
    }

    static void requireMonitorAlive(Thread reader, AtomicReference<Exception> failure) {
        if (failure.get() != null || !reader.isAlive()) {
            throw new IllegalStateException("MONITOR 수집이 끊겨 Redis 명령 수를 확정할 수 없다", failure.get());
        }
    }

    static void requireCleanupCompleted(Map<String, String> result, int expectedLocal) {
        if (Integer.parseInt(result.get("local")) != expectedLocal || !"true".equals(result.get("completed"))) {
            throw new IllegalStateException("정리가 끝까지 실행되지 않았다(부분 실행 시간은 표본으로 쓰지 않는다): " + result);
        }
    }

    /**
     * 변형마다 broadcasts의 실제 인덱스가 의도와 같은지 확인한다(Q1 조건). 채택 인덱스(V20261221_1)는 측정 컨테이너에서 지운 상태여야 하고,
     * 후보 인덱스는 그 변형의 것 하나만 있어야 한다.
     */
    static void requireIndexes(String variant, List<String> indexNames) {
        List<String> candidates = indexNames.stream().filter(name -> name.startsWith("rf04_")).sorted().toList();
        List<String> expected = variant.equals("none") ? List.of() : List.of(indexName(variant));
        if (indexNames.contains("ix_broadcasts_public_order") || !candidates.equals(expected)) {
            throw new IllegalStateException("변형 " + variant + "의 인덱스 구성이 의도와 다르다: " + indexNames);
        }
    }

    /** ANALYZE 직후 힙 페이지 수와 all-visible 페이지 수(pg_class). 읽기 측정 사이의 오염을 확인한다(PR #224 리뷰). */
    record HeapState(long pages, long allVisible) {
    }

    /**
     * 읽기 측정은 처음 VACUUM 직후와 같은 힙 상태에서만 한다. 쓰기 비용 측정의 롤백 INSERT가 남긴 dead tuple은 힙을 늘리고
     * visibility map을 지워 Seq Scan 버퍼와 Index Only Scan의 Heap Fetches를 바꾼다.
     */
    static void requireCleanHeap(String variant, HeapState clean, HeapState current) {
        if (!clean.equals(current)) {
            throw new IllegalStateException("변형 " + variant + "의 힙 상태가 처음 VACUUM 직후와 다르다(측정 간 오염): "
                    + clean + " → " + current);
        }
    }

    private static String key(String name, int level) {
        return name + " @" + level;
    }

    private void loadLevel(String name, String path, int level) throws Exception {
        drive(path, level, options.warmSeconds(), null, null);
        LatencyHistogram latency = new LatencyHistogram();
        AtomicLong errors = new AtomicLong();
        Map<String, Double> acquireBefore = metric("hikaricp.connections.acquire");
        Map<String, Double> timeoutBefore = metric("hikaricp.connections.timeout");
        long cpuBefore = environment.postgresCpuMicros();
        List<Double> pending = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicReference<Exception> samplerFailure = new AtomicReference<>();
        Thread sampler = pendingSampler(() -> PerfBaselineMain.required(metric("hikaricp.connections.pending"),
                "hikaricp.connections.pending", "VALUE"), pending, sampling, samplerFailure, Duration.ofSeconds(1));
        sampler.start();
        long start = System.nanoTime();
        drive(path, level, options.seconds(), latency, errors);
        double elapsed = (System.nanoTime() - start) / 1e9;
        sampling.set(false);
        sampler.join();
        requireNoFailure("pending 샘플러(" + key(name, level) + ")", samplerFailure);
        double cpu = (environment.postgresCpuMicros() - cpuBefore) / 1e6 / elapsed;
        Map<String, Double> acquire = metric("hikaricp.connections.acquire");
        double count = PerfBaselineMain.required(acquire, "acquire", "COUNT")
                - PerfBaselineMain.required(acquireBefore, "acquire", "COUNT");
        double total = PerfBaselineMain.required(acquire, "acquire", "TOTAL_TIME")
                - PerfBaselineMain.required(acquireBefore, "acquire", "TOTAL_TIME");
        double acquireMean = count == 0 ? 0 : total / count * 1_000;
        double acquireMax = PerfBaselineMain.required(acquire, "acquire", "MAX") * 1_000;
        double timeouts = PerfBaselineMain.required(metric("hikaricp.connections.timeout"), "timeout", "COUNT")
                - PerfBaselineMain.required(timeoutBefore, "timeout", "COUNT");
        double throughput = latency.count() / elapsed;
        double pendingMax = pending.stream().mapToDouble(Double::doubleValue).max().orElse(0);
        double pendingMean = pending.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        String key = key(name, level);
        line("| " + name + " | " + level + " | " + f(throughput) + " | " + latency.count() + " | " + errors.get() + " | "
                + f(latency.percentileNanos(50) / 1e6) + " | " + f(latency.percentileNanos(95) / 1e6) + " | "
                + f(latency.percentileNanos(99) / 1e6) + " | " + f(pendingMax) + " · " + f(pendingMean) + " | "
                + f(acquireMean) + " · " + f(acquireMax) + " | " + (long) timeouts + " | " + f(cpu) + " |");
        String variant = options.scenario();
        row(variant, key, "throughput", throughput);
        row(variant, key, "p50_ms", latency.percentileNanos(50) / 1e6);
        row(variant, key, "p95_ms", latency.percentileNanos(95) / 1e6);
        row(variant, key, "errors", errors.get());
        row(variant, key, "pending_max", pendingMax);
        row(variant, key, "acquire_mean_ms", acquireMean);
        row(variant, key, "acquire_timeouts", timeouts);
        row(variant, key, "db_cpu_cores", cpu);
    }

    /** {@code threads}개가 {@code seconds} 동안 쉬지 않고 요청한다. 기록 대상이 없으면 워밍업이다. */
    private void drive(String path, int threads, int seconds, LatencyHistogram latency, AtomicLong errors)
            throws InterruptedException {
        long end = System.nanoTime() + Duration.ofSeconds(seconds).toNanos();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        for (int t = 0; t < threads; t++) {
            pool.execute(() -> {
                Map<String, String> anonymous = new HashMap<>();
                while (System.nanoTime() < end) {
                    long start = System.nanoTime();
                    try {
                        int status = send(anonymous, "GET", path, null).statusCode();
                        if (latency != null) {
                            if (status == 200) {
                                latency.record(System.nanoTime() - start);
                            } else {
                                errors.incrementAndGet();
                            }
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (Exception ex) {
                        if (errors != null) {
                            errors.incrementAndGet();
                        }
                    }
                }
            });
        }
        pool.shutdown();
        if (!pool.awaitTermination(seconds + 60L, TimeUnit.SECONDS)) {
            pool.shutdownNow();
            throw new IllegalStateException("부하 스레드가 끝나지 않았다");
        }
    }

    // ---- 묶음 C: Refresh Redis ----

    private void refreshSuite() throws Exception {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            seedOwners(sql);
            seedLoginUsers(sql, 1);
        }
        login("rf04_login_1");
        int warmup = options.quick() ? 2 : 10;
        int measure = options.quick() ? 10 : 100;
        for (int i = 0; i < warmup; i++) {
            refresh();
        }
        environment.redis("CONFIG", "RESETSTAT");
        LatencyHistogram latency = new LatencyHistogram();
        for (int i = 0; i < measure; i++) {
            long start = System.nanoTime();
            refresh();
            latency.record(System.nanoTime() - start);
        }
        String commandStats = environment.redis("INFO", "commandstats");
        line("## Refresh Redis (서버 시나리오 " + options.scenario() + ")");
        line("");
        line("| 경우 | 성공 | 오류 | p50 | p95 | p99 | 최대(ms) |");
        line("| --- | --- | --- | --- | --- | --- | --- |");
        latencyRow(options.scenario(), "POST /auth/refresh", latency, 0);
        line("");
        line("- 서버 INFO commandstats(측정 " + measure + "회, Lua 내부 명령 포함): " + commandStats.lines()
                .filter(line -> line.startsWith("cmdstat_") && !line.startsWith("cmdstat_config")
                        && !line.startsWith("cmdstat_info"))
                .map(line -> line.substring(8, line.indexOf(",usec=")).replace(":calls=", " "))
                .reduce((a, b) -> a + ", " + b).orElse("없음"));
        monitorRefresh();
    }

    /**
     * MONITOR를 켠 별도 요청 {@value #SQL_SAMPLES}개로 요청당 명령을 출처별로 센다. 이 요청은 응답 시간 통계에 넣지 않는다. 줄은 읽자마자
     * 명령 이름·출처만 남기고 버린다(④ 설계 추가 조건 2).
     */
    private void monitorRefresh() throws Exception {
        List<String> perRequest = new ArrayList<>();
        try (Socket socket = new Socket("127.0.0.1", 26_379)) {
            socket.setSoTimeout((int) REQUEST_TIMEOUT.toMillis());
            OutputStream output = socket.getOutputStream();
            output.write("MONITOR\r\n".getBytes(StandardCharsets.US_ASCII));
            output.flush();
            BufferedReader input = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            if (!"+OK".equals(input.readLine())) {
                throw new IllegalStateException("MONITOR를 시작하지 못했다");
            }
            AtomicReferenceTally current = new AtomicReferenceTally();
            AtomicBoolean closing = new AtomicBoolean();
            AtomicReference<Exception> readFailure = new AtomicReference<>();
            Thread reader = monitorReader(input, line -> current.get().add(line), closing, readFailure);
            reader.setDaemon(true);
            reader.start();
            for (int i = 0; i < SQL_SAMPLES; i++) {
                RedisMonitor.Tally tally = new RedisMonitor.Tally();
                current.set(tally);
                refresh();
                Thread.sleep(300);
                current.set(new RedisMonitor.Tally());
                requireMonitorAlive(reader, readFailure); // 0이나 부분 집계를 표본으로 남기지 않는다
                perRequest.add("클라이언트 " + tally.total(RedisMonitor.Origin.CLIENT) + "회 " + tally.byCommand(
                        RedisMonitor.Origin.CLIENT) + ", Lua 내부 " + tally.total(RedisMonitor.Origin.LUA) + "회 "
                        + tally.byCommand(RedisMonitor.Origin.LUA));
                row(options.scenario(), "POST /auth/refresh", "redis_client_commands",
                        tally.total(RedisMonitor.Origin.CLIENT));
                row(options.scenario(), "POST /auth/refresh", "redis_lua_commands", tally.total(RedisMonitor.Origin.LUA));
            }
            requireMonitorAlive(reader, readFailure); // 마지막 표본 뒤에 끊긴 경우도 실패로 본다
            closing.set(true);
        }
        line("");
        line("### 요청당 Redis 명령 (MONITOR, 별도 요청 " + SQL_SAMPLES + "개, 응답 시간 통계 제외)");
        line("");
        line("- 클라이언트 출처 명령 수는 애플리케이션→Redis 왕복 수의 추정값이다. 파이프라인·트랜잭션 묶음이 있으면 실제 왕복은 더 적다.");
        line("  MONITOR 원문(키·값)은 저장하지 않았다.");
        line("");
        perRequest.forEach(text -> line("- " + text));
        line("");
    }

    /** MONITOR 읽기 스레드와 측정 스레드가 함께 쓰는 현재 집계 대상. */
    private static final class AtomicReferenceTally {

        private volatile RedisMonitor.Tally tally = new RedisMonitor.Tally();

        RedisMonitor.Tally get() {
            return tally;
        }

        void set(RedisMonitor.Tally next) {
            tally = next;
        }
    }

    // ---- 묶음 D: 대기 회원 정리·공용 스케줄러 ----

    /** 대기 회원 분포(④ 계획 2장): 전체 회원 수, 정리 대상(가입 24시간 지난 PENDING) 비율. 만료 전 PENDING 5%를 따로 둔다. */
    private record MemberDistribution(int total, double expiredRatio) {

        static MemberDistribution of(String name) {
            return switch (name) {
                case "M1" -> new MemberDistribution(10_000, 0.20);
                case "M2" -> new MemberDistribution(50_000, 0.02);
                case "M3" -> new MemberDistribution(50_000, 0.20);
                default -> throw new IllegalArgumentException("회원 분포는 M1·M2·M3이다: " + name);
            };
        }

        int expired() {
            return (int) Math.round(total * expiredRatio);
        }

        int fresh() {
            return (int) Math.round(total * 0.05);
        }
    }

    /** ACTIVE 회원과 PENDING(만료·만료 전)을 넣는다. PENDING만 지우고 다시 넣을 수 있게 이름에 표지를 둔다. */
    private void seedMembers(MemberDistribution d, boolean activeToo) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            if (activeToo) {
                sql.execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, "
                        + "account_type, account_status, created_at, updated_at) SELECT 'rf04_active_' || n, 'x', "
                        + "'rf04_active_' || n || '@example.com', true, 'a' || n, 'USER', 'LOCAL', 'ACTIVE', now() - n * "
                        + "interval '1 minute', now() FROM generate_series(1, " + (d.total() - d.expired() - d.fresh())
                        + ") n");
            } else {
                sql.execute("DELETE FROM members WHERE account_status = 'PENDING'");
            }
            sql.execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                    + "account_status, created_at, updated_at) SELECT 'rf04_pending_' || n, 'x', 'rf04_pending_' || n || "
                    + "'@example.com', false, 'p' || n, 'USER', 'LOCAL', 'PENDING', CASE WHEN n <= " + d.expired()
                    + " THEN now() - interval '2 days' - n * interval '1 second' ELSE now() - interval '1 hour' END, now() "
                    + "FROM generate_series(1, " + (d.expired() + d.fresh()) + ") n");
        }
        vacuum("members");
    }

    private void cleanupSuite() throws Exception {
        MemberDistribution distribution = MemberDistribution.of(options.dist());
        seedMembers(distribution, true);
        line("## 대기 회원 정리 (" + options.dist() + ": 회원 " + distribution.total() + ", 정리 대상 " + distribution.expired()
                + ", 만료 전 PENDING " + distribution.fresh() + ")");
        line("");
        line("- 운영 정리 서비스를 서버 측정 명령으로 한 번 끝까지 실행했다. 변형마다 PENDING을 다시 넣고 VACUUM ANALYZE 뒤 잰다.");
        line("- 변형 순서(교차): " + rotate(variantsOf(CLEANUP_CANDIDATES), options.run()));
        server.command("cleanup"); // 변형 전 예열: 처음 넣은 데이터로 한 번 끝까지 실행(기록 안 함), 변형마다 다시 넣는다
        line("- 변형 전 예열: 정리를 한 번 끝까지 실행했다(기록 안 함).");
        line("");
        line("| 변형 | 실행 시간(ms) | 지운 수 | 끝까지 실행 |");
        line("| --- | --- | --- | --- |");
        Map<String, List<PlanLog.Plan>> explained = new LinkedHashMap<>();
        for (String variant : rotate(variantsOf(CLEANUP_CANDIDATES), options.run())) {
            seedMembers(distribution, false);
            applyIndex(CLEANUP_CANDIDATES, variant, "members");
            Map<String, String> result = parse(server.command("cleanup"));
            requireCleanupCompleted(result, distribution.expired()); // 보고서·TSV 어디에도 부분 실행 시간을 남기지 않는다
            line("| " + variant + " | " + result.get("elapsedMs") + " | " + result.get("local") + " | "
                    + result.get("completed") + " |");
            row(variant, "정리 1회", "elapsed_ms", Double.parseDouble(result.get("elapsedMs")));
            // 실행 계획: 같은 데이터를 다시 넣고 auto_explain을 켠 채 한 번 더 정리한다(시간 측정과 분리)
            seedMembers(distribution, false);
            execute("ANALYZE members");
            int mark = plans("members").size();
            capture(() -> {
                requireCleanupCompleted(parse(server.command("cleanup")), distribution.expired());
                Thread.sleep(LOG_SETTLE.toMillis());
                return null;
            });
            List<PlanLog.Plan> all = plans("members");
            explained.put(variant, all.subList(mark, all.size()));
            if (!variant.equals("none")) {
                writeCost(variant, "members", indexName(variant));
            }
            dropIndex(CLEANUP_CANDIDATES, variant, "members");
        }
        line("");
        line("### 정리 쿼리 실행 계획 (첫 배치 조회 문장, auto_explain)");
        line("");
        line("| 변형 | 조회 문장 수 | 첫 배치 실행(ms) | 전체 조회 실행 합(ms) | 공유 버퍼 hit / read | 필터로 버린 행 | 노드 |");
        line("| --- | --- | --- | --- | --- | --- | --- |");
        explained.forEach((variant, list) -> {
            List<PlanLog.Plan> selects = list.stream().filter(plan -> plan.queryText().toLowerCase().startsWith("select")
                    && plan.queryText().contains("created_at")).toList();
            if (selects.isEmpty()) {
                throw new IllegalStateException("정리 조회 계획을 찾지 못했다: " + variant);
            }
            PlanLog.Plan first = selects.get(0);
            double sum = selects.stream().mapToDouble(PlanLog.Plan::totalTimeMs).sum();
            line("| " + variant + " | " + selects.size() + " | " + f(first.totalTimeMs()) + " | " + f(sum) + " | "
                    + first.sharedHit() + " / " + first.sharedRead() + " | " + first.rowsRemovedByFilter() + " | "
                    + String.join(" → ", first.nodes()) + " |");
            row(variant, "정리 조회", "first_exec_ms", first.totalTimeMs());
            row(variant, "정리 조회", "sum_exec_ms", sum);
            row(variant, "정리 조회", "first_buffers", first.sharedHit() + first.sharedRead());
        });
        line("");
    }

    /**
     * 공용 스케줄러를 쓰는 작업(자동 종료·대기 회원 정리·접속 갱신)을 짧은 주기로 함께 돌려 작업별 실행 시간과 시작 지연을 잰다. 주기와
     * 데이터는 운영과 다르다(④ 설계 추가 조건 3).
     */
    private void schedulerSuite() throws Exception {
        MemberDistribution distribution = MemberDistribution.of(options.dist().isEmpty() ? "M3" : options.dist());
        seedMembers(distribution, true);
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            long owner = seedOwners(sql);
            // 마감이 지난 INTERRUPTED 2,000건: 자동 종료 대상
            sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                    + "active_stream_session_id, started_at, interrupted_at, reconnect_deadline_at, version, created_at, "
                    + "updated_at) SELECT " + owner + ", '중단 ' || n, '', md5('rf04i' || n), 'INTERRUPTED', "
                    + "gen_random_uuid(), now() - interval '2 hours', now() - interval '1 hour', now() - interval "
                    + "'1 minute', 0, now() - interval '3 hours', now() FROM generate_series(1, 2000) n");
        }
        vacuum("broadcasts");
        int seconds = options.quick() ? 20 : Math.max(options.seconds(), 60);
        Thread.sleep(Duration.ofSeconds(seconds).toMillis());
        String described = server.command("sched");
        line("## 공용 스케줄러 (" + options.scenario() + ", 관찰 " + seconds + "초, 회원 분포 " + options.dist() + ")");
        line("");
        line("- 운영과 다른 점: 대기 회원 정리 주기 " + PerfServerMain.SCHEDULER_CLEANUP_INTERVAL
                + "(운영 1시간), 정리 대상·마감 지난 INTERRUPTED를 미리 넣었다, 접속 갱신은 연결이 없어 요청만 한다.");
        line("- 시작 지연 = 이번 시작 − (지난 끝 + 주기). 끝 시각은 " + ScheduledTaskTracker.POLL.toMillis()
                + "ms 간격 관찰이라 최대 그만큼 늦게 잡힌다(그래서 0 근처 음수는 관찰 오차이고, 그 폭보다 큰 양수만 지연으로 본다).");
        line("");
        line("| 작업 | 주기(ms) | 실행 수 | 실행 시간 중앙값·최대(ms) | 시작 지연 중앙값·최대(ms) |");
        line("| --- | --- | --- | --- | --- |");
        if (described.equals("none")) {
            throw new IllegalStateException("관찰한 주기 작업이 없다");
        }
        for (String part : described.split(";")) {
            String[] fields = part.split("[=|]", -1);
            List<Double> executions = numbers(fields[2]);
            List<Double> lags = numbers(fields[3]);
            String exec = executions.isEmpty() ? "-" : f(PerfStats.summarize(executions).median()) + " · "
                    + f(PerfStats.summarize(executions).max());
            String lag = lags.isEmpty() ? "-" : f(PerfStats.summarize(lags).median()) + " · "
                    + f(PerfStats.summarize(lags).max());
            line("| " + fields[0] + " | " + fields[1] + " | " + executions.size() + " | " + exec + " | " + lag + " |");
            if (!executions.isEmpty()) {
                row(options.scenario(), fields[0], "exec_max_ms", PerfStats.summarize(executions).max());
            }
            if (!lags.isEmpty()) {
                row(options.scenario(), fields[0], "lag_max_ms", PerfStats.summarize(lags).max());
                row(options.scenario(), fields[0], "lag_median_ms", PerfStats.summarize(lags).median());
            }
        }
        line("");
    }

    private static List<Double> numbers(String csv) {
        return csv.isBlank() ? List.of() : Arrays.stream(csv.split(",")).map(Double::parseDouble).toList();
    }

    // ---- RF-F52: 방송 상태 확인 SQL ----

    private void f52Suite() throws Exception {
        long live;
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            long owner = seedOwners(sql);
            seedBroadcasts(sql, owner, BroadcastDistribution.of("B0"));
            live = single(sql, "SELECT min(id) FROM broadcasts WHERE status = 'LIVE'");
            sql.execute("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at, deleted_at) "
                    + "SELECT " + live + ", " + owner + " + (c % " + OWNERS + "), '측정 댓글 ' || c, 0, now() - c * interval "
                    + "'1 second', now() - c * interval '1 second', CASE WHEN c % 20 = 0 THEN now() END FROM "
                    + "generate_series(1, 200) c");
            environment.existingMessages(live, owner, 2_000);
        }
        vacuum("broadcasts");
        vacuum("comments");
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("GET /chats 최신", "/api/v1/broadcasts/" + live + "/chats");
        cases.put("GET /comments 첫 페이지", "/api/v1/broadcasts/" + live + "/comments?page=0&size=20");
        line("## RF-F52 방송 상태 확인 (B0, 판단은 RF-08)");
        line("");
        measureCases("f52", cases);
        line("### 요청당 SQL 수 (Hibernate Statistics, 하나씩 " + SQL_SAMPLES + "회)");
        line("");
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            List<String> samples = new ArrayList<>();
            for (int i = 0; i < SQL_SAMPLES; i++) {
                server.command("stats-reset");
                send(new HashMap<>(), "GET", entry.getValue(), null);
                samples.add(server.command("stats"));
            }
            line("- " + entry.getKey() + ": " + (samples.stream().distinct().count() == 1 ? samples.get(0) + " ("
                    + SQL_SAMPLES + "회 같음)" : String.join(" / ", samples)));
        }
        line("");
        Map<String, List<PlanLog.Plan>> byCase = new LinkedHashMap<>();
        capture(() -> {
            for (Map.Entry<String, String> entry : cases.entrySet()) {
                int mark = plans("broadcasts").size();
                send(new HashMap<>(), "GET", entry.getValue(), null);
                Thread.sleep(LOG_SETTLE.toMillis());
                List<PlanLog.Plan> all = plans("broadcasts");
                byCase.put(entry.getKey(), all.subList(mark, all.size()));
            }
            return null;
        });
        line("### 방송 테이블 조회 문장 (auto_explain, 문자열·숫자 상수는 ?로 바꿈)");
        line("");
        byCase.forEach((name, list) -> {
            for (PlanLog.Plan plan : list) {
                String text = PlanCapture.redact(plan.queryText());
                int from = text.toLowerCase().indexOf(" from ");
                long columns = from < 0 ? 0 : text.substring(0, from).chars().filter(c -> c == ',').count() + 1;
                line("- " + name + ": 읽는 열 " + columns + "개, 실행 " + f(plan.totalTimeMs()) + "ms, 노드 "
                        + String.join(" → ", plan.nodes()) + " — `" + text + "`");
                row("f52", name, "broadcast_columns", columns);
            }
        });
        line("");
    }

    // ---- 인증·HTTP·지표 ----

    private void seedLoginUsers(Statement sql, int count) throws SQLException {
        String hash = server.command("hash " + PASSWORD);
        for (int i = 1; i <= count; i++) {
            sql.execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                    + "account_status, created_at, updated_at) VALUES ('rf04_login_" + i + "', '" + hash + "', 'rf04_login_"
                    + i + "@example.com', true, '로그인" + i + "', 'USER', 'LOCAL', 'ACTIVE', now(), now())");
        }
    }

    /** 운영 로그인 흐름(CSRF·비밀번호·OTP 메일)을 그대로 거친다. 관리 포트 지표를 읽을 Access 쿠키를 얻는다(RF-D012). */
    private void login(String username) throws Exception {
        session = new HashMap<>();
        send(session, "GET", "/api/v1/auth/csrf", null);
        HttpResponse<String> loggedIn = send(session, "POST", "/api/v1/auth/login",
                "{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}");
        if (loggedIn.statusCode() != 200) {
            throw new IllegalStateException("로그인 실패: " + loggedIn.statusCode());
        }
        String code = PerfBaselineMain.waitForOtp(http, mailpitApi, username, List.of(), Duration.ofSeconds(30));
        HttpResponse<String> verified = send(session, "POST", "/api/v1/auth/otp/verify", "{\"code\":\"" + code + "\"}");
        if (verified.statusCode() != 200) {
            throw new IllegalStateException("OTP 확인 실패: " + verified.statusCode());
        }
    }

    private void refresh() throws Exception {
        HttpResponse<String> rotated = send(session, "POST", "/api/v1/auth/refresh", null);
        if (rotated.statusCode() != 200) {
            throw new IllegalStateException("Refresh 실패: " + rotated.statusCode());
        }
    }

    /** 관리 포트 지표. Access가 만료돼 401이면 Refresh 한 번 뒤 다시 읽는다. 그 밖의 실패는 측정 실패다(RF-D017 (1)). */
    private synchronized Map<String, Double> metric(String name) throws Exception {
        if (capturing.get()) {
            throw new IllegalStateException("계획 수집 중에는 인증이 필요한 관리 지표를 읽지 않는다");
        }
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = PerfBaselineMain.sendWithin(http, HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + server.managementPort() + "/actuator/metrics/" + name))
                    .header("Cookie", AuthCookieNames.ACCESS_TOKEN + "=" + session.get(AuthCookieNames.ACCESS_TOKEN))
                    .build(), REQUEST_TIMEOUT);
            if (response.statusCode() == 401 && attempt == 0) {
                refresh();
                continue;
            }
            return PerfBaselineMain.measurements(name, response.statusCode(), response.body());
        }
    }

    private HttpResponse<String> send(Map<String, String> cookies, String method, String path, String json)
            throws Exception {
        PlanCapture.requireRequestAllowed(capturing.get(), method, path);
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
        HttpResponse<String> response = PerfBaselineMain.sendWithin(http, request.build(), APP_TIMEOUT);
        for (String setCookie : response.headers().allValues("Set-Cookie")) {
            String pair = setCookie.split(";", 2)[0];
            int equals = pair.indexOf('=');
            String value = pair.substring(equals + 1);
            if (value.isEmpty() || setCookie.contains("Max-Age=0")) {
                cookies.remove(pair.substring(0, equals));
            } else {
                cookies.put(pair.substring(0, equals), value);
            }
        }
        return response;
    }

    // ---- 결과 ----

    private static Map<String, String> parse(String reply) {
        Map<String, String> values = new HashMap<>();
        for (String pair : reply.split(" ")) {
            int equals = pair.indexOf('=');
            if (equals > 0) {
                values.put(pair.substring(0, equals), pair.substring(equals + 1));
            }
        }
        return values;
    }

    /** 집계용 한 줄: 묶음·분포·시나리오·실행·소스 요약·변형·경우·지표·값. */
    private void row(String variant, String name, String metric, double value) {
        rows.add(String.join("\t", options.suite(), options.dist(), options.scenario(), String.valueOf(options.run()),
                sourceDigest, variant, name, metric, String.valueOf(value)));
    }

    private static String f(double value) {
        return "%.2f".formatted(value);
    }

    private void line(String text) {
        report.append(text).append(System.lineSeparator());
    }
}
