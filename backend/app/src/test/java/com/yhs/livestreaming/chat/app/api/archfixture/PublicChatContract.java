package com.yhs.livestreaming.chat.app.api.archfixture;

/** 테스트 전용: chat이 공개 계약을 만들었을 때의 자리(`chat.app.api`). 지금 운영 코드에는 chat 공개 계약이 없다. */
public interface PublicChatContract {

    long messageCount(long broadcastId);
}
