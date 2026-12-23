package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.SendTrace.Row;
import java.util.List;
import org.junit.jupiter.api.Test;

/** SEND 한 건의 단계별 시간과 잠금 대기 추정(RF-D029 (2)). 시각은 마이크로초로 준다. */
class SendTraceTest {

    private static final String LOCK = "select count(*) from (select pg_advisory_xact_lock(?, ?)) l";

    private static long us(long micros) {
        return micros * 1_000;
    }

    private static Row newMessage(long lockMicros) {
        SendTrace trace = new SendTrace("id-1", us(0));
        trace.connection(us(10), us(15));
        trace.sql("select set_config('lock_timeout', ?, true)", us(20), us(30), true);
        trace.sql(LOCK, us(30), us(30 + lockMicros), true);
        long t = 30 + lockMicros;
        trace.sql("select c1_0.id from chat_messages c1_0 where c1_0.sender_id=?", us(t), us(t + 5), true);
        trace.sql("select b1_0.id from broadcasts b1_0 where b1_0.id=?", us(t + 5), us(t + 12), true);
        trace.sql("select set_config('lock_timeout', ?, true)", us(t + 12), us(t + 15), true);
        trace.sql(LOCK, us(t + 15), us(t + 19), true);
        trace.sql("insert into chat_messages (broadcast_id) values (?)", us(t + 19), us(t + 29), true);
        trace.transactionEnd(us(t + 30), us(t + 40));
        trace.sql("select m1_0.id from members m1_0 where m1_0.id=?", us(t + 45), us(t + 50), true);
        return trace.end("SENT", us(t + 60));
    }

    @Test
    void separatesEachStepOfANewMessage() {
        Row row = newMessage(100);

        assertThat(row.result()).isEqualTo("SENT");
        assertThat(row.startMicros()).isZero();
        assertThat(row.totalMicros()).isEqualTo(190);
        assertThat(row.connectionMicros()).isEqualTo(5);
        assertThat(row.firstLockMicros()).isEqualTo(100);
        assertThat(row.relockMicros()).isEqualTo(4);
        assertThat(row.idempotencyMicros()).isEqualTo(5);
        assertThat(row.broadcastMicros()).isEqualTo(7);
        assertThat(row.insertMicros()).isEqualTo(10);
        assertThat(row.commitMicros()).isEqualTo(10);
        assertThat(row.nicknameMicros()).isEqualTo(5);
        assertThat(row.transactionMicros()).as("첫 SQL부터 커밋 끝까지").isEqualTo(150);
        assertThat(row.lockHeldMicros()).as("잠금을 얻은 때부터 커밋 끝까지").isEqualTo(40);
        assertThat(row.statements()).as("커밋을 뺀 SQL 실행 수").isEqualTo(8);
    }

    @Test
    void duplicateHasNoRelockOrInsert() {
        SendTrace trace = new SendTrace("id-1", 0);
        trace.sql("select set_config('lock_timeout', ?, true)", us(1), us(2), true);
        trace.sql(LOCK, us(2), us(4), true);
        trace.sql("select c1_0.id from chat_messages c1_0 where c1_0.sender_id=?", us(4), us(5), true);
        trace.transactionEnd(us(5), us(6));
        Row row = trace.end("DUPLICATE", us(7));

        assertThat(row.relockMicros()).as("재지 않은 단계").isEqualTo(-1);
        assertThat(row.insertMicros()).isEqualTo(-1);
        assertThat(row.statements()).isEqualTo(3);
    }

    /** 잠금을 얻지 못했으면 시도한 시간과 SQL 수만 남고, 얻은 시간·보유 시간·대기 추정에는 들어가지 않는다. */
    @Test
    void failedLockIsAnAttemptNotAnAcquisition() {
        SendTrace trace = new SendTrace("id-1", 0);
        trace.sql("select set_config('lock_timeout', ?, true)", us(1), us(2), true);
        trace.sql(LOCK, us(2), us(3_002), false);
        trace.transactionEnd(us(3_002), us(3_004));
        Row row = trace.end("CHAT_SEND_BUSY", us(3_010));

        assertThat(row.failedLockMicros()).isEqualTo(3_000);
        assertThat(row.firstLockMicros()).isEqualTo(-1);
        assertThat(row.lockHeldMicros()).isEqualTo(-1);
        assertThat(row.transactionMicros()).as("롤백까지의 트랜잭션 시간은 남긴다").isEqualTo(3_003);
        assertThat(row.statements()).isEqualTo(2);
        assertThat(SendTrace.lockWaitEstimates(List.of(row))).isEmpty();
        assertThat(Row.parse(row.csv())).isEqualTo(row);
    }

    /** 이미 얻은 잠금은 뒤의 재획득 실패로 바뀌지 않는다. */
    @Test
    void laterFailureKeepsTheAcquiredLock() {
        SendTrace trace = new SendTrace("id-1", 0);
        trace.sql(LOCK, us(2), us(5), true);
        trace.sql(LOCK, us(10), us(17), false);
        trace.transactionEnd(us(18), us(20));
        Row row = trace.end("FAILED", us(21));

        assertThat(row.firstLockMicros()).isEqualTo(3);
        assertThat(row.lockHeldMicros()).isEqualTo(15);
        assertThat(row.relockMicros()).isEqualTo(-1);
        assertThat(row.failedLockMicros()).isEqualTo(7);
    }

    @Test
    void rowSurvivesTheTextFormat() {
        Row row = newMessage(100);

        assertThat(Row.parse(row.csv())).isEqualTo(row);
    }

    /** 같은 트랜잭션의 재획득은 기다리지 않으므로 그 중앙값을 잠금 SQL 자체의 실행 시간으로 본다. 0보다 작아지지 않는다. */
    @Test
    void estimatesLockWaitByRemovingTheUncontendedExecutionTime() {
        List<Row> rows = List.of(newMessage(100), newMessage(4), newMessage(2));

        assertThat(SendTrace.lockWaitEstimates(rows)).containsExactly(96L, 0L, 0L);
    }

    /** 두 요청의 처리 구간이 실제로 겹쳤는지. 겹치지 않은 쌍은 동시 요청을 검증한 것이 아니다. */
    @Test
    void tellsWhetherTwoRequestsOverlapped() {
        Row first = new SendTrace("id", us(0)).end("SENT", us(10));

        assertThat(first.overlaps(new SendTrace("id", us(9)).end("DUPLICATE", us(20)))).isTrue();
        assertThat(new SendTrace("id", us(9)).end("DUPLICATE", us(20)).overlaps(first)).isTrue();
        assertThat(first.overlaps(new SendTrace("id", us(10)).end("DUPLICATE", us(20)))).isFalse();
    }

    @Test
    void percentileUsesTheNearestRankAndSkipsUnmeasuredValues() {
        assertThat(SendTrace.percentile(List.of(-1L, 30L, 10L, 20L, 40L), 50)).isEqualTo(20);
        assertThat(SendTrace.percentile(List.of(10L, 20L, 30L, 40L), 95)).isEqualTo(40);
        assertThat(SendTrace.percentile(List.of(-1L), 50)).isEqualTo(-1);
    }
}
