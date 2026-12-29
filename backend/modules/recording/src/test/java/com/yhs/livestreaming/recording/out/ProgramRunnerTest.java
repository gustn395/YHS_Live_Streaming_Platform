package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;

import com.yhs.livestreaming.recording.out.ProgramRunner.Ending;
import com.yhs.livestreaming.recording.out.ProgramRunner.Result;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.ProcessBuilder.Redirect;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/** 외부 프로그램 실행과 정리(RC-T017). 실제 자식 프로세스로 본다. */
@Timeout(60)
class ProgramRunnerTest {

    private static final Duration LONG = Duration.ofSeconds(40);

    @TempDir
    Path directory;

    private final ProgramRunner runner = new ProgramRunner();
    private final List<String> lines = new ArrayList<>();

    /** 검증에 실패해도 pid 파일에 적힌 프로세스를 남기지 않는다. 시작 시각까지 같은 것만 끝낸다. */
    @AfterEach
    void endWhatThisTestStarted() throws Exception {
        Path pid = directory.resolve("pid");
        if (!Files.exists(pid)) {
            return;
        }
        String identity = Files.readString(pid);
        ProcessHandle left = ProcessHandle.of(pidIn(pid)).filter(ProcessHandle::isAlive)
                .filter(process -> ChildProgram.identity(process).equals(identity)).orElse(null);
        if (left != null) {
            left.destroyForcibly();
            left.onExit().get(10, TimeUnit.SECONDS);
        }
    }

    private Result run(Duration timeout, String... arguments) throws Exception {
        return runner.run(ChildProgram.command(arguments), directory, timeout, lines::add, () -> false);
    }

    /**
     * 실행기가 손자를 본 뒤에 부모가 끝나게 한다. stop은 자손을 확인할 때마다 불리므로, 손자가 있는 것을 본 다음번에는 그 사이의 확인이 끝나 있다.
     * 부모가 확인 사이에 끝나 손자를 놓치는 것은 {@link ProgramRunner}의 알려진 한계이고 여기서 보지 않는다.
     */
    private Result runParentThatLeaves(Path pid, String mode) throws Exception {
        boolean[] started = {false};
        return runner.run(ChildProgram.command("parent", pid.toString(), mode), directory, LONG, lines::add, () -> {
            if (started[0] && !Files.exists(ChildProgram.mayLeave(pid))) {
                try {
                    Files.createFile(ChildProgram.mayLeave(pid));
                } catch (IOException ex) {
                    throw new UncheckedIOException(ex);
                }
            }
            started[0] = Files.exists(pid);
            return false;
        });
    }

    /** 셸을 거치지 않아 특수 문자가 명령으로 해석되지 않는다. */
    @Test
    void passesArgumentsAsTheyAre() throws Exception {
        Result result = run(LONG, "echo", "a b", "x;y", "$(id)", "&calc", "-y");

        assertThat(result.ending()).isEqualTo(Ending.EXITED);
        assertThat(result.exitCode()).isZero();
        assertThat(lines).containsExactly("a b", "x;y", "$(id)", "&calc", "-y");
    }

    /** 프로그램이 줄을 쓰다가 죽으면 그 조각은 해석하지 않고 종료 코드로 판단하게 한다. */
    @Test
    void dropsALineThatWasNeverFinished() throws Exception {
        Result result = run(LONG, "cut");
        assertThat(lines).containsExactly("whole");
        assertThat(result.exitCode()).isEqualTo(1);
    }

    @Test
    void reportsExitCodeAndErrorOutput() throws Exception {
        Result result = run(LONG, "exit", "7");
        assertThat(result.exitCode()).isEqualTo(7);
        assertThat(result.errorTail()).contains("bad input");
    }

    @Test
    void drainsBothOutputsAndKeepsOnlyTheEndOfErrors() throws Exception {
        AtomicInteger count = new AtomicInteger();
        Result result = runner.run(ChildProgram.command("flood"), directory, LONG, line -> count.incrementAndGet(),
                () -> false);

        assertThat(result.ending()).isEqualTo(Ending.EXITED);
        assertThat(count).hasValue(5_000);
        assertThat(result.errorTail()).endsWith("last error").hasSizeLessThanOrEqualTo(ProgramRunner.ERROR_TAIL_CHARS);
    }

