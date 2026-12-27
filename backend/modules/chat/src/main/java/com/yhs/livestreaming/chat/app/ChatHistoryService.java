package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.chat.domain.ChatMessage;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.member.app.api.MemberQueryApi;
import com.yhs.livestreaming.member.app.api.MemberSummary;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 채팅 기록 조회(CH-D011~CH-D014, 이후 방향은 CH-D040, 시각 기준은 CH-D080). 순서: 파라미터 검증(400) → 시각 기준 조회만 동시 실행 허가(503, CH-D083) → 방송 상태(404·READY 빈 목록) → 만료 기준 시각 1회 계산(시각 기준 조회는 허가 전에 계산) → size+1건 조회 →
 * 반환할 메시지의 작성자 닉네임 일괄 조회. 비로그인으로 부를 수 있다.
 */
@Service
@EnableConfigurationProperties({ChatRetentionProperties.class, ChatHistoryProperties.class})
public class ChatHistoryService {

    static final int DEFAULT_SIZE = 30;
    static final int MAX_SIZE = 100;

    private final ChatMessageRepository messages;
    private final BroadcastQueryApi broadcasts;
    private final MemberQueryApi members;
    private final ChatRetentionProperties retention;
    private final Semaphore fromPermits;
    private final TransactionTemplate fromTransaction;
    private final Clock clock;

    public ChatHistoryService(ChatMessageRepository messages, BroadcastQueryApi broadcasts, MemberQueryApi members,
                              ChatRetentionProperties retention, ChatHistoryProperties properties,
                              PlatformTransactionManager transactionManager, Clock clock) {
        this.messages = messages;
        this.broadcasts = broadcasts;
        this.members = members;
        this.retention = retention;
        this.fromPermits = new Semaphore(properties.fromMaxConcurrent());
        this.fromTransaction = new TransactionTemplate(transactionManager);
        this.fromTransaction.setReadOnly(true);
        this.clock = clock;
    }

