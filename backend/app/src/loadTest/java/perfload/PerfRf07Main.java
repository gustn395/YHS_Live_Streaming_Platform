package perfload;

import chatload.LoadEnvironment;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import com.yhs.livestreaming.global.security.jwt.JwtAccessTokenService;
import com.yhs.livestreaming.streaming.app.PublishProperties;
import com.github.dockerjava.api.model.ExposedPort;
import com.github.dockerjava.api.model.PortBinding;
import com.github.dockerjava.api.model.Ports;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.testcontainers.containers.GenericContainer;

/**
 * RF-07 BE 측정(RF-D026 (4)~(6)). RF-04 측정 도구의 서버 실행({@link PerfServer})·측정 환경({@link LoadEnvironment})·계획 로그
 * ({@link PlanLog})·요약({@link PerfStats})·소스 식별을 다시 쓴다.
 *
 * <ul>
 *   <li>{@code --suite=stop}(RF-F48): MediaMTX 대역({@link MediaMtxDouble})으로 재연결 횟수·사례별 종료 API 응답 시간과 kick 호출 수,
 *       kick 동안의 DB 연결·트랜잭션·잠금 점유를 잰다. 대역 수치는 실제 MediaMTX 수치가 아니다.
 *   <li>{@code --suite=session}(RF-F49): 송출 세션 Repository 조회·Hook 응답 시간과 실행 계획, 인덱스 후보별 쓰기 비용을 잰다. 후보
 *       인덱스는 실행 안에서 만들고 지운다(마이그레이션 없음).
 * </ul>
 *
 * 보고서·집계 파일에는 인증 정보·토큰·서버 비밀을 남기지 않는다. 쓰기 전에 {@link #requireNoSecrets}로 확인한다.
 */
public final class PerfRf07Main {

    private static final String MAILPIT_IMAGE = "axllent/mailpit:v1.21.0";
    private static final String PASSWORD = "perf-rf07-password-01";
    private static final String OWNER = "rf07_owner";
    private static final Duration APP_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    /** 운영 Control API 읽기 제한 시간(MediaMtxProperties 기본값). 측정 서버도 이 값을 그대로 쓴다. */
    static final Duration READ_TIMEOUT = Duration.ofSeconds(2);
    /** 시간 초과 사례에서 대역이 응답을 잡고 있는 시간. 읽기 제한 시간보다 길다. */
    static final Duration HOLD = Duration.ofSeconds(3);
    /** 예상 소요 시간 계산에 쓰는 kick 밖 종료 요청 비용(예비 실행으로 다시 확인한다). */
    static final Duration BASE_COST = Duration.ofMillis(30);
    /** FE 종료 요청 제한 시간(frontend requestOptions DEFAULT_TIMEOUT_MS). 지연 사례 평가 기준이다. */
    static final Duration FE_TIMEOUT = Duration.ofSeconds(10);
    private static final int BASELINE_SAMPLES = 20;
    private static final int SAMPLES_PER_DELAY = 3;
    private static final SecureRandom RANDOM = new SecureRandom();

    /** 대상 하나의 kick 응답 유형. 같은 대상의 재시도 순번마다 대역 응답을 정한다. */
    enum Kick {
        OK, DELAY, FAIL, RETRY, TIMEOUT;

        /** 이 대상에서 Client가 부르는 횟수(RETRYABLE이면 한 번 더, ST-D038). */
        int calls() {
            return this == RETRY || this == TIMEOUT ? 2 : 1;
        }

        boolean stops() {
            return this != FAIL && this != TIMEOUT;
        }

        MediaMtxDouble.Reply reply(int attempt) {
            return switch (this) {
                case OK -> MediaMtxDouble.Reply.OK;
                case DELAY -> MediaMtxDouble.Reply.DELAY;
                case FAIL -> MediaMtxDouble.Reply.BAD_REQUEST;
                case RETRY -> attempt == 1 ? MediaMtxDouble.Reply.UNAVAILABLE : MediaMtxDouble.Reply.OK;
                case TIMEOUT -> MediaMtxDouble.Reply.TIMEOUT;
            };
        }

        Duration time(Duration delay, Duration readTimeout) {
            return switch (this) {
                case DELAY -> delay;
                case TIMEOUT -> readTimeout.multipliedBy(2);
                default -> Duration.ZERO;
            };
        }
    }

    /**
     * Access Token 갱신 창(CodeRabbit 리뷰 대응). 로그인은 회차마다 한 번이라 측정이 길어지면 Access(15분)가 끝날 수 있다. 측정
     * 구간(종료 사례·점유·정합성)을 시작하기 전, 즉 측정 타이머 밖에서 남은 유효 시간이 그 구간의 예상 소요와 여유보다 짧으면 기존
     * Refresh로 한 번 갱신한다. 갱신이 실패하면 다시 시도하지 않고 측정 실패로 끝낸다. 한 구간이 유효 시간 안에 끝날 수 없으면
     * 시작하기 전에 실패시킨다. 운영 인증 정책·유효 시간은 바꾸지 않는다.
     */
    static final class AccessWindow {
        /** 예상 소요 밖의 여유(사례 준비·DB 확인 등). */
        static final Duration MARGIN = Duration.ofSeconds(60);

        interface Refresher {
            void refresh() throws Exception;
        }

        private final Supplier<Instant> clock;
        private final Duration ttl;
        private final Duration margin;
        private final Refresher refresher;
        private volatile Instant issuedAt;

        AccessWindow(Supplier<Instant> clock, Duration ttl, Duration margin, Refresher refresher) {
            this.clock = clock;
            this.ttl = ttl;
            this.margin = margin;
            this.refresher = refresher;
        }

        /** 로그인으로 새 Access를 받기 직전 시각을 남긴다(발급 시각보다 늦게 적지 않아 남은 시간을 길게 보지 않는다). */
        void issued() {
            issuedAt = clock.get();
        }

        /** 다음 측정 구간이 끝날 때까지 Access가 남도록 필요하면 구간 전에 갱신한다. */
        void ensureFor(Duration next) throws Exception {
            if (next.plus(margin).compareTo(ttl) >= 0) {
                throw new IllegalStateException("측정 구간 예상 소요 " + next.toSeconds() + "초가 Access 유효 시간 "
                        + ttl.toMinutes() + "분 안에 끝나지 않는다");
            }
            if (issuedAt == null || issuedAt.plus(ttl).isBefore(clock.get().plus(next).plus(margin))) {
                refreshNow();
            }
        }

        /** 기존 Refresh로 바로 갱신한다(Access가 만료돼 401을 받은 지표 조회도 쓴다). */
        void refreshNow() throws Exception {
            // 요청 전 시각을 쓴다. 지표 조회 스레드와 갱신 순서가 엇갈려도 기록은 실제 발급보다 늦지 않다(보수적).
            Instant requested = clock.get();
            refresher.refresh();
            issuedAt = requested;
        }
    }

    /**
     * 종료 사례. {@code kicks}는 종료가 끊는 순서(유효 세션 먼저, 그다음 최근에 만든 순서)의 대상별 응답이다. 재연결 횟수 R이면 끝난
     * 세션 R개와 유효 세션 1개로 kick 대상은 R+1개다.
     */
    record StopCase(String name, int reconnects, List<Kick> kicks, int warmup, int measure) {

        static StopCase uniform(String name, int reconnects, Kick kick, int warmup, int measure) {
            return new StopCase(name, reconnects, java.util.Collections.nCopies(reconnects + 1, kick), warmup, measure);
        }

        static StopCase firstDiffers(String name, int reconnects, Kick first, Kick rest, int warmup, int measure) {
            List<Kick> kicks = new ArrayList<>(java.util.Collections.nCopies(reconnects + 1, rest));
            kicks.set(0, first);
            return new StopCase(name, reconnects, List.copyOf(kicks), warmup, measure);
        }

        static StopCase lastDiffers(String name, int reconnects, Kick rest, Kick last, int warmup, int measure) {
            List<Kick> kicks = new ArrayList<>(java.util.Collections.nCopies(reconnects + 1, rest));
            kicks.set(reconnects, last);
            return new StopCase(name, reconnects, List.copyOf(kicks), warmup, measure);
        }

        int targets() {
            return reconnects + 1;
        }

        /** 실제로 부르는 대상들: 처음 실패한 대상까지(종료는 끊기를 확인하지 못하면 멈춘다). */
        private List<Kick> executed() {
            List<Kick> done = new ArrayList<>();
            for (Kick kick : kicks) {
                done.add(kick);
                if (!kick.stops()) {
                    break;
                }
            }
            return done;
        }

        int expectedCalls() {
            return executed().stream().mapToInt(Kick::calls).sum();
        }

        boolean expectedMediaStopped() {
            return kicks.stream().allMatch(Kick::stops);
        }

        /** 끝나지 않고 남는 STOPPING 세션 수(방송당). 유효 세션은 첫 대상이라 첫 kick이 실패할 때만 남는다. */
        int expectedStoppingLeft() {
            return kicks.get(0).stops() ? 0 : 1;
        }

        MediaMtxDouble.Reply reply(int target, int attempt) {
            return kicks.get(target).reply(attempt);
        }

        /**
         * 같은 방송에 종료를 다시 요청할 때의 대역 응답. 앞선 요청에서 끊긴 대상은 실제 MediaMTX처럼 세션 없음(404)이고, 처음 실패한
         * 대상부터는 회복해 끊긴다고 둔다(재요청의 멱등 처리 확인용 가정).
         */
        MediaMtxDouble.Reply retryReply(int target) {
            int failed = executed().size() - 1;
            boolean stoppedBefore = expectedMediaStopped() || target < failed;
            return stoppedBefore ? MediaMtxDouble.Reply.NOT_FOUND : MediaMtxDouble.Reply.OK;
        }

        Duration kickTime(Duration delay, Duration readTimeout) {
            return executed().stream().map(kick -> kick.time(delay, readTimeout)).reduce(Duration.ZERO, Duration::plus);
        }

        /** (예열 + 측정) × (kick 밖 비용 + 누적 kick 시간). */
        Duration estimate(Duration base, Duration delay, Duration readTimeout) {
            return base.plus(kickTime(delay, readTimeout)).multipliedBy(warmup + measure);
        }
    }

