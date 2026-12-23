package perfload;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.streaming.app.MediaKickResult;
import com.yhs.livestreaming.streaming.app.PublishProperties;
import com.yhs.livestreaming.streaming.out.MediaMtxProperties;
import com.yhs.livestreaming.streaming.out.MediaMtxSessionClient;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * RF-F48 MediaMTX 대역의 응답이 실제 {@link MediaMtxSessionClient}에서 의도한 종료 결과로 분류되는지(RF-07 ④ 조건 2). 대역 응답의
 * 성공·실패·재시도 분류가 Client 구현과 어긋나면 사례별 kick 호출 수와 종료 결과가 실제 동작을 대표하지 못한다.
 */
class MediaMtxDoubleTest {

    /** 테스트에서만 쓰는 합성 값(32자 이상 URL 안전 문자). 실제 비밀이 아니다. */
    private static final String AUTH = "test-auth-0123456789-abcdefghijklmnop";
    private static final String API = "test-api-0123456789-abcdefghijklmnopq";
    private static final Duration READ_TIMEOUT = Duration.ofMillis(400);

    private MediaMtxSessionClient client(MediaMtxDouble media) {
        return new MediaMtxSessionClient(new MediaMtxProperties(URI.create("http://127.0.0.1:" + media.port()),
                Duration.ofSeconds(1), READ_TIMEOUT),
                new PublishProperties(AUTH, API, List.of(), null, null), Clock.systemUTC());
    }

    @Test
    void 응답마다_실제_Client가_의도한_종료_결과로_분류한다() throws Exception {
        try (MediaMtxDouble media = new MediaMtxDouble(0, Duration.ofMillis(50), Duration.ofMillis(900))) {
            MediaMtxSessionClient client = client(media);
            for (MediaMtxDouble.Reply reply : MediaMtxDouble.Reply.values()) {
                media.reply((id, attempt) -> reply);

                assertThat(client.kick(UUID.randomUUID())).as(reply.name()).isEqualTo(reply.expected());
            }
        }
    }

    @Test
    void 호출마다_연결_식별자와_순번을_남기고_인증_정보는_있는지만_남긴다() throws Exception {
        try (MediaMtxDouble media = new MediaMtxDouble(0, Duration.ofMillis(10), Duration.ofMillis(900))) {
            MediaMtxSessionClient client = client(media);
            UUID id = UUID.randomUUID();
            media.reply((connection, attempt) -> attempt == 1 ? MediaMtxDouble.Reply.UNAVAILABLE : MediaMtxDouble.Reply.OK);

            assertThat(client.kick(id)).isEqualTo(MediaKickResult.RETRYABLE);
            assertThat(client.kick(id)).isEqualTo(MediaKickResult.STOPPED);

            List<MediaMtxDouble.Call> calls = media.calls();
            assertThat(calls).extracting(MediaMtxDouble.Call::connectionId).containsExactly(id.toString(), id.toString());
            assertThat(calls).extracting(MediaMtxDouble.Call::attempt).containsExactly(1, 2);
            assertThat(calls).allMatch(MediaMtxDouble.Call::authorized);
            assertThat(calls.toString()).doesNotContain(API);
            media.clearCalls();
            assertThat(media.calls()).isEmpty();
        }
    }

    @Test
    void 지연_응답_중에_표본을_여러_번_뜬다() throws Exception {
        AtomicInteger samples = new AtomicInteger();
        try (MediaMtxDouble media = new MediaMtxDouble(0, Duration.ofMillis(200), Duration.ofMillis(900))) {
            media.reply((id, attempt) -> MediaMtxDouble.Reply.DELAY);
            media.sampleDuringDelay(3, samples::incrementAndGet);

            assertThat(client(media).kick(UUID.randomUUID())).isEqualTo(MediaKickResult.STOPPED);
            assertThat(samples).hasValue(3);
        }
    }

    @Test
    void 측정_서버에_넘기는_주소는_루프백_고정_포트다() {
        assertThat(MediaMtxDouble.BASE_URL).isEqualTo("http://127.0.0.1:" + MediaMtxDouble.PORT);
        assertThat(PerfServerMain.scenarioOptions(PerfServerMain.RF07_SCENARIO))
                .contains("--streaming.mediamtx.api-base-url=" + MediaMtxDouble.BASE_URL);
    }
}
