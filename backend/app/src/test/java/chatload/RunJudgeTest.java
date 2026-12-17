package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.RunJudge.Facts;
import chatload.RunJudge.Result;
import chatload.RunJudge.Verdict;
import org.junit.jupiter.api.Test;

/** CH-D057·CH-D058 판정. 연결 2개, 초당 10건, 10초: SEND 100건, 전체 예상 전달 200건. */
class RunJudgeTest {

    private static final int CONNECTIONS = 2;
    private static final int MESSAGES = 100;

    private final int[] stored = new int[MESSAGES];
    private final DeliveryLedger ledger = new DeliveryLedger(CONNECTIONS, MESSAGES);
    private final boolean[] targets = new boolean[MESSAGES];
    private long deliveries = 200;
    private int connectedAtStart = CONNECTIONS;
    private int warmupDisconnects;
    private int disconnects;
    private long errors;
    private long unidentified;
    private long mismatches;
    private long p95 = 500_000_000;
    private long p99 = 1_000_000_000;

    RunJudgeTest() {
        sends(MESSAGES);
    }

    /** 앞에서부터 이만큼만 본 측정 구간 안에 시작했다. */
    private void sends(int started) {
        for (int m = 0; m < MESSAGES; m++) {
            targets[m] = m < started;
        }
    }

    private void everythingArrivesExcept(int skippedConnection, int skippedMessage) {
        java.util.Arrays.fill(stored, 1);
        for (int c = 0; c < CONNECTIONS; c++) {
            for (int m = 0; m < MESSAGES; m++) {
                if (c != skippedConnection || m != skippedMessage) {
                    ledger.received(c, m);
                }
            }
        }
    }

    private void everythingArrives() {
        everythingArrivesExcept(-1, -1);
    }

    private Verdict judge() {
        return RunJudge.judge(new Facts(CONNECTIONS, 10, 10, targets, stored, ledger, deliveries, connectedAtStart,
                warmupDisconnects, disconnects, errors, unidentified, mismatches, p95, p99));
    }

    @Test
    void completeRunAtTheLatencyLimitsPasses() {
        everythingArrives();

        assertThat(judge()).isEqualTo(new Verdict(Result.PASS, true, true, 100, 0, 200, 200, 200, 0, 0, 0, 0, 0));
    }

    @Test
    void latencyIsNotMetWhenNothingWasReceived() { // 기록이 없으면 분위수가 0이다
        p95 = 0;
        p99 = 0;

        assertThat(judge().latencyMet()).isFalse();
    }

    @Test
    void oneMissingAndOneDuplicateDeliveryDoNotCancelOut() { // 전체 건수는 예상과 같다
        everythingArrivesExcept(0, 5);
        ledger.received(1, 5);

        Verdict verdict = judge();

        assertThat(verdict.received()).isEqualTo(verdict.expectedAll());
        assertThat(verdict.deliveryMissing()).isEqualTo(1);
        assertThat(verdict.deliveryDuplicates()).isEqualTo(1);
        assertThat(verdict.result()).isEqualTo(Result.CONSISTENCY_FAILED);
    }

    @Test
    void oneMissingAndOneDuplicateRowDoNotCancelOut() {
        everythingArrives();
        stored[3] = 0;
        stored[4] = 2;

        Verdict verdict = judge();

        assertThat(verdict.storageMissing()).isEqualTo(1);
        assertThat(verdict.storageDuplicates()).isEqualTo(1);
        assertThat(verdict.result()).isEqualTo(Result.CONSISTENCY_FAILED);
    }

    @Test
    void unsavedMessageIsAStorageLossAndNotAPropagationLoss() {
        java.util.Arrays.fill(stored, 1);
        stored[7] = 0;
        for (int c = 0; c < CONNECTIONS; c++) {
            for (int m = 0; m < MESSAGES; m++) {
                if (m != 7) {
                    ledger.received(c, m);
                }
            }
        }

        Verdict verdict = judge();

        assertThat(verdict.expectedAll()).isEqualTo(200);
        assertThat(verdict.expectedStored()).isEqualTo(198);
        assertThat(verdict.storageMissing()).isEqualTo(1);
        assertThat(verdict.deliveryMissing()).isZero();
    }

