package chatload;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 채팅 부하 측정의 시작점. 적은 순서대로 실행하고 결과를 {@code build/chatload/<시각>}에 쓴다.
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
        String[] seconds = {"60", "180", "10"};
        for (String arg : args) {
            String value = arg.substring(arg.indexOf('=') + 1);
            switch (arg.substring(0, Math.max(0, arg.indexOf('=')))) {
                case "--runs" -> runs.addAll(List.of(value.split(",")));
                case "--consistency" -> consistency.addAll(List.of(value.split(",")));
                case "--seconds" -> seconds = value.split("/");
                default -> throw new IllegalArgumentException("알 수 없는 인자: " + arg);
            }
        }
        Path output = Path.of("build", "chatload",
                LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")));
        Files.createDirectories(output);
        try (LoadEnvironment environment = new LoadEnvironment()) {
            int order = 0;
            for (String run : runs) {
                String[] parts = run.split("[x@]");
                LoadRun.Spec spec = new LoadRun.Spec(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]),
                        Integer.parseInt(parts[2]), Integer.parseInt(seconds[0]), Integer.parseInt(seconds[1]),
                        Integer.parseInt(seconds[2]));
                String line;
                try {
                    line = new LoadRun(spec).execute(environment, output.resolve("%02d-%s".formatted(++order,
                            spec.name())));
                } catch (Exception failed) { // 끝내지 못한 실행도 빼지 않고 남기고 다음 실행을 잇는다
                    failed.printStackTrace();
                    line = spec.name() + "," + spec.connections() + "," + spec.rate() + "," + spec.cacheLimit()
                            + ",ABORTED";
                }
                append(output.resolve("summary.csv"), LoadRun.SUMMARY_HEADER, line + "\n");
            }
            for (String limit : consistency) {
                Path file = output.resolve("consistency.csv");
                try {
                    new ConsistencyRun(Integer.parseInt(limit)).execute(environment,
                            output.resolve("consistency-cache" + limit),
                            lines -> append(file, ConsistencyRun.HEADER, lines));
                } catch (Exception failed) { // 끝낸 회차는 이미 썼다. 실패를 남기고 다음 한도를 잇는다
                    failed.printStackTrace();
                    append(file, ConsistencyRun.HEADER, limit + ",ABORTED\n");
                }
            }
        }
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
