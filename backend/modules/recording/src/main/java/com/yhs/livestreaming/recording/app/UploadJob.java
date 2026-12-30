package com.yhs.livestreaming.recording.app;

import java.time.Instant;

/**
 * 올리거나 올린 뒤 정리할 결과 하나.
 *
 * @param token          결과를 만든 후처리 작업. 객체 이름과 공개할 때의 소유권 확인에 쓴다
 * @param relativePath   로컬 결과 파일
 * @param sha256         후처리 검증 직후의 해시. 이전 버전의 Backend가 만든 결과면 null이고 올리지 않는다
 * @param fileModifiedAt 그때의 수정 시각. 해시와 함께 있거나 없다
 * @param objectEtag     공개한 객체의 ETag. 아직 공개하지 않았으면 null
 */
public record UploadJob(long recordingId, long broadcastId, long ownerId, String streamPathId, String token,
                        String relativePath, long sizeBytes, String sha256, Instant fileModifiedAt, String objectEtag) {

    /** 모든 다시보기 객체의 이름은 이것으로 시작한다. */
    public static final String KEY_PREFIX = "recordings/";

    /** 결과마다 하나로 정해진 객체 이름(RC-D052 (5)). 재처리하면 토큰이 달라져 이전 객체와 섞이지 않는다. */
    public String objectKey() {
        return objectKeyOf(streamPathId, token);
    }

    static String objectKeyOf(String streamPathId, String token) {
        return KEY_PREFIX + streamPathId + "/" + token + ".mp4";
    }
}