    @Test
    void sendThatDidNotStartInTheWindowIsNeitherLostNorExpected() { // 저장·수신 여부와 관계없이 대상이 아니다
        everythingArrives();
        sends(99);
        stored[99] = 0;

        Verdict verdict = judge();

        assertThat(verdict).isEqualTo(new Verdict(Result.PASS, true, true, 99, 1, 198, 198, 200, 0, 0, 0, 0, 0));
    }

    @Test
    void deliveryOfAMessageWithoutARowFails() {
        everythingArrives();
        stored[7] = 0;

        assertThat(judge().deliveredWithoutRow()).isEqualTo(2);
    }

    @Test
    void ninetyNinePercentToleranceAppliesToThroughputOnly() {
        everythingArrives();
        sends(99);
        deliveries = 198;
        assertThat(judge().result()).isEqualTo(Result.PASS);

        DeliveryLedger empty = new DeliveryLedger(CONNECTIONS, MESSAGES);
        Verdict lost = RunJudge.judge(new Facts(CONNECTIONS, 10, 10, targets, stored, oneMissing(empty), deliveries,
                connectedAtStart, 0, 0, 0, 0, 0, p95, p99)); // 전달 0.5%만 빠져도 실패다
        assertThat(lost.targetReached()).isTrue();
        assertThat(lost.result()).isEqualTo(Result.CONSISTENCY_FAILED);
    }

    private static DeliveryLedger oneMissing(DeliveryLedger target) {
        for (int c = 0; c < CONNECTIONS; c++) {
            for (int m = 0; m < MESSAGES; m++) {
                if (c + m > 0) {
                    target.received(c, m);
                }
            }
        }
        return target;
    }

    @Test
    void belowNinetyNinePercentOfEitherRateIsNotAPass() {
        everythingArrives();
        sends(98);
        assertThat(judge().result()).isEqualTo(Result.TARGET_NOT_REACHED);
        sends(100);
        deliveries = 197;
        assertThat(judge().result()).isEqualTo(Result.TARGET_NOT_REACHED);
    }

    @Test
    void latencyAboveEitherGoalIsReportedSeparatelyFromConsistency() {
        everythingArrives();
        p95 = 500_000_001;
        assertThat(judge().result()).isEqualTo(Result.LATENCY_MISSED);
        p95 = 1;
        p99 = 1_000_000_001;
        assertThat(judge().result()).isEqualTo(Result.LATENCY_MISSED);
    }

    @Test
    void disconnectErrorOrWrongIdentityDuringMeasurementFails() {
        everythingArrives();
        disconnects = 1;
        assertThat(judge().result()).isEqualTo(Result.CONSISTENCY_FAILED);
        disconnects = 0;
        errors = 1;
        assertThat(judge().result()).isEqualTo(Result.CONSISTENCY_FAILED);
        errors = 0;
        mismatches = 1;
        assertThat(judge().result()).isEqualTo(Result.CONSISTENCY_FAILED);
    }

    @Test
    void unidentifiedErrorIsNotAPassButDoesNotHideAConfirmedConsistencyFailure() {
        unidentified = 1;
        everythingArrives();
        assertThat(judge().result()).isEqualTo(Result.INVALID);
        deliveries = 100; // 정합성을 확인하지 못했으므로 "정합성은 맞고 목표만 미달"이라고 하지 않는다
        assertThat(judge().result()).isEqualTo(Result.INVALID);

        stored[3] = 2;
        assertThat(judge().result()).isEqualTo(Result.CONSISTENCY_FAILED);
        stored[3] = 1;
        errors = 1;
        assertThat(judge().result()).isEqualTo(Result.CONSISTENCY_FAILED);
    }

    @Test
    void runThatLostAConnectionInWarmupIsNotUsedForTheVerdict() {
        everythingArrives();
        warmupDisconnects = 1;
        assertThat(judge().result()).isEqualTo(Result.INVALID);
        warmupDisconnects = 0;
        connectedAtStart = 1;
        assertThat(judge().result()).isEqualTo(Result.INVALID);
    }
}
