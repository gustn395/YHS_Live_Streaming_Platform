package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Redis MONITOR 줄에서 명령 이름과 출처(애플리케이션/Lua)만 세고 키·인자·값은 버리는지 확인한다(RF-D022 (8), ④ 설계 추가 조건 2). */
class RedisMonitorTest {

    @Test
    void 애플리케이션_연결의_명령은_클라이언트_출처다() {
        Optional<RedisMonitor.Command> command = RedisMonitor.parse(
                "1766266200.123456 [0 172.17.0.1:51234] \"HMGET\" \"member:session:abc\" \"memberId\" \"tokenHash\"");

        assertThat(command).contains(new RedisMonitor.Command("hmget", RedisMonitor.Origin.CLIENT));
    }

    @Test
    void 스크립트_안의_명령은_Lua_출처다() {
        Optional<RedisMonitor.Command> command = RedisMonitor.parse(
                "1766266200.223456 [0 lua] \"hset\" \"member:refresh:secret-hash\" \"sid\" \"s-1\"");

        assertThat(command).contains(new RedisMonitor.Command("hset", RedisMonitor.Origin.LUA));
    }

    @Test
    void 결과에는_키와_값이_남지_않는다() {
        RedisMonitor.Command command = RedisMonitor.parse(
                "1766266200.323456 [0 172.17.0.1:51234] \"EVALSHA\" \"abc123\" \"1\" \"member:refresh:secret-hash\"")
                .orElseThrow();

        assertThat(command.toString()).doesNotContain("secret-hash").doesNotContain("abc123");
    }

    @Test
    void 명령_줄이_아니면_무시한다() {
        assertThat(RedisMonitor.parse("OK")).isEmpty();
        assertThat(RedisMonitor.parse("")).isEmpty();
    }

    @Test
    void 출처와_명령별로_센다() {
        RedisMonitor.Tally tally = new RedisMonitor.Tally();
        tally.add("1.0 [0 172.17.0.1:1] \"INCR\" \"k\"");
        tally.add("1.1 [0 172.17.0.1:1] \"EVALSHA\" \"s\" \"1\" \"k\"");
        tally.add("1.2 [0 lua] \"hget\" \"k\" \"f\"");
        tally.add("1.3 [0 lua] \"hset\" \"k\" \"f\" \"v\"");
        tally.add("OK");

        assertThat(tally.total(RedisMonitor.Origin.CLIENT)).isEqualTo(2);
        assertThat(tally.total(RedisMonitor.Origin.LUA)).isEqualTo(2);
        assertThat(tally.byCommand(RedisMonitor.Origin.CLIENT)).isEqualTo(Map.of("incr", 1, "evalsha", 1));
    }
}
