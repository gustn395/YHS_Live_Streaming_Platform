package com.yhs.livestreaming.recording.app;

import java.time.Duration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 미지원 코덱 연결이 쓰는 파일이 무엇인지 지켜본 기록(RC-D035 (9)). 한 경로에는 한 연결만 송출하므로 그 연결이 유지되는 동안 계속 커지는
 * 파일은 그 연결의 것이다. 시각은 MediaMTX 시계가 바뀌면 믿을 수 없어 증거로 쓰지 않는다.
 *
 * <p>이전 연결의 파일도 닫힐 때 마지막 조각을 쓰느라 한 번 커질 수 있다. 그래서 연달아 두 번 커진 것만 인정하고, 이전 연결이 송출하던 때
 * 이미 있던 파일은 인정하지 않는다. 메모리에만 있어 재시작하면 증거 없이 끝난다.
 */
final class CodecWatch {

    /** 이보다 짧은 간격은 따로 세지 않는다. MediaMTX는 1초 조각으로 쓴다. */
    private static final long MIN_INTERVAL = Duration.ofSeconds(5).toNanos();
    private static final int PROOF = 2;
    private static final int MAX_ATTEMPTS = 4;

    private final MediaPath connection;
    private final Set<String> earlierFiles;
    /** 연달아 커진 횟수. */
    private final Map<String, Integer> growths = new HashMap<>();
    /** 한 번이라도 커진 파일. */
    private final Set<String> grown = new HashSet<>();
    private Map<String, Long> sizes;
    private int comparisons;
    private boolean lastRead;
    private int attempts;
    private long attemptedAt;

    /** @param earlierFiles 다른 연결이 송출하던 때 이미 있던 파일의 상대 경로 */
    CodecWatch(MediaPath connection, Set<String> earlierFiles) {
        this.connection = connection;
        this.earlierFiles = Set.copyOf(earlierFiles);
    }

    MediaPath connection() {
        return connection;
    }

    boolean isDue(long now) {
        return attempts == 0 || now - attemptedAt >= MIN_INTERVAL;
    }

    /** 폴더를 읽은 앞뒤로 같은 연결임을 확인했을 때만 부른다. 폴더를 읽지 못했으면 횟수만 센다. */
    void look(FolderListing listing, long now) {
        lastRead = listing.readable();
        attempts++;
        attemptedAt = now;
        if (!lastRead) {
            return;
        }
        Map<String, Long> current = listing.files().stream()
                .collect(Collectors.toMap(observed -> observed.file().relativePath(), ObservedFile::sizeBytes));
        if (sizes != null) {
            comparisons++;
            growths.keySet().retainAll(current.keySet());
            current.forEach((path, size) -> {
                if (size > sizes.getOrDefault(path, 0L)) {
                    growths.merge(path, 1, Integer::sum);
                    grown.add(path);
                } else {
                    growths.remove(path);
                }
            });
        }
        sizes = current;
    }

    boolean isFinished() {
        return attempts >= MAX_ATTEMPTS || !writers().isEmpty();
    }

    /** 커지고 있는 파일이 하나뿐이고 그것이 이 연결의 것이거나, 크기를 거듭 비교하는 동안 커진 파일이 한 번도 없었는지. */
    boolean isConclusive() {
        return lastRead && (grown.isEmpty() && comparisons >= PROOF
                || growths.size() == 1 && writers().size() == 1 && !earlierFiles.contains(writer()));
    }

    /** 이 연결이 쓰는 파일. 없으면 null */
    String writer() {
        return writers().stream().findFirst().orElse(null);
    }

    private List<String> writers() {
        return growths.entrySet().stream().filter(entry -> entry.getValue() >= PROOF).map(Map.Entry::getKey).toList();
    }
}
