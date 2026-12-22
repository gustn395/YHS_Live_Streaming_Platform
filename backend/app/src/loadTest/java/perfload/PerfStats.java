package perfload;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 반복 측정 요약(RF-D022 (3)·(9)). 사분위는 선형 보간(표본 분위수 유형 7)이다. 5회 반복의 범위·사분위는 판단 보조 지표이고 통계적
 * 유의성을 뜻하지 않는다(④ 설계 추가 조건 1).
 */
final class PerfStats {

    private PerfStats() {
    }

    record Summary(int count, double min, double q1, double median, double q3, double max) {

        double iqr() {
            return q3 - q1;
        }
    }

    static Summary summarize(List<Double> values) {
        if (values.isEmpty()) {
            throw new IllegalArgumentException("요약할 표본이 없다");
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return new Summary(sorted.size(), sorted.get(0), quantile(sorted, 0.25), quantile(sorted, 0.5),
                quantile(sorted, 0.75), sorted.get(sorted.size() - 1));
    }

    private static double quantile(List<Double> sorted, double p) {
        double position = p * (sorted.size() - 1);
        int lower = (int) Math.floor(position);
        int upper = (int) Math.ceil(position);
        return sorted.get(lower) + (position - lower) * (sorted.get(upper) - sorted.get(lower));
    }

    /** 개선 전 대비 증감률(%). 음수가 감소다. 개선 전이 0이면 정하지 않는다(NaN). */
    static double changePercent(double before, double after) {
        return before == 0 ? Double.NaN : (after - before) / before * 100;
    }

    /** 두 분포의 최소~최대 범위가 겹치는지. */
    static boolean rangesOverlap(Summary a, Summary b) {
        return a.min() <= b.max() && b.min() <= a.max();
    }
}
