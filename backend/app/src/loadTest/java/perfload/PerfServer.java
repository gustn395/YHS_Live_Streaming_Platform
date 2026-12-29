package perfload;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

/** {@link PerfServerMain}을 별도 프로세스로 띄우고 명령을 주고받는다. 서버 로그는 파일에 남긴다. 한 스레드에서 쓴다. */
final class PerfServer implements AutoCloseable {

    /** 서버 클래스패스(loadTest 실행 클래스패스). Gradle 태스크가 넣는다. */
    static final String CLASSPATH_FILE_PROPERTY = "perfload.server-classpath-file";
    /**
     * 부모 프로세스에서 물려받는 환경변수: OS·JVM 실행에 필요한 것만(대소문자 무시). 그 밖은 표기(점·소문자·다른 키 이름)와 관계없이
     * 물려받지 않는다. Spring이 환경변수를 프로파일 설정보다 우선하므로, 개발 PC의 값이 측정 격리를 바꾸지 못하게 한다(RF-D018 (2)).
     */
    private static final Set<String> INHERITED = Set.of("PATH", "PATHEXT", "SYSTEMROOT", "WINDIR", "COMSPEC", "TEMP", "TMP",
            "TMPDIR", "USERPROFILE", "HOME", "USERNAME", "USER", "LANG", "LC_ALL", "TZ");
    /** 명령줄 인자로 고정하는 저장소 접속 대상(환경변수 이름 → 설정 키). 명령줄 인자는 설정 파일·환경보다 우선한다. */
    private static final Map<String, List<String>> PINNED_TARGETS = Map.of(
            "SPRING_DATASOURCE_URL", List.of("spring.datasource.url", "spring.datasource.hikari.jdbc-url"),
            "SPRING_DATA_REDIS_HOST", List.of("spring.data.redis.host"),
            "SPRING_DATA_REDIS_PORT", List.of("spring.data.redis.port"),
            "SPRING_MAIL_HOST", List.of("spring.mail.host"),
            "SPRING_MAIL_PORT", List.of("spring.mail.port"));
    private static final String CLOSED = "(closed)";

    private final Process process;
    private final BufferedWriter commands;
    private final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
    private final Path log;
    /** 서버 프로세스의 작업 폴더. 빈 임시 폴더라 실행 폴더의 application.yml·config/를 읽지 않는다(RF-D018 (2)). */
    private final Path workDir;
    private final int port;
    private final int managementPort;
    private final boolean statisticsEnabled;
    private volatile IOException logFailure;

    PerfServer(Map<String, String> variables, String heap, Path log) throws IOException {
        this(variables, heap, log, "baseline");
    }