    /**
     * RF-F48 사례(④ 계획·조건 2). 정상은 재연결 횟수별, 지연·실패·시간 초과는 대표 사례만 둔다. 표본은 ④ 계획대로 셀마다 예열 5 + 측정
     * 20, 시간 초과가 들어간 사례만 예열 1 + 측정 5다(실행 5회 반복). 앞선 대상들이 지연 성공한 뒤 마지막 대상에서 시간 초과·재시도가
     * 나는 사례를 둔다(사용자 보완 조건, 2026-12-22).
     */
    static final List<StopCase> STOP_CASES = List.of(
            StopCase.uniform("normal-r0", 0, Kick.OK, 5, 20),
            StopCase.uniform("normal-r1", 1, Kick.OK, 5, 20),
            StopCase.uniform("normal-r3", 3, Kick.OK, 5, 20),
            StopCase.uniform("normal-r5", 5, Kick.OK, 5, 20),
            StopCase.uniform("retry-r1", 1, Kick.RETRY, 5, 20),
            StopCase.uniform("delay-r0", 0, Kick.DELAY, 5, 20),
            StopCase.uniform("delay-r3", 3, Kick.DELAY, 5, 20),
            StopCase.uniform("delay-r5", 5, Kick.DELAY, 5, 20),
            StopCase.firstDiffers("fail-first-r3", 3, Kick.FAIL, Kick.OK, 5, 20),
            StopCase.lastDiffers("fail-last-r3", 3, Kick.OK, Kick.FAIL, 5, 20),
            StopCase.uniform("timeout-first-r0", 0, Kick.TIMEOUT, 1, 5),
            StopCase.lastDiffers("timeout-last-r3", 3, Kick.OK, Kick.TIMEOUT, 1, 5),
            StopCase.lastDiffers("delay-timeout-last-r3", 3, Kick.DELAY, Kick.TIMEOUT, 1, 5),
            StopCase.lastDiffers("delay-timeout-last-r5", 5, Kick.DELAY, Kick.TIMEOUT, 1, 5),
            StopCase.lastDiffers("delay-retry-last-r5", 5, Kick.DELAY, Kick.RETRY, 5, 20));

    /** FE 제한 시간 정합성 점검 사례: 10초 안(대조), 10초 근처, 10초 초과. */
    static final List<String> CONSISTENCY_CASES = List.of("timeout-last-r3", "delay-timeout-last-r3",
            "delay-timeout-last-r5");

    /** 점유 확인 사례: 지연 kick 동안 표본을 뜬다. 표본 조회가 응답 시간에 섞이므로 시간 지표로 쓰지 않는다. */
    static final StopCase OCCUPANCY_CASE = StopCase.uniform("occupancy-delay-r1", 1, Kick.DELAY, 0, 10);

    /** kick 동안 앱 DB 연결 표본: 트랜잭션 안인 연결 수, 그 연결들이 잡은 잠금 수, Hikari 사용 중 연결 수. */
    record OccupancySample(int inTransaction, int locks, int hikariActive) {
    }

    record Occupancy(int samples, int maxInTransaction, int maxLocks, int maxHikariActive) {

        /** 표본이 없으면 미점유로 적지 않고 측정 실패다(④ 조건 2: 순간 스냅샷만으로 단정하지 않음). */
        static Occupancy summarize(List<OccupancySample> samples) {
            if (samples.isEmpty()) {
                throw new IllegalStateException("점유 표본이 없다. 미점유로 기록하지 않는다");
            }
            return new Occupancy(samples.size(), samples.stream().mapToInt(OccupancySample::inTransaction).max().orElseThrow(),
                    samples.stream().mapToInt(OccupancySample::locks).max().orElseThrow(),
                    samples.stream().mapToInt(OccupancySample::hikariActive).max().orElseThrow());
        }
    }

    /**
     * 보고서·집계에 비밀 값이 있으면 쓰지 않고 실패한다. 8자보다 짧은 값(예: Testcontainers 기본 비밀번호)은 일반 낱말과 구분되지 않아
     * 검사하지 않는다. 예외 메시지에 값을 넣지 않는다.
     */
    static void requireNoSecrets(String text, Collection<String> secrets) {
        for (String secret : secrets) {
            if (secret != null && secret.length() >= 8 && text.contains(secret)) {
                throw new IllegalStateException("보고서에 비밀 값이 들어 있어 쓰지 않는다");
            }
        }
    }

    private final Options options;
    private final String started = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
    private final StringBuilder report = new StringBuilder();
    private final List<String> rows = new ArrayList<>();
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final List<String> secrets = new ArrayList<>(List.of(PASSWORD));
    private LoadEnvironment environment;
    private PerfServer server;
    private MediaMtxDouble media;
    private String mailpitApi;
    private final Object metricLock = new Object();
    /** 쿠키. 표본 스레드가 Access 쿠키를 읽으므로 동시 접근에 안전한 Map을 쓴다. */
    private Map<String, String> session = new ConcurrentHashMap<>();
    private final AccessWindow access = new AccessWindow(Instant::now, JwtAccessTokenService.ACCESS_TOKEN_TTL,
            AccessWindow.MARGIN, this::refreshAccess);
    private String sourceDigest = "";
    private String authSecret;
    private long ownerId;
    private long observedCalls;
    private long observedRequests;

    private PerfRf07Main(Options options) {
        this.options = options;
    }

    public static void main(String[] args) throws Exception {
        new PerfRf07Main(Options.parse(args)).run();
    }

    /** 실행 인자. 모르는 인자는 거부한다. */
    record Options(String suite, String dist, int run, boolean quick, String heap, Duration delay, String pair,
                   boolean adopted) {

        static Options parse(String[] args) {
            Map<String, String> values = new LinkedHashMap<>(Map.of("suite", "", "dist", "D1", "run", "1", "heap", "1g",
                    "delay-ms", "1500", "pair", ""));
            boolean quick = false;
            boolean adopted = false;
            for (String arg : args) {
                if (arg.equals("--quick")) {
                    quick = true;
                } else if (arg.equals("--adopted")) {
                    adopted = true;
                } else if (arg.startsWith("--") && arg.contains("=") && values.containsKey(arg.substring(2,
                        arg.indexOf('=')))) {
                    values.put(arg.substring(2, arg.indexOf('=')), arg.substring(arg.indexOf('=') + 1));
                } else {
                    throw new IllegalArgumentException("알 수 없는 인자: " + arg);
                }
            }
            if (!List.of("stop", "session").contains(values.get("suite"))) {
                throw new IllegalArgumentException("--suite=stop|session이 필요하다");
            }
            SessionDistribution.of(values.get("dist"));
            Duration delay = Duration.ofMillis(Long.parseLong(values.get("delay-ms")));
            if (delay.compareTo(READ_TIMEOUT) >= 0) {
                throw new IllegalArgumentException("지연은 읽기 제한 시간(" + READ_TIMEOUT.toMillis() + "ms)보다 짧아야 한다");
            }
            String pair = values.get("pair");
            if (!pair.isEmpty() && !INDEX_CANDIDATES.containsKey(pair)) {
                throw new IllegalArgumentException("--pair는 인덱스 후보여야 한다: " + INDEX_CANDIDATES.keySet());
            }
            if (adopted && (!values.get("suite").equals("session") || !pair.isEmpty())) {
                throw new IllegalArgumentException("--adopted는 session 묶음에서 --pair 없이만 쓴다");
            }
            return new Options(values.get("suite"), values.get("dist"), Integer.parseInt(values.get("run")), quick,
                    values.get("heap"), delay, pair, adopted);
        }
    }

