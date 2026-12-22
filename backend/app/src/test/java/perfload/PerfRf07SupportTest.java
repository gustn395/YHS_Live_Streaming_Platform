package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.streaming.app.StreamReconciliationService;
import java.lang.reflect.Field;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import perfload.PerfRf07Main.Kick;
import perfload.PerfRf07Main.StopCase;

/** RF-F48 종료 사례 정의·예상 소요 시간·보고서 비밀 검사(RF-07 ④ 조건 2·4). 서버 없이 확인한다. */
class PerfRf07SupportTest {

    private static final Duration DELAY = Duration.ofMillis(1500);
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(2);

    @Test
    void 재연결_횟수와_kick_대상_수를_구분한다() {
        StopCase normal = StopCase.uniform("normal-r3", 3, Kick.OK, 1, 10);

        assertThat(normal.reconnects()).isEqualTo(3);
        assertThat(normal.targets()).isEqualTo(4);
        assertThat(normal.expectedCalls()).isEqualTo(4);
        assertThat(normal.expectedMediaStopped()).isTrue();
    }

    @Test
    void 첫_대상이_실패하면_뒤_대상을_부르지_않는다() {
        StopCase failFirst = StopCase.firstDiffers("fail-first-r3", 3, Kick.FAIL, Kick.OK, 1, 10);

        assertThat(failFirst.expectedCalls()).isEqualTo(1);
        assertThat(failFirst.expectedMediaStopped()).isFalse();
    }

    @Test
    void 앞선_kick이_성공한_뒤_마지막_대상이_실패하거나_시간_초과된다() {
        StopCase failLast = StopCase.lastDiffers("fail-last-r3", 3, Kick.OK, Kick.FAIL, 1, 10);
        StopCase timeoutLast = StopCase.lastDiffers("timeout-last-r3", 3, Kick.OK, Kick.TIMEOUT, 1, 3);

        assertThat(failLast.expectedCalls()).isEqualTo(4);
        assertThat(failLast.expectedMediaStopped()).isFalse();
        assertThat(timeoutLast.expectedCalls()).isEqualTo(5); // 앞 3번 + 시간 초과 뒤 한 번 더(ST-D038)
        assertThat(timeoutLast.expectedMediaStopped()).isFalse();
    }

    @Test
    void 재시도_응답은_한_번_더_불러_성공하면_다음_대상으로_간다() {
        StopCase retry = StopCase.uniform("retry-r1", 1, Kick.RETRY, 1, 10);

        assertThat(retry.expectedCalls()).isEqualTo(4);
        assertThat(retry.expectedMediaStopped()).isTrue();
        assertThat(retry.reply(0, 1)).isEqualTo(MediaMtxDouble.Reply.UNAVAILABLE);
        assertThat(retry.reply(0, 2)).isEqualTo(MediaMtxDouble.Reply.OK);
    }

    @Test
    void 누적_kick_시간은_지연과_시간_초과를_대상마다_더한다() {
        assertThat(StopCase.uniform("delay-r5", 5, Kick.DELAY, 1, 5).kickTime(DELAY, READ_TIMEOUT))
                .isEqualTo(Duration.ofMillis(9000));
        assertThat(StopCase.lastDiffers("timeout-last-r3", 3, Kick.OK, Kick.TIMEOUT, 1, 3).kickTime(DELAY, READ_TIMEOUT))
                .isEqualTo(Duration.ofSeconds(4));
    }

    @Test
    void 예상_소요_시간은_예열과_누적_kick_시간을_포함한다() {
        StopCase delay = StopCase.uniform("delay-r3", 3, Kick.DELAY, 2, 8);

        // (2 + 8) × (기본 20ms + 4 × 1.5초)
        assertThat(delay.estimate(Duration.ofMillis(20), DELAY, READ_TIMEOUT)).isEqualTo(Duration.ofMillis(60_200));
    }

    @Test
    void 대표_사례를_모두_둔다() {
        List<String> names = PerfRf07Main.STOP_CASES.stream().map(StopCase::name).toList();

        assertThat(names).contains("normal-r0", "normal-r1", "normal-r3", "normal-r5", "delay-r0", "delay-r5",
                "fail-first-r3", "fail-last-r3", "timeout-first-r0", "timeout-last-r3");
        assertThat(names).doesNotHaveDuplicates();
    }

    @Test
    void 사례_표본은_승인_계획을_따른다() {
        // ④ 계획: 셀마다 예열 5 + 측정 20, 시간 초과가 들어간 사례만 예열 1 + 측정 5
        for (StopCase stopCase : PerfRf07Main.STOP_CASES) {
            boolean timeout = stopCase.kicks().contains(Kick.TIMEOUT);

            assertThat(stopCase.warmup()).as(stopCase.name()).isEqualTo(timeout ? 1 : 5);
            assertThat(stopCase.measure()).as(stopCase.name()).isEqualTo(timeout ? 5 : 20);
        }
    }

