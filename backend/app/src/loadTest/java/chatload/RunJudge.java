package chatload;

/** 측정 한 번의 판정(CH-D057·CH-D058). */
public final class RunJudge {

    /** 실제 처리량이 목표의 이 비율 이상이면 도달로 본다. 정합성에는 쓰지 않는다. */
    private static final double THROUGHPUT_TOLERANCE = 0.99;
    private static final long P95_GOAL_NANOS = 500_000_000;
    private static final long P99_GOAL_NANOS = 1_000_000_000;

    public enum Result { PASS, LATENCY_MISSED, TARGET_NOT_REACHED, CONSISTENCY_FAILED, INVALID }

    /**
     * 측정에서 모은 사실.
     *
     * @param targets 예정한 SEND마다, 본 측정 구간 안에 전송을 실제로 시작했는지. 시작한 것만 대상 SEND다(CH-D058 (2))
     * @param storedRows 예정한 SEND(식별자)마다 DB에 있는 행 수
     * @param deliveriesInWindow 본 측정 구간에 받은 대상 메시지 수신 수(중복 포함)
     * @param unidentifiedErrors 본 측정 중에 왔지만 어느 SEND의 오류인지 알 수 없는 개인 오류 수
     * @param identityMismatches 같은 대상 SEND가 DB의 messageId와 다른 ID로 전달된 수
     */
    public record Facts(int targetConnections, int targetRate, int measureSeconds, boolean[] targets,
                        int[] storedRows, DeliveryLedger ledger, long deliveriesInWindow, int connectedAtStart,
                        int warmupDisconnects, int disconnects, long unexpectedErrors, long unidentifiedErrors,
                        long identityMismatches, long p95Nanos, long p99Nanos) {
    }

    /**
     * @param sends 대상 SEND 수
     * @param notStarted 예정했지만 본 측정 구간 안에 시작하지 못한 SEND 수. 대상이 아니며 목표 부하 미달로 드러난다
     */
    public record Verdict(Result result, boolean targetReached, boolean latencyMet, long sends, long notStarted,
                          long expectedAll, long expectedStored, long received, long storageMissing,
                          long storageDuplicates, long deliveryMissing, long deliveryDuplicates,
                          long deliveredWithoutRow) {
    }

    private RunJudge() {
    }

    /** 저장은 대상 SEND마다, 전달은 저장된 메시지와 대상 연결의 조합마다 센다. 전체 건수는 기록용이고 판정에 쓰지 않는다. */
    public static Verdict judge(Facts facts) {
        int[] rows = facts.storedRows();
        long sends = 0;
        long stored = 0;
        long storageDuplicates = 0;
        long deliveryMissing = 0;
        long deliveryDuplicates = 0;
        long withoutRow = 0;
        for (int message = 0; message < rows.length; message++) {
            if (!facts.targets()[message]) {
                continue;
            }
            sends++;
            if (rows[message] > 0) {
                stored++;
            }
            if (rows[message] > 1) {
                storageDuplicates++;
            }
            for (int connection = 0; connection < facts.targetConnections(); connection++) {
                int state = facts.ledger().state(connection, message);
                if (rows[message] == 0) {
                    withoutRow += state > 0 ? 1 : 0;
                } else if (state == 0) {
                    deliveryMissing++;
                } else if (state > 1) {
                    deliveryDuplicates++;
                }
            }
        }
        long storageMissing = sends - stored;
        double expectedSends = (double) facts.targetRate() * facts.measureSeconds();
        boolean targetReached = sends >= expectedSends * THROUGHPUT_TOLERANCE
                && facts.deliveriesInWindow() >= expectedSends * facts.targetConnections() * THROUGHPUT_TOLERANCE;
        // 받은 것이 없으면 분위수가 0이라 목표를 지킨 것처럼 보인다
        boolean latencyMet = facts.ledger().receivedCount() > 0 && facts.p95Nanos() <= P95_GOAL_NANOS
                && facts.p99Nanos() <= P99_GOAL_NANOS;
        boolean consistent = storageMissing + storageDuplicates + deliveryMissing + deliveryDuplicates + withoutRow
                + facts.disconnects() + facts.unexpectedErrors() + facts.identityMismatches() == 0;

        Result result;
        if (facts.warmupDisconnects() > 0 || facts.connectedAtStart() < facts.targetConnections()) {
            result = Result.INVALID;
        } else if (!consistent) {
            result = Result.CONSISTENCY_FAILED;
        } else if (facts.unidentifiedErrors() > 0) { // 확인된 정합성 실패가 먼저다. 실패가 없을 때만 판정 불가로 둔다
            result = Result.INVALID;
        } else if (!targetReached) {
            result = Result.TARGET_NOT_REACHED;
        } else {
            result = latencyMet ? Result.PASS : Result.LATENCY_MISSED;
        }
        return new Verdict(result, targetReached, latencyMet, sends, rows.length - sends,
                sends * facts.targetConnections(), stored * facts.targetConnections(), facts.ledger().receivedCount(), storageMissing, storageDuplicates,
                deliveryMissing, deliveryDuplicates, withoutRow);
    }
}
