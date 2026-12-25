package perfload;

import com.yhs.livestreaming.LiveStreamingApplication;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.member.app.cleanup.CleanupResult;
import com.yhs.livestreaming.member.app.cleanup.PendingMemberCleanupService;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.streaming.app.StreamSessionRepository;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import jakarta.persistence.EntityManagerFactory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.scheduling.config.ScheduledTaskHolder;

/**
 * 성능 기준선용 서버(RF-D011·RF-D012). 실제 애플리케이션을 perf 프로파일로 별도 프로세스에 띄우고 표준 입력 명령에 답한다. 운영 코드·인가
 * 규칙은 그대로 쓰고, 측정 보조 명령만 이 클래스에 있다. 앱·관리 포트 모두 127.0.0.1에만 연다. 표준 입력이 닫히면 스스로 끝난다.
 *
 * <ul>
 *   <li>{@code hash <비밀번호>}: 운영 {@link PasswordHasher}로 만든 해시. 측정용 회원을 DB에 직접 넣을 때 쓴다(로그인 정책은 그대로 거친다).
 *   <li>{@code stats-reset}·{@code stats}: Hibernate Statistics를 비우고 읽는다(요청당 SQL 수, RF-D007).
 * </ul>
 */
public final class PerfServerMain {

    /** 로그와 섞이지 않게 명령의 답 앞에 붙인다. */
    static final String REPLY = "##perfload ";

    /**
     * 측정 중 다른 SQL이 섞이지 않도록 끄는 주기 작업(RF-D011 (3)). MediaMTX 없이 띄우므로 송출 없는 LIVE 방송을 끝내는 작업도 꺼야 한다.
     * 결과 보고서에 그대로 남긴다.
     */
    static final List<String> SCHEDULERS_OFF = List.of("--broadcast.auto-end.enabled=false",
            "--broadcast.reconciliation.enabled=false", "--streaming.reconciliation.enabled=false",
            "--donation.reconciliation.enabled=false", "--donation.outbox.enabled=false",
            "--chat.presence.enabled=false",
            "--chat.retention.cleanup.enabled=false", "--member.cleanup.enabled=false");

    /**
     * 명령줄 인자로 고정하는 측정 격리 설정(RF-D012·RF-D018 (3)). 명령줄 인자는 Spring 설정 출처 중 가장 우선하므로 환경변수·설정 파일이
     * 관리 포트 주소·노출 범위와 프로파일을 바꾸지 못한다. 값은 application-perf.yml과 같다(PerfServerIsolationTest가 확인). 관리 포트
     * 번호는 경계가 아니라 고정하지 않는다. 저장소 대상은 PerfServer가 고정한다.
     */
    static final List<String> PINNED = List.of("--spring.profiles.active=perf", "--server.address=127.0.0.1",
            "--server.port=0", "--management.server.address=127.0.0.1",
            "--management.endpoints.web.exposure.include=health,metrics");

    /** 서버 고정 시나리오 이름을 넘기는 인자. Spring에는 넘기지 않는다. */
    static final String SCENARIO_ARGUMENT = "--perfload.scenario=";
    /**
     * RF-04 서버 고정 시나리오(④ 설계 DQ1). 측정 도구는 이름만 넘기고 값은 여기 상수로만 정한다. {@code --server-env} 허용 목록
     * (RF-D017 (3))은 넓히지 않는다. 주기 작업 설정을 덮어쓰는 시나리오는 {@link #SCHEDULERS_OFF}를 대신하는 전체 목록을 쓴다(명령줄에
     * 같은 키가 두 번 오면 Spring이 값을 이어 붙인다).
     */
    static final List<String> SCENARIOS = List.of("baseline", "pool-5", "pool-20", "pool-40", "scheduler-1",
            "scheduler-2", PerfServerMain.RF07_SCENARIO, "rf08");
    /**
     * RF-07 RF-F48·F49 시나리오(RF-D026 (4)·(6)): 주기 작업을 모두 끄고 MediaMTX Control API를 측정 도구의 루프백 대역
     * ({@link MediaMtxDouble#BASE_URL})으로 고정한다. 대사는 꺼 두고 측정 도구가 Repository 명령으로만 부른다.
     */
    static final String RF07_SCENARIO = "rf07-media";
    /** scheduler 시나리오의 대기 회원 정리 주기. 운영 기본값(1시간)보다 짧게 줄인 측정 조건이다(④ 설계 추가 조건 3). */
    static final String SCHEDULER_CLEANUP_INTERVAL = "PT10S";

    /** 대사 배치 크기와 첫 커서(StreamReconciliationService의 BATCH·FIRST와 같은 값). */
    static final int RECONCILE_BATCH = 100;
    static final UUID FIRST = new UUID(0, 0);