    /** {@code scenario}: {@link PerfServerMain#SCENARIOS} 중 하나(RF-04 서버 고정 시나리오). 값은 서버 쪽 상수로만 정한다. */
    PerfServer(Map<String, String> variables, String heap, Path log, String scenario) throws IOException {
        PerfServerMain.scenarioOptions(scenario); // 띄우기 전에 이름을 확인한다
        this.log = log;
        Files.createDirectories(log.toAbsolutePath().getParent());
        String classpathFile = System.getProperty(CLASSPATH_FILE_PROPERTY);
        if (classpathFile == null) {
            throw new IllegalStateException(CLASSPATH_FILE_PROPERTY + "가 없다. Gradle 태스크 perfBaseline으로 실행한다");
        }
        // 클래스패스가 Windows 명령줄 길이 제한을 넘을 수 있어 인자 파일로 준다
        Path arguments = Files.createTempFile("perfload", ".args");
        workDir = Files.createTempDirectory("perfload-server");
        Process started = null;
        try {
            Files.writeString(arguments, "-cp \"" + Files.readString(Path.of(classpathFile)).replace("\\", "/") + "\"");
            List<String> command = new ArrayList<>(List.of(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xms" + heap, "-Xmx" + heap, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                    "@" + arguments, PerfServerMain.class.getName()));
            command.addAll(pinnedArguments(variables));
            command.add(PerfServerMain.SCENARIO_ARGUMENT + scenario);
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true).directory(workDir.toFile());
            Map<String, String> environment = childEnvironment(System.getenv(), variables);
            builder.environment().clear();
            builder.environment().putAll(environment);
            started = builder.start();
            process = started;
            commands = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            Thread reader = new Thread(this::readOutput, "perfload-server-output");
            reader.setDaemon(true);
            reader.start();
            String[] ready = reply(180).split(" ");
            port = Integer.parseInt(ready[1]);
            managementPort = Integer.parseInt(ready[2]);
            statisticsEnabled = Boolean.parseBoolean(ready[3]);
        } catch (IOException | RuntimeException failed) { // 호출자는 이 객체를 받지 못하므로 띄운 프로세스를 여기서 끝낸다
            if (started != null) {
                terminate(started);
            }
            deleteWorkDir();
            throw failed;
        } finally {
            arguments.toFile().delete();
        }
    }

    /** 서버 프로세스의 환경: 부모 환경 중 {@link #INHERITED}와 측정 도구가 정한 값. */
    static Map<String, String> childEnvironment(Map<String, String> parent, Map<String, String> variables) {
        Map<String, String> child = new LinkedHashMap<>();
        parent.forEach((key, value) -> {
            if (INHERITED.contains(key.toUpperCase(Locale.ROOT))) {
                child.put(key, value);
            }
        });
        child.putAll(variables);
        return child;
    }

    /** 측정 도구가 띄운 저장소를 가리키는 명령줄 인자. 다른 키 이름(예: Hikari jdbc-url)으로도 대상을 바꾸지 못하게 같이 고정한다. */
    static List<String> pinnedArguments(Map<String, String> variables) {
        List<String> pinned = new ArrayList<>();
        new TreeMap<>(PINNED_TARGETS).forEach((variable, keys) -> {
            String value = variables.get(variable);
            if (value == null) {
                throw new IllegalArgumentException("측정 서버 접속 대상이 없다: " + variable);
            }
            keys.forEach(key -> pinned.add("--" + key + "=" + value));
        });
        return pinned;
    }

    int port() {
        return port;
    }

    int managementPort() {
        return managementPort;
    }

    boolean statisticsEnabled() {
        return statisticsEnabled;
    }

    String command(String command) {
        try {
            commands.write(command);
            commands.newLine();
            commands.flush();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return reply(30);
    }

    /** 정상 종료를 요청하고, 끝나지 않으면 강제로 끝낸다. */
    @Override
    public void close() {
        try {
            commands.close();
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                terminate(process);
            }
        } catch (IOException alreadyClosed) {
            terminate(process); // 이미 끝났으면 바로 돌아온다
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            terminate(process);
        } finally {
            deleteWorkDir();
        }
    }

    /** 끝난 서버의 작업 폴더를 지운다. 지우지 못해도 측정 결과에는 영향이 없어 넘어간다(OS 임시 폴더). */
    private void deleteWorkDir() {
        try (Stream<Path> paths = Files.walk(workDir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> path.toFile().delete());
        } catch (IOException ignored) {
            // 임시 폴더 정리 실패
        }
    }

    /** 강제로 끝내고 종료를 확인한다(chatload ServerProcess와 같은 방식). 인터럽트 상태는 되돌려 놓는다. */
    private static void terminate(Process process) {
        boolean interrupted = Thread.interrupted();
        try {
            if (!process.destroyForcibly().waitFor(30, TimeUnit.SECONDS)) {
                throw new IllegalStateException("서버 프로세스가 끝나지 않는다: pid=" + process.pid());
            }
        } catch (InterruptedException ex) {
            interrupted = true;
            throw new IllegalStateException(ex);
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private String reply(int seconds) {
        try {
            String reply = replies.poll(seconds, TimeUnit.SECONDS);
            if (reply == null || reply.equals(CLOSED)) {
                terminate(process);
                throw new IllegalStateException((logFailure == null ? "서버가 답하지 않는다. 로그: "
                        : "서버 로그를 쓰지 못했다: ") + log.toAbsolutePath(), logFailure);
            }
            return reply;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
    }

    private void readOutput() {
        BufferedReader output = new BufferedReader(
                new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8));
        try (Writer file = Files.newBufferedWriter(log)) {
            for (String line = nextLine(output); line != null; line = nextLine(output)) {
                if (line.startsWith(PerfServerMain.REPLY)) {
                    replies.add(line.substring(PerfServerMain.REPLY.length()));
                } else {
                    file.write(line);
                    file.write(System.lineSeparator());
                }
            }
        } catch (IOException failed) {
            logFailure = failed;
        }
        replies.add(CLOSED);
    }

    /** 강제 종료로 파이프가 끊긴 것도 출력의 끝으로 본다. */
    private static String nextLine(BufferedReader output) {
        try {
            return output.readLine();
        } catch (IOException closed) {
            return null;
        }
    }
}
