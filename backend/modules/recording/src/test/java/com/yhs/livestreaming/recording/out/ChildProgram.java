package com.yhs.livestreaming.recording.out;

import java.lang.ProcessBuilder.Redirect;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/** {@link ProgramRunnerTest}가 자식 프로세스로 띄우는 프로그램. FFmpeg가 없는 환경에서도 실행기를 실제 프로세스로 검증한다. */
final class ChildProgram {

    private static final Duration SIGNAL_WAIT = Duration.ofSeconds(20);
    private static final int NO_SIGNAL = 3;

    private ChildProgram() {
    }

    /** 이 파일이 생기면 parent가 손자를 두고 끝난다. */
    static Path mayLeave(Path pid) {
        return Path.of(pid + ".leave");
    }

    /** PID는 다시 쓰일 수 있어 시작 시각까지 적는다. */
    static String identity(ProcessHandle process) {
        return process.pid() + " " + process.info().startInstant().map(Object::toString).orElse("?");
    }

    static List<String> command(String... arguments) {
        String java = ProcessHandle.current().info().command().orElseThrow();
        List<String> command = new ArrayList<>(List.of(java, "-Xshare:auto", "-cp",
                classes(), ChildProgram.class.getName()));
        command.addAll(List.of(arguments));
        return command;
    }

    /** 이 클래스가 든 폴더만 넘긴다. 테스트 전체의 클래스패스는 Windows 명령줄 길이 제한을 넘는다. */
    private static String classes() {
        try {
            return Path.of(ChildProgram.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        } catch (URISyntaxException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "echo" -> {
                for (int i = 1; i < args.length; i++) {
                    System.out.println(args[i]);
                }
            }
            case "exit" -> {
                System.err.println("bad input");
                System.exit(Integer.parseInt(args[1]));
            }
            // 두 출력을 번갈아 파이프 버퍼보다 훨씬 많이 쓴다
            case "flood" -> {
                String line = "x".repeat(1000);
                for (int i = 0; i < 5_000; i++) {
                    System.err.println(line);
                    System.out.println(line);
                }
                System.err.println("last error");
            }
            case "long-line" -> {
                String chunk = "x".repeat(10_000);
                for (int i = 0; i < 1_000; i++) {
                    System.out.print(chunk);
                }
                System.out.flush();
                Thread.sleep(60_000);
            }
            // 줄을 쓰다가 죽는다
            case "cut" -> {
                System.out.print("whole\nhal");
                System.out.flush();
                System.exit(1);
            }
            case "stdin" -> System.out.println("stdin=" + System.in.read());
            case "sleep" -> {
                Path written = Files.writeString(Path.of(args[1] + ".tmp"), identity(ProcessHandle.current()));
                Files.move(written, Path.of(args[1]), StandardCopyOption.ATOMIC_MOVE); // 파일이 보이면 내용도 다 있다
                System.out.println("ready");
                Thread.sleep(60_000);
            }
            // 손자 프로세스가 남는다. quiet가 아니면 출력 파이프도 물려받는다. 테스트의 신호를 최대 20초 기다렸다가 끝난다
            case "parent" -> {
                ProcessBuilder builder = new ProcessBuilder(command("sleep", args[1]));
                Process child = (args[2].equals("quiet") ? builder.redirectOutput(Redirect.DISCARD)
                        .redirectError(Redirect.DISCARD) : builder.inheritIO()).start();
                if (args[2].equals("wait")) {
                    child.waitFor();
                }
                long deadline = System.nanoTime() + SIGNAL_WAIT.toNanos();
                while (!Files.exists(mayLeave(Path.of(args[1])))) {
                    if (System.nanoTime() >= deadline) {
                        System.exit(NO_SIGNAL);
                    }
                    Thread.sleep(20);
                }
            }
            default -> throw new IllegalArgumentException(args[0]);
        }
    }
}