    @Test
    void rejectsAnEndlessLineInsteadOfKeepingIt() {
        List<String> before = children(); // Windows는 테스트 JVM에 콘솔 프로세스가 딸려 있을 수 있다
        assertThatThrownBy(() -> run(LONG, "long-line")).isInstanceOf(IOException.class);
        assertThat(children()).isEqualTo(before);
    }

    @Test
    void childCannotReadOurInput() throws Exception {
        run(LONG, "stdin");
        assertThat(lines).containsExactly("stdin=-1");
    }

    @Test
    void killsTheProcessTreeOnTimeout() throws Exception {
        Path pid = directory.resolve("pid");
        Result result = run(Duration.ofSeconds(5), "parent", pid.toString(), "wait");

        assertThat(result.ending()).isEqualTo(Ending.TIMED_OUT);
        assertGone(pid);
    }

    @Test
    void stopsWhenAsked() throws Exception {
        Path pid = directory.resolve("pid");
        Result result = runner.run(ChildProgram.command("sleep", pid.toString()), directory, LONG, lines::add,
                () -> Files.exists(pid));

        assertThat(result.ending()).isEqualTo(Ending.STOPPED);
        assertGone(pid);
    }

    /** Backend가 종료되면 작업 스레드가 중단된다. */
    @Test
    void killsTheProcessWhenInterrupted() throws Exception {
        Path pid = directory.resolve("pid");
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        Thread worker = new Thread(() -> {
            try {
                run(LONG, "sleep", pid.toString());
            } catch (Throwable ex) {
                thrown.set(ex);
            }
        });
        worker.start();
        await().atMost(Duration.ofSeconds(20)).until(() -> lines.contains("ready"));
        worker.interrupt();
        worker.join(10_000);

        assertThat(thrown.get()).isInstanceOf(InterruptedException.class);
        assertGone(pid);
    }

    @Test
    void killsTheProcessWhenALineIsRejected() {
        Path pid = directory.resolve("pid");
        assertThatThrownBy(() -> runner.run(ChildProgram.command("sleep", pid.toString()), directory, LONG, line -> {
            throw new IllegalStateException("unexpected");
        }, () -> false)).isInstanceOf(IllegalStateException.class);
        assertGone(pid);
    }

    /** 프로그램이 끝났는데 손자가 출력 파이프를 쥐고 있으면 기다리며 멈추지 않고, 덜 읽은 출력을 성공으로 넘기지도 않는다. */
    @Test
    void doesNotHangWhenAGrandchildKeepsTheOutputOpen() throws Exception {
        Path pid = directory.resolve("pid");
        long started = System.nanoTime();
        assertThatThrownBy(() -> runParentThatLeaves(pid, "leave")).isInstanceOf(IOException.class)
                .hasMessageContaining("출력이 닫히지 않았다");
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(LONG);
        assertGone(pid);
    }

    /** 부모가 먼저 정상으로 끝나도 남은 자손을 끝낸다. 우리가 띄우지 않은 같은 프로그램은 건드리지 않는다. */
    @Test
    void endsAGrandchildThatOutlivesItsParent() throws Exception {
        Path pid = directory.resolve("pid");
        Path other = directory.resolve("other");
        Process bystander = new ProcessBuilder(ChildProgram.command("sleep", other.toString()))
                .redirectOutput(Redirect.DISCARD).redirectError(Redirect.DISCARD).start();
        try {
            Result result = runParentThatLeaves(pid, "quiet");
            assertThat(result.ending()).isEqualTo(Ending.EXITED);
            assertThat(result.exitCode()).isZero();
            assertGone(pid);
            assertThat(bystander.isAlive()).isTrue();
        } finally {
            bystander.destroyForcibly().waitFor();
        }
    }

    @Test
    void missingProgramIsAnIoError() {
        assertThatThrownBy(() -> runner.run(List.of(directory.resolve("none").toString()), directory, LONG, lines::add,
                () -> false)).isInstanceOf(IOException.class);
    }

    private static List<String> children() {
        return ProcessHandle.current().children().filter(ProcessHandle::isAlive)
                .map(child -> child.pid() + " " + child.info().command().orElse("?")).sorted().toList();
    }

    private static void assertGone(Path pid) {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> assertThat(
                ProcessHandle.of(pidIn(pid)).filter(ProcessHandle::isAlive)).isEmpty());
    }

    private static long pidIn(Path pid) throws IOException {
        return Long.parseLong(Files.readString(pid).split(" ")[0]);
    }
}
