package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 측정 서버가 개발 PC의 환경과 관계없이 격리 설정(관리 포트 루프백·노출, DB·Redis·SMTP 대상, 프로파일)을 쓰는지(RF-D018 (2)(3)).
 * 부모 환경은 허용 목록만 물려받고, 보호 설정은 가장 우선하는 명령줄 인자로 고정한다. 실행 폴더의 설정 파일을 읽지 않도록 빈 작업 폴더에서
 * 띄우는 것은 실제 실행으로 확인한다(regression-log 1장).
 */
class PerfServerIsolationTest {

    private static final Map<String, String> VARIABLES = Map.of(
            "SPRING_DATASOURCE_URL", "jdbc:postgresql://localhost:5432/test",
            "SPRING_DATA_REDIS_HOST", "localhost",
            "SPRING_DATA_REDIS_PORT", "6379",
            "SPRING_MAIL_HOST", "127.0.0.1",
            "SPRING_MAIL_PORT", "1025");

    @Test
    void 부모_환경은_OS_실행에_필요한_키만_물려받는다() {
        Map<String, String> parent = new LinkedHashMap<>();
        parent.put("Path", "C:/bin");
        parent.put("SystemRoot", "C:/Windows");
        parent.put("TEMP", "C:/temp");
        parent.put("management.server.address", "0.0.0.0");
        parent.put("spring.datasource.hikari.jdbc-url", "jdbc:postgresql://elsewhere/db");
        parent.put("spring.data.redis.url", "redis://elsewhere:6379");
        parent.put("spring_mail_host", "smtp.elsewhere");
        parent.put("SPRING_PROFILES_ACTIVE", "dev");
        parent.put("SPRING_APPLICATION_JSON", "{\"management\":{\"server\":{\"address\":\"0.0.0.0\"}}}");
        parent.put("JAVA_TOOL_OPTIONS", "-Dmanagement.server.address=0.0.0.0");

        Map<String, String> child = PerfServer.childEnvironment(parent, VARIABLES);

        assertThat(child.keySet()).containsExactlyInAnyOrder("Path", "SystemRoot", "TEMP", "SPRING_DATASOURCE_URL",
                "SPRING_DATA_REDIS_HOST", "SPRING_DATA_REDIS_PORT", "SPRING_MAIL_HOST", "SPRING_MAIL_PORT");
    }

    @Test
    void 저장소_접속_대상은_명령줄_인자로_고정한다() {
        List<String> pinned = PerfServer.pinnedArguments(VARIABLES);

        assertThat(pinned).contains("--spring.datasource.url=jdbc:postgresql://localhost:5432/test",
                "--spring.datasource.hikari.jdbc-url=jdbc:postgresql://localhost:5432/test",
                "--spring.data.redis.host=localhost", "--spring.data.redis.port=6379",
                "--spring.mail.host=127.0.0.1", "--spring.mail.port=1025");
    }

    @Test
    void 고정_인자는_측정용_프로파일의_관리_포트_경계와_같다() throws Exception {
        String profile;
        try (var yml = PerfServerIsolationTest.class.getResourceAsStream("/application-perf.yml")) {
            profile = new String(yml.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
        }

        assertThat(profile).contains("address: 127.0.0.1").contains("include: health,metrics");
    }

    @Test
    void 관리_포트_경계와_프로파일은_명령줄_인자로_고정한다() {
        assertThat(PerfServerMain.PINNED).contains("--spring.profiles.active=perf", "--server.address=127.0.0.1",
                "--management.server.address=127.0.0.1", "--management.endpoints.web.exposure.include=health,metrics");
    }
}
