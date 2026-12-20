package perfload;

import com.yhs.livestreaming.LiveStreamingApplication;
import com.yhs.livestreaming.member.app.password.PasswordHasher;
import jakarta.persistence.EntityManagerFactory;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.web.server.context.WebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;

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
            "--chat.presence.enabled=false", "--chat.retention.cleanup.enabled=false", "--member.cleanup.enabled=false");

    /**
     * 명령줄 인자로 고정하는 측정 격리 설정(RF-D012·RF-D018 (3)). 명령줄 인자는 Spring 설정 출처 중 가장 우선하므로 환경변수·설정 파일이
     * 관리 포트 주소·노출 범위와 프로파일을 바꾸지 못한다. 값은 application-perf.yml과 같다(PerfServerIsolationTest가 확인). 관리 포트
     * 번호는 경계가 아니라 고정하지 않는다. 저장소 대상은 PerfServer가 고정한다.
     */
    static final List<String> PINNED = List.of("--spring.profiles.active=perf", "--server.address=127.0.0.1",
            "--server.port=0", "--management.server.address=127.0.0.1",
            "--management.endpoints.web.exposure.include=health,metrics");

    private PerfServerMain() {
    }

    public static void main(String[] args) throws Exception {
        List<String> options = new ArrayList<>(Arrays.asList(args));
        options.addAll(PINNED);
        options.addAll(SCHEDULERS_OFF);
        ConfigurableApplicationContext context = new SpringApplication(LiveStreamingApplication.class)
                .run(options.toArray(String[]::new));

        Statistics statistics = context.getBean(EntityManagerFactory.class).unwrap(SessionFactory.class).getStatistics();
        PasswordHasher hasher = context.getBean(PasswordHasher.class);
        int port = ((WebServerApplicationContext) context).getWebServer().getPort();
        String managementPort = context.getEnvironment().getRequiredProperty("local.management.port");
        reply("ready " + port + " " + managementPort + " " + statistics.isStatisticsEnabled());

        BufferedReader commands = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        for (String line = commands.readLine(); line != null; line = commands.readLine()) {
            String[] command = line.split(" ", 2);
            switch (command[0]) {
                case "hash" -> reply(hasher.hash(command[1]));
                case "stats-reset" -> {
                    statistics.clear();
                    reply("ok");
                }
                // 준비된 JDBC 문장 수와 Hibernate가 실행한 조회(HQL·네이티브) 수, 엔티티 적재 수
                case "stats" -> reply("statements=" + statistics.getPrepareStatementCount() + " queries="
                        + statistics.getQueryExecutionCount() + " entityLoads=" + statistics.getEntityLoadCount()
                        + " entityFetches=" + statistics.getEntityFetchCount() + " collectionFetches="
                        + statistics.getCollectionFetchCount());
                default -> reply("unknown");
            }
        }
        System.exit(0);
    }

    private static void reply(String text) {
        System.out.println(REPLY + text);
        System.out.flush();
    }
}
