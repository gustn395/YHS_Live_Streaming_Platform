package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.app.PostprocessException.Reason;
import java.time.Duration;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;

/** 녹화 하나에 쓸 수 있는 시간(RC-D045 (2)). 단조 시계로 재고, 프로그램마다 남은 시간만 준다. */
public class Budget {

    private final long limit;
    private final LongSupplier nanos;
    private final BooleanSupplier cancelled;
    private final long started;

    public Budget(Duration limit, LongSupplier nanos, BooleanSupplier cancelled) {
        this.limit = limit.toNanos();
        this.nanos = nanos;
        this.cancelled = cancelled;
        this.started = nanos.getAsLong();
    }

    public Duration remaining() throws PostprocessException {
        if (isCancelled()) {
            throw new PostprocessException(Reason.CANCELLED, "취소됐다");
        }
        long left = limit - elapsed();
        if (left <= 0) {
            throw new PostprocessException(Reason.TIMED_OUT, "제한 시간을 넘겼다");
        }
        return Duration.ofNanos(left);
    }

    public boolean isCancelled() {
        return cancelled.getAsBoolean();
    }

    public long elapsedMs() {
        return elapsed() / 1_000_000;
    }

    private long elapsed() {
        return nanos.getAsLong() - started;
    }
}