    @Test
    void 앞선_대상들이_지연_성공한_뒤_마지막_대상에서_시간_초과나_재시도가_나는_사례를_둔다() {
        StopCase timeoutLast = PerfRf07Main.STOP_CASES.stream()
                .filter(stopCase -> stopCase.name().equals("delay-timeout-last-r5")).findFirst().orElseThrow();
        StopCase retryLast = PerfRf07Main.STOP_CASES.stream()
                .filter(stopCase -> stopCase.name().equals("delay-retry-last-r5")).findFirst().orElseThrow();

        assertThat(timeoutLast.kicks()).containsExactly(Kick.DELAY, Kick.DELAY, Kick.DELAY, Kick.DELAY, Kick.DELAY,
                Kick.TIMEOUT);
        assertThat(timeoutLast.expectedCalls()).isEqualTo(7);
        assertThat(timeoutLast.kickTime(DELAY, READ_TIMEOUT)).isEqualTo(Duration.ofMillis(11_500));
        assertThat(timeoutLast.kickTime(DELAY, READ_TIMEOUT)).isGreaterThan(PerfRf07Main.FE_TIMEOUT);
        assertThat(retryLast.expectedMediaStopped()).isTrue();
        assertThat(retryLast.expectedCalls()).isEqualTo(7);
        assertThat(PerfRf07Main.STOP_CASES).extracting(StopCase::name).contains("delay-timeout-last-r3");
    }

    @Test
    void 재요청에서는_앞서_끊긴_대상은_세션_없음이고_실패한_대상부터_회복한다() {
        StopCase timeoutLast = StopCase.lastDiffers("delay-timeout-last-r3", 3, Kick.DELAY, Kick.TIMEOUT, 1, 5);

        assertThat(timeoutLast.retryReply(0)).isEqualTo(MediaMtxDouble.Reply.NOT_FOUND);
        assertThat(timeoutLast.retryReply(2)).isEqualTo(MediaMtxDouble.Reply.NOT_FOUND);
        assertThat(timeoutLast.retryReply(3)).isEqualTo(MediaMtxDouble.Reply.OK);
        assertThat(StopCase.firstDiffers("fail-first-r3", 3, Kick.FAIL, Kick.OK, 5, 20).retryReply(0))
                .isEqualTo(MediaMtxDouble.Reply.OK);
    }

