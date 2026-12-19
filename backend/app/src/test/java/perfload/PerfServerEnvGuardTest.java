package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * 측정 도구의 {@code --server-env}가 측정 격리 설정(관리 포트·DB·Redis·SMTP·프로파일)을 덮어쓰지 못하는지 확인한다(RF-D017 (3)).
 * 허용 목록 밖의 키는 서버를 띄우기 전에 거부한다.
 */
class PerfServerEnvGuardTest {

    @Test
    void 허용한_키는_그대로_받는다() {
        assertThat(PerfBaselineMain.serverEnv("CHAT_WEBSOCKET_ALLOWED_ORIGINS=http://127.0.0.1:4174"))
                .isEqualTo(Map.entry("CHAT_WEBSOCKET_ALLOWED_ORIGINS", "http://127.0.0.1:4174"));
        assertThat(PerfBaselineMain.serverEnv("SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST=localhost"))
                .isEqualTo(Map.entry("SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST", "localhost"));
        assertThat(PerfBaselineMain.serverEnv("SPRING_MAIL_PROPERTIES_MAIL_HOST=localhost"))
                .isEqualTo(Map.entry("SPRING_MAIL_PROPERTIES_MAIL_HOST", "localhost"));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "MANAGEMENT_SERVER_ADDRESS=0.0.0.0",
            "MANAGEMENT_ENDPOINTS_WEB_EXPOSURE_INCLUDE=*",
            "management_server_address=0.0.0.0",
            "SERVER_ADDRESS=0.0.0.0",
            "SPRING_PROFILES_ACTIVE=default",
            "SPRING_APPLICATION_JSON={\"management.server.address\":\"0.0.0.0\"}",
            "SPRING_DATASOURCE_URL=jdbc:postgresql://db.example:5432/app",
            "SPRING_DATA_REDIS_HOST=redis.example",
            "SPRING_MAIL_HOST=smtp.example",
            "SPRING_MAIL_PORT=25"})
    void 격리_설정을_바꾸는_키는_거부한다(String pair) {
        assertThatThrownBy(() -> PerfBaselineMain.serverEnv(pair))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("--server-env");
    }

    @Test
    void 메일_호스트_이름은_localhost만_받는다() {
        assertThatThrownBy(() -> PerfBaselineMain.serverEnv("SPRING_MAIL_PROPERTIES_MAIL_HOST=smtp.example"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfBaselineMain.serverEnv("SPRING_MAIL_PROPERTIES_MAIL_SMTP_LOCALHOST=other"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 형식이_틀리면_거부한다() {
        assertThatThrownBy(() -> PerfBaselineMain.serverEnv("CHAT_WEBSOCKET_ALLOWED_ORIGINS"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
