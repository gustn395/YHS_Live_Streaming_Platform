package com.yhs.livestreaming.recording.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.recording.domain.PublishObservation.ObservationEnd;
import com.yhs.livestreaming.recording.domain.PublishObservation.Reception;
import com.yhs.livestreaming.recording.domain.PublishObservation.Sighting;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 송출 관찰을 상태가 바뀔 때만 새 행으로 나누는 규칙(RC-T056, RC-D040 (2)·RC-D048 (10)). */
class PublishObservationTest {

    private static final Instant T0 = Instant.parse("2026-12-29T00:00:00Z");
    private static final Instant BOOT = T0.minusSeconds(3600);

    private final List<PublishObservation> rows = new ArrayList<>();

    private void see(long second, long bytes) {
        see("a", second, bytes, true);
    }

    private void see(String connection, long second, long bytes, boolean audio) {
        Sighting sighting = new Sighting(connection, T0.minusSeconds(5), audio, bytes, T0.plusSeconds(second));
        if (rows.isEmpty()) {
            rows.add(PublishObservation.first(1, sighting));
        } else {
            last().next(sighting, BOOT).ifPresent(rows::add);
        }
    }

    private PublishObservation last() {
        return rows.get(rows.size() - 1);
    }

    private static Instant at(long second) {
        return T0.plusSeconds(second);
    }

    @Test
    void steadyPublishingStaysOneRow() {
        for (int i = 0; i <= 360; i++) {
            see(i * 10, 1000 + i * 100);
        }
        assertThat(rows).hasSize(1);
        assertThat(last().getReception()).isEqualTo(Reception.RECEIVING);
        assertThat(last().getStartedAt()).isEqualTo(at(0));
        assertThat(last().getFirstIntervalEnd()).isEqualTo(at(10));
        assertThat(last().getLastIntervalStart()).isEqualTo(at(3590));
        assertThat(last().getEndedAt()).isEqualTo(at(3600));
        assertThat(last().isOpen()).isTrue();
    }

    @Test
    void aSingleSightingHasNoReceptionYet() {
        see(0, 1000);
        assertThat(last().getReception()).isEqualTo(Reception.SINGLE);
        assertThat(last().getStartedAt()).isEqualTo(last().getEndedAt());
        assertThat(last().getFirstIntervalEnd()).isNull();
    }

    /** 처음과 마지막 시각만 남기면 중간의 정체가 사라진다. */
    @Test
    void stallAndResumeLeaveTheirOwnRows() {
        see(0, 100);
        see(10, 200);
        see(20, 300);
        see(30, 300);
        see(40, 300);
        see(50, 400);
        see(60, 500);

        assertThat(rows).extracting(PublishObservation::getReception)
                .containsExactly(Reception.RECEIVING, Reception.STALLED, Reception.RECEIVING);
        assertThat(rows).extracting(PublishObservation::getStartedAt).containsExactly(at(0), at(20), at(40));
        assertThat(rows).extracting(PublishObservation::getEndedAt).containsExactly(at(20), at(40), at(60));
        assertThat(rows).extracting(PublishObservation::getEndReason)
                .containsExactly(ObservationEnd.CONTINUED, ObservationEnd.CONTINUED, null);
    }

    @Test
    void intervalsOverFifteenSecondsAreUnclearButExactlyFifteenIsNot() {
        see(0, 100);
        see(15, 200);
        assertThat(last().getReception()).isEqualTo(Reception.RECEIVING);
        see(31, 300);
        assertThat(last().getReception()).isEqualTo(Reception.UNCLEAR);
        assertThat(rows).hasSize(2);
    }

