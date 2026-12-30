package com.yhs.livestreaming.recording.app;

/** 객체가 있는지 확인하지 못했다. 메시지에 주소·키·서명을 넣지 않고, 그것이 들어 있을 수 있는 원인 예외도 달지 않는다. */
public class PlaybackStorageException extends RuntimeException {

    public PlaybackStorageException(String message) {
        super(message);
    }
}
