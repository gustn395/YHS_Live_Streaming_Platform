package chatload;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 서버가 버퍼·전송 시간 한도로 끊은 연결의 기록(CH-D065). Spring이 연결을 끊으면서 남기는 로그의 세션 ID와 이유를 읽어, 핸드셰이크 때 받은 도구의
 * 연결 번호로 바꾼다.
 */
final class LimitCloses {

    private static final Pattern REASON = Pattern.compile(
            "(Send time|Buffer size) \\d+ (?:\\(ms\\)|bytes) for session '([^']+)' exceed(?:ed|s) the allowed limit");

    private final Map<String, Integer> connections = new ConcurrentHashMap<>();
    private final Map<Integer, String> closed = new ConcurrentHashMap<>();

    void connected(String sessionId, int connection) {
        connections.put(sessionId, connection);
    }

    void logged(String message) {
        Matcher reason = REASON.matcher(message);
        Integer connection = reason.find() ? connections.get(reason.group(2)) : null;
        if (connection != null) {
            closed.put(connection, reason.group(1).startsWith("Buffer") ? "buffer" : "time");
        }
    }

    /** 연결 번호 → {@code buffer} 또는 {@code time}. */
    Map<Integer, String> byConnection() {
        return Map.copyOf(closed);
    }
}