    private PerfServerMain() {
    }

    static List<String> scenarioOptions(String scenario) {
        if (!SCENARIOS.contains(scenario)) {
            throw new IllegalArgumentException("알 수 없는 서버 시나리오: " + scenario + " (허용: " + SCENARIOS + ")");
        }
        if (scenario.startsWith("pool-")) {
            List<String> options = new ArrayList<>(SCHEDULERS_OFF);
            options.add("--spring.datasource.hikari.maximum-pool-size=" + scenario.substring("pool-".length()));
            return List.copyOf(options);
        }
        if (scenario.equals(RF07_SCENARIO)) {
            List<String> options = new ArrayList<>(SCHEDULERS_OFF);
            options.add("--streaming.mediamtx.api-base-url=" + MediaMtxDouble.BASE_URL);
            return List.copyOf(options);
        }
        if (scenario.startsWith("scheduler-")) {
            // 공용 스케줄러(taskScheduler)를 쓰는 세 작업만 켠다. 대사는 MediaMTX·Toss가 없어 끈다
            return List.of("--broadcast.auto-end.enabled=true", "--broadcast.reconciliation.enabled=false",
                    "--streaming.reconciliation.enabled=false", "--donation.reconciliation.enabled=false",
                    "--donation.outbox.enabled=false", "--chat.presence.enabled=true",
                    "--chat.retention.cleanup.enabled=false", "--member.cleanup.enabled=true",
                    "--member.cleanup.interval=" + SCHEDULER_CLEANUP_INTERVAL,
                    "--spring.task.scheduling.pool.size=" + scenario.substring("scheduler-".length()));
        }
        return SCHEDULERS_OFF;
    }

