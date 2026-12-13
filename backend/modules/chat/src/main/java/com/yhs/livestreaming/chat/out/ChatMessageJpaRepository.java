package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface ChatMessageJpaRepository extends JpaRepository<ChatMessage, Long> {

    Optional<ChatMessage> findBySenderIdAndClientMessageId(Long senderId, UUID clientMessageId);

    /** 트랜잭션 범위 advisory lock(int4 2개 키). 트랜잭션이 끝나면(커밋·롤백) 풀린다. void 함수라 행 수로 감싼다. */
    @Query(value = "select count(*) from (select pg_advisory_xact_lock(:classId, :objectId)) l", nativeQuery = true)
    long acquireTransactionAdvisoryLock(@Param("classId") int classId, @Param("objectId") int objectId);
}
