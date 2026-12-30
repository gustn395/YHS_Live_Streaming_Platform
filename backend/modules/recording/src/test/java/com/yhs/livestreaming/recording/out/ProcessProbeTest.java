package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.out.ProcessProbe.Identity;
import com.yhs.livestreaming.recording.out.ProcessProbe.Seen;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 남은 프로세스가 끝났음을 증명하는 조건(RC-T076, RC-D066 (7)). 증명하지 못하면 모두 false다. */
class ProcessProbeTest {

    private static final Instant STARTED = Instant.parse("2026-12-30T00:00:00Z");
    private static final Identity FFMPEG = new Identity(100, STARTED, "/opt/ffmpeg", "host|user|ns1");

    private final List<Seen> processes = new ArrayList<>(List.of(seen(1, STARTED, "/bin/java")));
    private String scope = FFMPEG.scope();
    private final ProcessProbe probe = new ProcessProbe(() -> processes, () -> Optional.ofNullable(scope), 1);

    private static Seen seen(long pid, Instant startedAt, String command) {
        return new Seen(pid, Optional.ofNullable(startedAt), Optional.ofNullable(command));
    }

    @Test
    void aProcessThatIsNoLongerListedHasEnded() {
        assertThat(probe.hasEnded(FFMPEG)).isTrue();
    }

    @Test
    void aListedProcessHasNotEnded() {
        processes.add(seen(100, STARTED, "/opt/ffmpeg"));
        assertThat(probe.hasEnded(FFMPEG)).isFalse();
    }

    @Test
    void aReusedPidIsAnotherProcess() {
        processes.add(seen(100, STARTED.plusSeconds(60), "/usr/bin/other"));
        assertThat(probe.hasEnded(FFMPEG)).isTrue();
    }

    /** Linux의 시작 시각은 부팅 시각으로 계산해 시계를 고치면 같은 프로세스도 달라 보인다. */
    @Test
    void aDifferentStartTimeAloneProvesNothing() {
        processes.add(seen(100, STARTED.plusSeconds(60), "/opt/ffmpeg"));
        assertThat(probe.hasEnded(FFMPEG)).isFalse();
    }

    /** 권한이 없으면 PID는 보이지만 시작 시각과 실행 파일은 보이지 않는다. */
    @Test
    void aProcessWeMayNotReadProvesNothing() {
        processes.add(seen(100, null, null));
        assertThat(probe.hasEnded(FFMPEG)).isFalse();
        processes.set(1, seen(100, STARTED.plusSeconds(60), null));
        assertThat(probe.hasEnded(FFMPEG)).isFalse();
    }

    /** 다른 사용자나 다른 PID 공간의 프로세스는 목록에서 숨겨질 수 있다. */
    @Test
    void anotherUserOrNamespaceProvesNothing() {
        scope = "host|user|ns2";
        assertThat(probe.hasEnded(FFMPEG)).isFalse();
        scope = null;
        assertThat(probe.hasEnded(FFMPEG)).isFalse();
    }

    @Test
    void anUnusableListProvesNothing() {
        processes.clear();
        assertThat(probe.hasEnded(FFMPEG)).as("Backend 자신도 없는 목록").isFalse();
        ProcessProbe failing = new ProcessProbe(() -> {
            throw new SecurityException("test");
        }, () -> Optional.of(scope), 1);
        assertThat(failing.hasEnded(FFMPEG)).isFalse();
    }

    /** 기록할 때 목록에 보이지 않은 프로세스는 나중에 목록에 없어도 끝났다고 할 수 없다. */
    @Test
    void onlyAProcessSeenInTheListCanBeIdentified() throws Exception {
        Process child = new ProcessBuilder(ChildProgram.command("exit", "0")).start();
        try {
            assertThat(probe.identify(child.toHandle())).isEmpty();
        } finally {
            child.destroyForcibly();
        }
    }

    @Test
    void provesTheEndOfARealProcess(@TempDir Path directory) throws Exception {
        ProcessProbe real = new ProcessProbe();
        Path ready = directory.resolve("pid");
        Process child = new ProcessBuilder(ChildProgram.command("sleep", ready.toString())).start();
        try {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (!Files.exists(ready) && System.nanoTime() < deadline) {
                Thread.sleep(20);
            }
            Identity identity = real.identify(child.toHandle()).orElseThrow();
            assertThat(real.hasEnded(identity)).isFalse();

            child.destroyForcibly().waitFor(20, TimeUnit.SECONDS);
            assertThat(real.hasEnded(identity)).isTrue();
        } finally {
            child.destroyForcibly();
        }
    }
}