    @Test
    void 보고서에_비밀_값이_있으면_쓰지_않는다() {
        String secret = "s3cr3t-value-0123456789abcdefghijklmn";

        assertThatThrownBy(() -> PerfRf07Main.requireNoSecrets("인증 " + secret + " 끝", List.of(secret)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(secret);
        assertThatCode(() -> PerfRf07Main.requireNoSecrets("값 없음", List.of(secret))).doesNotThrowAnyException();
    }

    @Test
    void 점유_표본이_없으면_미점유로_적지_않고_실패한다() {
        assertThatThrownBy(() -> PerfRf07Main.Occupancy.summarize(List.of()))
                .isInstanceOf(IllegalStateException.class);

        PerfRf07Main.Occupancy summary = PerfRf07Main.Occupancy.summarize(List.of(
                new PerfRf07Main.OccupancySample(0, 0, 0), new PerfRf07Main.OccupancySample(1, 2, 1)));

        assertThat(summary.samples()).isEqualTo(2);
        assertThat(summary.maxInTransaction()).isEqualTo(1);
        assertThat(summary.maxLocks()).isEqualTo(2);
        assertThat(summary.maxHikariActive()).isEqualTo(1);
    }

    @Test
    void 후보_한_개_비교는_홀수_회차_ABBA_짝수_회차_BAAB_순서다() {
        assertThat(PerfRf07Main.pairOrder("conn", 1)).containsExactly("none", "conn", "conn", "none");
        assertThat(PerfRf07Main.pairOrder("conn", 2)).containsExactly("conn", "none", "none", "conn");
        assertThat(PerfRf07Main.pairOrder("conn", 5)).containsExactly("none", "conn", "conn", "none");
        assertThatThrownBy(() -> PerfRf07Main.pairOrder("none", 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfRf07Main.pairOrder("unknown", 1)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void S1_분포는_종료_방송_1천에_방송당_세션_3개다() {
        PerfRf07Main.SessionDistribution s1 = PerfRf07Main.SessionDistribution.of("S1");

        assertThat(s1.endedBroadcasts()).isEqualTo(1_000);
        assertThat(s1.uniform()).isEqualTo(3);
        assertThat(s1.live()).isEqualTo(20);
        assertThat(s1.connecting() + s1.live()).isLessThan(PerfServerMain.RECONCILE_BATCH); // 대사 후속 페이지가 없다
        assertThat(PerfRf07Main.SessionDistribution.of("D2").uniform()).isZero();
    }

    @Test
    void 인덱스_없음_변형에는_connection_id_인덱스가_하나도_없어야_한다() {
        assertThatCode(() -> PerfRf07Main.requireConnectionIndexes("none", List.of())).doesNotThrowAnyException();
        assertThatThrownBy(() -> PerfRf07Main.requireConnectionIndexes("none",
                List.of(PerfRf07Main.ADOPTED_CONNECTION_INDEX)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining(PerfRf07Main.ADOPTED_CONNECTION_INDEX);
    }

    @Test
    void conn_변형에는_후보_인덱스만_있어야_한다() {
        assertThatCode(() -> PerfRf07Main.requireConnectionIndexes("conn", List.of("rf07_conn")))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PerfRf07Main.requireConnectionIndexes("conn",
                List.of("rf07_conn", PerfRf07Main.ADOPTED_CONNECTION_INDEX)))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PerfRf07Main.requireConnectionIndexes("bcast", List.of("rf07_conn")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 채택_인덱스_확인_모드는_따로_켜야_하고_비교_모드와_함께_쓸_수_없다() {
        assertThat(PerfRf07Main.Options.parse(new String[] {"--suite=session", "--dist=D2", "--pair=conn"}).adopted())
                .isFalse();
        assertThat(PerfRf07Main.Options.parse(new String[] {"--suite=session", "--dist=D2", "--adopted"}).adopted())
                .isTrue();
        assertThatThrownBy(() -> PerfRf07Main.Options.parse(
                new String[] {"--suite=session", "--dist=D2", "--adopted", "--pair=conn"}))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfRf07Main.Options.parse(new String[] {"--suite=stop", "--adopted"}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 채택_인덱스_확인_모드는_Flyway_인덱스_하나만_있어야_한다() {
        assertThatCode(() -> PerfRf07Main.requireConnectionIndexes(PerfRf07Main.ADOPTED,
                List.of(PerfRf07Main.ADOPTED_CONNECTION_INDEX))).doesNotThrowAnyException();
        assertThatThrownBy(() -> PerfRf07Main.requireConnectionIndexes(PerfRf07Main.ADOPTED, List.of()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PerfRf07Main.requireConnectionIndexes(PerfRf07Main.ADOPTED,
                List.of(PerfRf07Main.ADOPTED_CONNECTION_INDEX, "rf07_conn")))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 채택_인덱스_정의가_마이그레이션과_다르면_보정하지_않고_실패한다() {
        assertThatCode(() -> PerfRf07Main.requireAdoptedDefinition(
                "CREATE INDEX ix_stream_sessions_connection_id ON public.stream_sessions USING btree (connection_id)"))
                .doesNotThrowAnyException();
        assertThatThrownBy(() -> PerfRf07Main.requireAdoptedDefinition(
                "CREATE UNIQUE INDEX ix_stream_sessions_connection_id ON public.stream_sessions USING btree (connection_id)"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PerfRf07Main.requireAdoptedDefinition(
                "CREATE INDEX ix_stream_sessions_connection_id ON public.stream_sessions USING btree (connection_id) "
                        + "WHERE (connection_id IS NOT NULL)"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 비교_후보_인자는_인덱스_후보만_받는다() {
        assertThat(PerfRf07Main.Options.parse(new String[] {"--suite=session", "--dist=S1", "--pair=conn"}).pair())
                .isEqualTo("conn");
        assertThat(PerfRf07Main.Options.parse(new String[] {"--suite=session"}).pair()).isEmpty();
        assertThatThrownBy(() -> PerfRf07Main.Options.parse(new String[] {"--suite=session", "--pair=none"}))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /**
     * 측정 도구의 대사 배치 크기·첫 커서가 운영 값과 같다. 운영 상수는 private라 공개 범위를 넓히지 않고 리플렉션으로 읽는다.
     * 운영 값이나 상수 이름이 바뀌면 이 테스트가 실패해 측정 도구를 함께 고치게 한다(RF-07 S6 보완).
     */
    @Test
    void 대사_배치_크기와_첫_커서가_운영_값과_같다() throws ReflectiveOperationException {
        assertThat(PerfServerMain.RECONCILE_BATCH).isEqualTo(operatingConstant("BATCH"));
        assertThat(PerfServerMain.FIRST).isEqualTo(operatingConstant("FIRST"));
    }

    private static Object operatingConstant(String name) throws ReflectiveOperationException {
        Field field = StreamReconciliationService.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(null);
    }
}
