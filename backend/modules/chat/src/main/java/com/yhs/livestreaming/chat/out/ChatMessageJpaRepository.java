package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ChatMessageJpaRepository extends JpaRepository<ChatMessage, Long> {

    /**
     * 만료 묶음 삭제(CH-D051). DELETE에는 LIMIT이 없어 대상 ID를 먼저 고른다. {@code in (select ...)}은 테이블이 작을 때 지울 행을
     * 찾느라 전체를 읽는 계획이 나와, 대상을 한 번만 골라 배열로 넘기고 기본 키로 찾게 한다. 실행 계획 테스트도 같은 문장을 쓴다.
     */
    String DELETE_EXPIRED = "delete from chat_messages where id = any(array(select id from chat_messages"
            + " where created_at <= :cutoff order by created_at, id limit :limit))";

    Optional<ChatMessage> findBySenderIdAndClientMessageId(Long senderId, UUID clientMessageId);

    Optional<ChatMessage> findByDonationId(long donationId);

    /**
     * 이 트랜잭션에만 적용되는 잠금 대기 한도(CH-D021). {@code set_config(..., true)}는 {@code SET LOCAL}과 같아 커밋·롤백 때 원래 값으로
     * 돌아간다. 값은 {@code <정수>ms} 형식이다.
     */
    @Query(value = "select set_config('lock_timeout', :value, true)", nativeQuery = true)
    String setLocalLockTimeout(@Param("value") String value);

    /** 트랜잭션 범위 advisory lock(int4 2개 키). 트랜잭션이 끝나면(커밋·롤백) 풀린다. void 함수라 행 수로 감싼다. */
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(:classId, :objectId)) l", nativeQuery = true)
    long acquireTransactionAdvisoryLock(@Param("classId") int classId, @Param("objectId") int objectId);

    /**
     * 조건부 논리 삭제(CH-D034). 동시 요청은 행 잠금에서 기다린 뒤 조건을 다시 평가하므로 하나만 1을 받는다. 벌크 갱신이라 영속성
     * 컨텍스트를 거치지 않으며, 앞서 읽은 Entity가 남지 않도록 비운다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ChatMessage m set m.deletedAt = :deletedAt where m.id = :id and m.broadcastId = :broadcastId"
            + " and m.deletedAt is null")
    int markDeleted(@Param("broadcastId") long broadcastId, @Param("id") long id, @Param("deletedAt") Instant deletedAt);

    /**
     * 최신 페이지(CH-D012). 논리 삭제·만료 제외를 DB가 거른 뒤 limit을 적용한다.
     *
     * <p>방송 조건을 {@code between :broadcastId and :broadcastId}로 쓰고 방송 ID로도 정렬하는 이유(CH-D069): 결과와 순서는
     * {@code broadcastId = :broadcastId order by id}와 같지만, 등호로 쓰면 PostgreSQL이 값이 하나뿐인 방송 ID를 정렬에서 지운다. 그러면
     * 기본 키를 끝에서부터 훑으며 다른 방송의 메시지를 모두 거르는 계획을 고를 수 있어, 조용해진 방송이 느려진다. 범위로 쓰면 정렬이
     * (broadcast_id, id)로 남아 같은 순서의 인덱스가 유리해진다. 계획을 강제하지는 않는다. {@code before} 조회도 같다. 등호로 "정리"하지 않는다.
     */
    @Query("select m from ChatMessage m where m.broadcastId between :broadcastId and :broadcastId"
            + " and m.deletedAt is null"
            + " and m.createdAt > :cutoff order by m.broadcastId desc, m.id desc")
    List<ChatMessage> findLatestVisible(@Param("broadcastId") long broadcastId, @Param("cutoff") Instant cutoff,
                                        Limit limit);

    /** {@code before}보다 작은 ID의 페이지(CH-D012). null 파라미터 타입 추론을 피하려고 최신 페이지와 메서드를 나눈다. */
    @Query("select m from ChatMessage m where m.broadcastId between :broadcastId and :broadcastId"
            + " and m.id < :before and m.deletedAt is null"
            + " and m.createdAt > :cutoff order by m.broadcastId desc, m.id desc")
    List<ChatMessage> findVisibleBefore(@Param("broadcastId") long broadcastId, @Param("before") long before,
                                        @Param("cutoff") Instant cutoff, Limit limit);

    /**
     * {@code after}보다 큰 ID의 페이지를 오름차순으로(CH-D040). 제외 조건은 위와 같다.
     *
     * <p>방송 조건과 커서를 행 비교 하나로 묶는 이유(CH-D069, RF-D030 (2)): 결과와 순서는 {@code broadcastId = :broadcastId and id > :after}와
     * 같다(두 열은 NOT NULL, 두 값은 {@code long}). 등호로 쓰면 조용해진 방송에서 다른 방송의 메시지를 모두 거르는 계획이 나온다(위 설명).
     * {@code between}과 {@code id > :after}로 쓰면 통계가 낡고 커서가 멀 때, 커서 뒤 모든 방송의 메시지를 기본 키로 읽고 정렬한 뒤에야 limit을
     * 적용하는 계획이 나온다. 행 비교는 (broadcast_id, id) 인덱스에서 바로 시작점이 된다. 행 비교는 JPA 표준이 아닌 Hibernate 문법이다.
     */
    @Query("select m from ChatMessage m where m.broadcastId <= :broadcastId"
            + " and (m.broadcastId, m.id) > (:broadcastId, :after) and m.deletedAt is null"
            + " and m.createdAt > :cutoff order by m.broadcastId asc, m.id asc")
    List<ChatMessage> findVisibleAfter(@Param("broadcastId") long broadcastId, @Param("after") long after,
                                       @Param("cutoff") Instant cutoff, Limit limit);

    /**
     * {@code from} 이후(같은 시각 포함)의 첫 ID(CH-D080). 제외 조건과 {@code between}을 쓰는 이유는 {@link #findLatestVisible}과 같다.
     * {@code created_at}으로 정렬하지 않는다: 시각이 역전된 메시지가 있으면 가장 작은 ID가 아닌 메시지가 나와 앞의 메시지가 빠진다(CH-D082 (1)).
     */
    @Query("select m.id from ChatMessage m where m.broadcastId between :broadcastId and :broadcastId"
            + " and m.deletedAt is null and m.createdAt > :cutoff and m.createdAt >= :from"
            + " order by m.broadcastId asc, m.id asc")
    List<Long> findVisibleIdsFrom(@Param("broadcastId") long broadcastId, @Param("from") Instant from,
                                  @Param("cutoff") Instant cutoff, Limit limit);

    /** 시각이 같아도 유일한 id가 순서를 정하므로 대상이 항상 하나로 정해진다. 인덱스 (created_at)을 쓴다. */
    @Modifying
    @Query(value = DELETE_EXPIRED, nativeQuery = true)
    int deleteExpired(@Param("cutoff") Instant cutoff, @Param("limit") int limit);
}
