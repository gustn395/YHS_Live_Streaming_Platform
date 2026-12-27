package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.chat.domain.ChatMessage;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** 채팅 메시지 저장소 포트. 구현은 out 계층이다. */
public interface ChatMessageRepository {

    /**
     * 새 메시지를 저장하고 DB가 발급한 messageId를 가진 메시지를 돌려준다. 호출자 트랜잭션 안에서만 부른다(없으면 예외). 같은 방송의
     * 저장은 ID 발급 전에 줄 세워지므로 같은 방송 안에서 messageId 순서와 커밋 순서가 같다(CH-D008). STOMP 전파 순서는 보장하지 않는다.
     * 같은 회원·clientMessageId 확인(CH-D007)은 호출자가 {@link #lockBroadcast}를 먼저 부른 뒤 한다.
     */
    ChatMessage append(ChatMessage message);

    /**
     * 같은 방송 저장 잠금을 호출자 트랜잭션이 끝날 때까지 잡는다(없으면 예외). 멱등 판정이 동시 재전송과 경쟁하지 않도록 호출자는
     * "잠금 → {@link #findBySenderAndClientMessageId} → {@link ChatMessage#matchRetry} → 없을 때만 {@link #append}" 순서를
     * 지킨다(CH-D007 (2)). 이 잠금은 방송 단위라 다른 방송에서 같은 멱등 키가 동시에 오면 막지 못하고 UNIQUE 위반이 난다. 그 위반은
     * 저장소 구현이 {@link ChatMessageIdConflictException}으로 바꾸고 트랜잭션은 롤백 대상이다(CH-D022 (3)). 멱등 키 전용 잠금은 두지 않는다.
     */
    void lockBroadcast(long broadcastId);

    /** 멱등 키로 기존 메시지를 찾는다(논리 삭제된 메시지 포함). */
    Optional<ChatMessage> findBySenderAndClientMessageId(long senderId, UUID clientMessageId);

    /** 후원 ID로 기존 후원 메시지를 찾는다(논리 삭제된 메시지 포함). 호출자는 {@link #lockBroadcast}를 먼저 부른다(CH-D074). */
    Optional<ChatMessage> findByDonationId(long donationId);

    Optional<ChatMessage> findById(long id);

    /**
     * 그 방송의 아직 삭제되지 않은 메시지에만 삭제 시각을 기록한다(CH-D034). 호출자 트랜잭션 안에서만 부른다(없으면 예외). 동시에 불러도
     * 하나만 참을 받고 최초 시각이 유지된다. 이미 읽어 둔 {@link ChatMessage}의 삭제 시각은 갱신되지 않으므로 결과는 반환값으로만 판단한다.
     *
     * @return 이 호출이 삭제했으면 참, 바꾼 행이 없으면 거짓
     */
    boolean markDeleted(long broadcastId, long messageId, Instant deletedAt);

    /**
     * 기록 조회 한 페이지(CH-D012·CH-D013). 방송의 메시지 중 논리 삭제되지 않았고 {@code created_at > expiryCutoff}인 것을 messageId
     * 내림차순으로 최대 {@code limit}건 돌려준다. {@code beforeMessageId}가 있으면 그보다 작은 ID만 본다. 제외 조건은 DB가 거른 뒤
     * limit을 적용하므로, 호출자는 size+1을 넘겨 다음 페이지 유무를 판단한다.
     */
    List<ChatMessage> findHistory(long broadcastId, Long beforeMessageId, Instant expiryCutoff, int limit);

    /**
     * 이후 방향 기록 조회 한 페이지(CH-D040). 제외 조건과 limit 적용 순서는 {@link #findHistory}와 같고, {@code afterMessageId}보다 큰
     * ID를 messageId 오름차순으로 돌려준다.
     */
    List<ChatMessage> findHistoryAfter(long broadcastId, long afterMessageId, Instant expiryCutoff, int limit);

    /**
     * 시각 기준 조회의 시작 위치(CH-D080 (1)). 논리 삭제되지 않았고 {@code created_at > expiryCutoff}이며 {@code created_at >= from}인 것 중 가장
     * 작은 messageId다. 부르는 시점에 커밋된 상태로 판정한다. 시각이 역전된 메시지가 있으면 가장 이른 시각의 메시지와 다를 수 있다.
     */
    Optional<Long> findFirstVisibleIdFrom(long broadcastId, Instant from, Instant expiryCutoff);

    /**
     * 만료 메시지 한 묶음을 물리 삭제한다(CH-D051). {@code created_at <= expiryCutoff}인 것을 논리 삭제 여부·방송과 관계없이 생성 시각,
     * 같으면 messageId가 작은 것부터 최대 {@code limit}건 지운다. 호출자 트랜잭션 안에서만 부른다(없으면 예외).
     *
     * @return 지운 건수. 0이면 남은 대상이 없다
     */
    int deleteExpired(Instant expiryCutoff, int limit);
}
