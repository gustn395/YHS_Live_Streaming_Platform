package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.DiskGuard;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * MediaMTX가 찍은 시각이 Backend의 어떤 시점보다 앞인지 뒤인지 가린다(RC-D035). Control API 응답의 {@code Date}로 두 시계의 차이를
 * 재되 값 하나가 아니라 가능한 범위로 다룬다.
 *
 * <p>MediaMTX(Go {@code net/http})의 {@code Date}는 초 미만을 버린 값이다. 그래서 실제 생성 시각은 {@code [Date, Date + 1초)}이고,
 * Backend에서는 요청을 보낸 뒤부터 응답을 받기 전까지의 어느 때다. Backend 쪽은 단조 시계를 써서 시스템 시각 변경의 영향을 받지 않는다.
 *
 * <p>잰 차이는 끊김 없이 이어서 잰 구간에만 쓴다. 측정이 끊기거나 앞뒤 범위가 겹치지 않으면(재시작·시계 변경) 처음부터 다시 잰다. 시계가
 * 뒤로 갔으면 같은 시각이 두 번 나오므로, 버린 측정의 시계가 찍었을 수 있는 시각은 판정하지 않는다. 확실하지 않으면 UNKNOWN이다. 한계: 두
 * 측정 사이에 바뀌었다가 되돌아온 시계와, 이 객체가 재기 전(Backend 기동 전)에 뒤로 간 시계는 알 수 없다. 그래서 AFTER만으로 녹화 불가를
 * 확정하지 않고 파일 목록({@link RecordingDiskMonitor.AdmissionBlock})도 함께 본다(RC-D035 (8)).
 */
@Component
public class MediaClock {

    /** 기준 시점과 견준 순서. */
    public enum Order {
        BEFORE,
        AFTER,
        UNKNOWN
    }

    private static final Logger log = LoggerFactory.getLogger(MediaClock.class);

    private static final long DATE_PRECISION = Duration.ofSeconds(1).toNanos();
    /** 이보다 늦은 응답은 범위가 넓어 쓰지 않는다. */
    private static final long MAX_ROUND_TRIP = Duration.ofSeconds(1).toNanos();
    /** 이보다 오래 재지 못했으면 이어진 측정으로 보지 않는다. 주기 검사 10초와 한 회차의 호출 예산 10초보다 길다. */
    private static final long MAX_GAP = Duration.ofSeconds(30).toNanos();
    /** 천천히 벌어지는 시계 때문에 범위가 끝없이 넓어지지 않게 오래된 측정은 버린다. */
    private static final long KEEP = Duration.ofMinutes(10).toNanos();
    private static final long MERGE = Duration.ofSeconds(5).toNanos();

    /** 가까운 측정을 합친 것. from은 첫 응답을 받은 때, to는 마지막 요청을 보낸 때, min·max는 가능한 차이의 범위다. */
    private record Span(long from, long to, long min, long max) {
    }

    private final LongSupplier nanos;
    /** 단조 시계는 임의의 값에서 시작하므로 여기서부터의 경과로 바꿔 계산한다. */
    private final long origin;
    private final Deque<Span> spans = new ArrayDeque<>();
    private Span last;
    /** 버린 측정의 시계가 찍었을 수 있는 가장 늦은 MediaMTX 시각(epoch 나노초). */
    private long staleUntil = Long.MIN_VALUE;

    @Autowired
    public MediaClock() {
        this(System::nanoTime);
    }

    MediaClock(LongSupplier nanos) {
        this.nanos = nanos;
        this.origin = nanos.getAsLong();
    }

    /** 단조 시계의 지금 값. */
    public long now() {
        return nanos.getAsLong();
    }

    /**
     * 응답 하나를 반영한다.
     *
     * @param date     응답의 {@code Date}
     * @param sent     요청을 보내기 직전의 단조 시계
     * @param received 응답을 받은 직후의 단조 시계
     */
    public synchronized void record(Instant date, long sent, long received) {
        if (received - sent < 0 || received - sent > MAX_ROUND_TRIP) {
            return;
        }
        long from = received - origin;
        long to = sent - origin;
        Span sample = new Span(from, to, epochNanos(date) - from, epochNanos(date) + DATE_PRECISION - to);
        if (last != null) {
            boolean changed = sample.max() < last.min() || sample.min() > last.max();
            if (changed) {
                log.warn("MediaMTX와 Backend의 시계 차이가 바뀌어 다시 잰다");
            }
            if (changed || sample.to() - last.to() > MAX_GAP) {
                // 이번 응답 직전까지 이전 시계였을 수 있다
                spans.forEach(span -> discard(span, from));
                spans.clear();
            }
        }
        last = sample;
        Span tail = spans.peekLast();
        if (tail != null && sample.to() - tail.from() <= MERGE) {
            spans.removeLast();
            sample = new Span(tail.from(), Math.max(tail.to(), sample.to()), Math.min(tail.min(), sample.min()),
                    Math.max(tail.max(), sample.max()));
        }
        spans.addLast(sample);
        while (spans.size() > 1 && last.to() - spans.getFirst().from() > KEEP) {
            Span old = spans.removeFirst();
            discard(old, spans.getFirst().from());
        }
    }

    private void discard(Span span, long usedUntil) {
        staleUntil = Math.max(staleUntil, usedUntil + span.max());
    }

    /** 그때 이후에 보낸 요청으로 잰 값이 있는지. */
    public synchronized boolean hasSampleSince(long since) {
        return !spans.isEmpty() && spans.getLast().to() >= since - origin;
    }

    /**
     * @param startedAt MediaMTX가 찍은 시각
     * @param since     견줄 시점({@link System#nanoTime} 값. {@link DiskGuard.Verdict#blockedSince()}와 같은 시계다)
     * @param seen      startedAt의 일이 이미 일어났음을 확인한 때(단조 시계). 그 뒤에 잰 값이 있어야 판정한다
     */
    public synchronized Order judge(Instant startedAt, long since, long seen) {
        if (!hasSampleSince(seen)) {
            return Order.UNKNOWN;
        }
        long started = epochNanos(startedAt);
        long earliest = started - spans.stream().mapToLong(Span::max).max().orElseThrow();
        long latest = started - spans.stream().mapToLong(Span::min).min().orElseThrow();
        // 재기 시작하기 전이거나 이전 시계의 시각일 수 있으면 지금의 차이를 쓸 수 없고, 확인한 때보다 나중이면 시각을 믿을 수 없다
        if (started <= staleUntil || earliest < spans.getFirst().from() || earliest > seen - origin) {
            return Order.UNKNOWN;
        }
        if (latest < since - origin) {
            return Order.BEFORE;
        }
        return earliest >= since - origin ? Order.AFTER : Order.UNKNOWN;
    }

    private static long epochNanos(Instant instant) {
        return TimeUnit.SECONDS.toNanos(instant.getEpochSecond()) + instant.getNano();
    }
}
