package chatload;

import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.stream.LongStream;

/**
 * 접속자 수 전체 갱신 한 번의 결과. 시간은 µs다. {@code statements}는 실패를 포함한 SQL 실행 수, {@code written}은 성공한 쓰기 수이고
 * {@code storeMicros}는 성공한 쓰기만 더한 값이다.
 */
record RefreshResult(long totalMicros, long statements, long failedStatements, long sqlMicros, long written,
                     long failedWrites, long storeMicros) {

    /** 서버가 방송마다 존재를 확인하고 기록을 썼으며 실패가 없었는지. */
    boolean complete(int broadcasts) {
        return written == broadcasts && failedWrites == 0 && statements == broadcasts && failedStatements == 0;
    }

    String text() {
        return LongStream.of(totalMicros, statements, failedStatements, sqlMicros, written, failedWrites, storeMicros)
                .mapToObj(String::valueOf).collect(Collectors.joining(" "));
    }

    static RefreshResult parse(String text) {
        long[] v = Arrays.stream(text.split(" ")).mapToLong(Long::parseLong).toArray();
        return new RefreshResult(v[0], v[1], v[2], v[3], v[4], v[5], v[6]);
    }
}
