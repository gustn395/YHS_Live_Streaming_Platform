package chatload;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * RF-08 채팅 측정의 시작점(RF-D029). 적은 순서대로 실행하고 결과를 {@code build/chatload/<시각>-<임의 값>}에 쓴다.
 * <ul>
 *   <li>{@code --plan=focus,spread,duplicate,subscribe,presence,reconnect}: 묶음. 실행마다 DB·Redis를 비우고 서버를 새로 띄운다</li>
 *   <li>{@code --run=1}: 회차 번호. 접속자 수 묶음은 방송 수의 순서를 회차로 돌린다</li>
 *   <li>{@code focus-off,spread-off}: 서버 계측을 끈 실행. 계측 비용을 같은 실행 안에서 번갈아 비교할 때 쓴다</li>
 *   <li>{@code --seconds=20/60/5}: focus·spread의 워밍업/본 측정/수집</li>
 * </ul>
 * 결과 상태: {@code OK}, 실제 시스템의 오류·누락·끊김·시간 초과가 있으면 {@code SYSTEM_FAILURE}(값도 남긴다), 도구가 끝내지 못하면
 * {@code ABORTED}다. 어느 것도 결과에서 빼지 않는다.
 */
public final class Rf08Main {

    /** 한 묶음의 결과. {@code problems}가 비어 있지 않으면 시스템 실패다. */
    record Report(List<String> metrics, List<String> problems) {

        Report() {
            this(new ArrayList<>(), new ArrayList<>());
        }

        void add(String metric, double value) {
            metrics.add(metric + "\t" + String.format(Locale.ROOT, "%.3f", value));
        }

        void percentiles(String metric, List<Long> micros) {
            for (double p : new double[] {50, 95, 99}) {
                long value = SendTrace.percentile(micros, p);
                if (value >= 0) {
                    add(metric + "_p" + (int) p + "_ms", value / 1_000.0);
                }
            }
        }

        void require(boolean holds, String problem) {
            if (!holds) {
                problems.add(problem);
            }
        }
    }

    interface Suite {
        Report run(LoadEnvironment environment, Path directory) throws Exception;
    }

    private static final String OFF = "-off";

    private Rf08Main() {
    }

    private static boolean probe(String name) {
        return !name.endsWith(OFF);
    }

    public static void main(String[] args) throws Exception {
        List<String> plan = List.of();
        int run = 1;
        int[] seconds = {20, 60, 5};
        for (String arg : args) {
            String value = arg.substring(arg.indexOf('=') + 1);
            switch (arg.substring(0, Math.max(0, arg.indexOf('=')))) {
                case "--plan" -> plan = ChatLoadMain.items(value);
                case "--run" -> run = Integer.parseInt(value);
                case "--seconds" -> seconds = java.util.Arrays.stream(value.split("/")).mapToInt(Integer::parseInt)
                        .toArray();
                default -> throw new IllegalArgumentException("알 수 없는 인자: " + arg);
            }
        }
        List<Suite> suites = new ArrayList<>();
        for (String name : plan) { // 측정 전에 이름을 모두 확인한다
            suites.add(suite(name.replace(OFF, ""), run, probe(name), seconds));
        }
        Path output = ChatLoadMain.outputDirectory(Path.of("build", "chatload"));
        Path metrics = output.resolve("metrics.tsv");
        Files.writeString(metrics, "run\torder\tsuite\tprobe\tstatus\tmetric\tvalue\n");
        try (LoadEnvironment environment = new LoadEnvironment()) {
            for (int i = 0; i < suites.size(); i++) {
                String prefix = run + "\t" + (i + 1) + "\t" + plan.get(i) + "\t" + (probe(plan.get(i)) ? "on" : "off") + "\t";
                Path directory = Files.createDirectories(output.resolve("%02d-%s".formatted(i + 1, plan.get(i))));
                List<String> lines = new ArrayList<>();
                try {
                    Report report = suites.get(i).run(environment, directory);
                    String status = report.problems().isEmpty() ? "OK" : "SYSTEM_FAILURE";
                    report.metrics().forEach(metric -> lines.add(prefix + status + "\t" + metric));
                    report.problems().forEach(problem -> lines.add(prefix + status + "\tproblem\t" + problem));
                } catch (Exception failed) {
                    failed.printStackTrace();
                    lines.add(prefix + "ABORTED\tproblem\t" + failed);
                }
                Files.write(metrics, lines, java.nio.file.StandardOpenOption.APPEND);
                lines.forEach(System.out::println);
            }
        }
        System.out.println("결과: " + metrics.toAbsolutePath());
    }

    private static Suite suite(String name, int run, boolean probe, int[] seconds) {
        if (!probe && !name.equals("focus") && !name.equals("spread")) {
            throw new IllegalArgumentException("계측 없이 잴 수 없는 묶음이다: " + name);
        }
        return switch (name) {
            case "focus" -> new SendRun(SendPlan.Shape.FOCUS, probe, seconds[0], seconds[1], seconds[2])::execute;
            case "spread" -> new SendRun(SendPlan.Shape.SPREAD, probe, seconds[0], seconds[1], seconds[2])::execute;
            case "duplicate" -> new DuplicateRun()::execute;
            case "subscribe" -> new SubscribeRun()::execute;
            case "reconnect" -> new ReconnectRun()::execute;
            case "presence" -> new PresenceRun(run)::execute;
            default -> throw new IllegalArgumentException("알 수 없는 묶음: " + name);
        };
    }
}
