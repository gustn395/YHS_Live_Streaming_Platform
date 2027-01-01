package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yhs.livestreaming.recording.domain.MediaTrack;
import com.yhs.livestreaming.recording.out.DamageScanner.AnalysisException;
import com.yhs.livestreaming.recording.out.DamageScanner.Range;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 디코딩 결과에서 손상 범위를 찾는다(RC-T094·RC-T096·RC-T097, RC-D088). 영상은 100ms마다 한 장이고 번호 i의 시각은 i × 100ms다. */
class DamageScannerTest {

    private static final String NAL = "frame|log|level=48|message=[h264 @ 1] nal_unit_type: 1(Coded slice), nal_ref_idc: 3";
    private static final String CONCEALED = NAL + "log|level=32|message=[h264 @ 1] concealing 20 DC, 20 AC, 20 MV errors in P frame";
    private static final String GAP = NAL + "log|level=48|message=[h264 @ 1] Frame num gap 5 3";

    private final DamageScanner scanner = new DamageScanner();

    private void packet(int i, boolean key) {
        scanner.packet(MediaTrack.VIDEO, i * 100_000L, 100_000, key);
    }

    private void frame(int i, boolean key, String log) {
        scanner.frame(MediaTrack.VIDEO, i * 100_000L, key, log);
    }

    /** 10장마다 키프레임. */
    private void good(int from, int to) {
        for (int i = from; i < to; i++) {
            packet(i, i % 10 == 0);
            frame(i, i % 10 == 0, NAL);
        }
    }

    private List<Range> video(int end) {
        return scanner.finish(end * 100_000L).video();
    }

    private static Range range(int from, int to) {
        return new Range(from, to, from * 100_000L, to * 100_000L);
    }

    @Test
    void goodVideoHasNoDamage() {
        good(0, 100);
        assertThat(video(100)).isEmpty();
    }

    @Test
    void damageLastsUntilTheNextGoodKeyFrame() {
        good(0, 13);
        packet(13, false);
        frame(13, false, CONCEALED);
        good(14, 40);
        assertThat(video(40)).containsExactly(range(13, 20));
    }

    @Test
    void aPacketWithoutAFrameIsDamage() {
        good(0, 13);
        packet(13, false);
        good(14, 40);
        assertThat(video(40)).containsExactly(range(13, 20));
    }

    /** 다음 키프레임도 깨졌으면 그 다음까지다(RC-D088 (3)). */
    @Test
    void aDamagedKeyFrameIsNotARecovery() {
        good(0, 10);
        for (int key : new int[]{10, 20}) {
            packet(key, true);
            frame(key, true, CONCEALED);
            good(key + 1, key + 10);
        }
        good(30, 40);
        assertThat(video(40)).containsExactly(range(10, 30));
    }

    @Test
    void withoutARecoveryTheRestIsDamaged() {
        good(0, 32);
        packet(32, false);
        frame(32, false, CONCEALED);
        good(33, 40);
        assertThat(video(40)).containsExactly(range(32, 40));
    }

    /** 로그가 다음 줄로 나뉘어도 그 프레임의 것이다. 오류 수준은 문구를 몰라도 손상이다. */
    @Test
    void readsLogsThatContinueOnTheNextLine() {
        good(0, 12);
        scanner.more("");
        scanner.more("log|level=16|message=[h264 @ 1] something new");
        good(12, 40);
        assertThat(video(40)).containsExactly(range(11, 20));
    }

    /** 빠진 프레임의 시간도 손상이다. 화면이 원래 멈춰 있었을 수 있는 긴 간격은 확인되지 않아 넣지 않는다. */
    @Test
    void missingFramesCountFromTheLastGoodOne() {
        good(0, 12);
        packet(15, false);
        frame(15, false, GAP);
        good(16, 40);
        assertThat(video(40)).containsExactly(new Range(12, 17, 1_100_000, 2_000_000));
    }

    @Test
    void aLongIntervalBeforeTheGapIsLeftOut() {
        good(0, 2);
        packet(8, false);
        frame(8, false, GAP);
        good(9, 20);
        assertThat(video(20)).containsExactly(new Range(2, 4, 800_000, 1_000_000));
    }

