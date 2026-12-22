package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

/**
 * 측정 도구가 실패한 수집을 0이나 부분 값으로 기록하지 않는 경로(PR #224 CodeRabbit 지적). 실제 서버·Redis 없이 실패를 흉내 낸
 * 입력으로 확인한다.
 */
class PerfRf04FailurePathTest {

    @Test
    void pending_샘플러가_지표를_읽지_못하면_실패를_보관하고_확인할_때_측정을_실패로_끝낸다() throws Exception {
        List<Double> samples = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicReference<Exception> failure = new AtomicReference<>();

        Thread sampler = PerfRf04Main.pendingSampler(() -> {
            throw new IllegalStateException("관리 포트 응답 없음");
        }, samples, sampling, failure, Duration.ofMillis(1));
        sampler.start();
        sampler.join(5_000);

        assertThat(sampler.isAlive()).isFalse();
        assertThat(samples).isEmpty();
        assertThatThrownBy(() -> PerfRf04Main.requireNoFailure("pending 샘플러", failure))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("pending 샘플러")
                .hasRootCauseMessage("관리 포트 응답 없음");
    }

    @Test
    void pending_샘플러가_정상으로_멈추면_실패가_없다() throws Exception {
        List<Double> samples = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean sampling = new AtomicBoolean(true);
        AtomicReference<Exception> failure = new AtomicReference<>();

        Thread sampler = PerfRf04Main.pendingSampler(() -> 3.0, samples, sampling, failure, Duration.ofMillis(1));
        sampler.start();
        while (samples.isEmpty()) {
            Thread.onSpinWait();
        }
        sampling.set(false);
        sampler.join(5_000);

        assertThat(samples).allMatch(value -> value == 3.0);
        assertThatCode(() -> PerfRf04Main.requireNoFailure("pending 샘플러", failure)).doesNotThrowAnyException();
    }

    @Test
    void MONITOR_연결이_측정_중에_EOF로_끝나면_정상_종료로_보지_않는다() throws Exception {
        AtomicReference<Exception> failure = new AtomicReference<>();
        Thread reader = PerfRf04Main.monitorReader(new BufferedReader(new StringReader("+1 \"HMGET\"\n")),
                line -> { }, new AtomicBoolean(false), failure);
        reader.start();
        reader.join(5_000);

        assertThatThrownBy(() -> PerfRf04Main.requireMonitorAlive(reader, failure))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("MONITOR");
        assertThat(failure.get()).hasMessageContaining("EOF");
    }

    @Test
    void MONITOR_읽기_중_IOException은_측정_실패로_전달한다() throws Exception {
        AtomicReference<Exception> failure = new AtomicReference<>();
        Reader broken = new Reader() {
            @Override
            public int read(char[] buffer, int offset, int length) throws IOException {
                throw new IOException("연결 재설정");
            }

            @Override
            public void close() {
            }
        };
        Thread reader = PerfRf04Main.monitorReader(new BufferedReader(broken), line -> { }, new AtomicBoolean(false),
                failure);
        reader.start();
        reader.join(5_000);

        assertThat(failure.get()).isInstanceOf(IOException.class).hasMessage("연결 재설정");
        assertThatThrownBy(() -> PerfRf04Main.requireMonitorAlive(reader, failure))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 측정이_끝나_직접_닫은_MONITOR_연결은_정상_종료다() throws Exception {
        AtomicReference<Exception> failure = new AtomicReference<>();
        List<String> lines = new ArrayList<>();
        Thread reader = PerfRf04Main.monitorReader(new BufferedReader(new StringReader("+1 \"HMGET\"\n")), lines::add,
                new AtomicBoolean(true), failure);
        reader.start();
        reader.join(5_000);

        assertThat(lines).containsExactly("1 \"HMGET\"");
        assertThat(failure.get()).isNull();
    }

    @Test
    void 대기_회원_정리가_끝까지_실행되지_않았으면_시간을_표본으로_쓰지_않는다() {
        assertThatThrownBy(() -> PerfRf04Main.requireCleanupCompleted(
                Map.of("elapsedMs", "120", "local", "2000", "completed", "false"), 2_000))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("끝까지");
        assertThatThrownBy(() -> PerfRf04Main.requireCleanupCompleted(
                Map.of("elapsedMs", "120", "local", "1999", "completed", "true"), 2_000))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> PerfRf04Main.requireCleanupCompleted(
                Map.of("elapsedMs", "120", "local", "2000", "completed", "true"), 2_000)).doesNotThrowAnyException();
    }

    @Test
    void 목록_후보_변형의_실제_인덱스_구성이_의도와_다르면_측정을_멈춘다() {
        List<String> base = List.of("broadcasts_pkey", "ix_broadcasts_interrupted_deadline",
                "ix_broadcasts_owner_created_at", "ix_broadcasts_status_created_at", "uk_broadcasts_stream_path_id");
        List<String> withC2 = new ArrayList<>(base);
        withC2.add("rf04_c2");
        List<String> withAdopted = new ArrayList<>(base);
        withAdopted.add("ix_broadcasts_public_order");

        assertThatCode(() -> PerfRf04Main.requireIndexes("none", base)).doesNotThrowAnyException();
        assertThatCode(() -> PerfRf04Main.requireIndexes("c2", withC2)).doesNotThrowAnyException();
        assertThatThrownBy(() -> PerfRf04Main.requireIndexes("none", withAdopted))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("ix_broadcasts_public_order");
        assertThatThrownBy(() -> PerfRf04Main.requireIndexes("c1", withC2)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 전이_쓰기_묶음을_인자로_받고_세_가지_전이를_잰다() {
        assertThat(PerfRf04Main.Options.parse(new String[] {"--suite=write", "--dist=E2"}).suite()).isEqualTo("write");
        assertThat(PerfRf04Main.WRITE_TRANSITIONS).extracting(PerfRf04Main.Transition::metric)
                .containsExactly("ready_to_live_ms", "live_to_interrupted_ms", "live_to_ended_ms");
        assertThat(PerfRf04Main.WRITE_TRANSITIONS).extracting(PerfRf04Main.Transition::prepare)
                .containsExactly(null, null, PerfRf04Main.WRITE_TRANSITIONS.get(2).prepare())
                .last().asString().contains("'INTERRUPTED'");
    }

    @Test
    void 읽기_측정_중_힙_크기나_all_visible_페이지가_처음과_다르면_오염으로_보고_측정을_멈춘다() {
        PerfRf04Main.HeapState clean = new PerfRf04Main.HeapState(21, 21);

        assertThatCode(() -> PerfRf04Main.requireCleanHeap("c2", clean, new PerfRf04Main.HeapState(21, 21)))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PerfRf04Main.requireCleanHeap("none", clean, new PerfRf04Main.HeapState(414, 21)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("none");
        assertThatThrownBy(() -> PerfRf04Main.requireCleanHeap("c2", clean, new PerfRf04Main.HeapState(21, 5)))
                .isInstanceOf(IllegalStateException.class);
    }
}
