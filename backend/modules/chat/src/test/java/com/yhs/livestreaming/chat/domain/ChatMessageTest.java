package com.yhs.livestreaming.chat.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * CH-T001(CH-D007·CH-D010): 일반 메시지 생성과 같은 clientMessageId 재전송 판정. 논리 삭제된 메시지의 판정·본문 미노출은 저장소
 * 테스트가 실제 DB 행으로 본다.
 *
 * <p>CH-T023(CH-D035 (4)): TEXT 메시지의 삭제 권한. CH-T055·CH-T056(CH-D071·CH-D076): 후원 메시지의 생성과 삭제 권한.
 */
class ChatMessageTest {

    private static final long BROADCAST = 10L;
    private static final long SENDER = 20L;
    private static final UUID CLIENT_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final Instant NOW = Instant.parse("2026-12-13T09:00:00.123456789Z");

    private static ChatMessage message() {
        return ChatMessage.text(BROADCAST, SENDER, CLIENT_ID, MessageContent.of("안녕하세요"), NOW);
    }

    @Test
    void createsTextMessageWithReferencesOnly() {
        ChatMessage message = message();

        assertThat(message.getId()).isNull();
        assertThat(message.getBroadcastId()).isEqualTo(BROADCAST);
        assertThat(message.getSenderId()).isEqualTo(SENDER);
        assertThat(message.getClientMessageId()).isEqualTo(CLIENT_ID);
        assertThat(message.getMessageType()).isEqualTo(MessageType.TEXT);
        assertThat(message.visibleContent()).contains("안녕하세요");
        assertThat(message.isDeleted()).isFalse();
        assertThat(message.getDeletedAt()).isNull();
    }

    @Test
    void truncatesCreatedAtToDatabasePrecision() {
        assertThat(message().getCreatedAt()).isEqualTo(Instant.parse("2026-12-13T09:00:00.123456Z"));
    }

    @Test
    void requiresClientMessageIdContentAndCreatedAt() {
        MessageContent content = MessageContent.of("a");

        assertThatThrownBy(() -> ChatMessage.text(BROADCAST, SENDER, null, content, NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ChatMessage.text(BROADCAST, SENDER, CLIENT_ID, null, NOW))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> ChatMessage.text(BROADCAST, SENDER, CLIENT_ID, content, null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void retryWithSameBroadcastAndContentIsSame() {
        assertThat(message().matchRetry(BROADCAST, MessageContent.of("  안녕하세요 ")))
                .isEqualTo(RetryMatch.SAME);
    }

    @Test
    void retryWithDifferentContentConflicts() {
        assertThat(message().matchRetry(BROADCAST, MessageContent.of("안녕"))).isEqualTo(RetryMatch.CONFLICT);
    }

    @Test
    void onlySenderAndBroadcastOwnerCanDelete() {
        long owner = 30L;

        assertThat(message().canBeDeletedBy(SENDER, owner)).isTrue();
        assertThat(message().canBeDeletedBy(owner, owner)).isTrue();
        assertThat(message().canBeDeletedBy(40L, owner)).isFalse();
    }

    @Test
    void createsDonationMessageByDonorWithoutClientMessageId() {
        ChatMessage message = ChatMessage.donation(BROADCAST, SENDER, 50L, 1000L, MessageContent.of("응원"), NOW);

        assertThat(message.getMessageType()).isEqualTo(MessageType.DONATION);
        assertThat(message.getBroadcastId()).isEqualTo(BROADCAST);
        assertThat(message.getSenderId()).isEqualTo(SENDER);
        assertThat(message.getClientMessageId()).isNull();
        assertThat(message.getDonationId()).isEqualTo(50L);
        assertThat(message.getDonationAmount()).isEqualTo(1000L);
        assertThat(message.visibleContent()).contains("응원");
        assertThat(message.getCreatedAt()).isEqualTo(Instant.parse("2026-12-13T09:00:00.123456Z"));
    }

    @Test
    void donationMayHaveNoContent() {
        ChatMessage message = ChatMessage.donation(BROADCAST, SENDER, 50L, 1000L, null, NOW);

        assertThat(message.visibleContent()).isEmpty();
        assertThat(message.isDeleted()).isFalse();
    }

    @Test
    void textHasNoDonationValues() {
        assertThat(message().getDonationId()).isNull();
        assertThat(message().getDonationAmount()).isNull();
    }

    @Test
    void onlyDonorAndBroadcastOwnerCanDeleteDonation() {
        long owner = 30L;
        ChatMessage donation = ChatMessage.donation(BROADCAST, SENDER, 50L, 1000L, null, NOW);

        assertThat(donation.canBeDeletedBy(SENDER, owner)).isTrue();
        assertThat(donation.canBeDeletedBy(owner, owner)).isTrue();
        assertThat(donation.canBeDeletedBy(40L, owner)).isFalse();
    }

    @Test
    void retryToDifferentBroadcastConflicts() {
        assertThat(message().matchRetry(BROADCAST + 1, MessageContent.of("안녕하세요")))
                .isEqualTo(RetryMatch.CONFLICT);
    }
}
