package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.ErrorCode;
import org.springframework.http.HttpStatus;

/** recording 모듈 오류 코드(G-D003, RC-D069·RC-D080·RC-D082). detail은 사용자에게 보여 줄 기본 문구다. */
public enum RecordingErrorCode implements ErrorCode {
    /** 없음·공개 전·삭제·만료·방송자 탈퇴를 구분하지 않는다. */
    NOT_FOUND(HttpStatus.NOT_FOUND, "RECORDING_NOT_FOUND", "다시보기를 찾을 수 없습니다."),
    /** 방송이 끝나기 전에는 지울 수 없다. */
    DELETE_NOT_ALLOWED(HttpStatus.CONFLICT, "RECORDING_DELETE_NOT_ALLOWED",
            "방송이 끝난 뒤에 다시보기를 삭제할 수 있습니다."),
    /** Storage에 객체가 없는 것이 확인됐다. */
    FILE_NOT_FOUND(HttpStatus.NOT_FOUND, "RECORDING_FILE_NOT_FOUND", "다시보기 영상 파일을 찾을 수 없습니다."),
    /** 객체가 있는지 확인하지 못했다. 원인은 드러내지 않는다. */
    STORAGE_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "RECORDING_STORAGE_UNAVAILABLE",
            "지금은 다시보기를 재생할 수 없습니다. 잠시 뒤 다시 시도해 주세요."),
    /** 동시에 하는 객체 확인이 한도에 찼다. 기다리지 않고 거부한다. */
    PLAYBACK_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "RECORDING_PLAYBACK_BUSY",
            "재생 요청이 많습니다. 잠시 뒤 다시 시도해 주세요."),
    /** 없는 방송과 삭제된 방송을 구분하지 않는다. 문자열만 Broadcast와 같고 그 Enum은 참조하지 않는다. */
    BROADCAST_NOT_FOUND(HttpStatus.NOT_FOUND, "BROADCAST_NOT_FOUND", "방송을 찾을 수 없습니다.");

    private final HttpStatus status;
    private final String code;
    private final String detail;

    RecordingErrorCode(HttpStatus status, String code, String detail) {
        this.status = status;
        this.code = code;
        this.detail = detail;
    }

    @Override
    public HttpStatus status() {
        return status;
    }

    @Override
    public String code() {
        return code;
    }

    /** 기본 문구로 만든 거부 예외. */
    public BusinessException toException() {
        return new BusinessException(this, detail);
    }
}
