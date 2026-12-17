package chatload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import chatload.LoadRun.Spec;
import chatload.LoadRun.Usage;
import chatload.RunJudge.Result;
import chatload.RunJudge.Verdict;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 대상 SEND와 수집 마감(CH-D058 (2)). 연결 2개, 초당 10건, 본 측정 10초, 수집 2초: 예정 100건. */
class LoadRunTest {

    private static final long SECOND = 1_000_000_000L;
    private static final int MESSAGES = 100;

    private final LoadRun run = new LoadRun(new Spec(2, 10, 0, 1, 10, 2));
    private final StompConnection[] connections = {new StompConnection(0, run), new StompConnection(1, run)};
    private final long start = System.nanoTime() - 60 * SECOND;
    private final long deadline = start + 12 * SECOND;
    private final int[] stored = new int[MESSAGES];

    private void startAll() {
        Arrays.fill(stored, 1);
        run.begin(start);
        for (int i = 0; i < MESSAGES; i++) {
            run.started(i, dueAt(i), dueAt(i));
        }
    }

    private long dueAt(int message) {
        return start + message * SECOND / 10;
    }

    private void receive(int connection, int message, long nanos) {
        run.message(connections[connection], "MESSAGE\n\n{\"type\":\"CHAT_MESSAGE\",\"data\":{\"messageId\":"
                + (1_000 + message) + ",\"content\":\"[m-" + message + "] x\"}}\0", nanos);
    }

    private void receiveAllExcept(int connection, int message) {
        for (int c = 0; c < 2; c++) {
            for (int m = 0; m < MESSAGES; m++) {
                if (c != connection || m != message) {
                    receive(c, m, dueAt(m) + 1_000_000);
                }
            }
        }
    }

    @Test
    void firstReceiptAfterTheCollectionDeadlineStaysMissing() {
        startAll();
        receiveAllExcept(0, 5);
        receive(0, 5, deadline + 1);

        Verdict verdict = run.judge(stored, 2).verdict();

        assertThat(verdict.deliveryMissing()).isEqualTo(1);
        assertThat(verdict.received()).isEqualTo(199);
        assertThat(verdict.result()).isEqualTo(Result.CONSISTENCY_FAILED);
        assertThat(run.judge(stored, 2).maxNanos()).isEqualTo(1_000_000); // 지연에도 들어가지 않는다
    }

    @Test
    void receiptAtTheCollectionDeadlineCounts() {
        startAll();
        receiveAllExcept(0, 5);
        receive(0, 5, deadline);

        assertThat(run.judge(stored, 2).verdict().deliveryMissing()).isZero();
    }

    @Test
    void sendThatStartedAfterTheWindowIsNotATargetAndIsReported() {
        Arrays.fill(stored, 1);
        run.begin(start);
        for (int i = 0; i < MESSAGES - 2; i++) {
            run.started(i, dueAt(i), dueAt(i));
        }
        run.started(98, dueAt(98), start + 10 * SECOND); // 앞 전송에 밀려 구간 밖에서 시작했다
        stored[99] = 0; // 끝내 시작하지 못했다
        for (int c = 0; c < 2; c++) {
            for (int m = 0; m < 99; m++) {
                receive(c, m, start + 10 * SECOND + 1);
            }
        }

        Verdict verdict = run.judge(stored, 2).verdict();

        assertThat(verdict.sends()).isEqualTo(98);
        assertThat(verdict.notStarted()).isEqualTo(2);
        assertThat(verdict.expectedAll()).isEqualTo(196);
        assertThat(verdict.received()).isEqualTo(196);
        assertThat(verdict.storageMissing()).isZero();
        assertThat(verdict.targetReached()).isFalse();
        assertThat(verdict.result()).isEqualTo(Result.TARGET_NOT_REACHED);
    }

    @Test
    void failureAfterTheCollectionDeadlineIsNotPartOfTheRun() {
        run.begin(System.nanoTime());
        run.failure(connections[0], true, "close");
        run.failure(connections[0], false, "error");
        assertThat(run.judge(stored, 2).disconnects()).isEqualTo(1);
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);

        run.begin(start); // 마감이 이미 지났다
        run.failure(connections[1], true, "close");
        run.failure(connections[1], false, "error");
        assertThat(run.judge(stored, 2).disconnects()).isEqualTo(1);
        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);
    }

    @Test
    void personalErrorBelongsToTheRunByItsReceiptTimeNotByWhenItWasProcessed() {
        String error = "MESSAGE\ndestination:/user/queue/errors\n\n{\"code\":\"X\"}\0";
        run.begin(start);
        run.message(connections[0], error, deadline);
        run.message(connections[0], error, deadline + 1);

        assertThat(run.judge(stored, 2).errors()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1000,5,1,1,1,0,0,1", "1000,5,1,1,1,0,0,1 1000,9,1,1,1,0,0,1", "9999999,5,1,1,1,0,0,1"})
    void tooFewResourceSamplesOnlyMakeTheResourceValuesUnavailable(String samples) {
        assertThat(Usage.of(samples, 1_000, 10)).isEqualTo(Usage.UNAVAILABLE);
    }

    @Test
    void resourceUsageIsTheDifferenceOverTheWindow() {
        assertThat(Usage.of("1000,500,10,0,5,1,2,30 3000,2500,20,0,9,3,1,40 99999,9,9,9,9,9,9,9", 1_000, 10))
                .isEqualTo(new Usage(1.0, 20, 4, 3, 2, 40));
    }

    @Test
    void sendersNeverOutnumberTheConnections() {
        assertThat(Spec.parse("30x10@0", 60, 180, 10).senders()).isEqualTo(30);
        assertThat(Spec.parse("1000x20@1024", 60, 180, 10)).isEqualTo(new Spec(1000, 20, 1024, 60, 180, 10));
        assertThat(Spec.parse("1000x20@1024", 60, 180, 10).senders()).isEqualTo(100);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "1000", "1000x20", "1000x20@", "ax20@0", "0x20@0", "10x0@0", "10x20@-1", "10x20@0@0"})
    void malformedRunIsRejected(String run) {
        assertThatThrownBy(() -> Spec.parse(run, 60, 180, 10)).isInstanceOf(IllegalArgumentException.class);
    }
}
