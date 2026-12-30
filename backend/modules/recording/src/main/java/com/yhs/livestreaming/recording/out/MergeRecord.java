package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.out.ProcessProbe.Identity;
import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.DateTimeException;
import java.time.Instant;
import java.util.Optional;
import java.util.Properties;

/**
 * 병합 하나의 기록 파일(RC-D065 (1)). 병합을 시작하기 전에 예상 크기를, 시작한 뒤에 프로세스를 적는다. Backend가 도중에 죽어도 다음 실행이 남은
 * FFmpeg의 종료와 더 쓸 양을 판단할 수 있다.
 *
 * @param expectedBytes 예상 결과 크기. 읽을 수 없으면 null
 * @param process       종료를 증명할 수 있는 프로세스 정보. 없으면 null
 */
record MergeRecord(Long expectedBytes, Identity process) {

    static final String SUFFIX = ".merge";
    static final String WRITING_SUFFIX = ".merge.new";

    static Path pathOf(Path directory, String token) {
        return directory.resolve(token + SUFFIX);
    }

    /** 읽는 쪽이 덜 써진 내용을 보지 않게 다 쓴 뒤에 이름을 바꾼다. */
    static void write(Path directory, String token, long expectedBytes, Identity process) throws IOException {
        Properties values = new Properties();
        values.setProperty("expected", Long.toString(expectedBytes));
        if (process != null) {
            values.setProperty("pid", Long.toString(process.pid()));
            values.setProperty("started", process.startedAt().toString());
            values.setProperty("command", process.command());
            values.setProperty("scope", process.scope());
        }
        StringWriter text = new StringWriter();
        values.store(text, null);
        Path writing = directory.resolve(token + WRITING_SUFFIX);
        Files.writeString(writing, text.toString(), StandardCharsets.UTF_8);
        Files.move(writing, pathOf(directory, token), StandardCopyOption.ATOMIC_MOVE);
    }

    /** @return 파일이 없으면 비어 있다. 있지만 읽을 수 없으면 아무것도 모르는 기록이다 */
    static Optional<MergeRecord> read(Path directory, String token) {
        Path path = pathOf(directory, token);
        if (Files.notExists(path)) {
            return Optional.empty();
        }
        try {
            Properties values = new Properties();
            values.load(new StringReader(Files.readString(path, StandardCharsets.UTF_8)));
            long expected = Long.parseLong(values.getProperty("expected", ""));
            return Optional.of(new MergeRecord(expected, processOf(values)));
        } catch (IOException | IllegalArgumentException ex) {
            return Optional.of(new MergeRecord(null, null));
        }
    }

    private static Identity processOf(Properties values) {
        String command = values.getProperty("command");
        String scope = values.getProperty("scope");
        try {
            return command == null || scope == null ? null : new Identity(Long.parseLong(values.getProperty("pid", "")),
                    Instant.parse(values.getProperty("started", "")), command, scope);
        } catch (NumberFormatException | DateTimeException ex) {
            return null;
        }
    }
}