    /** 첫 키프레임 앞은 원래 재생할 수 없다. 병합에서 빼되 시간은 세지 않는다. 이미 공백이다. */
    @Test
    void framesBeforeTheFirstKeyFrameAreDroppedWithoutTime() {
        good(7, 30);
        assertThat(video(30)).singleElement().satisfies(range -> {
            assertThat(range.from()).isZero();
            assertThat(range.to()).isEqualTo(3);
            assertThat(range.startMicros()).isEqualTo(range.endMicros());
        });
    }

    /** 표시 순서가 바뀌는 영상은 프레임이 늦게 나온다. */
    @Test
    void reorderedFramesAreNotMissing() {
        packet(0, true);
        int[] decoded = {3, 1, 2, 6, 4, 5, 9, 7, 8};
        int shown = 0;
        for (int i : decoded) {
            packet(i, false);
            frame(shown++, i == 3, NAL);
        }
        scanner.frame(MediaTrack.VIDEO, 900_000L, false, "frame|");
        assertThat(video(10)).isEmpty();
    }

    @Test
    void onlyAudioPacketsWithoutAFrameAreDamaged() {
        for (int i = 0; i < 10; i++) {
            scanner.packet(MediaTrack.AUDIO, i * 20_000L, 20_000, true);
            if (i != 4 && i != 5 && i != 9) {
                scanner.frame(MediaTrack.AUDIO, i * 20_000L + 6_500, true, "frame|");
            }
        }
        assertThat(scanner.finish(0).audio()).containsExactly(new Range(4, 6, 80_000, 120_000),
                new Range(9, 10, 180_000, 200_000));
    }

    /** 녹화 파일의 패킷 길이는 다음 패킷까지의 간격이다. 빈 시간까지 확인된 손상으로 세지 않는다. */
    @Test
    void aLongAudioPacketIsNotAllDamage() {
        scanner.packet(MediaTrack.AUDIO, 0, 20_000, true);
        scanner.frame(MediaTrack.AUDIO, 0L, true, "frame|");
        scanner.packet(MediaTrack.AUDIO, 20_000, 3_000_000, true);
        assertThat(scanner.finish(0).audio()).containsExactly(new Range(1, 2, 20_000, 140_000));
    }

    /** 디코더의 기본 로그가 없으면 빠진 프레임을 알 수 없다. 정상으로도 손상으로도 보지 않는다(RC-D088 (5)). */
    @Test
    void missingLogsAreAnAnalysisFailure() {
        for (int i = 0; i < 40; i++) {
            packet(i, i == 0);
            frame(i, i == 0, "frame|");
        }
        assertThatThrownBy(() -> scanner.finish(4_000_000)).isInstanceOf(AnalysisException.class);
    }

    @Test
    void framesThatMatchNoPacketAreAnAnalysisFailure() {
        good(0, 10);
        frame(50, false, NAL);
        assertThatThrownBy(() -> scanner.finish(1_000_000)).isInstanceOf(AnalysisException.class);
    }

    /** 덜 써진 마지막 패킷은 부른 쪽이 넘기지 않는다. 그 프레임은 무시한다. */
    @Test
    void theFrameOfASkippedPacketIsIgnored() {
        good(0, 10);
        scanner.skip(MediaTrack.VIDEO);
        frame(10, false, CONCEALED);
        assertThat(video(10)).isEmpty();
    }

    /** 키프레임 표시가 없다는 것만으로는 깨진 것이 아니다. */
    @Test
    void videoWithoutAKeyFrameIsFaultyOnlyWhenSomethingIsWrong() {
        for (int i = 1; i < 10; i++) {
            packet(i, false);
            frame(i, false, NAL);
        }
        assertThat(scanner.finish(1_000_000).videoFaulty()).isFalse();
        DamageScanner broken = new DamageScanner();
        broken.packet(MediaTrack.VIDEO, 0, 100_000, false);
        broken.frame(MediaTrack.VIDEO, 0L, false, CONCEALED);
        assertThat(broken.finish(100_000).videoFaulty()).isTrue();
    }

    /** 프레임이 하나도 없으면 여기서는 손상인지 분석의 실패인지 알 수 없다. */
    @Test
    void tellsWhenNothingWasDecoded() {
        packet(0, true);
        packet(1, false);
        DamageScanner.Result result = scanner.finish(200_000);
        assertThat(result.undecoded()).containsExactly(MediaTrack.VIDEO);
        assertThat(result.video()).containsExactly(range(0, 2));
    }
}