    private void run() throws Exception {
        Path out = Path.of("build", "perf");
        try (LoadEnvironment env = new LoadEnvironment(true);
                GenericContainer<?> mailpit = new GenericContainer<>(MAILPIT_IMAGE).withExposedPorts(1025, 8025)
                        .withCreateContainerCmdModifier(command -> command.getHostConfig().withPortBindings(
                                new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(1025)),
                                new PortBinding(Ports.Binding.bindIp("127.0.0.1"), ExposedPort.tcp(8025))));
                MediaMtxDouble double0 = new MediaMtxDouble(MediaMtxDouble.PORT, options.delay(), HOLD)) {
            environment = env;
            media = double0;
            Map<String, String> variables = new LinkedHashMap<>(env.serverVariables());
            variables.forEach((key, value) -> {
                if (!key.endsWith("_KEY_ID") && (key.contains("SECRET") || key.endsWith("_KEY")
                        || key.contains("PASSWORD"))) {
                    secrets.add(value);
                }
            });
            authSecret = variables.get("STREAMING_MEDIAMTX_AUTH_SECRET");
            mailpit.start();
            mailpitApi = "http://127.0.0.1:" + mailpit.getMappedPort(8025);
            variables.put("SPRING_MAIL_HOST", "127.0.0.1");
            variables.put("SPRING_MAIL_PORT", String.valueOf(mailpit.getMappedPort(1025)));
            String tag = options.suite() + (options.suite().equals("session") ? "-" + options.dist() : "")
                    + (options.adopted() ? "-adopted" : "") + "-run"
                    + options.run();
            try (PerfServer started0 = new PerfServer(variables, options.heap(),
                    out.resolve("rf07-server-" + tag + "-" + started + ".log"), PerfServerMain.RF07_SCENARIO)) {
                server = started0;
                header();
                if (options.suite().equals("stop")) {
                    stopSuite();
                } else {
                    sessionSuite();
                }
            }
            session.values().forEach(secrets::add); // 쿠키(Access·Refresh 토큰, CSRF)
            String text = report.toString();
            String table = String.join(System.lineSeparator(), rows) + System.lineSeparator();
            requireNoSecrets(text, secrets);
            requireNoSecrets(table, secrets);
            Files.createDirectories(out);
            Path md = out.resolve("rf07-" + tag + "-" + started + ".md");
            Files.writeString(md, text);
            Files.writeString(out.resolve("rf07-" + tag + "-" + started + ".tsv"), table);
            System.out.println(text);
            System.out.println("보고서: " + md.toAbsolutePath());
        }
    }

    // ---- 측정 소스 식별(RF-D022 (9)·RF-D026 (6)) ----

    private void header() throws Exception {
        String top = PerfRf04Main.git(null, "rev-parse", "--show-toplevel");
        String head = PerfRf04Main.git(top, "rev-parse", "HEAD");
        List<String> changed = PerfRf04Main.changedPaths(PerfRf04Main.git(top, "status", "--porcelain",
                "--untracked-files=all", "--", "backend"));
        List<String> tools;
        try (Stream<Path> files = Files.list(Path.of(top, "backend/app/src/loadTest/java/perfload"))) {
            tools = new ArrayList<>(files.map(path -> "backend/app/src/loadTest/java/perfload/" + path.getFileName())
                    .sorted().toList());
        }
        tools.add("backend/app/src/loadTest/java/chatload/LoadEnvironment.java");
        Map<String, String> hashes = new TreeMap<>();
        for (String path : changed) {
            hashes.put(path, Files.exists(Path.of(top, path)) ? PerfRf04Main.git(top, "hash-object", "--", path) : "(삭제)");
        }
        Map<String, String> toolHashes = new TreeMap<>();
        for (String path : tools) {
            toolHashes.put(path, PerfRf04Main.git(top, "hash-object", "--", path));
        }
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        digest.update(head.getBytes(StandardCharsets.UTF_8));
        hashes.forEach((path, hash) -> digest.update((path + "=" + hash + "\n").getBytes(StandardCharsets.UTF_8)));
        sourceDigest = HexFormat.of().formatHex(digest.digest()).substring(0, 16);

        line("# RF-07 측정: " + options.suite() + (options.suite().equals("session") ? " " + options.dist() : "")
                + " (run " + options.run() + (options.quick() ? ", 예비 실행" : "") + ")");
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
        line("| 서버 시나리오 | " + PerfServerMain.RF07_SCENARIO + " → " + String.join(" ",
                PerfServerMain.scenarioOptions(PerfServerMain.RF07_SCENARIO)) + " |");
        line("| MediaMTX | 측정 도구 안 대역(" + MediaMtxDouble.BASE_URL + "), 지연 " + options.delay().toMillis()
                + "ms, 시간 초과 사례 응답 보류 " + HOLD.toMillis() + "ms, 서버 읽기 제한 " + READ_TIMEOUT.toMillis()
                + "ms·연결 제한 1000ms(운영 기본값). **대역 수치는 실제 MediaMTX 수치가 아니다** |");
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

    // ---- RF-F48 종료 ----

    private record Seeded(long broadcastId, List<String> targets) {
    }

    private void stopSuite() throws Exception {
        seedOwner();
        login();
        List<StopCase> cases = options.quick()
                ? STOP_CASES.stream().map(c -> new StopCase(c.name(), c.reconnects(), c.kicks(), Math.min(c.warmup(), 1),
                        Math.min(c.measure(), 3))).toList()
                : STOP_CASES;
        List<StopCase> order = new ArrayList<>(cases);
        if (options.run() % 2 == 0) {
            java.util.Collections.reverse(order);
        }
        Duration total = cases.stream().map(c -> c.estimate(BASE_COST, options.delay(), READ_TIMEOUT))
                .reduce(Duration.ZERO, Duration::plus);
        line("## 종료 응답 시간 (RF-F48)");
        line("");
        line("사례 순서: " + order.stream().map(StopCase::name).toList() + " (짝수 회차는 거꾸로). 예상 소요(예열·누적 kick 포함, "
                + "kick 밖 비용 " + BASE_COST.toMillis() + "ms 가정): " + total.toSeconds() + "초");
        line("");
        line("| 사례 | 재연결 | kick 대상 | 예상 호출/요청 | 관측 호출/요청 | mediaStopped | 표본 | p50 ms | p95 ms | 최소 | 최대 |"
                + " 남은 STOPPING | 예상 소요 s |");
        line("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |");
        Map<String, List<Double>> timeouts = new LinkedHashMap<>();
        for (StopCase stopCase : order) {
            access.ensureFor(stopCase.estimate(BASE_COST, options.delay(), READ_TIMEOUT));
            List<Double> latencies = runStopCase(stopCase);
            PerfStats.Summary summary = PerfStats.summarize(latencies);
            double p95 = percentile(latencies, 0.95);
            line("| " + stopCase.name() + " | " + stopCase.reconnects() + " | " + stopCase.targets() + " | "
                    + stopCase.expectedCalls() + " | " + f(observedCalls / (double) observedRequests) + " | "
                    + stopCase.expectedMediaStopped()
                    + " | " + latencies.size() + " | " + f(summary.median()) + " | " + f(p95) + " | " + f(summary.min())
                    + " | " + f(summary.max()) + " | " + stopCase.expectedStoppingLeft() + " | "
                    + stopCase.estimate(BASE_COST, options.delay(), READ_TIMEOUT).toSeconds() + " |");
            row(stopCase.name(), "p50", summary.median());
            row(stopCase.name(), "p95", p95);
            row(stopCase.name(), "max", summary.max());
            row(stopCase.name(), "calls", stopCase.expectedCalls());
            if (stopCase.name().startsWith("timeout")) {
                timeouts.put(stopCase.name(), latencies);
            }
        }
        line("");
        line("관측 호출/요청은 대역이 받은 kick 수 ÷ 종료 요청 수(예열 포함)이고, 요청마다 예상 호출 수와 같은지 확인한다(다르면 실행 실패). 남은 STOPPING은 사례 뒤 DB에서"
                + " 확인한 방송당 값이다. 모든 방송은 ENDED로 확인했다.");
        line("");
        line("### 시간 초과 사례의 개별 시간 (소표본: 사례마다 " + timeouts.values().stream().findFirst().map(List::size)
                .orElse(0) + "건, 분위수를 일반화하지 않는다)");
        line("");
        timeouts.forEach((name, values) -> line("- " + name + ": " + values.stream().map(PerfRf07Main::f).toList()
                + " ms, 최댓값 " + f(values.stream().mapToDouble(Double::doubleValue).max().orElseThrow()) + " ms"));
        line("");
        occupancySuite();
        consistencySuite();
    }

    /** 사례 하나: 방송을 새로 만들고(같은 출발 조건) 예열 뒤 측정한다. 요청마다 호출 수·응답을 확인한다. */
    private List<Double> runStopCase(StopCase stopCase) throws Exception {
        observedCalls = 0;
        observedRequests = 0;
        List<Seeded> seeded = seedStopBroadcasts(stopCase);
        Map<String, Integer> targetIndex = new HashMap<>();
        for (Seeded broadcast : seeded) {
            for (int i = 0; i < broadcast.targets().size(); i++) {
                targetIndex.put(broadcast.targets().get(i), i);
            }
        }
        media.reply((id, attempt) -> {
            Integer index = targetIndex.get(id);
            return index == null ? MediaMtxDouble.Reply.BAD_REQUEST : stopCase.reply(index, attempt);
        });
        media.clearCalls();
        List<Double> latencies = new ArrayList<>();
        for (int i = 0; i < seeded.size(); i++) {
            Seeded broadcast = seeded.get(i);
            int before = media.calls().size();
            long start = System.nanoTime();
            HttpResponse<String> response = send(session, "POST", "/api/v1/broadcasts/" + broadcast.broadcastId()
                    + "/stop", null);
            double elapsed = (System.nanoTime() - start) / 1_000_000.0;
            if (response.statusCode() != 200 || !response.body().contains("\"mediaStopped\":"
                    + stopCase.expectedMediaStopped())) {
                throw new IllegalStateException(stopCase.name() + " 종료 응답이 예상과 다르다: " + response.statusCode());
            }
            Set<String> ids = Set.copyOf(broadcast.targets());
            long calls = media.calls().subList(before, media.calls().size()).stream()
                    .filter(call -> ids.contains(call.connectionId())).count();
            if (calls != stopCase.expectedCalls() || media.calls().size() - before != calls) {
                throw new IllegalStateException(stopCase.name() + " kick 호출 수가 예상과 다르다: " + calls + " / "
                        + stopCase.expectedCalls());
            }
            if (media.calls().subList(before, media.calls().size()).stream().anyMatch(call -> !call.authorized())) {
                throw new IllegalStateException("대역이 인증 헤더 없는 요청을 받았다");
            }
            observedCalls += calls;
            observedRequests++;
            if (i >= stopCase.warmup()) {
                latencies.add(elapsed);
            }
        }
        requireStopState(stopCase, seeded);
        return latencies;
    }

    private void requireStopState(StopCase stopCase, List<Seeded> seeded) throws SQLException {
        Long[] ids = seeded.stream().map(Seeded::broadcastId).toArray(Long[]::new);
        try (Connection db = environment.connect();
                PreparedStatement ended = db.prepareStatement(
                        "SELECT count(*) FROM broadcasts WHERE id = ANY(?) AND status = 'ENDED'");
                PreparedStatement valid = db.prepareStatement("SELECT count(*) FILTER (WHERE status = 'STOPPING'), "
                        + "count(*) FILTER (WHERE status IN ('PREPARING', 'CONNECTING', 'ACTIVE')) FROM stream_sessions "
                        + "WHERE broadcast_id = ANY(?)")) {
            ended.setArray(1, db.createArrayOf("bigint", ids));
            valid.setArray(1, db.createArrayOf("bigint", ids));
            try (ResultSet row = ended.executeQuery()) {
                row.next();
                if (row.getLong(1) != ids.length) {
                    throw new IllegalStateException(stopCase.name() + " ENDED가 아닌 방송이 있다");
                }
            }
            try (ResultSet row = valid.executeQuery()) {
                row.next();
                if (row.getLong(1) != (long) stopCase.expectedStoppingLeft() * ids.length || row.getLong(2) != 0) {
                    throw new IllegalStateException(stopCase.name() + " 남은 세션 상태가 예상과 다르다: STOPPING "
                            + row.getLong(1) + ", 그 밖의 유효 " + row.getLong(2));
                }
            }
        }
    }

    /**
     * 방송마다 유효(ACTIVE) 세션 1개와 끝난(CLOSED) 세션 R개를 만든다. 끝난 세션은 유효 세션보다 먼저 만든 것으로 둔다. 반환하는 대상
     * 순서는 종료가 끊는 순서(유효 먼저, 그다음 최근 순서)다. 자격증명 해시는 측정용 난수다.
     */
    private List<Seeded> seedStopBroadcasts(StopCase stopCase) throws SQLException {
        List<Seeded> seeded = new ArrayList<>();
        try (Connection db = environment.connect();
                PreparedStatement broadcast = db.prepareStatement("INSERT INTO broadcasts (owner_id, title, description, "
                        + "stream_path_id, status, active_stream_session_id, started_at, version, created_at, updated_at) "
                        + "VALUES (?, ?, '', md5(random()::text || clock_timestamp()), 'LIVE', ?, now() - interval '1 hour', 0, "
                        + "now() - interval '2 hours', now()) RETURNING id");
                PreparedStatement sessionRow = db.prepareStatement("INSERT INTO stream_sessions (id, broadcast_id, "
                        + "publisher_id, status, connection_id, credential_hash, credential_expires_at, started_at, ended_at, "
                        + "version, created_at, updated_at) VALUES (?, ?, ?, ?, ?, ?, now() - interval '50 minutes', "
                        + "now() - ?::interval, ?, 0, now() - ?::interval, now())");
                PreparedStatement used = db.prepareStatement("INSERT INTO broadcast_stream_sessions (broadcast_id, "
                        + "stream_session_id, used_at) VALUES (?, ?, now() - ?::interval)")) {
            db.setAutoCommit(false);
            for (int n = 0; n < stopCase.warmup() + stopCase.measure(); n++) {
                UUID active = UUID.randomUUID();
                broadcast.setLong(1, ownerId);
                broadcast.setString(2, "rf07 " + stopCase.name() + " " + n);
                broadcast.setObject(3, active);
                long id;
                try (ResultSet row = broadcast.executeQuery()) {
                    row.next();
                    id = row.getLong(1);
                }
                List<String> targets = new ArrayList<>();
                String activeConnection = UUID.randomUUID().toString();
                insertSession(sessionRow, active, id, "ACTIVE", activeConnection, "10 minutes", null, "10 minutes");
                targets.add(activeConnection);
                used(used, id, active, "10 minutes");
                for (int k = stopCase.reconnects(); k >= 1; k--) { // 최근(k 큼) 먼저 = 종료가 끊는 순서
                    UUID closed = UUID.randomUUID();
                    String connection = UUID.randomUUID().toString();
                    String at = (60 - k * 5) + " minutes";
                    insertSession(sessionRow, closed, id, "CLOSED", connection, at, at, at);
                    used(used, id, closed, at);
                    targets.add(connection);
                }
                seeded.add(new Seeded(id, List.copyOf(targets)));
            }
            db.commit();
        }
        return seeded;
    }

    private void insertSession(PreparedStatement sql, UUID id, long broadcastId, String status, String connection,
                               String startedAgo, String endedAgo, String createdAgo) throws SQLException {
        sql.setObject(1, id);
        sql.setLong(2, broadcastId);
        sql.setLong(3, ownerId);
        sql.setString(4, status);
        sql.setString(5, connection);
        sql.setString(6, randomHash());
        sql.setString(7, startedAgo);
        sql.setObject(8, endedAgo == null ? null : java.sql.Timestamp.from(java.time.Instant.now().minus(
                Duration.ofMinutes(Long.parseLong(endedAgo.split(" ")[0])).minusSeconds(1))));
        sql.setString(9, createdAgo);
        sql.executeUpdate();
    }

    private static void used(PreparedStatement sql, long broadcastId, UUID sessionId, String ago) throws SQLException {
        sql.setLong(1, broadcastId);
        sql.setObject(2, sessionId);
        sql.setString(3, ago);
        sql.executeUpdate();
    }

    private static String randomHash() {
        byte[] value = new byte[32];
        RANDOM.nextBytes(value);
        return HexFormat.of().formatHex(value);
    }

    /**
     * 지연 kick 동안 DB 쪽(pg_stat_activity·pg_locks, 측정 도구 연결은 pid로 뺌)과 앱 쪽(Hikari 사용 중 연결) 표본을 뜬다. 먼저 요청이
     * 없을 때의 표본(백그라운드 기준)을 뜬다. 주기 작업은 서버 시나리오에서 모두 꺼져 있다.
     */
    private void occupancySuite() throws Exception {
        try (Connection probe = environment.connect()) {
            probe.setAutoCommit(true);
            try (Statement sql = probe.createStatement()) {
                sql.execute("SET application_name = 'rf07-probe'");
            }
            requireProbeDetects(probe);
            List<OccupancySample> idle = new ArrayList<>();
            for (int i = 0; i < BASELINE_SAMPLES; i++) {
                idle.add(sample(probe));
                Thread.sleep(50);
            }
            List<OccupancySample> during = java.util.Collections.synchronizedList(new ArrayList<>());
            List<Exception> failures = java.util.Collections.synchronizedList(new ArrayList<>());
            media.sampleDuringDelay(SAMPLES_PER_DELAY, () -> {
                try {
                    during.add(sample(probe));
                } catch (Exception ex) {
                    failures.add(ex);
                }
            });
            access.ensureFor(OCCUPANCY_CASE.estimate(BASE_COST, options.delay(), READ_TIMEOUT));
            try {
                runStopCase(OCCUPANCY_CASE);
            } finally {
                media.sampleDuringDelay(0, () -> { });
            }
            if (!failures.isEmpty()) {
                throw new IllegalStateException("점유 표본을 읽지 못했다", failures.get(0));
            }
            Occupancy base = Occupancy.summarize(idle);
            Occupancy kick = Occupancy.summarize(during);
            line("### kick 동안 DB 점유 (" + OCCUPANCY_CASE.name() + ", 방송 " + OCCUPANCY_CASE.measure() + "건 × 대상 "
                    + OCCUPANCY_CASE.targets() + " × 지연마다 " + SAMPLES_PER_DELAY + "회)");
            line("");
            line("| 구간 | 표본 | 트랜잭션 안 앱 연결 최대 | 앱 연결이 잡은 잠금 최대 | Hikari 사용 중 최대 |");
            line("| --- | --- | --- | --- | --- |");
            line("| 요청 없음(기준) | " + base.samples() + " | " + base.maxInTransaction() + " | " + base.maxLocks() + " | "
                    + base.maxHikariActive() + " |");
            line("| kick 대기 중 | " + kick.samples() + " | " + kick.maxInTransaction() + " | " + kick.maxLocks() + " | "
                    + kick.maxHikariActive() + " |");
            line("");
            line("DB 쪽 표본은 측정 도구 연결(pid)을 뺀 같은 DB의 client backend다. Hikari 값은 관리 포트 지표를 읽는 요청 자체의 영향을"
                    + " 받을 수 있어 기준 구간과 비교한다. 표본은 지연 구간을 나눈 시점들이고 그 사이의 짧은 점유는 놓칠 수 있다(코드 구조"
                    + " 확인과 함께 판단한다).");
            line("");
            row(OCCUPANCY_CASE.name(), "idle-max-in-tx", base.maxInTransaction());
            row(OCCUPANCY_CASE.name(), "kick-max-in-tx", kick.maxInTransaction());
            row(OCCUPANCY_CASE.name(), "kick-max-locks", kick.maxLocks());
            row(OCCUPANCY_CASE.name(), "kick-max-hikari-active", kick.maxHikariActive());
        }
    }

    /**
     * 양성 대조: 다른 연결에서 트랜잭션을 열고 행 잠금을 잡은 동안 표본 조회가 이를 세는지 확인한다. 세지 못하면 0 표본을 미점유
     * 근거로 쓸 수 없어 측정 실패다. 측정 도구 연결이라 kick 구간 표본 전에 닫는다.
     */
    private void requireProbeDetects(Connection probe) throws Exception {
        try (Connection holder = environment.connect()) {
            holder.setAutoCommit(false);
            try (Statement sql = holder.createStatement()) {
                sql.executeQuery("SELECT id FROM members WHERE id = " + ownerId + " FOR UPDATE").close();
                OccupancySample held = sample(probe);
                if (held.inTransaction() < 1 || held.locks() < 1) {
                    throw new IllegalStateException("표본 조회가 열린 트랜잭션·잠금을 세지 못한다: " + held);
                }
                line("양성 대조: 다른 연결의 열린 트랜잭션·행 잠금을 표본 조회가 셌다(트랜잭션 " + held.inTransaction()
                        + ", 잠금 " + held.locks() + "). 대조 연결은 기준 표본 전에 닫았다.");
                line("");
            } finally {
                holder.rollback();
            }
        }
    }

    /**
     * FE 요청 제한 시간(10초) 정합성 점검(사용자 보완 조건, 2026-12-22). 사례마다 방송 하나로 다음을 차례로 확인한다: FE처럼 10초 제한으로
     * 종료를 보낸 결과, FE가 끊은 뒤에도 서버가 kick을 이어 가는지(끊은 시점과 최종 호출 수), 서버의 방송·세션 최종 상태, FE가 실패 뒤에
     * 하는 방송 상세 재조회 결과, 같은 방송 종료 재요청(앞서 끊긴 대상은 세션 없음, 실패 대상은 회복 가정)의 응답·호출 수·상태.
     * 대사는 대역에 세션 목록 API가 없어 돌리지 않는다(대사 동작은 코드와 기존 테스트로 판단한다).
     */
    private void consistencySuite() throws Exception {
        line("### FE 요청 제한 시간(" + FE_TIMEOUT.toSeconds() + "초) 정합성 점검 (사례마다 방송 1건)");
        line("");
        line("| 사례 | 예상 kick 시간 s | FE 결과 | FE 결과 시각 ms | 끊은 시점 호출 | 끊은 뒤 시작된 호출 | 마지막 호출 시작 ms"
                + " | 최종 호출(예상) | 서버 방송 | 서버 세션 | 상태 재조회 | 재요청 응답 | 재요청 호출 | 재요청 뒤 세션 |");
        line("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |");
        for (String name : CONSISTENCY_CASES) {
            StopCase base = STOP_CASES.stream().filter(stopCase -> stopCase.name().equals(name)).findFirst().orElseThrow();
            StopCase one = new StopCase(base.name(), base.reconnects(), base.kicks(), 0, 1);
            // 끊긴 첫 요청 뒤 재조회·재요청까지 한다: 사례 예상 두 번 + FE 제한 시간을 한 구간으로 본다.
            access.ensureFor(one.estimate(BASE_COST, options.delay(), READ_TIMEOUT).multipliedBy(2).plus(FE_TIMEOUT));
            Seeded broadcast = seedStopBroadcasts(one).get(0);
            Map<String, Integer> index = new HashMap<>();
            for (int i = 0; i < broadcast.targets().size(); i++) {
                index.put(broadcast.targets().get(i), i);
            }
            media.reply((id, attempt) -> one.reply(index.get(id), attempt));
            media.clearCalls();
            String path = "/api/v1/broadcasts/" + broadcast.broadcastId();
            long start = System.nanoTime();
            String feResult;
            String cutCalls = "-";
            long cutNanos = Long.MAX_VALUE;
            try {
                HttpResponse<String> response = send(session, "POST", path + "/stop", null, FE_TIMEOUT);
                requireAuthenticated(name + " 첫 종료", response.statusCode());
                feResult = "응답 " + response.statusCode() + (response.body().contains("\"mediaStopped\":true")
                        ? " mediaStopped=true" : " mediaStopped=false");
            } catch (java.net.http.HttpTimeoutException timedOut) {
                feResult = "시간 초과(결과 불명)";
                cutNanos = System.nanoTime();
                cutCalls = String.valueOf(media.calls().size());
            }
            double feMs = (System.nanoTime() - start) / 1_000_000.0;
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (media.calls().size() < one.expectedCalls() && System.nanoTime() < deadline) {
                Thread.sleep(100);
            }
            Thread.sleep(READ_TIMEOUT.plusSeconds(1).toMillis()); // 마지막 호출의 시간 초과와 뒤처리를 기다린다
            List<MediaMtxDouble.Call> made = media.calls();
            int finalCalls = made.size();
            long cut = cutNanos;
            String afterCut = cut == Long.MAX_VALUE ? "-" : String.valueOf(made.stream()
                    .filter(call -> call.startNanos() > cut).count());
            double lastCallMs = (made.get(made.size() - 1).startNanos() - start) / 1_000_000.0;
            if (finalCalls != one.expectedCalls()) {
                throw new IllegalStateException(name + " 정합성 점검 호출 수가 예상과 다르다: " + finalCalls);
            }
            String serverBroadcast = column("SELECT status FROM broadcasts WHERE id = " + broadcast.broadcastId()).get(0);
            String serverSessions = sessionStates(broadcast.broadcastId());
            HttpResponse<String> detail = send(session, "GET", path, null);
            requireAuthenticated(name + " 상태 재조회", detail.statusCode());
            String recheck = detail.statusCode() + " " + (detail.body().contains("\"status\":\"ENDED\"") ? "ENDED" : "ENDED 아님");
            media.reply((id, attempt) -> one.retryReply(index.get(id)));
            media.clearCalls();
            HttpResponse<String> again = send(session, "POST", path + "/stop", null);
            requireAuthenticated(name + " 재요청", again.statusCode());
            String retry = again.statusCode() + (again.body().contains("\"mediaStopped\":true") ? " mediaStopped=true"
                    : " mediaStopped=false");
            line("| " + name + " | " + f(one.kickTime(options.delay(), READ_TIMEOUT).toMillis() / 1000.0) + " | " + feResult
                    + " | " + f(feMs) + " | " + cutCalls + " | " + afterCut + " | " + f(lastCallMs) + " | " + finalCalls
                    + "(" + one.expectedCalls() + ") | "
                    + serverBroadcast + " | " + serverSessions + " | " + recheck + " | " + retry + " | "
                    + media.calls().size() + " | " + sessionStates(broadcast.broadcastId()) + " |");
            row(name, "consistency-fe-ms", feMs);
            row(name, "consistency-retry-calls", media.calls().size());
        }
        line("");
        line("FE 결과는 FE 기본 요청 제한 시간과 같은 10초로 보낸 결과다. 끊은 시점 호출은 FE가 끊을 때까지 대역이 받은 kick 수(그때 진행"
                + " 중이던 호출 포함)이고, 끊은 뒤 시작된 호출이 있거나 마지막 호출 시작 + 읽기 제한 시간이 FE 결과 시각보다 늦으면 FE가 끊은"
                + " 뒤에도 서버가 kick을 이어 갔다는 뜻이다. 재요청의 대역 응답은 앞서 끊긴 대상은 세션 없음(404), 실패한 대상부터는 끊김(200)으로"
                + " 둔 가정이다.");
        line("");
    }

    private String sessionStates(long broadcastId) throws SQLException {
        return String.join(", ", column("SELECT status || ' ' || count(*) FROM stream_sessions WHERE broadcast_id = "
                + broadcastId + " GROUP BY status ORDER BY status"));
    }

    private OccupancySample sample(Connection probe) throws Exception {
        int inTransaction;
        int locks;
        synchronized (probe) {
            try (Statement sql = probe.createStatement();
                    ResultSet row = sql.executeQuery("SELECT count(*) FILTER (WHERE a.xact_start IS NOT NULL), "
                            + "(SELECT count(*) FROM pg_locks l JOIN pg_stat_activity b ON b.pid = l.pid "
                            + "WHERE b.datname = current_database() AND b.pid <> pg_backend_pid() "
                            + "AND b.backend_type = 'client backend' AND l.granted) "
                            + "FROM pg_stat_activity a WHERE a.datname = current_database() AND a.pid <> pg_backend_pid() "
                            + "AND a.backend_type = 'client backend'")) {
                row.next();
                inTransaction = row.getInt(1);
                locks = row.getInt(2);
            }
        }
        double active = PerfBaselineMain.required(metric("hikaricp.connections.active"), "hikaricp.connections.active",
                "VALUE");
        return new OccupancySample(inTransaction, locks, (int) active);
    }

    // ---- RF-F49 송출 세션 조회 ----

    /** 세션 분포. 끝난 방송의 세션 수는 편중되게 둔다(80% 1개, 15% 2개, 4% 5개, 1% 50개, 가장 많은 방송 1건 {@code hot}개). */
    /** {@code uniform}이 0보다 크면 끝난 방송마다 세션을 그 수만큼 균등하게 둔다(편중 없음). */
    record SessionDistribution(String name, int endedBroadcasts, int hot, int live, int connecting, int preparing,
                               int expiredPreparing, int uniform) {

        static SessionDistribution of(String name) {
            return switch (name) {
                // ④ 계획의 S1(방송 1천·세션 3천). 채택 후보 회귀 검증용(RF-07 F49 Q1=b)
                case "S1" -> new SessionDistribution(name, 1_000, 0, 20, 5, 10, 2, 3);
                case "D1" -> new SessionDistribution(name, 20_000, 500, 200, 20, 50, 10, 0);
                case "D2" -> new SessionDistribution(name, 100_000, 500, 1_000, 100, 250, 50, 0);
                default -> throw new IllegalArgumentException("알 수 없는 분포: " + name + " (S1|D1|D2)");
            };
        }
    }

    /** 인덱스 후보(RF-D026 (5)). 이름 rf07_ 접두로 만들고 실행 안에서 지운다. */
    static final Map<String, String> INDEX_CANDIDATES = new LinkedHashMap<>(Map.of(
            "conn", "CREATE INDEX rf07_conn ON stream_sessions (connection_id)",
            "bcast", "CREATE INDEX rf07_bcast ON stream_sessions (broadcast_id, created_at DESC)",
            "connected", "CREATE INDEX rf07_connected ON stream_sessions (id) "
                    + "WHERE status IN ('CONNECTING', 'ACTIVE', 'STOPPING')"));

    /**
     * 채택한 연결 식별자 인덱스(Flyway V20261222_1, RF-D028). 측정 컨테이너에서만 시드 뒤에 지운다. 비교 묶음은 none을 "인덱스 없음"으로
     * 두고 후보 rf07_conn을 다시 만들어 비교하므로, 마이그레이션이 만든 같은 정의의 인덱스가 남으면 none과 conn이 같아진다(RF-04
     * {@code PerfRf04Main}의 채택 인덱스 처리와 같은 이유).
     */
    static final String ADOPTED_CONNECTION_INDEX = "ix_stream_sessions_connection_id";

    /**
     * 구간 시작 때 connection_id를 앞 열로 쓰는 인덱스가 변형과 맞는지 확인한다. none은 하나도 없어야 하고, conn은 rf07_conn만, 다른 후보는
     * 하나도 없어야 한다. 다르면 그 실행을 실패로 끝낸다(오염된 구간을 표본으로 남기지 않는다).
     */
    static void requireConnectionIndexes(String variant, List<String> found) {
        List<String> expected = switch (variant) {
            case "conn" -> List.of("rf07_conn");
            case ADOPTED -> List.of(ADOPTED_CONNECTION_INDEX);
            default -> List.of();
        };
        if (!List.copyOf(found).equals(expected)) {
            throw new IllegalStateException("변형 " + variant + "의 connection_id 인덱스가 기대(" + expected + ")와 다르다: " + found);
        }
    }

    /**
     * 채택 인덱스 확인 모드(--adopted)의 변형 이름. 이 모드는 Flyway가 만든 인덱스를 그대로 둔 한 구간만 재고, 인덱스를 만들거나 지우거나
     * 바꾸지 않으며 VACUUM FULL(인덱스 재작성)도 하지 않는다. 구성·정의가 다르면 보정하지 않고 실패한다.
     */
    static final String ADOPTED = "adopted";

    /** 마이그레이션 V20261222_1이 만드는 정의(pg_get_indexdef 형식). */
    static final String ADOPTED_DEFINITION = "CREATE INDEX " + ADOPTED_CONNECTION_INDEX
            + " ON public.stream_sessions USING btree (connection_id)";

    static void requireAdoptedDefinition(String definition) {
        if (!ADOPTED_DEFINITION.equals(definition)) {
            throw new IllegalStateException("채택 인덱스 정의가 마이그레이션과 다르다: " + definition);
        }
    }

    /** 대사의 연결 조회 누적 비용(대사 전체 실행 시간이 아니다). */
    static final String CONN_CYCLE = "conn-cycle";

    /**
     * 후보 한 개 비교 순서(RF-07 F49 Q1=b): 홀수 회차 ABBA, 짝수 회차 BAAB. 같은 회차 안에서 시간에 따라 일정하게 변하는 효과를 줄이지만
     * 없애지는 못한다. 5회면 ABBA 3회·BAAB 2회로 균형이 맞지 않는다.
     */
    static List<String> pairOrder(String candidate, int run) {
        if (!INDEX_CANDIDATES.containsKey(candidate)) {
            throw new IllegalArgumentException("인덱스 후보가 아니다: " + candidate);
        }
        return run % 2 == 1 ? List.of("none", candidate, candidate, "none") : List.of(candidate, "none", "none", candidate);
    }

    private record Probe(String name, List<String> requests) {
    }

    private void sessionSuite() throws Exception {
        SessionDistribution dist = SessionDistribution.of(options.dist());
        seedOwner();
        seedSessions(dist);
        boolean adopted = options.adopted();
        if (!adopted) {
            execute("DROP INDEX IF EXISTS " + ADOPTED_CONNECTION_INDEX);
        }
        Map<String, Long> initial = checksum();
        List<Probe> probes = probes();
        int warmup = options.quick() ? 3 : 20;
        int measure = options.quick() ? 10 : 200;
        int passMeasure = options.quick() ? 3 : 20;
        int hookWarmup = options.quick() ? 3 : 30;
        int hookMeasure = options.quick() ? 10 : 300;
        int cycleWarmup = options.quick() ? 0 : 1;
        int cycleMeasure = options.quick() ? 1 : 5;
        List<String> variants = new ArrayList<>(List.of("none"));
        variants.addAll(INDEX_CANDIDATES.keySet());
        boolean paired = !options.pair().isEmpty();
        List<String> order = adopted ? List.of(ADOPTED)
                : paired ? pairOrder(options.pair(), options.run()) : PerfRf04Main.rotate(variants, options.run());
        line("## 송출 세션 조회 (RF-F49, " + dist + ")");
        line("");
        line((paired ? "후보 한 개 비교(위치 1~4, 같은 회차의 같은 변형은 회차 대표값으로 요약한다). " : "") + "변형 순서: " + order
                + ". 조회는 예열 " + warmup + " + 측정 " + measure + "(전체 넘기기는 측정 " + passMeasure
                + "), Hook은 예열 " + hookWarmup + " + 측정 " + hookMeasure + ", conn-cycle은 예열 " + cycleWarmup + " + 측정 "
                + cycleMeasure + ". conn-cycle은 대사의 연결 조회 누적 비용(송출 중 연결마다 조회 1회의 합)이고 대사 전체 실행 시간이 "
                + "아니다.");
        line("");
        existingIndexes();
        line("shared_buffers: " + column("SHOW shared_buffers").get(0));
        line("");
        if (adopted) {
            line("채택 인덱스 확인 모드: Flyway가 만든 " + ADOPTED_CONNECTION_INDEX + "를 그대로 두고 한 구간만 잰다. 인덱스 생성·삭제·"
                    + "교체와 VACUUM FULL(테이블·인덱스 재작성)을 하지 않으므로, 시드 뒤 물리 상태(인덱스는 행을 넣으며 채워짐)가 비교 "
                    + "모드(구간마다 VACUUM FULL 뒤 후보 생성)와 다르다. 쓰기 비용은 재지 않는다.");
            line("");
        }
        if (paired || adopted) {
            // 서버 JVM·DB 캐시 예열. 결과는 버린다(비교 모드는 none 상태, 확인 모드는 Flyway 상태)
            if (!adopted) {
                compact();
            }
            execute("ANALYZE stream_sessions");
            for (Probe probe : probes) {
                if (!probe.requests().isEmpty()) {
                    for (int i = 0; i < (probe.name().equals(CONN_CYCLE) ? Math.max(cycleWarmup, 1) : warmup); i++) {
                        server.command("repo " + probe.requests().get(i % probe.requests().size()));
                    }
                }
            }
            line("버린 예열 한 바퀴: " + (adopted ? "Flyway" : "none") + " 상태에서 조회마다 예열 수만큼 불렀다(기록하지 않음).");
            line("");
        }
        for (int position = 1; position <= order.size(); position++) {
            String variant = order.get(position - 1);
            String label = paired ? variant + "@" + position : variant;
            if (!adopted) {
                compact();
                if (!variant.equals("none")) {
                    execute(INDEX_CANDIDATES.get(variant));
                }
            }
            execute("ANALYZE stream_sessions");
            line("### 변형: " + variant + (paired ? " (위치 " + position + ")" : ""));
            line("");
            List<String> connectionIndexes = column("SELECT indexname FROM pg_indexes WHERE tablename = 'stream_sessions' "
                    + "AND indexdef LIKE '%(connection_id%' ORDER BY indexname");
            requireConnectionIndexes(variant, connectionIndexes);
            if (adopted) {
                String definition = column("SELECT indexdef FROM pg_indexes WHERE indexname = '" + ADOPTED_CONNECTION_INDEX
                        + "'").get(0);
                requireAdoptedDefinition(definition);
                line("- connection_id 인덱스: " + connectionIndexes + " (Flyway 정의와 같음: " + definition + ")");
            } else {
                line("- connection_id 인덱스: " + connectionIndexes + " (변형과 맞음, 채택 인덱스 " + ADOPTED_CONNECTION_INDEX
                        + "는 시드 뒤 지움)");
            }
            heapState("변형 시작");
            line("");
            Map<String, Long> cacheBefore = cacheCounters();
            line("| 조회 | 표본 | p50 ms | p95 ms | 최소 | 최대 | 행 | 페이지 |");
            line("| --- | --- | --- | --- | --- | --- | --- | --- |");
            for (Probe probe : probes) {
                if (probe.requests().isEmpty()) {
                    line("| " + probe.name() + " | 해당 없음(이 분포에 조회 대상이 없다) | - | - | - | - | - | - |");
                    continue;
                }
                if (probe.name().equals(CONN_CYCLE)) {
                    measureRepository(label, probe, cycleWarmup, cycleMeasure);
                    continue;
                }
                boolean pass = probe.name().endsWith("-pass");
                measureRepository(label, probe, warmup, pass ? passMeasure : measure);
            }
            measureHook(label, "hook-hit", hookTargets(true), hookWarmup, hookMeasure);
            measureHook(label, "hook-miss", hookTargets(false), hookWarmup, hookMeasure);
            line("");
            cacheDelta(label, cacheBefore);
            capturePlans(label, probes);
            requireChecksum(initial, label + " 읽기 측정 뒤");
            if (adopted) {
                continue;
            }
            writeCost(label);
            requireChecksum(initial, label + " 쓰기 측정 정리 뒤");
            if (!variant.equals("none")) {
                execute("DROP INDEX rf07_" + variant);
            }
            execute("VACUUM ANALYZE stream_sessions");
        }
        line("출발 상태와 크기가 다른 힙 상태 기록: " + heapMismatches + "건(0이어야 변형·반복 사이 물리 상태가 같다).");
        line("");
        row("all", "heap-mismatch", heapMismatches);
    }

    private void seedSessions(SessionDistribution dist) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                    + "active_stream_session_id, started_at, ended_at, version, created_at, updated_at) SELECT " + ownerId
                    + ", 'rf07 종료 ' || n, '', md5('rf07-e-' || n), 'ENDED', gen_random_uuid(), "
                    + "now() - interval '30 days' + n * interval '1 second', now() - interval '29 days' + n * interval '1 second', "
                    + "0, now() - interval '30 days', now() FROM generate_series(1, " + dist.endedBroadcasts() + ") n");
            // 끝난 방송의 세션: 10번째마다 송출 전 실패(FAILED, 연결 없음), 나머지는 끝난 송출(CLOSED, 연결 있음)
            sql.execute("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                    + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) "
                    + "SELECT gen_random_uuid(), b.id, b.owner_id, CASE WHEN k % 10 = 0 THEN 'FAILED' ELSE 'CLOSED' END, "
                    + "CASE WHEN k % 10 = 0 THEN NULL ELSE gen_random_uuid()::text END, "
                    + "encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'), b.started_at, "
                    + "CASE WHEN k % 10 = 0 THEN NULL ELSE b.started_at END, b.ended_at, 0, "
                    + "b.started_at + k * interval '1 millisecond', now() "
                    + "FROM (SELECT id, owner_id, started_at, ended_at, row_number() OVER (ORDER BY id) n FROM broadcasts "
                    + "WHERE title LIKE 'rf07 종료 %') b CROSS JOIN LATERAL generate_series(1, " + (dist.uniform() > 0
                    ? String.valueOf(dist.uniform()) : "CASE WHEN b.n = 1 THEN " + dist.hot()
                    + " WHEN b.n % 100 = 0 THEN 50 WHEN b.n % 20 = 0 THEN 5 WHEN b.n % 5 = 0 THEN 2 ELSE 1 END") + ") k");
            // 송출 중 방송: 유효(ACTIVE) 세션 1개와 앞선 끝난 세션 0~3개
            sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, "
                    + "active_stream_session_id, started_at, version, created_at, updated_at) SELECT " + ownerId
                    + ", 'rf07 송출 ' || n, '', md5('rf07-l-' || n), 'LIVE', gen_random_uuid(), now() - interval '1 hour', 0, "
                    + "now() - interval '2 hours', now() FROM generate_series(1, " + dist.live() + ") n");
            sql.execute("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                    + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) SELECT "
                    + "active_stream_session_id, id, owner_id, 'ACTIVE', gen_random_uuid()::text, "
                    + "encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'), now() - interval '50 minutes', "
                    + "now() - interval '10 minutes', NULL, 0, now() - interval '10 minutes', now() FROM broadcasts "
                    + "WHERE title LIKE 'rf07 송출 %'");
            sql.execute("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                    + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) SELECT gen_random_uuid(), "
                    + "b.id, b.owner_id, 'CLOSED', gen_random_uuid()::text, "
                    + "encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'), now() - interval '55 minutes', "
                    + "now() - interval '55 minutes', now() - interval '20 minutes', 0, now() - interval '55 minutes' + "
                    + "k * interval '1 second', now() FROM (SELECT id, owner_id, row_number() OVER (ORDER BY id) n FROM "
                    + "broadcasts WHERE title LIKE 'rf07 송출 %') b CROSS JOIN LATERAL generate_series(1, (b.n % 4)::int) k");
            // 시작 준비 중 방송(READY): 연결 중(CONNECTING)과 자격증명 발급(PREPARING, 일부 만료)
            sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, version, created_at, "
                    + "updated_at) SELECT " + ownerId + ", 'rf07 준비 ' || n, '', md5('rf07-r-' || n), 'READY', 0, now(), now() "
                    + "FROM generate_series(1, " + (dist.connecting() + dist.preparing()) + ") n");
            sql.execute("INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                    + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) SELECT gen_random_uuid(), "
                    + "b.id, b.owner_id, CASE WHEN b.n <= " + dist.connecting() + " THEN 'CONNECTING' ELSE 'PREPARING' END, "
                    + "CASE WHEN b.n <= " + dist.connecting() + " THEN gen_random_uuid()::text END, "
                    + "encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'), CASE WHEN b.n > "
                    + (dist.connecting() + dist.preparing() - dist.expiredPreparing())
                    + " THEN now() - interval '1 minute' ELSE now() + interval '1 hour' END, NULL, NULL, 0, now(), now() "
                    + "FROM (SELECT id, owner_id, row_number() OVER (ORDER BY id) n FROM broadcasts "
                    + "WHERE title LIKE 'rf07 준비 %') b");
            sql.execute("VACUUM ANALYZE broadcasts");
            sql.execute("VACUUM ANALYZE stream_sessions");
            try (ResultSet row = sql.executeQuery("SELECT status, count(*), count(connection_id) FROM stream_sessions "
                    + "GROUP BY status ORDER BY status")) {
                line("세션 분포(" + dist.name() + "):");
                line("");
                while (row.next()) {
                    line("- " + row.getString(1) + ": " + row.getLong(2) + "건(연결 식별자 있음 " + row.getLong(3) + ")");
                }
                line("");
            }
        }
    }

    /** 대표 조회. 같은 출발 조건을 위해 쓰기가 없는 조회만 둔다(Hook은 이미 확인된 송출의 시작 신호와 없는 연결만). */
    private List<Probe> probes() throws SQLException {
        List<String> active = column("SELECT connection_id FROM stream_sessions WHERE status = 'ACTIVE' ORDER BY id LIMIT 50");
        List<String> closed = column("SELECT connection_id FROM stream_sessions WHERE status = 'CLOSED' "
                + "AND connection_id IS NOT NULL ORDER BY id LIMIT 50");
        List<String> one = column("SELECT broadcast_id::text FROM stream_sessions GROUP BY broadcast_id HAVING count(*) = 1 "
                + "ORDER BY broadcast_id LIMIT 50");
        List<String> fifty = column("SELECT broadcast_id::text FROM stream_sessions GROUP BY broadcast_id "
                + "HAVING count(*) = 50 ORDER BY broadcast_id LIMIT 20");
        List<String> hot = column("SELECT broadcast_id::text FROM stream_sessions GROUP BY broadcast_id "
                + "ORDER BY count(*) DESC LIMIT 1");
        List<String> later = column("SELECT id::text FROM stream_sessions WHERE status IN ('CONNECTING', 'ACTIVE', 'STOPPING') "
                + "ORDER BY id OFFSET " + (PerfServerMain.RECONCILE_BATCH - 1) + " LIMIT 1");
        String first = PerfServerMain.FIRST.toString();
        List<String> miss = IntStream.range(0, 50).mapToObj(i -> UUID.randomUUID().toString()).toList();
        return List.of(
                new Probe("conn-hit-active", active.stream().map(id -> "conn " + id).toList()),
                new Probe("conn-hit-closed", closed.stream().map(id -> "conn " + id).toList()),
                new Probe("conn-miss", miss.stream().map(id -> "conn " + id).toList()),
                new Probe("broadcast-1", one.stream().map(id -> "broadcast " + id).toList()),
                new Probe("broadcast-50", fifty.stream().map(id -> "broadcast " + id).toList()),
                new Probe("broadcast-hot", hot.stream().map(id -> "broadcast " + id).toList()),
                new Probe("connected-first", List.of("connected " + first)),
                new Probe("connected-later", later.stream().map(id -> "connected " + id).toList()),
                new Probe("expired-first", List.of("expired " + first)),
                new Probe("connected-pass", List.of("connected-pass")),
                new Probe("expired-pass", List.of("expired-pass")),
                new Probe(CONN_CYCLE, List.of(CONN_CYCLE)));
    }

    private void measureRepository(String variant, Probe probe, int warmup, int measure) {
        if (probe.requests().isEmpty()) {
            throw new IllegalStateException(probe.name() + " 조회 대상이 없다");
        }
        List<Double> values = new ArrayList<>();
        Map<String, String> last = Map.of();
        for (int i = 0; i < warmup + measure; i++) {
            Map<String, String> reply = parse(server.command("repo " + probe.requests().get(i % probe.requests().size())));
            if (!reply.containsKey("elapsedMs")) {
                throw new IllegalStateException(probe.name() + " 조회 실패");
            }
            if (i >= warmup) {
                values.add(Double.parseDouble(reply.get("elapsedMs")));
            }
            last = reply;
        }
        PerfStats.Summary summary = PerfStats.summarize(values);
        double p95 = percentile(values, 0.95);
        line("| " + probe.name() + " | " + values.size() + " | " + f3(summary.median()) + " | " + f3(p95) + " | "
                + f3(summary.min()) + " | " + f3(summary.max()) + " | " + last.get("rows") + " | " + last.get("pages") + " |");
        row(variant, probe.name() + " p50", summary.median());
        row(variant, probe.name() + " p95", p95);
    }

    private List<String> hookTargets(boolean hit) throws SQLException {
        if (hit) {
            return column("SELECT s.connection_id || ' ' || b.stream_path_id FROM stream_sessions s JOIN broadcasts b "
                    + "ON b.id = s.broadcast_id WHERE s.status = 'ACTIVE' ORDER BY s.id LIMIT 50");
        }
        List<String> paths = column("SELECT stream_path_id FROM broadcasts WHERE status = 'LIVE' ORDER BY id LIMIT 50");
        return paths.stream().map(path -> UUID.randomUUID() + " " + path).toList();
    }

    /** Hook 시작 신호. 이미 ACTIVE인 송출(쓰기 없음)과 없는 연결만 보낸다. 응답은 204여야 한다. */
    private void measureHook(String variant, String name, List<String> targets, int warmup, int measure) throws Exception {
        List<Double> values = new ArrayList<>();
        String basic = "Basic " + Base64.getEncoder().encodeToString((PublishProperties.MEDIAMTX_AUTH_USER + ":" + authSecret)
                .getBytes(StandardCharsets.UTF_8));
        for (int i = 0; i < warmup + measure; i++) {
            String[] target = targets.get(i % targets.size()).split(" ");
            String form = "event=available&sourceType=webRTCSession&sourceId=" + target[0] + "&path=live/" + target[1];
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port()
                            + "/internal/streaming/mediamtx/signals"))
                    .header("Authorization", basic).header("Content-Type", "application/x-www-form-urlencoded")
                    .POST(HttpRequest.BodyPublishers.ofString(form)).build();
            long start = System.nanoTime();
            HttpResponse<String> response = PerfBaselineMain.sendWithin(http, request, APP_TIMEOUT);
            double elapsed = (System.nanoTime() - start) / 1_000_000.0;
            if (response.statusCode() != 204) {
                throw new IllegalStateException(name + " Hook 응답이 204가 아니다: " + response.statusCode());
            }
            if (i >= warmup) {
                values.add(elapsed);
            }
        }
        PerfStats.Summary summary = PerfStats.summarize(values);
        double p95 = percentile(values, 0.95);
        line("| " + name + " (HTTP) | " + values.size() + " | " + f3(summary.median()) + " | " + f3(p95) + " | "
                + f3(summary.min()) + " | " + f3(summary.max()) + " | - | - |");
        row(variant, name + " p50", summary.median());
        row(variant, name + " p95", p95);
    }

    /** 조회마다 3회의 계획을 auto_explain으로 모은다. 시간 측정과 나누고, 수집 중에는 Repository 명령만 보낸다. */
    private void capturePlans(String variant, List<Probe> probes) throws Exception {
        line("#### 실행 계획: " + variant + " (auto_explain, 조회마다 3회, 시간 측정과 분리)");
        line("");
        line("| 조회 | 계획 수 | 노드 | 인덱스 | 실행 ms(중앙) | 공유 버퍼 hit+read(중앙) | 필터로 버린 행(합, 최대) |");
        line("| --- | --- | --- | --- | --- | --- | --- |");
        Map<String, String> texts = new LinkedHashMap<>();
        for (Probe probe : probes) {
            if (probe.name().endsWith("-pass") || probe.name().equals(CONN_CYCLE) || probe.requests().isEmpty()) {
                continue; // 첫·후속 페이지 조회, conn 단건 조회와 같은 문장이다
            }
            String before = environment.postgresLog();
            PlanCapture.run(environment::planLogging, new AtomicBoolean(), () -> {
                for (int i = 0; i < 3; i++) {
                    server.command("repo " + probe.requests().get(i % probe.requests().size()));
                }
                return null;
            });
            String log = environment.postgresLog();
            List<PlanLog.Plan> plans = PlanLog.parse(log.substring(Math.min(before.length(), log.length())))
                    .stream().filter(plan -> plan.queryText().contains("stream_sessions")).toList();
            if (plans.isEmpty()) {
                throw new IllegalStateException(probe.name() + " 계획 로그가 없다");
            }
            List<Double> times = plans.stream().map(PlanLog.Plan::totalTimeMs).toList();
            List<Double> buffers = plans.stream().map(plan -> (double) (plan.sharedHit() + plan.sharedRead())).toList();
            line("| " + probe.name() + " | " + plans.size() + " | " + String.join("→", plans.get(0).nodes()) + " | "
                    + plans.stream().flatMap(plan -> indexNames(plan).stream()).distinct().toList() + " | "
                    + f3(PerfStats.summarize(times).median()) + " | " + f(PerfStats.summarize(buffers).median()) + " | "
                    + plans.stream().mapToLong(PlanLog.Plan::rowsRemovedByFilter).max().orElse(0) + " |");
            row(variant, probe.name() + " plan-ms", PerfStats.summarize(times).median());
            row(variant, probe.name() + " buffers", PerfStats.summarize(buffers).median());
            texts.putIfAbsent(probe.name().replaceAll("-(hit-active|hit-closed|miss|1|50|hot|first|later)$", ""),
                    PlanCapture.redact(plans.get(0).queryText()));
        }
        line("");
        if (variant.equals("none") || options.run() == 1) {
            texts.forEach((name, text) -> line("- " + name + " 문장: `" + text.replace('\n', ' ') + "`"));
            line("");
        }
    }

    /** 노드 표기 {@code 노드(인덱스)}에서 인덱스 이름만. */
    private static List<String> indexNames(PlanLog.Plan plan) {
        return plan.nodes().stream().filter(node -> node.endsWith(")") && node.contains("("))
                .map(node -> node.substring(node.indexOf('(') + 1, node.length() - 1)).toList();
    }

    /**
     * 쓰기 비용(RF-D026 (5)): 표식 방송 2,000건에 CONNECTING 세션을 넣고 ACTIVE → CLOSED로 전이한다. 전이마다 한 트랜잭션, 3회 중앙값.
     * 끝나면 표식 행을 지우고 같은 출발 조건을 확인한다. 일괄 쓰기의 행당 값은 운영 한 건 쓰기와 같다고 보지 않는다.
     */
    private void writeCost(String variant) throws SQLException {
        int rowsPerRepeat = options.quick() ? 200 : 2_000;
        Map<String, List<Double>> steps = new LinkedHashMap<>();
        line("#### 쓰기 비용: " + variant + " (" + rowsPerRepeat + "행, 단계마다 한 트랜잭션, 3회, 반복마다 정리·VACUUM)");
        line("");
        for (int repeat = 0; repeat < 3; repeat++) {
            compact();
            heapState("쓰기 반복 " + (repeat + 1) + " 전");
            try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
                sql.execute("INSERT INTO broadcasts (owner_id, title, description, stream_path_id, status, version, "
                        + "created_at, updated_at) SELECT " + ownerId + ", 'rf07 쓰기 ' || n, '', md5('rf07-w-' || n || '-' "
                        + "|| clock_timestamp()), 'READY', 0, now(), now() FROM generate_series(1, " + rowsPerRepeat + ") n");
                db.setAutoCommit(false);
                steps.computeIfAbsent("INSERT CONNECTING", key -> new ArrayList<>()).add(timed(db, sql,
                        "INSERT INTO stream_sessions (id, broadcast_id, publisher_id, status, connection_id, credential_hash, "
                                + "credential_expires_at, started_at, ended_at, version, created_at, updated_at) SELECT "
                                + "gen_random_uuid(), id, owner_id, 'CONNECTING', gen_random_uuid()::text, "
                                + "encode(sha256(convert_to(gen_random_uuid()::text, 'UTF8')), 'hex'), now() + interval '1 hour', "
                                + "NULL, NULL, 0, now(), now() FROM broadcasts WHERE title LIKE 'rf07 쓰기 %'", rowsPerRepeat));
                steps.computeIfAbsent("CONNECTING→ACTIVE", key -> new ArrayList<>()).add(timed(db, sql,
                        "UPDATE stream_sessions SET status = 'ACTIVE', started_at = now(), version = version + 1 "
                                + "WHERE broadcast_id IN (SELECT id FROM broadcasts WHERE title LIKE 'rf07 쓰기 %') "
                                + "AND status = 'CONNECTING'", rowsPerRepeat));
                steps.computeIfAbsent("ACTIVE→CLOSED", key -> new ArrayList<>()).add(timed(db, sql,
                        "UPDATE stream_sessions SET status = 'CLOSED', ended_at = now(), version = version + 1 "
                                + "WHERE broadcast_id IN (SELECT id FROM broadcasts WHERE title LIKE 'rf07 쓰기 %') "
                                + "AND status = 'ACTIVE'", rowsPerRepeat));
                sql.execute("DELETE FROM stream_sessions WHERE broadcast_id IN (SELECT id FROM broadcasts "
                        + "WHERE title LIKE 'rf07 쓰기 %')");
                sql.execute("DELETE FROM broadcasts WHERE title LIKE 'rf07 쓰기 %'");
                db.commit();
                db.setAutoCommit(true);
                sql.execute("VACUUM stream_sessions");
                sql.execute("VACUUM broadcasts");
            }
        }
        compact();
        heapState("쓰기 정리 뒤");
        line("");
        steps.forEach((step, values) -> {
            PerfStats.Summary summary = PerfStats.summarize(values);
            line("- " + step + ": 중앙 " + f(summary.median()) + "ms (최소 " + f(summary.min()) + ", 최대 " + f(summary.max())
                    + ", 반복별 " + values.stream().map(PerfRf07Main::f).toList() + ")");
            row(variant, "write " + step, summary.median());
        });
        line("");
    }

    private static double timed(Connection db, Statement sql, String statement, int expected) throws SQLException {
        long start = System.nanoTime();
        int changed = sql.executeUpdate(statement);
        db.commit();
        double elapsed = (System.nanoTime() - start) / 1_000_000.0;
        if (changed != expected) {
            throw new IllegalStateException("쓰기 측정 행 수가 다르다: " + changed + " / " + expected);
        }
        return elapsed;
    }

    /**
     * 테이블·인덱스 크기와 행 통계(RF-07 Q2 조건: 변형·반복별 데이터 상태 차이 확인). 행 통계는 PostgreSQL 통계 수집이 비동기라 늦게
     * 반영될 수 있어 크기와 함께 본다.
     */
    /**
     * 쓰기 측정이 남긴 빈 공간·인덱스 증가가 다음 측정에 넘어가지 않도록 테이블과 인덱스를 다시 쓴다(RF-07 Q2 조건). 결과 크기는
     * {@link #heapState}가 출발 상태와 비교한다.
     */
    private void compact() throws SQLException {
        execute("VACUUM FULL stream_sessions");
        execute("VACUUM FULL broadcasts");
    }

    /**
     * stream_sessions 힙·인덱스 블록의 shared buffer 적중·읽기 누계(pg_statio). 쉬고 있는 연결은 통계를 최대 10초 간격으로 반영하므로
     * 11초 기다린 뒤 읽는다.
     */
    private Map<String, Long> cacheCounters() throws Exception {
        Thread.sleep(11_000);
        Map<String, Long> values = new LinkedHashMap<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery("SELECT heap_blks_hit, heap_blks_read, coalesce(idx_blks_hit, 0), "
                        + "coalesce(idx_blks_read, 0) FROM pg_statio_user_tables WHERE relname = 'stream_sessions'")) {
            row.next();
            values.put("heap-hit", row.getLong(1));
            values.put("heap-read", row.getLong(2));
            values.put("idx-hit", row.getLong(3));
            values.put("idx-read", row.getLong(4));
        }
        return values;
    }

    /**
     * 읽기 측정 구간의 캐시 상태. read는 shared buffer 밖(OS 캐시 또는 디스크)에서 가져온 블록이다. VACUUM FULL은 테이블·인덱스를 새 파일로
     * 다시 쓰므로 구간 시작의 shared buffer는 비어 있고, 예열로 채운다.
     */
    private void cacheDelta(String label, Map<String, Long> before) throws Exception {
        Map<String, Long> after = cacheCounters();
        List<String> parts = new ArrayList<>();
        for (String key : before.keySet()) {
            long delta = after.get(key) - before.get(key);
            parts.add(key + " " + delta);
            row(label, "cache " + key, delta);
        }
        line("- 읽기 구간 캐시(stream_sessions, 예열 포함): " + String.join(", ", parts));
        line("");
    }

    private String startHeap;
    private int heapMismatches;

    private void heapState(String when) throws SQLException {
        StringBuilder text = new StringBuilder("- 힙 상태(" + when + "): ");
        List<String> base = new ArrayList<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            try (ResultSet row = sql.executeQuery("SELECT pg_relation_size('stream_sessions'), n_live_tup, n_dead_tup, "
                    + "pg_relation_size('broadcasts') FROM pg_stat_user_tables WHERE relname = 'stream_sessions'")) {
                row.next();
                base.add("stream_sessions " + row.getLong(1));
                base.add("broadcasts " + row.getLong(4));
                text.append("stream_sessions 힙 ").append(row.getLong(1) / 1024).append("KiB, 살아 있는 행 ")
                        .append(row.getLong(2)).append(", 죽은 행 ").append(row.getLong(3)).append(", broadcasts 힙 ")
                        .append(row.getLong(4) / 1024).append("KiB");
            }
            try (ResultSet row = sql.executeQuery("SELECT c.relname, pg_relation_size(i.indexrelid) FROM pg_index i "
                    + "JOIN pg_class c ON c.oid = i.indexrelid WHERE i.indrelid = 'stream_sessions'::regclass ORDER BY c.relname")) {
                List<String> sizes = new ArrayList<>();
                while (row.next()) {
                    sizes.add(row.getString(1) + " " + row.getLong(2) / 1024 + "KiB");
                    if (!row.getString(1).startsWith("rf07_")) {
                        base.add(row.getString(1) + " " + row.getLong(2));
                    }
                }
                text.append(", 인덱스 ").append(sizes);
            }
        }
        String signature = String.join(", ", base);
        if (startHeap == null) {
            startHeap = signature;
            text.append(" — 출발 상태로 기록");
        } else if (startHeap.equals(signature)) {
            text.append(" — 출발 상태와 크기 같음");
        } else {
            heapMismatches++;
            text.append(" — **출발 상태와 크기 다름**");
        }
        line(text.toString());
    }

    private void existingIndexes() throws SQLException {
        line("기존 인덱스(stream_sessions):");
        line("");
        for (String definition : column("SELECT indexdef FROM pg_indexes WHERE tablename = 'stream_sessions' "
                + "ORDER BY indexname")) {
            line("- `" + definition + "`");
        }
        line("");
    }

    /** 같은 출발 조건 확인용: 상태별 행 수와 ID 해시 합. */
    private Map<String, Long> checksum() throws SQLException {
        Map<String, Long> values = new TreeMap<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery("SELECT status, count(*), coalesce(sum(hashtext(id::text)), 0), "
                        + "coalesce(sum(version), 0) FROM stream_sessions GROUP BY status")) {
            while (row.next()) {
                values.put(row.getString(1) + ".count", row.getLong(2));
                values.put(row.getString(1) + ".hash", row.getLong(3));
                values.put(row.getString(1) + ".version", row.getLong(4));
            }
        }
        return values;
    }

    private void requireChecksum(Map<String, Long> initial, String when) throws SQLException {
        if (!initial.equals(checksum())) {
            throw new IllegalStateException("세션 데이터가 출발 조건과 다르다: " + when);
        }
    }

    private List<String> column(String query) throws SQLException {
        List<String> values = new ArrayList<>();
        try (Connection db = environment.connect(); Statement sql = db.createStatement(); ResultSet row = sql.executeQuery(query)) {
            while (row.next()) {
                values.add(row.getString(1));
            }
        }
        return values;
    }

    private void execute(String statement) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute(statement);
        }
    }

    // ---- 인증·HTTP·지표 ----

    private void seedOwner() throws SQLException {
        String hash = server.command("hash " + PASSWORD);
        try (Connection db = environment.connect(); PreparedStatement sql = db.prepareStatement(
                "INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                        + "account_status, created_at, updated_at) VALUES (?, ?, ?, true, '종료측정', 'USER', 'LOCAL', "
                        + "'ACTIVE', now(), now()) RETURNING id")) {
            sql.setString(1, OWNER);
            sql.setString(2, hash);
            sql.setString(3, OWNER + "@example.com");
            try (ResultSet row = sql.executeQuery()) {
                row.next();
                ownerId = row.getLong(1);
            }
        }
    }

    /** 운영 로그인 흐름(CSRF·비밀번호·OTP 메일)을 그대로 거친다. */
    private void login() throws Exception {
        session = new ConcurrentHashMap<>();
        send(session, "GET", "/api/v1/auth/csrf", null);
        HttpResponse<String> loggedIn = send(session, "POST", "/api/v1/auth/login",
                "{\"username\":\"" + OWNER + "\",\"password\":\"" + PASSWORD + "\"}");
        if (loggedIn.statusCode() != 200) {
            throw new IllegalStateException("로그인 실패: " + loggedIn.statusCode());
        }
        String code = PerfBaselineMain.waitForOtp(http, mailpitApi, OWNER, List.of(), Duration.ofSeconds(30));
        access.issued(); // OTP 확인 응답이 Access를 준다. 요청 전 시각을 남긴다.
        HttpResponse<String> verified = send(session, "POST", "/api/v1/auth/otp/verify", "{\"code\":\"" + code + "\"}");
        if (verified.statusCode() != 200) {
            throw new IllegalStateException("OTP 확인 실패: " + verified.statusCode());
        }
    }

    /**
     * 관리 포트 지표. Access가 만료돼 401이면 Refresh 한 번 뒤 다시 읽는다. 그 밖의 실패는 측정 실패다(RF-D017 (1)). 대역의 표본
     * 스레드가 종료 요청을 보내는 주 스레드와 동시에 부르므로 {@link #send}와 다른 잠금을 쓴다(같은 잠금이면 kick 대기와 맞물린다).
     */
    private Map<String, Double> metric(String name) throws Exception {
        synchronized (metricLock) {
            return readMetric(name);
        }
    }

    /** 정합성 점검은 응답 코드를 그대로 표에 적는다. 401은 측정값이 아니라 인증 실패이므로 적지 않고 측정을 끝낸다(다시 시도하지 않는다). */
    static void requireAuthenticated(String step, int status) {
        if (status == 401) {
            throw new IllegalStateException(step + " 인증 실패(401): 측정값으로 적지 않고 측정을 끝낸다");
        }
    }

    /** 기존 Refresh로 Access를 새로 받는다. 실패하면 측정 실패다(다시 시도하지 않는다). 지표 조회 스레드와 겹치지 않게 같은 잠금을 쓴다. */
    private void refreshAccess() throws Exception {
        synchronized (metricLock) {
            HttpResponse<String> rotated = send(session, "POST", "/api/v1/auth/refresh", null);
            if (rotated.statusCode() != 200) {
                throw new IllegalStateException("Refresh 실패: " + rotated.statusCode());
            }
        }
    }

    private Map<String, Double> readMetric(String name) throws Exception {
        for (int attempt = 0; ; attempt++) {
            HttpResponse<String> response = PerfBaselineMain.sendWithin(http, HttpRequest.newBuilder(URI.create(
                            "http://127.0.0.1:" + server.managementPort() + "/actuator/metrics/" + name))
                    .header("Cookie", AuthCookieNames.ACCESS_TOKEN + "=" + session.get(AuthCookieNames.ACCESS_TOKEN))
                    .build(), REQUEST_TIMEOUT);
            if (response.statusCode() == 401 && attempt == 0) {
                access.refreshNow();
                continue;
            }
            return PerfBaselineMain.measurements(name, response.statusCode(), response.body());
        }
    }

    private HttpResponse<String> send(Map<String, String> cookies, String method, String path, String json)
            throws Exception {
        return send(cookies, method, path, json, APP_TIMEOUT);
    }

    private HttpResponse<String> send(Map<String, String> cookies, String method, String path, String json,
                                      Duration limit) throws Exception {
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
        HttpResponse<String> response = PerfBaselineMain.sendWithin(http, request.build(), limit);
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

    /** 선형 보간 분위수(PerfStats와 같은 유형 7). */
    static double percentile(List<Double> values, double p) {
        List<Double> sorted = new ArrayList<>(values);
        java.util.Collections.sort(sorted);
        double position = p * (sorted.size() - 1);
        int lower = (int) Math.floor(position);
        int upper = (int) Math.ceil(position);
        return sorted.get(lower) + (position - lower) * (sorted.get(upper) - sorted.get(lower));
    }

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

    /** 집계용 한 줄: 묶음·분포·실행·소스 요약·변형(사례)·지표·값. */
    private void row(String variant, String metric, double value) {
        rows.add(String.join("\t", options.suite(), options.suite().equals("session") ? options.dist() : "",
                String.valueOf(options.run()), sourceDigest, variant, metric, String.valueOf(value)));
    }

    private static String f(double value) {
        return "%.2f".formatted(value);
    }

    private static String f3(double value) {
        return "%.3f".formatted(value);
    }

    private void line(String text) {
        report.append(text).append(System.lineSeparator());
    }
}
