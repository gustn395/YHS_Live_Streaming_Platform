package perfload;

import chatload.LoadEnvironment;
import com.yhs.livestreaming.global.auth.AuthCookieNames;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * RF-08 채팅 기록·댓글 목록과 부분 인덱스 후보의 비교(RF-D029). 실제 HTTP 요청으로 운영 Repository 쿼리를 그대로 실행하고, 운영 인덱스에 후보를
 * 더한 것과 비교한다. 후보는 측정 컨테이너에서만 만들고 지운다. 도입이 아니다.
 *
 * <ul>
 *   <li>회차마다 컨테이너·서버를 새로 띄우고 ABBA(홀수)·BAAB(짝수)로 잰다. 변형마다 인덱스 구성과 읽기 테이블의 힙이 같은지 확인하고 다르면
 *       멈춘다.</li>
 *   <li>모든 응답 본문을 후보가 없을 때의 본문과 비교한다: 내용·정렬·커서·전체 수가 같아야 한다.</li>
 *   <li>실행 계획은 응답 시간과 다른 구간에서 모은다. 쓰기 비용은 읽기 뒤에, 매번 새로 복사한 테이블에서 잰다.</li>
 * </ul>
 *
 * <p>{@code --ended}: 끝난 큰 방송의 채팅 기록만 별도 데이터·별도 폴더에서 잰다(승인된 17개 사례와 섞지 않는다). 기본 키를 못 쓰게 한 실행은
 * 롤백하는 트랜잭션 안에서 계획만 보는 원인 분석용 대조군이다. 개선 효과의 근거가 아니다.
 *
 * <p>결정 라운드 뒤의 추가 측정(2026-12-23): {@code --replace}는 댓글의 기존 인덱스를 부분 인덱스로 <b>교체</b>한 구성, {@code --history}와
 * {@code --history-regress}는 채팅 기록 쿼리 후보({@link ChatHistoryRewrite})를 비교한다. 앞은 끝났거나 조용한 큰 방송과 진행 중인 방송이 섞인
 * 데이터, 뒤는 처음 측정과 같은 데이터다. 각각 다른 폴더에 쓴다.
 *
 * <p>2026-12-23 구현 뒤: 위 측정들은 시작할 때 변경 전 상태(옛 댓글 인덱스, 변경 전 채팅 쿼리)를 되살려 놓고 잰다. {@code --applied}는 실제 Flyway
 * 상태와 운영 쿼리를 그대로 재고 변경 전 상태와 한 번 비교하는 제한 검증이다(표본이 아니다).
 * {@code --after}: 재연결 복구(after)만 변경 전 등호·범위(between)·지금의 행 비교로 비교한다. 통계가 낡은 상태와 갱신한 상태에서 각각 잰다.
 * 인자: {@code --runs=1-5}, {@code --quick}(예비 실행), {@code --aggregate=<폴더>}(회차 결과 집계).
 */
public final class PerfRf08Main {

    static final String BASE = "none";
    static final String CANDIDATE = "partial";
    private static final String CHAT_INDEX = "rf08_chat";
    private static final String COMMENT_INDEX = "rf08_comment";
    private static final String COMMENT_CURRENT = "ix_comments_broadcast_id_created_at_id";
    /** 운영 마이그레이션 V20261223_1이 만든 인덱스 */
    private static final String COMMENT_APPLIED = "ix_comments_visible_broadcast_id_created_at_id";
    private static final String AFTER_WRITES = " · 정리 전";
    private static final int WRITE_ROWS = 2_000;
    private static final int WRITE_BATCHES = 10;
    private static final Duration LOG_SETTLE = Duration.ofMillis(700);
    private static final Pattern CURSOR = Pattern.compile("\"nextCursor\":(\\d+)");

    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
    private final AtomicBoolean capturing = new AtomicBoolean();
    private final List<String> rows = new ArrayList<>();
    private final int run;
    private final String mode;
    private final boolean ended;
    private final int warmup;
    private final int measure;
    private final int serverRounds;
    private LoadEnvironment environment;
    private PerfServer server;
    /** Flyway가 만든 댓글 인덱스 정의. 제한 검증에서 되돌릴 때 쓴다. */
    private String appliedIndex;
    /** 서버가 실제로 보낸 마지막 목록 SQL. 대조군이 같은 문장을 쓴다. */
    private String lastSql;

    private PerfRf08Main(int run, boolean quick, String mode) {
        this.run = run;
        this.mode = mode;
        ended = mode.equals("ended");
        warmup = quick ? 5 : 50;
        measure = quick ? 20 : 200;
        serverRounds = quick ? 10 : 100;
    }

