package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** 후원 확정 이벤트의 Outbox 저장소 포트(DN-D011). 상태를 바꾸는 메서드는 모두 PENDING인 행만 바꾸고, SENT·FAILED는 다시 바뀌지 않는다. */
public interface DonationOutboxRepository {

    /** 전달 대기(PENDING) 행을 저장한다. 후원 확정 트랜잭션 안에서 부른다(DN-D011 (3)). */
    void append(DonationCompletedEvent event);

    /**
     * 이 시각이나 그 전에 만든 행을 FAILED로 끝낸다. 다음 시도 시각은 보지 않는다(DN-D044 (4)). 취소가 감지된 후원이면 사유가 취소 감지다.
     *
     * @return 끝낸 행. 오래된 것부터 최대 {@code limit}건이다
     */
    List<EndedDelivery> endExpired(Instant createdAtOrBefore, int limit);

    /** 한 번도 시도하지 않은 행. 예정 시각이 이른 순서다. */
    List<DueDelivery> findDueFirstAttempts(Instant now, Instant createdAfter, int limit);

    /** 시도한 적이 있고 다음 시도 시각이 된 행. 예정 시각이 이른 순서다. */
    List<DueDelivery> findDueRetries(Instant now, Instant createdAfter, int limit);

    /** 외부 전액·부분 취소가 감지된 후원이면 FAILED로 끝낸다(DN-D046). @return 끝냈는지 */
    boolean failIfCanceled(UUID eventId);

    /** 시도를 하나 시작한다고 기록하고 다음 시도 시각을 정한다. @return 그사이 바뀌지 않아 기록했는지 */
    boolean reserveAttempt(UUID eventId, int attemptCount, Instant nextAttemptAt);

    /** @throws UnreadableDonationEventException 지원하지 않는 형식 버전이거나 페이로드가 계약과 다를 때 */
    DonationCompletedEvent read(UUID eventId);

    boolean markSent(UUID eventId, Instant sentAt);

    boolean markFailed(UUID eventId, OutboxFailureReason reason);
}
