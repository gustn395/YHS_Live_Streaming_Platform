package com.yhs.livestreaming.recording.domain;

import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * MediaMTX가 만든 녹화 파일 하나의 식별 정보. mediamtx.yml의 {@code recordPath}(/recordings/%path/%Y-%m-%d_%H-%M-%S-%f_%z, UTC)와 형식이
 * 정확히 같은 것만 받는다(RC-D015 (2)). 그래서 {@code ..}·하위 폴더·옵션처럼 보이는 이름은 들어올 수 없다. 실제 경로와 심볼릭 링크는
 * 파일을 열 수 있는 쪽(out)이 확인한다.
 *
 * @param relativePath 녹화 루트 기준 상대 경로({@code live/<hex32>/<파일 이름>}). 같은 파일이면 항상 같은 값이다
 * @param startOrder   파일 이름의 시작 시각(epoch 마이크로초). 정렬에만 쓴다(RC-D027)
 * @param startedAt    같은 시각을 ms로 자른 값. 타임라인이 쓴다(RC-D023 (3))
 */
public record RecordingFile(String streamPathId, String relativePath, long startOrder, Instant startedAt) {

    /** MediaMTX 컨테이너 안의 녹화 루트. Hook이 보내는 경로의 앞부분이다. */
    private static final String MEDIA_ROOT = "/recordings/";
    /** 방송 폴더들의 상위 폴더. */
    public static final String LIVE_DIRECTORY = "live";
    private static final String BROADCAST_PREFIX = LIVE_DIRECTORY + "/";
    private static final Pattern PATH_ID = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern NAME = Pattern.compile(
            "([0-9]{4})-([0-9]{2})-([0-9]{2})_([0-9]{2})-([0-9]{2})-([0-9]{2})-([0-9]{6})_Z\\.mp4");

    /** Hook이 보낸 송출 경로와 파일 경로를 해석한다. 두 경로가 같은 방송을 가리키지 않거나 형식이 다르면 비어 있다. */
    public static Optional<RecordingFile> fromHook(String mediaPath, String segmentPath) {
        if (mediaPath == null || segmentPath == null || !mediaPath.startsWith(BROADCAST_PREFIX)) {
            return Optional.empty();
        }
        String directory = MEDIA_ROOT + mediaPath + "/";
        if (!segmentPath.startsWith(directory)) {
            return Optional.empty();
        }
        return fromName(mediaPath.substring(BROADCAST_PREFIX.length()), segmentPath.substring(directory.length()));
    }

    /** 방송 폴더에서 찾은 파일 이름을 해석한다. 녹화 파일의 형식이 아니면 비어 있다. */
    public static Optional<RecordingFile> fromName(String streamPathId, String fileName) {
        if (streamPathId == null || fileName == null || !PATH_ID.matcher(streamPathId).matches()) {
            return Optional.empty();
        }
        Matcher name = NAME.matcher(fileName);
        if (!name.matches()) {
            return Optional.empty();
        }
        Instant start;
        try {
            start = LocalDateTime.of(number(name, 1), number(name, 2), number(name, 3), number(name, 4), number(name, 5),
                    number(name, 6), number(name, 7) * 1_000).toInstant(ZoneOffset.UTC);
        } catch (DateTimeException ex) {
            return Optional.empty();
        }
        return Optional.of(new RecordingFile(streamPathId, directoryOf(streamPathId) + "/" + fileName,
                orderOf(start), start.truncatedTo(ChronoUnit.MILLIS)));
    }

    /** MediaMTX 시계의 시각을 {@link #startOrder}와 비교할 수 있는 값으로 바꾼다. */
    public static long orderOf(Instant instant) {
        return ChronoUnit.MICROS.between(Instant.EPOCH, instant);
    }

    public static boolean isStreamPathId(String name) {
        return PATH_ID.matcher(name).matches();
    }

    /** 방송 폴더의 상대 경로. */
    public static String directoryOf(String streamPathId) {
        return BROADCAST_PREFIX + streamPathId;
    }

    private static int number(Matcher matcher, int group) {
        return Integer.parseInt(matcher.group(group));
    }
}