    @Test
    void aGapOverThirtySecondsStartsUnconnected() {
        see(0, 100);
        see(30, 200);
        assertThat(rows).hasSize(1);
        see(61, 300);

        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).getEndReason()).isEqualTo(ObservationEnd.UNOBSERVED);
        assertThat(rows.get(0).getEndConfirmedAt()).isNull();
        assertThat(last().getStartedAt()).isEqualTo(at(61));
        assertThat(last().getReception()).isEqualTo(Reception.SINGLE);
    }

    @Test
    void aDecreasedCounterIsUnclear() {
        see(0, 1000);
        see(10, 10);
        assertThat(last().getReception()).isEqualTo(Reception.UNCLEAR);
    }

    @Test
    void anotherConnectionConfirmsTheEndOfThePreviousOne() {
        see(0, 1000);
        see(10, 2000);
        see("b", 20, 50, true);

        assertThat(rows.get(0).getEndReason()).isEqualTo(ObservationEnd.REPLACED);
        assertThat(rows.get(0).getEndConfirmedAt()).isEqualTo(at(20));
        assertThat(last().getReception()).isEqualTo(Reception.SINGLE);
        assertThat(last().getConnectionId()).isEqualTo("b");
    }

    /** 응답 시각은 초 단위라 같은 시각이 다시 올 수 있고, 시계가 뒤로 갈 수도 있다. */
    @Test
    void sameSecondIsIgnoredAndABackwardClockIsNotConnected() {
        see(10, 100);
        see(10, 200);
        assertThat(rows).hasSize(1);
        assertThat(last().getReception()).isEqualTo(Reception.SINGLE);

        see(5, 300);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(0).getEndReason()).isEqualTo(ObservationEnd.UNOBSERVED);
    }

    @Test
    void disappearanceIsRecordedOnceAndSeparatesRestart() {
        see(0, 100);
        see(10, 200);
        last().disappear(at(20), at(-100));
        assertThat(last().getEndReason()).isEqualTo(ObservationEnd.GONE);
        assertThat(last().getEndConfirmedAt()).isEqualTo(at(20));

        PublishObservation restarted = PublishObservation.first(1, new Sighting("c", T0, true, 1, at(0)));
        restarted.disappear(at(20), at(10));
        assertThat(restarted.getEndReason()).isEqualTo(ObservationEnd.RESTARTED);
    }

    /** 송출이 없음을 확인한 것과 조회하지 못한 것은 다르다(RC-D040 (3)). */
    @Test
    void confirmedAbsenceIsOneRowAndABlindPeriodSplitsIt() {
        PublishObservation absent = PublishObservation.absent(1, at(0));
        assertThat(absent.stillAbsent(at(10))).isEmpty();
        assertThat(absent.stillAbsent(at(40))).isEmpty();
        assertThat(absent.getReception()).isEqualTo(Reception.ABSENT);
        assertThat(absent.getStartedAt()).isEqualTo(at(0));
        assertThat(absent.getEndedAt()).isEqualTo(at(40));

        PublishObservation later = absent.stillAbsent(at(71)).orElseThrow();
        assertThat(absent.getEndReason()).isEqualTo(ObservationEnd.UNOBSERVED);
        assertThat(absent.getEndedAt()).isEqualTo(at(40));
        assertThat(later.getStartedAt()).isEqualTo(at(71));
    }

    @Test
    void publishingAfterAbsenceContinuesOnlyWithinThirtySeconds() {
        PublishObservation absent = PublishObservation.absent(1, at(0));
        PublishObservation seen = absent.next(new Sighting("a", at(25), true, 1, at(30)), BOOT).orElseThrow();
        assertThat(absent.getEndReason()).isEqualTo(ObservationEnd.CONTINUED);
        assertThat(seen.getConnectionId()).isEqualTo("a");

        PublishObservation blind = PublishObservation.absent(1, at(0));
        blind.next(new Sighting("a", at(25), true, 1, at(31)), BOOT);
        assertThat(blind.getEndReason()).isEqualTo(ObservationEnd.UNOBSERVED);
    }

    /** 트랙은 늦게 보일 수 있다. 한 번이라도 음성이 보이면 그 연결에는 음성이 있다. */
    @Test
    void audioSeenOnceStaysForTheConnection() {
        see("a", 0, 100, false);
        see("a", 10, 200, true);
        see("a", 20, 200, false);
        assertThat(last().isAudio()).isTrue();
        see("b", 30, 200, false);
        assertThat(last().isAudio()).isFalse();
    }

    /** 재시작한 뒤 다시 붙은 연결을 교체로 보면 송출 종료를 추정하게 된다(RC-D048 (7)). */
    @Test
    void aNewConnectionAfterARestartIsNotAReplacement() {
        PublishObservation row = PublishObservation.first(1, new Sighting("a", at(0), true, 1, at(0)));
        row.next(new Sighting("b", at(8), true, 1, at(10)), at(5));
        assertThat(row.getEndReason()).isEqualTo(ObservationEnd.RESTARTED);
    }
}
