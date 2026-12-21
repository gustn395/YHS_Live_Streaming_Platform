package perfload;

import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Redis MONITOR 줄에서 명령 이름과 출처만 센다(RF-D022 (8), ④ 설계 추가 조건 2). 키·인자·값(토큰 해시·세션 ID·회원 정보)은 읽자마자
 * 버리고 원문 줄은 저장하지 않는다. 클라이언트 출처 명령 수는 애플리케이션→Redis 왕복 수의 추정값이다(파이프라인·MULTI가 있으면
 * 실제 왕복은 더 적다).
 */
final class RedisMonitor {

    private static final Pattern LINE = Pattern.compile("^\\d+\\.\\d+ \\[\\d+ ([^\\]]+)\\] \"([^\"]+)\"");

    private RedisMonitor() {
    }

    enum Origin { CLIENT, LUA }

    record Command(String name, Origin origin) {
    }

    static Optional<Command> parse(String line) {
        Matcher matcher = LINE.matcher(line);
        if (!matcher.find()) {
            return Optional.empty();
        }
        Origin origin = "lua".equals(matcher.group(1)) ? Origin.LUA : Origin.CLIENT;
        return Optional.of(new Command(matcher.group(2).toLowerCase(), origin));
    }

    /** 출처·명령별 횟수. 여러 스레드에서 부를 수 있다. */
    static final class Tally {

        private final Map<Origin, Map<String, Integer>> counts = new TreeMap<>();

        synchronized void add(String line) {
            parse(line).ifPresent(command -> counts.computeIfAbsent(command.origin(), origin -> new TreeMap<>())
                    .merge(command.name(), 1, Integer::sum));
        }

        synchronized int total(Origin origin) {
            return byCommand(origin).values().stream().mapToInt(Integer::intValue).sum();
        }

        synchronized Map<String, Integer> byCommand(Origin origin) {
            return Map.copyOf(counts.getOrDefault(origin, Map.of()));
        }
    }
}
