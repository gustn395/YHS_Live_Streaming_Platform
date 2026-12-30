package com.yhs.livestreaming.recording.out;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * 이전 Backend가 띄운 프로세스가 끝났는지 확인한다(RC-D065, RC-D066 (7)). 끝났음을 증명할 때만 끝난 것으로 답하고, 프로세스를 끄지 않는다.
 *
 * <p>PID 하나를 조회하는 API는 쓰지 않는다. Windows에서 권한이 없는 프로세스를 없다고 답한다. 전체 목록도 그대로 믿지 않는다. Linux는 설정에 따라
 * 다른 사용자의 프로세스를 숨기고, 컨테이너는 다른 PID 공간을 보여 주지 않는다. 그래서 기록할 때 목록에 보였던 프로세스를 같은 기기, 같은 사용자,
 * 같은 PID 공간에서 볼 때만 "목록에 없음"이 증거가 된다.
 */
class ProcessProbe {

    /** 목록에서 본 프로세스. 권한이 없으면 시작 시각과 실행 파일이 비어 있다. */
    record Seen(long pid, Optional<Instant> startedAt, Optional<String> command) {
    }

    /** @param scope 이 프로세스가 보였던 범위. 같은 범위에서 볼 때만 견준다 */
    record Identity(long pid, Instant startedAt, String command, String scope) {
    }

    private final Supplier<List<Seen>> processes;
    private final Supplier<Optional<String>> scope;
    private final long self;

    ProcessProbe() {
        this(ProcessProbe::listAll, ProcessProbe::currentScope, ProcessHandle.current().pid());
    }

    ProcessProbe(Supplier<List<Seen>> processes, Supplier<Optional<String>> scope, long self) {
        this.processes = processes;
        this.scope = scope;
        this.self = self;
    }

    /** 나중에 종료를 증명할 수 있는 정보. 지금 전체 목록에 보이지 않거나 정보를 읽을 수 없으면 비어 있다. */
    Optional<Identity> identify(ProcessHandle process) {
        try {
            Optional<String> here = scope.get();
            return here.isEmpty() ? Optional.empty() : find(process.pid())
                    .filter(seen -> seen.startedAt().isPresent() && seen.command().isPresent())
                    .map(seen -> new Identity(seen.pid(), seen.startedAt().get(), seen.command().get(), here.get()));
        } catch (RuntimeException ex) {
            return Optional.empty();
        }
    }

    /** 끝났음을 증명했는지. 증명하지 못했으면 false이고, 아직 돈다는 뜻은 아니다. */
    boolean hasEnded(Identity process) {
        try {
            if (!scope.get().equals(Optional.of(process.scope())) || find(self).isEmpty()) {
                return false;
            }
            // 시작 시각만 다른 것은 증거가 아니다. Linux는 부팅 시각으로 계산해 시계를 고치면 같은 프로세스도 달라진다
            return find(process.pid()).map(seen -> isAnother(seen, process)).orElse(true);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean isAnother(Seen seen, Identity process) {
        return seen.startedAt().filter(startedAt -> !startedAt.equals(process.startedAt())).isPresent()
                && seen.command().filter(command -> !command.equals(process.command())).isPresent();
    }

    private Optional<Seen> find(long pid) {
        return processes.get().stream().filter(seen -> seen.pid() == pid).findFirst();
    }

    private static List<Seen> listAll() {
        return ProcessHandle.allProcesses().map(process -> new Seen(process.pid(), process.info().startInstant(),
                process.info().command())).toList();
    }

    /** 기기, 사용자, PID 공간. 하나라도 알 수 없으면 비어 있다. */
    private static Optional<String> currentScope() {
        String user = System.getProperty("user.name", "");
        if (user.isBlank() || user.equals("?")) {
            return Optional.empty();
        }
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.startsWith("windows")) {
            return Optional.ofNullable(System.getenv("COMPUTERNAME")).filter(name -> !name.isBlank())
                    .map(name -> "windows|" + name + "|" + user);
        }
        if (!os.startsWith("linux")) {
            return Optional.empty();
        }
        try {
            String machine = Files.readString(Path.of("/etc/machine-id")).strip();
            return machine.isEmpty() ? Optional.empty() : Optional.of("linux|" + machine + "|" + user + "|"
                    + Files.readSymbolicLink(Path.of("/proc/self/ns/pid")));
        } catch (IOException ex) {
            return Optional.empty();
        }
    }
}
