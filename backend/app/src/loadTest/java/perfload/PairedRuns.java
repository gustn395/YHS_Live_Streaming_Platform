package perfload;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 한 지표의 전후 비교(RF-08). 회차마다 두 변형을 ABBA(홀수)·BAAB(짝수) 순서로 재고, 같은 회차의 같은 변형은 평균 하나로 먼저 묶어 표본 수를
 * 회차 수로 유지한다. 판정은 회차별 변화율의 중앙값이다. 유의성 검정이 아니다.
 */
final class PairedRuns {

    static final double REVIEW_PERCENT = 10;

    record Result(int runs, PerfStats.Summary before, PerfStats.Summary after, List<Double> changes,
                  double medianChange) {

        /** 나빠진 비율이 {@link #REVIEW_PERCENT}를 넘어 사람이 다시 볼 대상인지. 자동 기각이 아니다. */
        boolean needsReview() {
            return medianChange > REVIEW_PERCENT + 1e-9;
        }
    }

    /** 회차 → 변형(참 = 후) → 위치 순서의 값. */
    private final Map<Integer, Map<Boolean, TreeMap<Integer, Double>>> values = new TreeMap<>();

    static List<String> order(int run, String before, String after) {
        return run % 2 == 1 ? List.of(before, after, after, before) : List.of(after, before, before, after);
    }

    void add(int run, int position, boolean after, double value) {
        values.computeIfAbsent(run, r -> new TreeMap<>()).computeIfAbsent(after, a -> new TreeMap<>())
                .put(position, value);
    }

    Result result() {
        List<Double> before = new ArrayList<>();
        List<Double> after = new ArrayList<>();
        List<Double> changes = new ArrayList<>();
        values.forEach((run, variants) -> {
            if (variants.size() != 2) {
                throw new IllegalStateException(run + "회차에 한 변형의 값이 없다");
            }
            double a = mean(variants.get(false));
            double b = mean(variants.get(true));
            before.add(a);
            after.add(b);
            changes.add(PerfStats.changePercent(a, b));
        });
        return new Result(changes.size(), PerfStats.summarize(before), PerfStats.summarize(after), changes,
                PerfStats.summarize(changes).median());
    }

    /** 같은 회차·같은 변형에서 뒤 위치가 앞 위치보다 얼마나 다른지(%). 순서 효과와 오염을 찾는 데 쓴다. */
    List<Double> positionDifferences() {
        List<Double> differences = new ArrayList<>();
        values.values().forEach(variants -> variants.values().stream().filter(byPosition -> byPosition.size() > 1)
                .forEach(byPosition -> differences.add(PerfStats.changePercent(byPosition.firstEntry().getValue(),
                        byPosition.lastEntry().getValue()))));
        return differences;
    }

    private static double mean(TreeMap<Integer, Double> byPosition) {
        return byPosition.values().stream().mapToDouble(Double::doubleValue).average().orElseThrow();
    }
}
