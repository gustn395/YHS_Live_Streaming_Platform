package perfload;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.stream.Stream;

/**
 * {@link PerfRf04Main}이 남긴 TSV를 모아 경우·지표마다 변형별 요약(중앙값·사분위·범위)과 기준 변형 대비 증감률을 만든다(RF-D022 (9)).
 * 기준 변형은 {@code none}(인덱스 없음), 없으면 {@code baseline}(기본 서버 시나리오), {@code trgm-none}, {@code before} 순이다. 범위
 * 겹침과 사분위는 판단 보조 지표이며 통계적 유의성을 뜻하지 않는다.
 */
final class PerfRf04Aggregate {

    private static final List<String> BASES = List.of("none", "baseline", "trgm-none", "before");

    private PerfRf04Aggregate() {
    }

    /** {@code group}: 묶음·분포·경우·지표. {@code sources}: 그 변형 표본의 측정 소스 요약 값들. */
    record Comparison(String group, String variant, boolean base, PerfStats.Summary summary, double changePercent,
                      boolean overlapsBase, String sources) {
    }

    static List<Comparison> compare(List<String> lines) {
        Map<String, Map<String, Map<String, List<Double>>>> values = new LinkedHashMap<>();
        Map<String, Map<String, TreeSet<String>>> sources = new LinkedHashMap<>();
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            String[] f = line.split("\t");
            String group = String.join(" | ", f[0], f[1].isEmpty() ? "-" : f[1], f[6], f[7]);
            values.computeIfAbsent(group, key -> new LinkedHashMap<>()).computeIfAbsent(f[5], key -> new LinkedHashMap<>())
                    .computeIfAbsent(f[3], key -> new ArrayList<>()).add(Double.parseDouble(f[8]));
            sources.computeIfAbsent(group, key -> new LinkedHashMap<>()).computeIfAbsent(f[5], key -> new TreeSet<>())
                    .add(f[4]);
        }
        List<Comparison> comparisons = new ArrayList<>();
        values.forEach((group, byVariantRun) -> {
            // 같은 실행 안의 반복 기록은 실행별 중앙값 하나로 줄여, 표본 수 n이 독립 실행 수가 되게 한다
            Map<String, List<Double>> byVariant = new LinkedHashMap<>();
            byVariantRun.forEach((variant, byRun) -> byVariant.put(variant,
                    byRun.values().stream().map(runValues -> PerfStats.summarize(runValues).median()).toList()));
            String base = BASES.stream().filter(byVariant::containsKey).findFirst().orElse(null);
            List<String> order = new ArrayList<>();
            if (base != null) {
                order.add(base);
            }
            byVariant.keySet().stream().filter(variant -> !variant.equals(base)).forEach(order::add);
            PerfStats.Summary baseSummary = base == null ? null : PerfStats.summarize(byVariant.get(base));
            for (String variant : order) {
                PerfStats.Summary summary = PerfStats.summarize(byVariant.get(variant));
                boolean isBase = variant.equals(base) || baseSummary == null;
                comparisons.add(new Comparison(group, variant, isBase, summary,
                        isBase ? Double.NaN : PerfStats.changePercent(baseSummary.median(), summary.median()),
                        !isBase && PerfStats.rangesOverlap(baseSummary, summary),
                        String.join(",", sources.get(group).get(variant))));
            }
        });
        return comparisons;
    }

    /** {@code directory}의 {@code rf04-*.tsv}를 모두 읽어 집계 보고서를 쓰고 그 경로를 돌려준다. */
    static Path write(Path directory) throws IOException {
        List<String> lines = new ArrayList<>();
        try (Stream<Path> files = Files.list(directory)) {
            for (Path file : files.filter(path -> path.getFileName().toString().matches("rf04-.*\\.tsv")).sorted()
                    .toList()) {
                lines.addAll(Files.readAllLines(file));
            }
        }
        StringBuilder out = new StringBuilder("# RF-04 측정 집계\n\n");
        out.append("- 표본 수 n은 독립 실행 수다. 범위 겹침·사분위는 판단 보조 지표이고 통계적 유의성을 뜻하지 않는다.\n");
        out.append("- 증감률은 기준 변형(none → baseline → trgm-none → before) 중앙값 대비다. 음수가 감소다.\n\n");
        out.append("| 묶음 | 분포 | 경우 | 지표 | 변형 | n | 중앙값 | 사분위 범위 | 최소~최대 | 증감률(%) | 기준과 범위 겹침 | 측정 소스 |\n");
        out.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
        for (Comparison c : compare(lines)) {
            PerfStats.Summary s = c.summary();
            out.append("| ").append(c.group()).append(" | ").append(c.variant()).append(" | ").append(s.count())
                    .append(" | ").append(f(s.median())).append(" | ").append(f(s.iqr())).append(" | ")
                    .append(f(s.min())).append("~").append(f(s.max())).append(" | ")
                    .append(Double.isNaN(c.changePercent()) ? "-" : f(c.changePercent())).append(" | ")
                    .append(c.base() ? "-" : c.overlapsBase() ? "겹침" : "안 겹침").append(" | ")
                    .append(c.sources()).append(" |\n");
        }
        Path file = directory.resolve("rf04-aggregate-"
                + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")) + ".md");
        Files.writeString(file, out.toString());
        return file;
    }

    private static String f(double value) {
        return "%.2f".formatted(value);
    }
}
