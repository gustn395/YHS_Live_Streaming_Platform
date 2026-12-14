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
import java.util.stream.Collectors;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 채팅 기록 조회(CH-D011~CH-D014). 순서: 파라미터 검증(400) → 방송 상태(404·READY 빈 목록) → 만료 기준 시각 1회 계산 → size+1건 조회 →
 * 반환할 메시지의 작성자 닉네임 일괄 조회. 비로그인으로 부를 수 있다.
 */
@Service
@EnableConfigurationProperties(ChatRetentionProperties.class)
public class ChatHistoryService {

    static final int DEFAULT_SIZE = 30;
    static final int MAX_SIZE = 100;

    private final ChatMessageRepository messages;
    private final BroadcastQueryApi broadcasts;
    private final MemberQueryApi members;
    private final ChatRetentionProperties retention;
    private final Clock clock;

    public ChatHistoryService(ChatMessageRepository messages, BroadcastQueryApi broadcasts, MemberQueryApi members,
                              ChatRetentionProperties retention, Clock clock) {
        this.messages = messages;
        this.broadcasts = broadcasts;
        this.members = members;
        this.retention = retention;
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
        int pageSize = validate(beforeMessageId, size);
        BroadcastStatusView broadcast = broadcasts.findStatus(broadcastId)
                .orElseThrow(() -> new BusinessException(ChatErrorCode.BROADCAST_NOT_FOUND,
                        ChatErrorCode.BROADCAST_NOT_FOUND.detail()));
        if (broadcast.status() == BroadcastState.READY) {
            // READY는 전송이 막혀 메시지가 없다(CH-D011 (2)). 메시지·시각을 읽지 않는다
            return ChatHistoryPage.empty();
        }
        List<ChatMessage> found = messages.findHistory(broadcastId, beforeMessageId, expiryCutoff(), pageSize + 1);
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

    private static int validate(Long beforeMessageId, Integer size) {
        int pageSize = size == null ? DEFAULT_SIZE : size;
        if (pageSize < 1 || pageSize > MAX_SIZE || (beforeMessageId != null && beforeMessageId < 1)) {
            throw new BusinessException(CommonErrorCode.INVALID_INPUT,
                    "크기는 1~" + MAX_SIZE + ", before는 1 이상이어야 합니다.");
        }
        return pageSize;
    }

    /**
     * 만료 기준 시각(CH-D013 (2)). 요청마다 한 번만 계산하고, 보관기간을 뺀 최종 값을 DB 정밀도(마이크로초)로 자른다. 자르지 않으면
     * JDBC 드라이버가 나노초를 반올림해 경계가 1µs 밀릴 수 있다. 만료 물리 삭제(CH-BE-10)도 같은 계산을 쓴다.
     */
    private Instant expiryCutoff() {
        return clock.instant().minus(retention.period()).truncatedTo(ChronoUnit.MICROS);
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
        // 조회 조건이 논리 삭제를 빼므로 본문은 항상 있다. 그래도 삭제 본문을 내보내지 않는 규칙(CH-D007 (3))을 거친다
        String content = message.visibleContent().orElseThrow(() -> new IllegalStateException(
                "deleted chat message in history: messageId=" + message.getId()));
        return new ChatHistoryItem(message.getId(), message.getBroadcastId(), message.getSenderId(), nickname,
                message.getMessageType(), content, message.getCreatedAt());
    }
}
