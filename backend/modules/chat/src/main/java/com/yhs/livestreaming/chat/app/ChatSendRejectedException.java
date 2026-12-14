package com.yhs.livestreaming.chat.app;

import com.yhs.livestreaming.global.error.ErrorCode;

/** 전송의 업무 실패(CH-D022 (3)). 입력 계층이 보낸 연결에 개인 오류로 전달한다. 메시지에 내부 정보를 담지 않는다. */
public class ChatSendRejectedException extends RuntimeException {

    private final transient ErrorCode code;

    public ChatSendRejectedException(ErrorCode code) {
        super(code.code(), null, false, false);
        this.code = code;
    }

    public ErrorCode code() {
        return code;
    }
}
