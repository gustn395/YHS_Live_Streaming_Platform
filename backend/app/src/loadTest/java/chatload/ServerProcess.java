package chatload;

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
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** {@link ServerMain}을 별도 프로세스로 띄우고 명령을 주고받는다. 서버 로그는 파일에 남긴다. 한 스레드에서 쓴다. */
public final class ServerProcess implements AutoCloseable {

    /** 서버 클래스패스(loadTest 실행 클래스패스)를 적은 파일. Gradle 태스크가 넣는다. 테스트 클래스는 들어 있지 않다. */
    private static final String CLASSPATH_FILE_PROPERTY = "chatload.server-classpath-file";
    /** 개발 PC의 설정이 측정 조건에 섞이지 않도록 물려받지 않는 환경변수의 접두사. */
    private static final List<String> NOT_INHERITED = List.of("SPRING_", "MEMBER_", "AUTH_", "CHAT_", "STREAMING_",
            "BROADCAST_", "RECORDING_", "GOOGLE_", "SERVER_", "BACKEND_", "SPRINGDOC_", "MANAGEMENT_", "LOGGING_", "JAVA_TOOL_OPTIONS",
            "JDK_JAVA_OPTIONS", "_JAVA_OPTIONS");
    private static final String CLOSED = "(closed)";

    private final Process process;
    private final BufferedWriter commands;
    private final BlockingQueue<String> replies = new LinkedBlockingQueue<>();
    private final Path log;
    /** 서버 로그 파일을 열거나 쓰지 못한 원인. */
    private volatile IOException logFailure;
    private final int port;
    private final int cacheLimit;

    private ServerProcess(LoadEnvironment environment, int cacheLimit, String heap, Path log,
                          List<String> options) throws IOException {
        this.log = log;
        Files.createDirectories(log.toAbsolutePath().getParent());
        // 클래스패스가 Windows 명령줄 길이 제한을 넘을 수 있어 인자 파일로 준다
        Path arguments = Files.createTempFile("chatload", ".args");
        Process started = null;
        try {
            String classpathFile = System.getProperty(CLASSPATH_FILE_PROPERTY);
            if (classpathFile == null) {
                throw new IllegalStateException(CLASSPATH_FILE_PROPERTY + "가 없다. Gradle 태스크로 실행한다");
            }
            Files.writeString(arguments, "-cp \"" + Files.readString(Path.of(classpathFile)).replace("\\", "/") + "\"");
            List<String> command = new ArrayList<>(List.of(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                    "-Xms" + heap, "-Xmx" + heap, "-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8",
                    "@" + arguments, ServerMain.class.getName(), String.valueOf(cacheLimit),
                    log.toAbsolutePath().getParent().toString()));
            command.addAll(options);
            ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
            builder.environment().keySet().removeIf(key -> NOT_INHERITED.stream().anyMatch(key.toUpperCase()::startsWith));
            builder.environment().putAll(environment.serverVariables());
            started = builder.start();
            environment.startedServer(started);
            process = started;
            commands = new BufferedWriter(new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8));
            Thread reader = new Thread(this::readOutput, "chatload-server-output");
            reader.setDaemon(true);
            reader.start();
            String[] ready = reply(120).split(" ");
            port = Integer.parseInt(ready[1]);
            this.cacheLimit = Integer.parseInt(ready[2]);
        } catch (IOException | RuntimeException failed) { // 호출자는 이 객체를 받지 못하므로 띄운 프로세스를 여기서 끝낸다
            if (started != null) {
                try {
                    terminate(started);
                } catch (RuntimeException alsoFailed) {
                    failed.addSuppressed(alsoFailed);
                }
            }
            throw failed;
        } finally {
            arguments.toFile().delete(); // 지우지 못해도 시작 결과나 최초 예외를 바꾸지 않는다
        }
    }

    /** 서버를 띄우고 요청을 받을 수 있을 때까지 기다린다. {@code options}는 {@code --이름=값} 형식의 서버 설정이다. */
    public static ServerProcess start(LoadEnvironment environment, int cacheLimit, String heap, Path log,
                                      String... options) {
        try {
            return new ServerProcess(environment, cacheLimit, heap, log, List.of(options));
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    public int port() {
        return port;
    }

    boolean isAlive() {
        return process.isAlive();
    }

    /** 브로커에서 읽은 실제 조회 캐시 한도. */
    public int cacheLimit() {
        return cacheLimit;
    }

    public String token(long memberId) {
        return command("token " + memberId);
    }

    public String command(String command) {
        try {
            commands.write(command);
            commands.newLine();
            commands.flush();
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        return reply(30);
    }

    /** 종료 처리 없이 프로세스를 강제로 끝낸다. */
    public void kill() {
        terminate(process);
    }

    /** 정상 종료를 요청하고, 끝나지 않으면 강제로 끝낸다. */
    @Override
    public void close() {
        try {
            commands.close();
            if (process.waitFor(30, TimeUnit.SECONDS)) {
                return;
            }
        } catch (IOException alreadyClosed) {
            // 이미 끝난 프로세스다
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
        kill();
    }

    /** 강제로 끝내고 종료를 확인한다. 이미 인터럽트된 스레드에서도 기다리고, 인터럽트 상태는 되돌려 놓는다. */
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
                process.destroyForcibly();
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
                if (line.startsWith(ServerMain.REPLY)) {
                    replies.add(line.substring(ServerMain.REPLY.length()));
                } else {
                    file.write(line);
                    file.write('\n');
                    file.flush();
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