    /**
     * 한 페이지를 돌려준다.
     *
     * @param beforeMessageId 이 ID보다 작은 메시지만(없으면 최신부터). 1 이상
     * @param size            1~100, 없으면 30
     * @throws BusinessException 파라미터 범위 밖이면 400 {@code COMMON_INVALID_INPUT}, 없거나 삭제된 방송이면 404
     * @throws IllegalStateException 작성자를 회원에서 찾지 못하면(데이터 손상, 전역 처리가 500과 ERROR 로그로 바꾼다)
     */
    @Transactional(readOnly = true)
    public ChatHistoryPage findHistory(long broadcastId, Long beforeMessageId, Integer size) {
        if (beforeMessageId != null && beforeMessageId < 1) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "before는 1 이상이어야 합니다.");
        }
        return page(broadcastId, size,
                limit -> messages.findHistory(broadcastId, beforeMessageId, expiryCutoff(), limit));
    }

    /**
     * 이후 방향 한 페이지를 오름차순으로 돌려준다(CH-D040). 범위·상태별 응답·제외 조건·닉네임은 {@link #findHistory}와 같다. 여러
     * 페이지는 하나의 DB 스냅샷이 아니므로 페이지 사이에 저장·삭제된 메시지는 다음 페이지에만 반영된다.
     *
     * @param afterMessageId 이 ID보다 큰 메시지만. 0 이상이며 가장 큰 ID 이상이면 빈 페이지다
     * @param size           1~100, 없으면 30
     * @throws BusinessException {@link #findHistory}와 같다
     * @throws IllegalStateException {@link #findHistory}와 같다
     */
    @Transactional(readOnly = true)
    public ChatHistoryPage findHistoryAfter(long broadcastId, long afterMessageId, Integer size) {
        if (afterMessageId < 0) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "after는 0 이상이어야 합니다.");
        }
        return page(broadcastId, size,
                limit -> messages.findHistoryAfter(broadcastId, afterMessageId, expiryCutoff(), limit));
    }

    /**
     * {@code from} 이후의 첫 메시지부터 messageId 오름차순 한 페이지를 돌려준다(CH-D080). 다음 페이지는 {@link #findHistoryAfter}로 읽는다.
     * 상태별 응답·제외 조건·닉네임은 {@link #findHistory}와 같다.
     *
     * <p>SQL은 둘이다. 시작 위치는 첫 SQL 시점 기준이고 다시 찾지 않는다. 둘째 SQL도 같은 만료 기준과 삭제 제외 조건을 쓰므로, 그 사이에 시작
     * 메시지가 지워져도 뒤의 메시지는 빠지지 않는다(CH-D082 (4)). 서버 시각이 역전됐으면 {@code from}보다 이른 메시지가 섞일 수 있다.
     *
     * <p>동시 실행 한도(CH-D083)가 있다. 허가를 얻은 뒤에 트랜잭션을 시작해 거부된 요청은 DB 커넥션을 얻지 않고, 트랜잭션이 끝난 뒤에 허가를 돌려준다.
     * 메서드에 {@code @Transactional}을 붙이면 프록시가 허가보다 먼저 트랜잭션을 시작하므로 붙이지 않는다. 트랜잭션 안에서 부르지 않는다.
     *
     * @param from 이 시각 이후(같은 시각 포함). 저장 시각과 같은 정밀도로 마이크로초 아래를 버린 뒤 비교한다(CH-D081 (2))
     * @param size 1~100, 없으면 30
     * @throws BusinessException {@link #findHistory}와 같다. 한도를 넘으면 기다리지 않고 503 {@code CHAT_HISTORY_BUSY}이며 방송 확인보다 먼저다
     * @throws IllegalStateException {@link #findHistory}와 같다
     */
    public ChatHistoryPage findHistoryFrom(long broadcastId, Instant from, Integer size) {
        int pageSize = validSize(size); // DB 없이 판정할 수 있는 입력 오류는 한도와 관계없이 400이다
        Instant start = from.truncatedTo(ChronoUnit.MICROS);
        Instant cutoff = expiryCutoff(); // 커넥션 대기나 방송 조회 중에 시간이 흘러도 요청 시작 때의 기준을 쓴다(CH-D082 (2))
        if (!fromPermits.tryAcquire()) {
            throw new BusinessException(ChatErrorCode.HISTORY_BUSY, ChatErrorCode.HISTORY_BUSY.detail());
        }
        try {
            return fromTransaction.execute(status -> page(broadcastId, pageSize,
                    limit -> messages.findFirstVisibleIdFrom(broadcastId, start, cutoff)
                            .map(firstId -> messages.findHistoryAfter(broadcastId, firstId - 1, cutoff, limit))
                            .orElseGet(List::of)));
        } finally {
            fromPermits.release();
        }
    }

    /** 방향별 저장소 조회. 읽을 건수(size+1)를 받는다. */
    private interface PageQuery {
        List<ChatMessage> find(int limit);
    }

    private ChatHistoryPage page(long broadcastId, Integer size, PageQuery query) {
        int pageSize = validSize(size);
        BroadcastStatusView broadcast = broadcasts.findStatus(broadcastId)
                .orElseThrow(() -> new BusinessException(ChatErrorCode.BROADCAST_NOT_FOUND,
                        ChatErrorCode.BROADCAST_NOT_FOUND.detail()));
        if (broadcast.status() == BroadcastState.READY) {
            // READY는 빈 목록이다(CH-D011 (2)). 그 전에 저장된 후원 메시지는 LIVE가 된 뒤 보인다(CH-D073 (4)). 메시지·시각을 읽지 않는다
            return ChatHistoryPage.empty();
        }
        List<ChatMessage> found = query.find(pageSize + 1);
        boolean hasNext = found.size() > pageSize;
        List<ChatMessage> page = hasNext ? found.subList(0, pageSize) : found;
        if (page.isEmpty()) {
            return ChatHistoryPage.empty();
        }
        Map<Long, String> nicknames = nicknamesOf(page);
        List<ChatHistoryItem> items = page.stream().map(m -> toItem(m, nicknames)).toList();
        Long nextCursor = hasNext ? items.get(items.size() - 1).messageId() : null;
        return new ChatHistoryPage(items, nextCursor, hasNext);
    }

    private Instant expiryCutoff() {
        return retention.expiryCutoff(clock.instant());
    }

    private static int validSize(Integer size) {
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT, "크기는 1~" + MAX_SIZE + "이어야 합니다.");
        }
        return pageSize;
    }

    /** 반환할 메시지(size+1로 더 읽은 1건 제외)의 작성자만 중복 없이 한 번 조회한다(CH-D014). 페이지 상한 100 = 일괄 조회 한도. */
    private Map<Long, String> nicknamesOf(List<ChatMessage> page) {
        Set<Long> senderIds = page.stream().map(ChatMessage::getSenderId)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        return members.findAllByIds(senderIds).stream()
                .collect(Collectors.toMap(MemberSummary::memberId, MemberSummary::nickname));
    }

    private static ChatHistoryItem toItem(ChatMessage message, Map<Long, String> nicknames) {
        String nickname = nicknames.get(message.getSenderId());
        if (nickname == null) {
            throw new IllegalStateException("chat message sender not found: broadcastId=" + message.getBroadcastId()
                    + ", senderId=" + message.getSenderId() + ", messageId=" + message.getId());
        }
        // 조회 조건이 논리 삭제를 빼므로 본문은 메시지 없는 후원만 비어 있다. 그래도 삭제 본문을 내보내지 않는 규칙(CH-D007 (3))을 거친다
        return ChatHistoryItem.of(message, nickname);
    }
}
