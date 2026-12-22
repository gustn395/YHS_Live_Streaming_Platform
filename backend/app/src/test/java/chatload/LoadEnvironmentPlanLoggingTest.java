package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import perfload.PlanLogProbe;

/**
 * RF-04 ④ 설계 DQ3과 보완 조건(R2 Q1): auto_explain을 켜고 끈 것이 이미 열린 연결에도 반영되는지, 계획 로그가 바인딩 값 목록
 * ("Query Parameters")을 남기지 않는지, 보고서로 옮기는 파싱 결과에 바인딩 값이 없는지. custom plan의 Filter 상수는 격리 컨테이너
 * 원시 로그에만 남을 수 있다(합성 데이터만 허용). 실패 메시지에 원시 로그를 싣지 않으려고 참·거짓으로 단언한다.
 */
class LoadEnvironmentPlanLoggingTest {

    private static final String VALUE = "secret-bind-value";
    private final LoadEnvironment environment = new LoadEnvironment(true);

    @AfterEach
    void stop() {
        environment.close();
    }

    @Test
    void 켜고_끈_설정이_열려_있는_연결의_다음_문장부터_반영되고_바인딩_값_목록은_남지_않는다() throws Exception {
        try (Connection open = environment.connect(); Statement sql = open.createStatement()) {
            sql.execute("CREATE TABLE probe (id bigint PRIMARY KEY, secret text)");
            sql.execute("INSERT INTO probe SELECT n, 'v' || n FROM generate_series(1, 100) n");
            assertThat(setting(open, "auto_explain.log_parameter_max_length")).isEqualTo("0");
            for (int i = 0; i < 50; i++) { // pg_reload_conf()는 신호만 보내고 돌아온다: 돌아온 뒤 곧바로 반영돼야 한다
                environment.planLogging(true);
                assertThat(setting(open, "auto_explain.log_min_duration")).as("켠 직후 %d회", i).isEqualTo("0");
                environment.planLogging(false);
                assertThat(setting(open, "auto_explain.log_min_duration")).as("끈 직후 %d회", i).isEqualTo("-1");
            }

            environment.planLogging(true);
            assertThat(setting(open, "auto_explain.log_min_duration")).isEqualTo("0");
            select(open, VALUE + "-1");
            Thread.sleep(500); // 컨테이너 로그 전달 대기
            String enabled = environment.postgresLog();

            environment.planLogging(false);
            assertThat(setting(open, "auto_explain.log_min_duration")).isEqualTo("-1");
            int before = PlanLogProbe.count(environment.postgresLog());
            select(open, VALUE + "-2");
            Thread.sleep(500);
            String disabled = environment.postgresLog();

            assertThat(PlanLogProbe.count(enabled)).isGreaterThanOrEqualTo(1);
            assertThat(PlanLogProbe.count(disabled)).isEqualTo(before);
            assertThat(disabled.contains("Query Parameters")).as("계획 로그에 바인딩 값 목록이 있다").isFalse();
            assertThat(disabled.contains(VALUE + "-2")).as("끈 뒤 문장의 값이 로그에 있다").isFalse();
            assertThat(PlanLogProbe.parsedContains(enabled, VALUE)).as("파싱 결과에 바인딩 값이 있다").isFalse();
        }
    }

    private static String setting(Connection connection, String name) throws Exception {
        try (Statement sql = connection.createStatement(); ResultSet row = sql.executeQuery("SHOW " + name)) {
            row.next();
            return row.getString(1).replace("ms", "").replace("B", "").trim();
        }
    }

    private static void select(Connection connection, String value) throws Exception {
        try (PreparedStatement sql = connection.prepareStatement("SELECT id FROM probe WHERE secret = ?")) {
            sql.setString(1, value);
            sql.executeQuery().close();
        }
    }
}
