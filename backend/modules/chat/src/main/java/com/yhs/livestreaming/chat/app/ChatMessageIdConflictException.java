package com.yhs.livestreaming.chat.app;

/** 멱등 키 제약(uk_chat_messages_sender_client_message) 위반(CH-D007·CH-D022 (3)). 그 밖의 제약 위반은 이 예외가 아니다. */
public class ChatMessageIdConflictException extends RuntimeException {

    public ChatMessageIdConflictException() {
        super("chat message id conflict", null, false, false);
    }
}
