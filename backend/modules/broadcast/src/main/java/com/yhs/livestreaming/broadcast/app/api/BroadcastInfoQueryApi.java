package com.yhs.livestreaming.broadcast.app.api;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * 다른 모듈이 쓰는 방송 정보 조회 공개 계약(BC-D080). 상태·소유·송출 판정은 {@link BroadcastQueryApi}에 있다. 논리 삭제된 방송은 어느
 * 조회에도 나오지 않고 없는 방송과 구분하지 않는다. 조회 실패는 빈 결과가 아니라 예외로 전파된다.
 */
public interface BroadcastInfoQueryApi {

    /** 일괄 조회의 최대 ID 수(중복 포함)이자 시작한 방송 조회의 최대 개수. */
    int MAX_BATCH_SIZE = 100;

    /** 방송 표시 정보 단건(BC-D081). 없거나 삭제된 방송은 비어 있다. */
    Optional<BroadcastOverview> findOverview(long broadcastId);

    /**
     * 방송 표시 정보 일괄(BC-D081). 없거나 삭제된 방송은 결과에서 빠지고, 같은 ID는 한 번만 나오며, 순서는 보장하지 않는다.
     *
     * @throws IllegalArgumentException 중복을 포함해 {@link #MAX_BATCH_SIZE}개를 넘을 때
     */
    List<BroadcastOverview> findOverviews(Collection<Long> broadcastIds);

    /**
     * 시작한 적 있는 방송을 (시작 시각, 방송 ID) 오름차순으로 읽는다(BC-D082). 상태로 거르지 않는다.
     *
     * <p>두 시각은 마이크로초 미만을 버린 값이 실제 조회 범위의 기준이다. 커서보다 뒤이고 시작 시각이 상한 <b>미만</b>인 방송만 나온다.
     * 최초 커서는 {@code (Instant.EPOCH, 0)}, 시각 T부터(T 포함)는 {@code (T, 0)}, 이어 읽기는 마지막 행의 두 값이다. 같은 회차에서는
     * 상한을 고정하고, 다음 회차는 {@code (이전 상한, 0)}부터 읽는다. 이미 읽은 범위에 늦게 커밋된 방송은 이 조회만으로 찾는다고 보장하지 않는다.
     *
     * @param afterStartedAt   커서의 시작 시각
     * @param afterBroadcastId 커서의 방송 ID
     * @param startedBefore    시작 시각 상한(미만)
     * @param limit            1 이상 {@link #MAX_BATCH_SIZE} 이하
     * @throws IllegalArgumentException limit이 범위를 벗어날 때
     */
    List<StartedBroadcast> findStartedBroadcasts(Instant afterStartedAt, long afterBroadcastId, Instant startedBefore,
                                                 int limit);
}
