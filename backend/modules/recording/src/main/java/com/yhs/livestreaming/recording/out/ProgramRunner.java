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
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 외부 프로그램 실행(RC-D022·RC-D045 (3)). 셸을 거치지 않고 인자를 배열로 넘긴다. 두 출력을 따로 읽어 파이프가 차서 멈추지 않게 하고,
 * 표준 출력은 한 줄씩 넘기며 오류 출력은 끝부분만 남긴다. 어떻게 끝나든 돌아올 때는 자식 프로세스가 없다.
 *
 * <p>Backend가 강제로 죽으면 자식이 남을 수 있다. 그 회수는 RC-BE-06이 맡는다.
 */
class ProgramRunner {

    static final int ERROR_TAIL_CHARS = 8_192;
    private static final int MAX_LINE_CHARS = 65_536;
    private static final long POLL_MILLIS = 100;
    private static final long CLOSE_WAIT_MILLIS = 5_000;

    enum Ending { EXITED, TIMED_OUT, STOPPED }

    /**
     * @param exitCode  EXITED일 때만 뜻이 있다. 0이어도 결과가 온전하다는 뜻은 아니다(RC-D043 (3))
     * @param errorTail 오류 출력의 끝부분. 파일 경로가 들어 있을 수 있다
     */
    record Result(Ending ending, int exitCode, String errorTail) {
    }

    /**
     * @param line 표준 출력 한 줄마다 읽기 스레드에서 부른다. 예외를 던지면 프로그램을 멈추고 그 예외를 던진다
     * @param stop 약 0.1초마다 부른다. true면 프로그램을 멈춘다
     * @throws IOException          시작하지 못했거나 출력을 끝까지 읽지 못했다
     * @throws InterruptedException 기다리는 스레드가 중단됐다. 프로그램은 이미 멈췄다
     */
    Result run(List<String> command, Path directory, Duration timeout, Consumer<String> line, BooleanSupplier stop)
            throws IOException, InterruptedException {
        long started = System.nanoTime();
        Process process = new ProcessBuilder(command).directory(directory.toFile()).start();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        StringBuffer errors = new StringBuffer();
        try {
            process.getOutputStream().close();
            Thread output = reader("recording-program-out", process.getInputStream(), failure,
                    reader -> readLines(reader, line));
            Thread error = reader("recording-program-err", process.getErrorStream(), failure,
                    reader -> keepTail(reader, errors));
            Ending ending = await(process, timeout.toNanos(), started, failure, stop);
            if (ending != Ending.EXITED) {
                kill(process);
            }
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLOSE_WAIT_MILLIS);
            boolean closed = join(output, deadline) & join(error, deadline);
            rethrow(failure.get());
            if (ending == Ending.EXITED && !closed) {
                throw new IOException("프로그램이 끝났지만 출력이 닫히지 않았다");
            }
            return new Result(ending, ending == Ending.EXITED ? process.exitValue() : -1, errors.toString().strip());
        } finally {
            kill(process);
        }
    }

    private static Ending await(Process process, long timeout, long started, AtomicReference<Throwable> failure,
                                BooleanSupplier stop) throws InterruptedException {
        while (!process.waitFor(POLL_MILLIS, TimeUnit.MILLISECONDS)) {
            if (failure.get() != null || stop.getAsBoolean()) {
                return Ending.STOPPED;
            }
            if (System.nanoTime() - started >= timeout) {
                return Ending.TIMED_OUT;
            }
        }
        return Ending.EXITED;
    }

    /** 자손까지 강제로 끝내고 끝난 것을 기다린다. 결과 파일은 버릴 것이라 정상 종료를 기다리지 않는다. */
    private static void kill(Process process) {
        if (!process.isAlive()) {
            return;
        }
        List<ProcessHandle> tree = Stream.concat(process.descendants(), Stream.of(process.toHandle())).toList();
        tree.forEach(ProcessHandle::destroyForcibly);
        boolean interrupted = false;
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CLOSE_WAIT_MILLIS);
        while (process.isAlive() && System.nanoTime() < deadline) {
            try {
                process.waitFor(POLL_MILLIS, TimeUnit.MILLISECONDS);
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