    public static void main(String[] args) throws Exception {
        List<String> options = new ArrayList<>();
        String scenario = "baseline";
        for (String arg : Arrays.asList(args)) {
            if (arg.startsWith(SCENARIO_ARGUMENT)) {
                scenario = arg.substring(SCENARIO_ARGUMENT.length());
            } else {
                options.add(arg);
            }
        }
        options.addAll(PINNED);
        options.addAll(scenarioOptions(scenario));
        SpringApplication application = new SpringApplication(LiveStreamingApplication.class);
        ChatHistoryRewrite history = new ChatHistoryRewrite();
        if (scenario.equals("rf08")) { // 채팅 기록 쿼리의 변경 전후를 비교하는 측정에서만 데이터소스를 감싼다
            application.addInitializers(beans -> ((GenericApplicationContext) beans).registerBean("perfloadChatHistory",
                    ChatHistoryRewrite.class, () -> history));
        }
        ConfigurableApplicationContext context = application.run(options.toArray(String[]::new));

        Statistics statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
        PasswordHasher hasher = context.getBean(PasswordHasher.class);
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        String managementPort = context.getEnvironment().getRequiredProperty("local.management.port");
        ScheduledTaskTracker tracker = new ScheduledTaskTracker(context.getBeansOfType(ScheduledTaskHolder.class).values());
        if (scenario.startsWith("scheduler-")) {
            tracker.start();
        }
        reply("ready " + port + " " + managementPort + " " + statistics.isStatisticsEnabled());

        BufferedReader commands = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = commands.readLine(); line != null; line = commands.readLine()) {
            String[] command = line.split(" ", 2);
            switch (command[0]) {
                case "hash" -> reply(hasher.hash(command[1]));
                case "history-query" -> {
                    if (command[1].equals("between")) {
                        history.useBetween();
                    } else {
                        history.enable(command[1].equals("before"));
                    }
                    reply("ok");
                }
                case "token" -> reply(token(context, Long.parseLong(command[1])));
                case "stats-reset" -> {
                    statistics.clear();
                    reply("ok");
                }
                // 준비된 JDBC 문장 수와 Hibernate가 실행한 조회(HQL·네이티브) 수, 엔티티 적재 수
                case "stats" -> reply("statements=" + statistics.getPrepareStatementCount() + " queries="
                        + statistics.getQueryExecutionCount() + " entityLoads=" + statistics.getEntityLoadCount()
                        + " entityFetches=" + statistics.getEntityFetchCount() + " collectionFetches="
                        + statistics.getCollectionFetchCount());
                // 대기 회원 정리를 한 번 끝까지 실행한다(RF-04 F31). 운영 정리 서비스를 그대로 부른다
                case "cleanup" -> {
                    long start = System.nanoTime();
                    CleanupResult result = context.getBean(PendingMemberCleanupService.class).cleanupExpired();
                    reply("elapsedMs=" + (System.nanoTime() - start) / 1_000_000.0 + " local=" + result.localDeleted()
                            + " google=" + result.googleDeleted() + " completed=" + result.completed());
                }
                // 공용 스케줄러 작업의 실행 시간과 시작 지연(RF-04 F28·F57). scheduler 시나리오에서만 모은다
                case "sched" -> reply(tracker.describe());
                // 송출 세션 Repository 조회 한 번(RF-07 RF-F49). 운영 Repository·드라이버 기본값을 그대로 쓴다
                case "repo" -> reply(repository(context.getBean(StreamSessionRepository.class), command[1]));
                default -> reply("unknown");
            }
        }
        System.exit(0);
    }

    /** 로그인 세션(하루)과 Access Token을 만든다(chatload ServerMain과 같은 방식). */
    private static String token(ConfigurableApplicationContext context, long memberId) {
        String sid = ("Perf" + memberId + "Sid" + "x".repeat(48)).substring(0, 43);
        Instant expiresAt = Instant.now().plus(Duration.ofDays(1));
        context.getBean(LoginSessionStore.class)
                .create(new NewLoginSession(sid, memberId, "%064x".formatted(memberId), expiresAt));
        return context.getBean(AccessTokenIssuer.class).issue(memberId, "USER", sid, expiresAt).value();
    }

    /**
     * {@code repo <조회> [인자]}: 운영 {@link StreamSessionRepository} 메서드를 한 번 부르고 걸린 시간과 행 수를 돌려준다. 바깥 트랜잭션
     * 없이 부르므로 운영 호출(대사·Hook·종료 준비)처럼 조회마다 Spring Data 트랜잭션이 따로 열린다. {@code *-pass}는 대사처럼 ID 순서로
     * 끝까지 넘기며 페이지 수와 전체 시간을 잰다. 조회 결과(자격증명 해시 등)는 돌려주지 않는다.
     */
    static String repository(StreamSessionRepository sessions, String request) {
        String[] parts = request.split(" ");
        long start = System.nanoTime();
        int rows;
        int pages = 1;
        switch (parts[0]) {
            case "conn" -> rows = sessions.findByConnectionId(parts[1]).size();
            case "broadcast" -> rows = sessions.findByBroadcastId(Long.parseLong(parts[1])).size();
            case "connected" -> rows = sessions.findConnectedAfter(UUID.fromString(parts[1]), RECONCILE_BATCH).size();
            case "expired" -> rows = sessions.findExpiredPreparingAfter(Instant.now(), UUID.fromString(parts[1]),
                    RECONCILE_BATCH).size();
            case "conn-cycle" -> {
                // 대사의 연결 조회 누적 비용만 잰다(대사 전체 실행 시간이 아니다). 송출 중 연결 목록은 MediaMTX 목록 대신
                // ACTIVE 세션에서 시간 밖으로 모으고, 연결마다 운영과 같은 조회를 한 번씩 부른다
                List<String> publishing = activeConnections(sessions);
                start = System.nanoTime();
                rows = 0;
                for (String connectionId : publishing) {
                    rows += sessions.findByConnectionId(connectionId).size();
                }
                pages = publishing.size();
            }
            case "connected-pass", "expired-pass" -> {
                boolean connected = parts[0].equals("connected-pass");
                Instant now = Instant.now();
                UUID after = FIRST;
                rows = 0;
                pages = 0;
                while (true) {
                    List<StreamSession> batch = connected ? sessions.findConnectedAfter(after, RECONCILE_BATCH)
                            : sessions.findExpiredPreparingAfter(now, after, RECONCILE_BATCH);
                    pages++;
                    rows += batch.size();
                    if (batch.size() < RECONCILE_BATCH) {
                        break;
                    }
                    after = batch.get(batch.size() - 1).getId();
                }
            }
            default -> {
                return "unknown";
            }
        }
        return "elapsedMs=" + (System.nanoTime() - start) / 1_000_000.0 + " rows=" + rows + " pages=" + pages;
    }

    private static List<String> activeConnections(StreamSessionRepository sessions) {
        List<String> connections = new ArrayList<>();
        UUID after = FIRST;
        while (true) {
            List<StreamSession> batch = sessions.findConnectedAfter(after, RECONCILE_BATCH);
            batch.stream().filter(session -> session.getStatus() == StreamSessionStatus.ACTIVE)
                    .map(StreamSession::getConnectionId).forEach(connections::add);
            if (batch.size() < RECONCILE_BATCH) {
                return connections;
            }
            after = batch.get(batch.size() - 1).getId();
        }
    }

    private static void reply(String text) {
        System.out.println(REPLY + text);
        System.out.flush();
    }
}