    public static void main(String[] args) throws Exception {
        String runs = "1";
        boolean quick = false;
        String mode = "";
        for (String arg : args) {
            if (arg.equals("--quick")) {
                quick = true;
            } else if (List.of("--ended", "--replace", "--history", "--history-regress", "--applied", "--after").contains(arg)) {
                mode = arg.substring(2);
            } else if (arg.startsWith("--runs=")) {
                runs = arg.substring("--runs=".length());
            } else if (arg.startsWith("--aggregate=")) {
                System.out.println(aggregate(Path.of(arg.substring("--aggregate=".length()))));
                return;
            } else {
                throw new IllegalArgumentException("알 수 없는 인자: " + arg);
            }
        }
        String[] range = runs.split("-");
        Path out = Files.createDirectories(Path.of("build", "perf", "rf08-" + (mode.isEmpty() ? "" : mode + "-") + (quick ? "quick-" : "")
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))));
        for (int run : IntStream.rangeClosed(Integer.parseInt(range[0]), Integer.parseInt(range[range.length - 1]))
                .toArray()) {
            PerfRf08Main main = new PerfRf08Main(run, quick, mode);
            try {
                main.execute(out);
            } catch (Exception failed) { // 끝내지 못한 회차는 이유와 함께 남기고 집계에 쓰지 않는다. 뒤 회차도 믿을 수 없으므로 멈춘다
                Files.writeString(out.resolve("run-" + run + "-ABORTED.txt"), failed + System.lineSeparator()
                        + String.join(System.lineSeparator(), main.rows));
                throw failed;
            }
        }
        if (!mode.equals("after")) {
            System.out.println(aggregate(out));
        }
        System.out.println("결과: " + out.toAbsolutePath());
    }

    private void execute(Path out) throws Exception {
        try (LoadEnvironment env = new LoadEnvironment(true)) {
            environment = env;
            Map<String, String> variables = new LinkedHashMap<>(env.serverVariables());
            variables.put("SPRING_MAIL_HOST", "127.0.0.1"); // 메일을 보내는 요청이 없다. 닿을 곳이 없는 주소로 고정한다
            variables.put("SPRING_MAIL_PORT", "1");
            try (PerfServer started = new PerfServer(variables, "1g", out.resolve("server-run-" + run + ".log"),
                    "rf08")) {
                server = started;
                appliedIndex = text("SELECT indexdef FROM pg_indexes WHERE indexname = '" + COMMENT_APPLIED + "'");
                if (!mode.equals("applied")) {
                    before();
                }
                if (mode.equals("applied")) {
                    seedQuiet();
                    seedComments();
                    settle();
                    rows.add(String.join("\t", String.valueOf(run), "0", CANDIDATE, "Flyway 상태", "comment_index_nodes", appliedIndex));
                    Map<String, String> all = quietCases();
                    commentCases(all);
                    readSuite(all, 1);
                } else if (ended) {
                    seedEnded();
                    readSuite(endedCases(), 1);
                } else if (mode.equals("after")) {
                    afterSuite();
                } else if (mode.equals("history")) {
                    seedQuiet();
                    readSuite(quietCases(), 1);
                } else if (mode.equals("history-regress")) {
                    seed();
                    Map<String, String> chats = cases();
                    chats.keySet().removeIf(name -> !name.startsWith("채팅"));
                    readSuite(chats, 2);
                } else if (mode.equals("replace")) {
                    replaceSuite();
                } else {
                    seed();
                    readSuite(cases(), 2);
                    writeSuite("chat_messages", CHAT_INDEX);
                    writeSuite("comments", COMMENT_INDEX);
                }
            }
        }
        Files.write(out.resolve("run-" + run + ".tsv"), rows);
    }

    // ---- 데이터 ----

    /**
     * 채팅 372,100건: 방송 1~3은 10만 건(삭제 5%, 50%, 최신 1만 건 연속 삭제), 4는 만료 2만 건 + 유효 2,100건, 5~504는 100건씩.
     * 댓글 125,000건: 방송 1·2는 5만 건(삭제 5%, 50%), 5~504는 50건씩. 여러 방송의 행이 시간순으로 섞여 저장된다.
     */
    private void seed() throws SQLException {
        members();
        execute("INSERT INTO broadcasts (id, owner_id, title, description, stream_path_id, status, "
                + "active_stream_session_id, started_at, version, created_at, updated_at) SELECT n, " + member("0")
                + ", '측정 방송 ' || n, '', md5('rf08' || n), 'LIVE', gen_random_uuid(), now() - interval '1 hour', 0, "
                + "now(), now() FROM generate_series(1, 504) n");
        String chat = "INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                + "created_at, deleted_at) SELECT b, " + member("n") + ", gen_random_uuid(), 'TEXT', '측정 채팅 메시지 ' || n, t, "
                + "CASE WHEN gone THEN now() END FROM (";
        execute(chat + "SELECT 4 b, n, now() - interval '31 days' + n * interval '1 second' t, false gone "
                + "FROM generate_series(1, 20000) n) s ORDER BY t");
        execute(chat + "SELECT b, n, now() - interval '3 hours' + n * interval '100 milliseconds' + b * interval '1 "
                + "millisecond' t, CASE b WHEN 1 THEN n % 20 = 0 WHEN 2 THEN n % 2 = 0 ELSE n > 90000 END gone "
                + "FROM generate_series(1, 3) b, generate_series(1, 100000) n UNION ALL "
                + "SELECT 4, n, now() - interval '3 hours' + n * interval '4 seconds', n % 20 = 0 "
                + "FROM generate_series(1, 2100) n UNION ALL "
                + "SELECT b, n, now() - interval '3 hours' + n * interval '100 seconds' + b * interval '7 milliseconds', "
                + "n % 20 = 0 FROM generate_series(5, 504) b, generate_series(1, 100) n) s ORDER BY t");
        seedComments();
        settle();
    }

    private void seedComments() throws SQLException {
        execute("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at, deleted_at) "
                + "SELECT b, " + member("n") + ", '측정 댓글 본문입니다 ' || n, 0, t, t, CASE WHEN gone THEN now() END FROM ("
                + "SELECT b, n, now() - interval '1 day' + n * interval '1 second' + b * interval '3 milliseconds' t, "
                + "CASE b WHEN 1 THEN n % 20 = 0 ELSE n % 2 = 0 END gone "
                + "FROM generate_series(1, 2) b, generate_series(1, 50000) n UNION ALL "
                + "SELECT b, n, now() - interval '1 day' + n * interval '1000 seconds' + b * interval '7 milliseconds', "
                + "n % 20 = 0 FROM generate_series(5, 504) b, generate_series(1, 50) n) s ORDER BY t");
    }

    /**
     * 채팅 370,000건: 방송 1은 이틀 전에 끝난 10만 건(삭제 5%, 초당 20건), 그 뒤 방송 2~501에 27만 건(하루 동안 고르게). 모두 보관기간 30일
     * 안이라 만료 삭제 대상이 아니다. 댓글은 없다.
     */
    private void seedEnded() throws SQLException {
        members();
        execute("INSERT INTO broadcasts (id, owner_id, title, description, stream_path_id, status, active_stream_session_id, "
                + "started_at, ended_at, version, created_at, updated_at) SELECT n, " + member("0") + ", '측정 방송 ' || n, '', "
                + "md5('rf08' || n), CASE n WHEN 1 THEN 'ENDED' ELSE 'LIVE' END, gen_random_uuid(), now() - interval '4 days', "
                + "CASE n WHEN 1 THEN now() - interval '2 days' END, 0, now(), now() FROM generate_series(1, 501) n");
        String chat = "INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                + "created_at, deleted_at) SELECT b, " + member("n") + ", gen_random_uuid(), 'TEXT', '측정 채팅 메시지 ' || n, t, "
                + "CASE WHEN n % 20 = 0 THEN now() END FROM (";
        execute(chat + "SELECT 1 b, n, now() - interval '2 days' - (100000 - n) * interval '50 milliseconds' t "
                + "FROM generate_series(1, 100000) n) s ORDER BY t");
        execute(chat + "SELECT 2 + n % 500 b, n, now() - interval '1 day' + n * interval '300 milliseconds' t "
                + "FROM generate_series(1, 270000) n) s ORDER BY t");
        settle();
    }

    /**
     * 채팅 670,000건: 앞선 이틀 동안 방송 2~501의 10만 건 → 방송 1의 10만 건(그 뒤로 새 채팅 없음) → 최근 하루 동안 방송 2~501의 27만 건과 계속
     * 채팅하는 방송 502의 20만 건이 섞인다. 방송 1은 끝난 방송으로 두지만 쿼리에 방송 상태가 없으므로 오래 조용한 LIVE·INTERRUPTED 방송도 같다.
     */
    private void seedQuiet() throws SQLException {
        members();
        execute("INSERT INTO broadcasts (id, owner_id, title, description, stream_path_id, status, active_stream_session_id, "
                + "started_at, ended_at, version, created_at, updated_at) SELECT n, " + member("0") + ", '측정 방송 ' || n, '', "
                + "md5('rf08' || n), CASE n WHEN 1 THEN 'ENDED' ELSE 'LIVE' END, gen_random_uuid(), now() - interval '6 days', "
                + "CASE n WHEN 1 THEN now() - interval '2 days' END, 0, now(), now() FROM generate_series(1, 502) n");
        String chat = "INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, "
                + "created_at, deleted_at) SELECT b, " + member("n") + ", gen_random_uuid(), 'TEXT', '측정 채팅 메시지 ' || n, t, "
                + "CASE WHEN n % 20 = 0 THEN now() END FROM (";
        execute(chat + "SELECT 2 + n % 500 b, n, now() - interval '5 days' + n * interval '1 second' t "
                + "FROM generate_series(1, 100000) n) s ORDER BY t");
        execute(chat + "SELECT 1 b, n, now() - interval '2 days' - (100000 - n) * interval '50 milliseconds' t "
                + "FROM generate_series(1, 100000) n) s ORDER BY t");
        execute(chat + "SELECT 2 + n % 500 b, n, now() - interval '1 day' + n * interval '300 milliseconds' t "
                + "FROM generate_series(1, 270000) n UNION ALL SELECT 502, n, now() - interval '1 day' + n * interval "
                + "'405 milliseconds' FROM generate_series(1, 200000) n) s ORDER BY t");
        settle();
    }

    private Map<String, String> quietCases() throws SQLException {
        Map<String, String> cases = new LinkedHashMap<>();
        for (int b : new int[] {1, 502, 250}) {
            String name = " (" + Map.of(1, "조용한 10만 건", 502, "진행 중 20만 건", 250, "진행 중 740건").get(b) + ")";
            String path = "/api/v1/broadcasts/" + b + "/chats";
            cases.put("최신" + name, path);
            cases.put("둘째 쪽 before" + name, path + "?before=" + nth(b, "DESC", 30));
            cases.put("가장 오래된 쪽 before" + name, path + "?before=" + nth(b, "ASC", 10));
            cases.put("재연결 복구 after" + name, path + "?size=100&after=" + (nth(b, "DESC", 29) - 1)); // 화면이 든 최신 30건부터
        }
        cases.put("중간 before (진행 중 20만 건)", "/api/v1/broadcasts/502/chats?before=" + nth(502, "ASC", 95_000));
        cases.put("중간 after (진행 중 20만 건)", "/api/v1/broadcasts/502/chats?size=100&after=" + nth(502, "ASC", 95_000));
        return cases;
    }

    // ---- 재연결 복구(after) ----

    private static final List<String> AFTER_VARIANTS = List.of("before", "between", "current");
    /** 화면의 복구 한도: 100건씩 10쪽(FE chatRecovery). */
    private static final int RECOVERY_PAGES = 10;

    private void afterSuite() throws Exception {
        seedQuiet();
        // 자동 ANALYZE 기준(10%)에 못 미치는 6만 건을 더한다. 방송 502가 20%, 나머지는 방송 2~501에 고르게
        execute("INSERT INTO chat_messages (broadcast_id, sender_id, client_message_id, message_type, content, created_at, "
                + "deleted_at) SELECT CASE WHEN n % 5 = 0 THEN 502 ELSE 2 + n % 499 END, " + member("n") + ", gen_random_uuid(), "
                + "'TEXT', '측정 채팅 메시지 ' || n, now() - interval '30 minutes' + n * interval '30 milliseconds', CASE WHEN n % 20 = 1 "
                + "THEN now() END FROM generate_series(1, 60000) n ORDER BY n");
        String size = "/chats?size=100&after=";
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("조용한 방송, 짧은 끊김", "/api/v1/broadcasts/1" + size + (nth(1, "DESC", 29) - 1));
        cases.put("진행 중, 짧은 끊김", "/api/v1/broadcasts/502" + size + (nth(502, "DESC", 29) - 1));
        cases.put("진행 중, 먼 커서", "/api/v1/broadcasts/502" + size + nth(502, "DESC", 11_900));
        cases.put("작은 방송, 먼 커서", "/api/v1/broadcasts/260" + size + nth(260, "DESC", 90));
        for (int i = 0; i < serverRounds; i++) {
            for (String variant : AFTER_VARIANTS) {
                server.command("history-query " + variant);
                for (String path : cases.values()) {
                    get(path);
                }
            }
        }
        String analyzed = analyzed();
        afterPass(cases, "통계 낡음");
        requireSame("낡은 통계", analyzed, analyzed()); // 재는 동안 자동 ANALYZE가 돌았으면 낡은 상태가 아니다
        execute("ANALYZE chat_messages");
        afterPass(cases, "통계 갱신");
    }

    private String analyzed() throws SQLException {
        return text("SELECT analyze_count + autoanalyze_count || ' ' || vacuum_count + autovacuum_count FROM "
                + "pg_stat_user_tables WHERE relname = 'chat_messages'");
    }

    private void afterPass(Map<String, String> cases, String state) throws Exception {
        List<String> order = new ArrayList<>(AFTER_VARIANTS);
        java.util.Collections.rotate(order, -(run - 1)); // 회차마다 처음 재는 변형을 바꾸고, 뒤집은 순서로 한 번 더 잰다
        List<String> mirrored = new ArrayList<>(order);
        java.util.Collections.reverse(mirrored);
        order.addAll(mirrored);
        Map<String, String> expected = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            expected.put(entry.getKey(), get(entry.getValue()));
        }
        String far = cases.get("진행 중, 먼 커서");
        String recovered = recover(far);
        for (int position = 1; position <= order.size(); position++) {
            String variant = order.get(position - 1);
            server.command("history-query " + variant);
            for (Map.Entry<String, String> entry : cases.entrySet()) {
                List<Double> millis = new ArrayList<>();
                for (int i = 0; i < warmup + measure; i++) {
                    long start = System.nanoTime();
                    String body = get(entry.getValue());
                    double took = (System.nanoTime() - start) / 1e6;
                    requireSame(variant + "의 응답: " + entry.getKey(), expected.get(entry.getKey()), body);
                    if (i >= warmup) {
                        millis.add(took);
                    }
                }
                row(position, variant, state + "|" + entry.getKey(), "api_p50_ms", quantile(millis, 0.5));
                row(position, variant, state + "|" + entry.getKey(), "api_p95_ms", quantile(millis, 0.95));
            }
            List<Double> whole = new ArrayList<>();
            for (int i = 0; i < 5 + measure / 5; i++) {
                long start = System.nanoTime();
                String body = recover(far);
                double took = (System.nanoTime() - start) / 1e6;
                requireSame(variant + "의 10쪽 복구", recovered, body);
                if (i >= 5) {
                    whole.add(took);
                }
            }
            row(position, variant, state + "|10쪽 복구", "api_p50_ms", quantile(whole, 0.5));
            row(position, variant, state + "|10쪽 복구", "api_p95_ms", quantile(whole, 0.95));
        }
        PlanCapture.requireAllowed("list", PlanCapture.SCENARIO);
        PlanCapture.run(environment::planLogging, capturing, () -> { // 실행 계획은 응답 시간과 다른 구간에서 모은다
            for (String variant : AFTER_VARIANTS) {
                server.command("history-query " + variant);
                for (Map.Entry<String, String> entry : cases.entrySet()) {
                    afterPlans(variant, state + "|" + entry.getKey(), () -> {
                        for (int i = 0; i < 5; i++) {
                            get(entry.getValue());
                        }
                    });
                }
                afterPlans(variant, state + "|10쪽 복구", () -> recover(far));
            }
            return null;
        });
    }

    private interface Requests {
        void send() throws Exception;
    }

    private void afterPlans(String variant, String name, Requests requests) throws Exception {
        int mark = plans().size();
        int from = environment.postgresLog().length();
        requests.send();
        Thread.sleep(LOG_SETTLE.toMillis());
        List<PlanLog.Plan> all = plans();
        List<PlanLog.Plan> plans = all.subList(mark, all.size());
        PlanLog.Plan last = plans.get(plans.size() - 1);
        boolean pages = name.endsWith("10쪽 복구");
        row(0, variant, name, "plans", plans.size());
        row(0, variant, name, "db_ms", pages ? plans.stream().mapToDouble(PlanLog.Plan::totalTimeMs).sum()
                : quantile(plans.stream().map(PlanLog.Plan::totalTimeMs).toList(), 0.5));
        row(0, variant, name, "buffers", pages ? plans.stream().mapToLong(p -> p.sharedHit() + p.sharedRead()).sum()
                : last.sharedHit() + last.sharedRead());
        row(0, variant, name, "found_rows", pages ? plans.stream().mapToLong(PlanLog.Plan::scanActualRows).sum()
                : last.scanActualRows());
        row(0, variant, name, "filtered_rows", pages ? plans.stream().mapToLong(PlanLog.Plan::rowsRemovedByFilter).sum()
                : last.rowsRemovedByFilter());
        Matcher sort = Pattern.compile("\"Sort Method\": \"([^\"]+)\"").matcher(environment.postgresLog().substring(from));
        rows.add(String.join("\t", String.valueOf(run), "0", variant, name, "nodes", String.join(" → ", last.nodes())
                + (sort.find() ? " [" + sort.group(1) + "]" : "")));
        if (name.contains("먼 커서")) {
            rows.add(String.join("\t", String.valueOf(run), "0", variant, name, "sql", last.queryText()));
        }
    }

    /** 화면처럼 다음 커서를 따라 최대 10쪽을 이어 읽은 본문. */
    private String recover(String first) throws Exception {
        StringBuilder all = new StringBuilder();
        String path = first;
        for (int page = 0; page < RECOVERY_PAGES; page++) {
            String body = get(path);
            all.append(body);
            Matcher next = CURSOR.matcher(body);
            if (!next.find()) {
                throw new IllegalStateException("복구할 메시지가 " + RECOVERY_PAGES + "쪽보다 적다: " + page);
            }
            path = first.substring(0, first.lastIndexOf('=') + 1) + next.group(1);
        }
        return all.toString();
    }

    private long nth(int broadcast, String order, int skip) throws SQLException {
        return single("SELECT id FROM chat_messages WHERE broadcast_id = " + broadcast + " AND deleted_at IS NULL ORDER BY id "
                + order + " OFFSET " + skip + " LIMIT 1");
    }

    // ---- 댓글 인덱스 교체 ----

    private void replaceSuite() throws Exception {
        seed();
        execute("INSERT INTO broadcasts (id, owner_id, title, description, stream_path_id, status, active_stream_session_id, "
                + "started_at, version, created_at, updated_at) SELECT 505, " + member("0") + ", '측정 방송 505', '', "
                + "md5('rf08505'), 'LIVE', gen_random_uuid(), now() - interval '1 hour', 0, now(), now()");
        execute("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at, deleted_at) SELECT "
                + "505, " + member("n") + ", '측정 댓글 본문입니다 ' || n, 0, t, t, CASE WHEN n % 20 = 0 THEN now() END FROM (SELECT n, "
                + "now() - interval '1 day' + n * interval '80 seconds' t FROM generate_series(1, 1000) n) s ORDER BY t");
        settle();
        Map<String, String> comments = cases();
        comments.keySet().removeIf(name -> !name.startsWith("댓글"));
        comments.put("댓글 첫 페이지 (1,000건 방송)", "/api/v1/broadcasts/505/comments?size=20&page=0");
        comments.put("댓글 마지막 페이지 (1,000건 방송)", "/api/v1/broadcasts/505/comments?size=20&page=47");
        readSuite(comments, 2);

        // 정리(VACUUM)가 따라오지 못한 상태: 행의 5%를 지우고 5%를 고치고 5%를 더한다. 가시성 정보가 낡아 Index Only Scan도 힙을 읽는다
        execute("UPDATE comments SET deleted_at = now() WHERE deleted_at IS NULL AND id % 20 = 7");
        execute("UPDATE comments SET content = content || ' 고침', updated_at = now(), version = version + 1 WHERE deleted_at IS "
                + "NULL AND id % 20 = 11");
        execute("INSERT INTO comments (broadcast_id, author_id, content, version, created_at, updated_at) SELECT "
                + "CASE WHEN n % 5 < 2 THEN 1 WHEN n % 5 < 4 THEN 2 ELSE 5 + n % 501 END, " + member("n")
                + ", '새 댓글 ' || n, 0, now(), now() FROM generate_series(1, 6300) n");
        execute("ANALYZE comments"); // 힙 비교에 쓰는 가시성 수치를 바뀐 상태로 맞춘다. VACUUM은 하지 않는다
        Map<String, String> dirty = new LinkedHashMap<>();
        comments.forEach((name, path) -> dirty.put(name + AFTER_WRITES, path));
        readSuite(dirty, 2);
        writeSuite("comments", COMMENT_INDEX);
        postSuite();
    }

    /** 댓글 작성 API 한 건. 회원 20명이 번갈아 하나씩 쓴다. 두 변형이 같은 테이블에 이어 쓰므로 ABBA 순서로 늘어난 행의 영향을 나눈다. */
    private void postSuite() throws Exception {
        List<String> cookies = new ArrayList<>();
        long first = single("SELECT min(id) FROM members");
        HttpResponse<String> csrf = http.send(HttpRequest.newBuilder(uri("/api/v1/auth/csrf")).build(),
                HttpResponse.BodyHandlers.ofString());
        String token = csrf.headers().allValues("Set-Cookie").stream().filter(c -> c.startsWith("XSRF-TOKEN="))
                .map(c -> c.substring("XSRF-TOKEN=".length(), c.indexOf(';'))).findFirst().orElseThrow();
        for (int i = 0; i < 20; i++) {
            cookies.add("XSRF-TOKEN=" + token + "; " + AuthCookieNames.ACCESS_TOKEN + "=" + server.command("token " + (first + i)));
        }
        List<String> order = PairedRuns.order(run, BASE, CANDIDATE);
        for (int position = 1; position <= order.size(); position++) {
            String variant = order.get(position - 1);
            apply(variant);
            List<Double> millis = new ArrayList<>();
            for (int i = 0; i < warmup + measure; i++) {
                HttpRequest post = HttpRequest.newBuilder(uri("/api/v1/broadcasts/1/comments"))
                        .header("Origin", LoadEnvironment.ORIGIN).header("Cookie", cookies.get(i % cookies.size()))
                        .header("X-XSRF-TOKEN", token).header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"content\":\"새 댓글 " + i + "\",\"expectedMemberId\":"
                                + (first + i % cookies.size()) + "}")).build();
                long start = System.nanoTime();
                HttpResponse<String> response = http.send(post, HttpResponse.BodyHandlers.ofString());
                double elapsed = (System.nanoTime() - start) / 1e6;
                if (response.statusCode() != 201) {
                    throw new IllegalStateException("시스템 실패: 댓글 작성 응답 " + response.statusCode() + " " + shorten(response.body()));
                }
                if (i >= warmup) {
                    millis.add(elapsed);
                }
            }
            row(position, variant, "댓글 작성 API", "p50_ms", quantile(millis, 0.5));
            row(position, variant, "댓글 작성 API", "p95_ms", quantile(millis, 0.95));
            drop(variant);
        }
    }

    private Map<String, String> endedCases() throws Exception {
        String path = "/api/v1/broadcasts/1/chats";
        Matcher next = CURSOR.matcher(get(path));
        if (!next.find()) {
            throw new IllegalStateException("끝난 방송의 다음 커서가 없다");
        }
        Map<String, String> cases = new LinkedHashMap<>();
        cases.put("끝난 방송 최신", path);
        cases.put("끝난 방송 둘째 쪽", path + "?before=" + next.group(1));
        return cases;
    }

    private void members() throws SQLException {
        execute("INSERT INTO members (username, password_hash, email, email_verified, nickname, role, account_type, "
                + "account_status, created_at, updated_at) SELECT 'rf08_' || n, 'x', 'rf08_' || n || '@example.com', true, "
                + "'회원' || n, 'USER', 'LOCAL', 'ACTIVE', now(), now() FROM generate_series(1, 100) n");
    }

    private void settle() throws SQLException {
        for (String table : List.of("chat_messages", "comments")) { // 측정 중에 자동 정리가 힙을 바꾸지 않게 한다
            execute("ALTER TABLE " + table + " SET (autovacuum_enabled = false)");
            execute("VACUUM ANALYZE " + table);
        }
        execute("ANALYZE broadcasts");
        execute("ANALYZE members");
    }

    private static String member(String n) {
        return "(SELECT min(id) FROM members) + (" + n + ") % 100";
    }

    private Map<String, String> cases() throws SQLException {
        Map<String, String> cases = new LinkedHashMap<>();
        String[] shapes = {"", "삭제 5%", "삭제 50%", "최신 1만 건 삭제"};
        for (int b = 1; b <= 3; b++) {
            String path = "/api/v1/broadcasts/" + b + "/chats";
            long middle = single("SELECT id FROM chat_messages WHERE broadcast_id = " + b + " ORDER BY id OFFSET 50000 LIMIT 1");
            cases.put("채팅 최신 (" + shapes[b] + ")", path);
            cases.put("채팅 중간 before (" + shapes[b] + ")", path + "?before=" + middle);
            if (b < 3) {
                cases.put("채팅 중간 after (" + shapes[b] + ")", path + "?after=" + middle);
            }
        }
        cases.put("채팅 만료 경계 before", "/api/v1/broadcasts/4/chats?before=" + single("SELECT id FROM chat_messages WHERE "
                + "broadcast_id = 4 AND created_at > now() - interval '1 day' ORDER BY id OFFSET 10 LIMIT 1"));
        cases.put("채팅 최신 (100건 방송)", "/api/v1/broadcasts/250/chats");
        commentCases(cases);
        return cases;
    }

    private void commentCases(Map<String, String> cases) throws SQLException {
        String[] shapes = {"", "삭제 5%", "삭제 50%"};
        for (int b = 1; b <= 2; b++) {
            long pages = (single("SELECT count(*) FROM comments WHERE broadcast_id = " + b + " AND deleted_at IS NULL")
                    + 19) / 20;
            String path = "/api/v1/broadcasts/" + b + "/comments?size=20&page=";
            cases.put("댓글 첫 페이지 (" + shapes[b] + ")", path + 0);
            cases.put("댓글 중간 페이지 (" + shapes[b] + ")", path + pages / 2);
            cases.put("댓글 마지막 페이지 (" + shapes[b] + ")", path + (pages - 1));
        }
        cases.put("댓글 첫 페이지 (50건 방송)", "/api/v1/broadcasts/250/comments?size=20&page=0");
    }

    // ---- 읽기 ----

    private void readSuite(Map<String, String> cases, long walked) throws Exception {
        for (int round = 0; round < serverRounds; round++) { // 첫 변형이 JIT 예열 비용을 떠안지 않게 한다. 기록하지 않는다
            for (String path : cases.values()) {
                get(path);
            }
        }
        Map<String, String> expected = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : cases.entrySet()) {
            expected.put(entry.getKey(), get(entry.getValue()));
        }
        String cursors = walk(walked);
        String heap = heap();
        String indexes = indexes();
        boolean applied = mode.equals("applied"); // 첫 구간과 실행 계획은 Flyway가 만든 상태 그대로에서 잰다
        if (applied) {
            explain(CANDIDATE, cases);
        }
        List<String> order = PairedRuns.order(applied ? 2 : run, BASE, CANDIDATE);
        for (int position = 1; position <= order.size(); position++) {
            String variant = order.get(position - 1);
            apply(variant);
            requireSame("읽기 테이블의 힙", heap, heap());
            for (Map.Entry<String, String> entry : cases.entrySet()) {
                for (int i = 0; i < warmup; i++) {
                    get(entry.getValue());
                }
                List<Double> millis = new ArrayList<>();
                for (int i = 0; i < measure; i++) {
                    long start = System.nanoTime();
                    String body = get(entry.getValue());
                    millis.add((System.nanoTime() - start) / 1e6);
                    requireSame(variant + "의 응답: " + entry.getKey(), expected.get(entry.getKey()), body);
                }
                row(position, variant, entry.getKey(), "p50_ms", quantile(millis, 0.5));
                row(position, variant, entry.getKey(), "p95_ms", quantile(millis, 0.95));
            }
            drop(variant);
        }
        for (String variant : List.of(BASE, CANDIDATE)) { // 실행 계획과 커서 따라가기는 응답 시간과 섞지 않는다
            apply(variant);
            requireSame(variant + "의 커서 순회", cursors, walk(walked));
            if (!applied || variant.equals(BASE)) {
                explain(variant, cases);
            }
            if (ended) {
                cause(variant);
            }
            drop(variant);
        }
        requireSame("측정 뒤 인덱스 구성", indexes, indexes());
        requireSame("측정 뒤 힙", heap, heap());
    }

    /** 최신부터 커서를 따라 20쪽(쪽마다 100건)을 이어 읽은 본문 전체. */
    private String walk(long broadcast) throws Exception {
        StringBuilder all = new StringBuilder();
        String cursor = "";
        for (int page = 0; page < 20; page++) {
            String body = get("/api/v1/broadcasts/" + broadcast + "/chats?size=100" + cursor);
            all.append(body);
            Matcher next = CURSOR.matcher(body);
            if (!next.find()) {
                throw new IllegalStateException("다음 커서가 없다: " + page + "쪽");
            }
            cursor = "&before=" + next.group(1);
        }
        return all.toString();
    }

    private void explain(String variant, Map<String, String> cases) throws Exception {
        PlanCapture.requireAllowed("list", PlanCapture.SCENARIO);
        PlanCapture.run(environment::planLogging, capturing, () -> {
            for (Map.Entry<String, String> entry : cases.entrySet()) {
                int mark = plans().size();
                for (int i = 0; i < 3; i++) {
                    get(entry.getValue());
                }
                Thread.sleep(LOG_SETTLE.toMillis());
                List<PlanLog.Plan> all = plans();
                Map<Boolean, List<PlanLog.Plan>> byKind = new TreeMap<>();
                all.subList(mark, all.size()).forEach(plan -> byKind.computeIfAbsent(plan.countQuery(),
                        kind -> new ArrayList<>()).add(plan));
                if (byKind.isEmpty()) {
                    throw new IllegalStateException("계획 로그가 생기지 않았다: " + entry.getKey());
                }
                byKind.forEach((count, list) -> {
                    String kind = count ? "count" : "list";
                    row(0, variant, entry.getKey(), kind + "_exec_ms",
                            quantile(list.stream().map(PlanLog.Plan::totalTimeMs).toList(), 0.5));
                    PlanLog.Plan last = list.get(list.size() - 1);
                    row(0, variant, entry.getKey(), kind + "_buffers", last.sharedHit() + last.sharedRead());
                    row(0, variant, entry.getKey(), kind + "_filtered", last.rowsRemovedByFilter());
                    rows.add(String.join("\t", String.valueOf(run), "0", variant, entry.getKey(), kind + "_nodes",
                            String.join(" → ", last.nodes())));
                    row(0, variant, entry.getKey(), kind + "_heap_fetches", last.heapFetches());
                    if (ended || mode.startsWith("history")) {
                        estimates(variant, entry.getKey(), last);
                        lastSql = entry.getValue().contains("?") ? lastSql : last.queryText();
                    }
                });
            }
            return null;
        });
    }

    /** 플래너의 예상과 실제. 읽는 노드의 예상 행 수는 LIMIT 없이 조건에 맞는 전체, 실제 행 수는 LIMIT으로 멈출 때까지 찾은 행이다. */
    private void estimates(String variant, String name, PlanLog.Plan plan) {
        row(0, variant, name, "list_cost", plan.totalCost());
        row(0, variant, name, "list_scan_plan_rows", plan.scanPlanRows());
        row(0, variant, name, "list_scan_actual_rows", plan.scanActualRows());
    }

    /** 계획 선택의 근거: 플래너가 쓰는 통계와 실제 분포, 그리고 기본 키를 못 쓰게 한 대조군. */
    private void cause(String variant) throws Exception {
        note(variant, "통계_nodes", text("SELECT format('추정 전체 행 %s, broadcast_id: 서로 다른 값 %s, 방송 1의 비율 %s, 저장 순서 상관 %s', "
                + "c.reltuples, s.n_distinct, (s.most_common_freqs)[array_position(s.most_common_vals::text::bigint[], 1)], "
                + "s.correlation) FROM pg_class c, pg_stats s WHERE c.relname = 'chat_messages' AND s.tablename = "
                + "'chat_messages' AND s.attname = 'broadcast_id'"));
        note(variant, "분포_nodes", text("SELECT format('방송 1의 조회 대상 %s건, 그 최신 메시지보다 뒤에 저장된 메시지 %s건', "
                + "count(*) FILTER (WHERE broadcast_id = 1 AND deleted_at IS NULL), count(*) FILTER (WHERE id > (SELECT max(id) "
                + "FROM chat_messages WHERE broadcast_id = 1 AND deleted_at IS NULL))) FROM chat_messages"));
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            db.setAutoCommit(false);
            sql.execute("ALTER TABLE chat_messages DROP CONSTRAINT chat_messages_pkey");
            try (PreparedStatement query = db.prepareStatement("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) "
                    + lastSql.replaceAll("\\$\\d+", "?"))) {
                query.setLong(1, 1);
                query.setObject(2, OffsetDateTime.now().minusDays(30));
                query.setInt(3, 31);
                try (ResultSet result = query.executeQuery()) {
                    result.next();
                    PlanLog.Plan plan = PlanLog.parse("duration: 0 ms  plan:\n" + result.getString(1)).get(0);
                    note(variant, "대조군_nodes", String.format(Locale.ROOT, "%s, 비용 %.2f, 예상 %d행, 버퍼 %d, 걸러 낸 행 %d, %.3fms",
                            String.join(" → ", plan.nodes()), plan.totalCost(), plan.scanPlanRows(),
                            plan.sharedHit() + plan.sharedRead(), plan.rowsRemovedByFilter(), plan.totalTimeMs()));
                }
            } finally {
                db.rollback();
            }
        }
    }

    private void note(String variant, String metric, String value) {
        rows.add(String.join("\t", String.valueOf(run), "0", variant, "끝난 방송 최신", metric, value));
    }

    private List<PlanLog.Plan> plans() {
        return PlanLog.parse(environment.postgresLog()).stream().filter(plan -> {
            String sql = plan.queryText().toLowerCase();
            return sql.contains(" from chat_messages") || sql.contains(" from comments");
        }).toList();
    }

    // ---- 쓰기 ----

    /** 매번 읽기 테이블을 새로 복사해 같은 힙·같은 삭제 분포에서 시작한다. 앞 반복의 죽은 행이 다음 측정에 남지 않는다. */
    private void writeSuite(String table, String index) throws SQLException {
        String copy = "rf08_write";
        boolean chat = table.equals("chat_messages");
        String columns = chat ? "id, broadcast_id, sender_id, client_message_id, message_type, content, created_at"
                : "id, broadcast_id, author_id, content, version, created_at, updated_at";
        List<String> order = PairedRuns.order(run, BASE, CANDIDATE);
        String start = null;
        for (int position = 1; position <= order.size(); position++) {
            String variant = order.get(position - 1);
            execute("CREATE TABLE " + copy + " (LIKE " + table + " INCLUDING ALL)");
            execute("ALTER TABLE " + copy + " SET (autovacuum_enabled = false)");
            execute("INSERT INTO " + copy + " OVERRIDING SYSTEM VALUE SELECT * FROM " + table + " ORDER BY id");
            if (variant.equals(CANDIDATE)) {
                if (mode.equals("replace")) { // 복사하면서 따라온 기존 인덱스를 뺀다
                    execute("DROP INDEX " + text("SELECT indexname FROM pg_indexes WHERE tablename = '" + copy
                            + "' AND indexdef LIKE '%created_at DESC%'"));
                }
                execute(definition(index, copy, index + "_w"));
            }
            if (mode.equals("replace")) { // 기존 인덱스만 행을 넣으며 커지지 않게, 두 구성 모두 새로 만든 인덱스에서 시작한다
                execute("REINDEX TABLE " + copy);
            }
            execute("VACUUM ANALYZE " + copy);
            String heap = heap(copy);
            start = start == null ? heap : start;
            requireSame("쓰기 테이블의 시작 힙", start, heap);
            if (variant.equals(CANDIDATE)) {
                row(position, variant, "쓰기 " + table, "index_kib", single("SELECT pg_relation_size('" + index + "_w') / 1024"));
            }
            row(position, variant, "쓰기 " + table, "all_indexes_kib", single("SELECT pg_indexes_size('" + copy + "') / 1024"));
            long next = single("SELECT max(id) FROM " + copy) + 1;
            // 지울 행을 미리 골라 둔다. 고르는 시간이 삭제 시간에 섞이지 않게 한다
            execute("CREATE TABLE rf08_targets AS SELECT id, (row_number() OVER (ORDER BY id % 7919, id) - 1) / " + WRITE_ROWS
                    + " AS batch FROM " + copy + " WHERE deleted_at IS NULL ORDER BY id % 7919, id LIMIT "
                    + WRITE_ROWS * (WRITE_BATCHES + 1) * 2);
            execute("ANALYZE rf08_targets");
            List<Double> inserts = new ArrayList<>();
            List<Double> deletes = new ArrayList<>();
            List<Double> edits = new ArrayList<>();
            for (int batch = 0; batch <= WRITE_BATCHES; batch++) { // 첫 묶음은 예열이다
                long from = next + (long) batch * WRITE_ROWS;
                String values = chat ? "n, 1 + n % 504, 1 + n % 100, gen_random_uuid(), 'TEXT', '새 채팅 메시지 ' || n, clock_timestamp()"
                        : "n, 1 + n % 504, 1 + n % 100, '새 댓글 ' || n, 0, clock_timestamp(), clock_timestamp()";
                double insert = timed("INSERT INTO " + copy + " (" + columns + ") OVERRIDING SYSTEM VALUE SELECT " + values
                        + " FROM generate_series(" + from + ", " + (from + WRITE_ROWS - 1) + ") n");
                // 저장된 지 오래된 행을 방송에 고르게 삭제한다. 묶음마다 다른 행이다
                double delete = timed("UPDATE " + copy + " SET deleted_at = now() FROM rf08_targets t WHERE " + copy
                        + ".id = t.id AND t.batch = " + batch);
                // 본문 수정은 지우지 않은 다른 행에 한다
                double edit = chat ? 0 : timed("UPDATE " + copy + " SET content = '고친 댓글', updated_at = now(), version = version "
                        + "+ 1 FROM rf08_targets t WHERE " + copy + ".id = t.id AND t.batch = " + (WRITE_BATCHES + 1 + batch));
                if (batch > 0) {
                    edits.add(edit * 1_000 / WRITE_ROWS);
                    inserts.add(insert * 1_000 / WRITE_ROWS);
                    deletes.add(delete * 1_000 / WRITE_ROWS);
                }
            }
            row(position, variant, "쓰기 " + table, "insert_us_per_row", quantile(inserts, 0.5));
            row(position, variant, "쓰기 " + table, "delete_us_per_row", quantile(deletes, 0.5));
            if (!chat) {
                row(position, variant, "쓰기 " + table, "edit_us_per_row", quantile(edits, 0.5));
            }
            execute("DROP TABLE " + copy);
            execute("DROP TABLE rf08_targets");
        }
    }

    // ---- 인덱스·힙 ----

    static String definition(String index, String table, String name) {
        return "CREATE INDEX " + name + " ON " + table + (index.equals(CHAT_INDEX) ? " (broadcast_id, id)"
                : " (broadcast_id, created_at DESC, id DESC)") + " WHERE deleted_at IS NULL";
    }

    /** 변경 전 상태: 옛 댓글 인덱스와 변경 전 채팅 쿼리. */
    private void before() throws SQLException {
        execute("DROP INDEX " + COMMENT_APPLIED);
        execute("CREATE INDEX " + COMMENT_CURRENT + " ON comments (broadcast_id, created_at DESC, id DESC)");
        execute("ANALYZE comments");
        server.command("history-query before");
    }

    private void apply(String variant) throws SQLException {
        if (mode.equals("applied")) {
            if (variant.equals(BASE)) {
                before();
            }
            return;
        }
        if (mode.startsWith("history")) {
            server.command("history-query " + (variant.equals(CANDIDATE) ? "current" : "before"));
            return;
        }
        if (mode.equals("replace")) {
            if (variant.equals(CANDIDATE)) {
                execute("DROP INDEX " + COMMENT_CURRENT);
                execute(definition(COMMENT_INDEX, "comments", COMMENT_INDEX));
            }
            execute("ANALYZE comments");
            if (indexes().contains(COMMENT_CURRENT) == indexes().contains(COMMENT_INDEX)) {
                throw new IllegalStateException("변형 " + variant + "의 인덱스 구성이 다르다: " + indexes());
            }
            return;
        }
        if (variant.equals(CANDIDATE)) {
            execute(definition(CHAT_INDEX, "chat_messages", CHAT_INDEX));
            execute(definition(COMMENT_INDEX, "comments", COMMENT_INDEX));
        }
        execute("ANALYZE chat_messages");
        execute("ANALYZE comments");
        boolean present = indexes().contains(CHAT_INDEX) && indexes().contains(COMMENT_INDEX);
        if (present != variant.equals(CANDIDATE)) {
            throw new IllegalStateException("변형 " + variant + "의 인덱스 구성이 다르다: " + indexes());
        }
    }

    private void drop(String variant) throws SQLException {
        if (mode.equals("applied")) {
            if (variant.equals(BASE)) {
                execute("DROP INDEX " + COMMENT_CURRENT);
                execute(appliedIndex);
                execute("ANALYZE comments");
                server.command("history-query current");
            }
            return;
        }
        if (mode.startsWith("history")) {
            server.command("history-query before");
            return;
        }
        if (mode.equals("replace")) {
            if (variant.equals(CANDIDATE)) {
                execute("DROP INDEX " + COMMENT_INDEX);
                execute("CREATE INDEX " + COMMENT_CURRENT + " ON comments (broadcast_id, created_at DESC, id DESC)");
            }
            return;
        }
        if (variant.equals(CANDIDATE)) {
            execute("DROP INDEX " + CHAT_INDEX);
            execute("DROP INDEX " + COMMENT_INDEX);
        }
    }

    private String indexes() throws SQLException {
        return text("SELECT string_agg(indexname, ',' ORDER BY indexname) FROM pg_indexes WHERE tablename IN "
                + "('chat_messages', 'comments')");
    }

    private String heap() throws SQLException {
        return heap("chat_messages") + " / " + heap("comments");
    }

    private String heap(String table) throws SQLException {
        return text("SELECT pg_relation_size('" + table + "') || ' ' || relallvisible FROM pg_class WHERE relname = '"
                + table + "'");
    }

    static void requireSame(String what, String expected, String actual) {
        if (!expected.equals(actual)) {
            throw new IllegalStateException(what + "이(가) 처음과 다르다: " + shorten(expected) + " → " + shorten(actual));
        }
    }

    private static String shorten(String text) {
        return text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }

    // ---- 공통 ----

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + server.port() + path);
    }

    private String get(String path) throws Exception {
        PlanCapture.requireRequestAllowed(capturing.get(), "GET", path);
        HttpResponse<String> response = PerfBaselineMain.sendWithin(http, HttpRequest.newBuilder(URI.create(
                "http://127.0.0.1:" + server.port() + path)).build(), Duration.ofSeconds(30));
        if (response.statusCode() != 200) {
            throw new IllegalStateException("시스템 실패: " + path + " 응답 " + response.statusCode());
        }
        return response.body();
    }

    private void execute(String statement) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            sql.execute(statement);
        }
    }

    private double timed(String statement) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement()) {
            long start = System.nanoTime();
            sql.execute(statement);
            return (System.nanoTime() - start) / 1e6;
        }
    }

    private long single(String query) throws SQLException {
        return Long.parseLong(text(query));
    }

    private String text(String query) throws SQLException {
        try (Connection db = environment.connect(); Statement sql = db.createStatement();
                ResultSet row = sql.executeQuery(query)) {
            row.next();
            return row.getString(1);
        }
    }

    private void row(int position, String variant, String name, String metric, double value) {
        rows.add(String.join("\t", String.valueOf(run), String.valueOf(position), variant, name, metric,
                String.format(Locale.ROOT, "%.4f", value)));
    }

    /** 최근접 순위 분위수. */
    static double quantile(List<Double> values, double p) {
        List<Double> sorted = values.stream().sorted().toList();
        return sorted.get(Math.max(0, (int) Math.ceil(sorted.size() * p) - 1));
    }

    // ---- 집계 ----

    /** 폴더의 {@code run-<회차>.tsv}를 모아 경우·지표마다 회차별 변화율의 중앙값을 표로 만든다. */
    static String aggregate(Path directory) throws Exception {
        Map<String, PairedRuns> paired = new LinkedHashMap<>();
        Map<String, String> nodes = new LinkedHashMap<>();
        List<Path> files;
        try (Stream<Path> found = Files.list(directory)) {
            files = found.filter(file -> file.getFileName().toString().matches("run-\\d+\\.tsv")).sorted().toList();
        }
        for (Path file : files) {
            for (String line : Files.readAllLines(file)) {
                String[] v = line.split("\t");
                String key = v[3] + " | " + v[4];
                if (v[4].endsWith("_nodes")) {
                    nodes.merge(key + " | " + v[2], v[5], (a, b) -> a.contains(b) ? a : a + " / " + b);
                } else if (!v[4].equals("index_kib")) {
                    paired.computeIfAbsent(key, k -> new PairedRuns()).add(Integer.parseInt(v[0]),
                            Integer.parseInt(v[1]), v[2].equals(CANDIDATE), Double.parseDouble(v[5]));
                } else {
                    nodes.putIfAbsent(key + " | " + v[2], v[5]);
                }
            }
        }
        StringBuilder table = new StringBuilder("회차 " + files.size() + "개\n\n| 경우 | 지표 | 전 중앙값 (최소~최대) | 후 중앙값 (최소~최대) | "
                + "변화율 중앙값 | 회차별 변화율 | 위치 차이 최대 | 재검토 |\n| --- | --- | --- | --- | --- | --- | --- | --- |\n");
        paired.forEach((key, runs) -> {
            PairedRuns.Result r = runs.result();
            double position = runs.positionDifferences().stream().mapToDouble(Math::abs).max().orElse(0);
            table.append(String.format(Locale.ROOT, "| %s | %.3f (%.3f~%.3f) | %.3f (%.3f~%.3f) | %+.1f%% | %s | %.1f%% | %s |%n",
                    key, r.before().median(), r.before().min(), r.before().max(), r.after().median(), r.after().min(),
                    r.after().max(), r.medianChange(), r.changes().stream().map(c -> String.format(Locale.ROOT, "%+.1f", c))
                            .toList(), position, r.needsReview() ? "대상" : ""));
        });
        table.append("\n실행 계획 노드와 인덱스 크기\n\n");
        nodes.forEach((key, value) -> table.append("- ").append(key).append(": ").append(value).append('\n'));
        return table.toString();
    }
}
