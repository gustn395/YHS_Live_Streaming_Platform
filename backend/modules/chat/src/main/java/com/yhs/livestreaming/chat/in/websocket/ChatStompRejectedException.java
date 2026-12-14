package com.yhs.livestreaming.chat.in.websocket;

import com.yhs.livestreaming.global.error.ErrorCode;

/**
 * STOMP 프레임 거부(CH-D016 (3)·CH-D017 (4)). {@link ChatStompErrorHandler}가 {@link #code()}만 ERROR 프레임에 담고 서버가 연결을
 * 끊는다. 메시지에는 code만 두고 내부 정보는 담지 않는다.
 */
class ChatStompRejectedException extends RuntimeException {

    private final String code;

    ChatStompRejectedException(ErrorCode errorCode) {
        super(errorCode.code(), null, false, false);
        this.code = errorCode.code();
    }

    String code() {
        return code;
    }
}
