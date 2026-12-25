package com.yhs.livestreaming.donation.app.archfixture;

import com.yhs.livestreaming.chat.app.api.archfixture.PublicChatContract;

/** 테스트 전용: donation은 chat의 공개 계약도 참조하지 않는다(DN-D013 (1)). */
public class ChatReferencingDonation {

    public long countOf(PublicChatContract chat) {
        return chat.messageCount(1);
    }
}
