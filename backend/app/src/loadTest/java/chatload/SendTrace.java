package chatload;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * SEND 한 건이 서버에서 쓴 시간을 단계별로 적는다(RF-08). 한 스레드에서 쓴다. SQL 시간은 JDBC 실행 호출이 돌아올 때까지라 DB 왕복이 들어 있다.
 *
 * <p>잠금 대기는 DB가 따로 알려 주지 않아 추정한다: 첫 잠금 호출에서, 같은 트랜잭션이 이미 가진 잠금을 다시 얻는 호출(기다리지 않는다)의
 * 중앙값을 뺀다({@link #lockWaitEstimates}).
 */
final class SendTrace {

    private static final int FIRST_LOCK = 0;
    private static final int RELOCK = 1;
    private static final int IDEMPOTENCY = 2;
    private static final int BROADCAST = 3;
    private static final int INSERT = 4;
    private static final int NICKNAME = 5;

    /** 마이크로초. 시작은 서버의 단조 시각이라 같은 서버의 행끼리만 비교한다. 거치지 않은 단계는 -1이다. {@code failedLock}은 얻지 못한 잠금 호출의 시간이다. */
    record Row(String id, String result, long startMicros, long totalMicros, long connectionMicros, long transactionMicros,
               long firstLockMicros, long relockMicros, long lockHeldMicros, long idempotencyMicros,
               long broadcastMicros, long insertMicros, long commitMicros, long nicknameMicros, long failedLockMicros,
               int statements) {

        static final String HEADER = "id,result,startUs,totalUs,connectionUs,transactionUs,firstLockUs,relockUs,lockHeldUs,"
                + "idempotencyUs,broadcastUs,insertUs,commitUs,nicknameUs,failedLockUs,statements";

        String csv() {
            return String.join(",", id, result, String.valueOf(startMicros),
                    String.valueOf(totalMicros), String.valueOf(connectionMicros),
                    String.valueOf(transactionMicros), String.valueOf(firstLockMicros), String.valueOf(relockMicros),
                    String.valueOf(lockHeldMicros), String.valueOf(idempotencyMicros), String.valueOf(broadcastMicros),
                    String.valueOf(insertMicros), String.valueOf(commitMicros), String.valueOf(nicknameMicros),
                    String.valueOf(failedLockMicros), String.valueOf(statements));
        }

        static Row parse(String line) {
            String[] text = line.split(",");
            long[] v = Arrays.stream(text, 2, text.length).mapToLong(Long::parseLong).toArray();
            return new Row(text[0], text[1], v[0], v[1], v[2], v[3], v[4], v[5], v[6], v[7], v[8], v[9], v[10],
                    v[11], v[12], (int) v[13]);
        }

        /** 처리 구간이 겹쳤는지(끝과 시작이 같으면 겹치지 않은 것이다). */
        boolean overlaps(Row other) {
            return startMicros < other.startMicros + other.totalMicros
                    && other.startMicros < startMicros + totalMicros;
        }
    }

    private final String id;
    private final long start;
    private final long[] steps = {-1, -1, -1, -1, -1, -1};
    private long connection = -1;
    private long firstSql = -1;
    private long locked = -1;
    private long failedLock = -1;
    private long commit = -1;
    private long ended = -1;
    private int statements;

    SendTrace(String id, long start) {
        this.id = id;
        this.start = start;
    }

    /** 저장 트랜잭션이 커넥션 풀에서 연결을 얻은 시간. 첫 번째만 적는다(커밋 뒤 닉네임 조회도 연결을 얻는다). */
    void connection(long from, long to) {
        if (connection < 0) {
            connection = to - from;
        }
    }

    /** 실패한 실행도 SQL 수와 시간에 넣는다. 잠금은 성공했을 때만 얻은 것으로 적는다. */
    void sql(String statement, long from, long to, boolean succeeded) {
        statements++;
        if (firstSql < 0) {
            firstSql = from;
        }
        String sql = statement.toLowerCase();
        if (sql.contains("pg_advisory_xact_lock")) {
            if (!succeeded) {
                failedLock = to - from;
            } else if (locked < 0) {
                locked = to;
                steps[FIRST_LOCK] = to - from;
            } else {
                steps[RELOCK] = to - from;
            }
        } else if (sql.startsWith("insert into chat_messages")) {
            steps[INSERT] = to - from;
        } else if (sql.contains(" from chat_messages")) {
            steps[IDEMPOTENCY] = to - from;
        } else if (sql.contains(" from broadcasts")) {
            steps[BROADCAST] = to - from;
        } else if (sql.contains(" from members")) {
            steps[NICKNAME] = to - from;
        }
    }

    /** 저장 트랜잭션의 커밋·롤백. 뒤에 오는 읽기 전용 트랜잭션의 것은 적지 않는다. */
    void transactionEnd(long from, long to) {
        if ((locked >= 0 || failedLock >= 0) && ended < 0) {
            commit = to - from;
            ended = to;
        }
    }

    Row end(String result, long now) {
        return new Row(id, result, start / 1_000, micros(now - start), micros(connection), ended < 0 ? -1 : micros(ended - firstSql),
                micros(steps[FIRST_LOCK]), micros(steps[RELOCK]), ended < 0 || locked < 0 ? -1 : micros(ended - locked),
                micros(steps[IDEMPOTENCY]), micros(steps[BROADCAST]), micros(steps[INSERT]), micros(commit),
                micros(steps[NICKNAME]), micros(failedLock), statements);
    }

    private static long micros(long nanos) {
        return nanos < 0 ? -1 : nanos / 1_000;
    }

    /** 첫 잠금 호출 시간에서 재획득 호출의 중앙값(기다리지 않는 잠금 SQL의 실행·왕복 시간)을 뺀 값. 추정이며 0보다 작아지지 않는다. */
    static List<Long> lockWaitEstimates(List<Row> rows) {
        long execution = Math.max(0, percentile(rows.stream().map(Row::relockMicros).toList(), 50));
        return rows.stream().filter(row -> row.firstLockMicros() >= 0)
                .map(row -> Math.max(0, row.firstLockMicros() - execution)).toList();
    }

    /** 최근접 순위 분위수. 재지 않은 값(-1)은 빼고, 남는 값이 없으면 -1이다. */
    static long percentile(List<Long> values, double percentile) {
        List<Long> sorted = new ArrayList<>(values);
        sorted.removeIf(value -> value < 0);
        if (sorted.isEmpty()) {
            return -1;
        }
        Collections.sort(sorted);
        return sorted.get(Math.max(0, (int) Math.ceil(sorted.size() * percentile / 100) - 1));
    }
}
