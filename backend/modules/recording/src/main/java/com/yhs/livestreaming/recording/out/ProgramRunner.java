package com.yhs.livestreaming.recording.out;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 외부 프로그램 실행(RC-D022·RC-D045 (3)). 셸을 거치지 않고 인자를 배열로 넘긴다. 두 출력을 따로 읽어 파이프가 차서 멈추지 않게 하고,
 * 표준 출력은 한 줄씩 넘기며 오류 출력은 끝부분만 남긴다. 어떻게 끝나든 돌아오기 전에
 * 자식과, 도는 동안 확인한 자손을 끝낸다.
 *
 * <p>자손은 0.1초마다 부모와 자식의 관계로 확인해 핸들로 기억한다. 이름이나 PID만으로 찾지 않아 다른 작업의 프로세스는 건드리지 않는다. 한계: 부모가
 * 끝나기 직전 0.1초 안에 만든 자손은 놓칠 수 있다. 우리가 실행하는 ffmpeg와 ffprobe는 자식을 만들지 않는다. Backend가 강제로 죽으면 자식이
 * 남을 수 있다. 다음 실행은 그것을 끄지 않고 {@link ProcessProbe}로 종료만 확인한다.
 */
class ProgramRunner {

    private static final Logger log = LoggerFactory.getLogger(ProgramRunner.class);
    static final int ERROR_TAIL_CHARS = 8_192;
    /** 프레임 하나의 디코더 로그가 한 줄에 모두 들어온다. */
    private static final int MAX_LINE_CHARS = 1 << 20;
    private static final long POLL_MILLIS = 100;
    private static final long CLOSE_WAIT_MILLIS = 5_000;

    enum Ending { EXITED, TIMED_OUT, STOPPED }

    /**
     * @param exitCode  EXITED일 때만 뜻이 있다. 0이어도 결과가 온전하다는 뜻은 아니다(RC-D043 (3))
     * @param errorTail 오류 출력의 끝부분. 파일 경로가 들어 있을 수 있다
     */
    record Result(Ending ending, int exitCode, String errorTail) {
    }

    interface StartListener {
        void started(ProcessHandle process) throws IOException;
    }

    /**
     * @param line 표준 출력 한 줄마다 읽기 스레드에서 부른다. 예외를 던지면 프로그램을 멈추고 그 예외를 던진다
     * @param stop 약 0.1초마다 부른다. true면 프로그램을 멈춘다
     * @throws IOException          시작하지 못했거나 출력을 끝까지 읽지 못했다
     * @throws InterruptedException 기다리는 스레드가 중단됐다. 프로그램은 이미 멈췄다
     */
    Result run(List<String> command, Path directory, Duration timeout, Consumer<String> line, BooleanSupplier stop)
            throws IOException, InterruptedException {
        return run(command, directory, timeout, line, stop, process -> { });
    }

