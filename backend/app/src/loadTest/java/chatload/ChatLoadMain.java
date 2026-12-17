package chatload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 채팅 부하 측정의 시작점. 적은 순서대로 실행하고 결과를 {@code build/chatload/<시각>-<임의 값>}에 쓴다.
 * <ul>
 *   <li>{@code --runs=1000x20@0,1000x20@1024}: 연결 수 x 초당 메시지 @ 조회 캐시 한도</li>
 *   <li>{@code --consistency=0,1024}: 집계·전달 정합성을 볼 조회 캐시 한도</li>
 *   <li>{@code --seconds=60/180/10}: 워밍업/본 측정/수집(기본값)</li>
 * </ul>
 */
public final class ChatLoadMain {

    private ChatLoadMain() {
    }

    public static void main(String[] args) throws Exception {
        List<String> runs = new ArrayList<>();
        List<String> consistency = new ArrayList<>();
        int[] seconds = {60, 180, 10};
        for (String arg : args) {
            String value = arg.substring(arg.indexOf('=') + 1);
            switch (arg.substring(0, Math.max(0, arg.indexOf('=')))) {
                case "--runs" -> runs.addAll(items(value));
                case "--consistency" -> consistency.addAll(items(value));
                case "--seconds" -> seconds = seconds(value);
                default -> throw new IllegalArgumentException("알 수 없는 인자: " + arg);
            }
        }
        Path output = outputDirectory(Path.of("build", "chatload"));
        try (LoadEnvironment environment = new LoadEnvironment()) {
            int order = 0;
            for (String run : runs) {
                order++;
                String line;
                try {
                    LoadRun.Spec spec = LoadRun.Spec.parse(run, seconds[0], seconds[1], seconds[2]);
                    line = new LoadRun(spec).execute(environment, output.resolve("%02d-%s".formatted(order,
                            spec.name())));
                } catch (Exception failed) { // 끝내지 못한 실행도 빼지 않고 남기고 다음 실행을 잇는다
                    failed.printStackTrace();
                    line = run + ",,,,ABORTED";
                }
                append(output.resolve("summary.csv"), LoadRun.SUMMARY_HEADER, line + "\n");
            }
            Path file = output.resolve("consistency.csv");
            String header = "order," + ConsistencyRun.HEADER;
            order = 0;
            for (String limit : consistency) { // CSV의 order가 같은 번호의 로그 디렉터리를 가리킨다
                int number = ++order;
                try {
                    new ConsistencyRun(Integer.parseInt(limit)).execute(environment,
                            output.resolve("consistency-%02d-cache%s".formatted(number, limit)),
                            lines -> append(file, header, lines.replaceAll("(?m)^(?=.)", number + ",")));
                } catch (Exception failed) { // 끝낸 회차는 이미 썼다. 실패를 남기고 다음 한도를 잇는다
                    failed.printStackTrace();
                    append(file, header, number + "," + limit + ",ABORTED\n");
                }
            }
        }
    }

    /** 실행마다 새로 만든다. 같은 초에 시작한 다른 실행과도 겹치지 않는다. */
    static Path outputDirectory(Path parent) throws IOException {
        Files.createDirectories(parent);
        return Files.createTempDirectory(parent,
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-")));
    }

    /** 쉼표로 나눈 항목. 빈 항목도 남겨 실패(ABORTED)로 드러나게 한다. */
    static List<String> items(String value) {
        return List.of(value.split(",", -1));
    }

    private static int[] seconds(String value) {
        int[] seconds = Arrays.stream(value.split("/")).mapToInt(Integer::parseInt).toArray();
        if (seconds.length != 3 || Arrays.stream(seconds).anyMatch(each -> each <= 0)) {
            throw new IllegalArgumentException("--seconds는 워밍업/본 측정/수집이고 모두 1 이상이다: " + value);
        }
        return seconds;
    }

    private static void append(Path file, String header, String lines) {
        try {
            if (!Files.exists(file)) {
                Files.writeString(file, header + "\n");
            }
            Files.writeString(file, lines, StandardOpenOption.APPEND);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        System.out.println(LocalDateTime.now().withNano(0) + "\n" + lines.trim());
    }
}