    /** @param onStart 시작한 직후에 부른다. 예외를 던지면 프로그램을 멈추고 그 예외를 던진다 */
    Result run(List<String> command, Path directory, Duration timeout, Consumer<String> line, BooleanSupplier stop,
               StartListener onStart) throws IOException, InterruptedException {
        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).directory(directory.toFile()).start();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        StringBuffer errors = new StringBuffer();
        Set<ProcessHandle> owned = new LinkedHashSet<>(List.of(process.toHandle()));
        try {
            process.getOutputStream().close();
            onStart.started(process.toHandle());
            Thread output = reader("recording-program-out", process.getInputStream(), failure,
                    reader -> readLines(reader, line));
            Thread error = reader("recording-program-err", process.getErrorStream(), failure,
                    reader -> keepTail(reader, errors));
            Ending ending = await(process, owned, timeout.toNanos(), started, failure, stop);
            if (ending != Ending.EXITED) {
                kill(owned);
            }
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLOSE_WAIT_MILLIS);
            boolean closed = join(output, deadline) & join(error, deadline);
            rethrow(failure.get());
            if (ending == Ending.EXITED && !closed) {
                throw new IOException("프로그램이 끝났지만 출력이 닫히지 않았다");
            }
            return new Result(ending, ending == Ending.EXITED ? process.exitValue() : -1, errors.toString().strip());
        } finally {
            kill(owned);
        }
    }

    private static Ending await(Process process, Set<ProcessHandle> owned, long timeout, long started,
                                AtomicReference<Throwable> failure, BooleanSupplier stop) throws InterruptedException {
        while (!process.waitFor(POLL_MILLIS, TimeUnit.MILLISECONDS)) {
            process.descendants().forEach(owned::add);
            if (failure.get() != null || stop.getAsBoolean()) {
                return Ending.STOPPED;
            }
            if (System.nanoTime() - started >= timeout) {
                return Ending.TIMED_OUT;
            }
        }
        return Ending.EXITED;
    }

    /**
     * 자손까지 강제로 끝내고 모두 끝날 때까지 최대 5초 기다린다. 부모가 먼저 끝났어도 기억한 자손은 끝낸다. 결과 파일은 버릴 것이라 정상 종료를 기다리지 않는다.
     */
    private static void kill(Set<ProcessHandle> owned) {
        // 끝난 부모의 PID는 다른 프로세스가 다시 쓸 수 있어 살아 있는 것의 자손만 더 찾는다
        List<ProcessHandle> tree = owned.stream().filter(ProcessHandle::isAlive)
                .flatMap(handle -> Stream.concat(handle.descendants(), Stream.of(handle)))
                .distinct().toList();
        tree.forEach(ProcessHandle::destroyForcibly);
        boolean interrupted = false;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLOSE_WAIT_MILLIS);
        while (tree.stream().anyMatch(ProcessHandle::isAlive)) {
            if (System.nanoTime() >= deadline) {
                log.error("외부 프로그램이 끝나지 않았다: count={}", tree.stream().filter(ProcessHandle::isAlive).count());
                break;
            }
            try {
                Thread.sleep(10);
            } catch (InterruptedException ex) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private interface Reading {
        void read(Reader reader) throws IOException;
    }

    private static Thread reader(String name, InputStream stream, AtomicReference<Throwable> failure, Reading reading) {
        Thread thread = new Thread(() -> {
            try (Reader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                reading.read(reader);
            } catch (IOException | RuntimeException | Error ex) {
                failure.compareAndSet(null, ex);
            }
        }, name);
        thread.setDaemon(true);
        thread.start();
        return thread;
    }

    private static void readLines(Reader reader, Consumer<String> consumer) throws IOException {
        StringBuilder line = new StringBuilder();
        for (int c = reader.read(); c >= 0; c = reader.read()) {
            if (c == '\n') {
                consumer.accept(line.toString());
                line.setLength(0);
            } else if (c != '\r') {
                if (line.length() == MAX_LINE_CHARS) {
                    throw new IOException("프로그램 출력의 한 줄이 너무 길다");
                }
                line.append((char) c);
            }
        }
        // 줄바꿈 없이 끝난 조각은 프로그램이 도중에 죽은 흔적이라 넘기지 않는다
    }

    private static void keepTail(Reader reader, StringBuffer tail) throws IOException {
        char[] buffer = new char[1024];
        for (int read = reader.read(buffer); read >= 0; read = reader.read(buffer)) {
            tail.append(buffer, 0, read);
            if (tail.length() > ERROR_TAIL_CHARS) {
                tail.delete(0, tail.length() - ERROR_TAIL_CHARS);
            }
        }
    }

    private static boolean join(Thread thread, long deadline) throws InterruptedException {
        thread.join(Math.max(1, TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())));
        return !thread.isAlive();
    }

    private static void rethrow(Throwable failure) throws IOException {
        if (failure instanceof IOException ex) {
            throw ex;
        }
        if (failure instanceof UncheckedIOException ex) {
            throw ex.getCause();
        }
        if (failure instanceof RuntimeException ex) {
            throw ex;
        }
        if (failure instanceof Error ex) {
            throw ex;
        }
    }
}
