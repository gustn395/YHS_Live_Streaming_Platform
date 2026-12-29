package com.yhs.livestreaming.recording.app;

import com.yhs.livestreaming.recording.domain.FileScan;
import com.yhs.livestreaming.recording.domain.RecordingSegment;
import java.time.Instant;
import java.util.List;
import java.util.function.LongPredicate;

/** 녹화 파일의 검사·병합·검증(RC-D043). 입력 파일은 읽기만 한다. 오래 걸리므로 트랜잭션 밖에서 부른다. */
public interface PostprocessMedia {

    /** 외부 프로그램을 쓸 수 있는지(RC-D045 (4)). */
    boolean isReady();

    /** 한 작업의 파일 처리. 닫으면 임시 파일을 지운다. 이 작업의 토큰이 든 파일만 만들고 지운다. */
    Work open(ProcessJob job, Budget budget) throws PostprocessException;

    /** 이 작업이 만든 결과 파일만 지운다. 없으면 아무것도 하지 않는다. */
    void deleteResult(ProcessJob job);

    /**
     * @param offsets    병합한 파일마다 그 시작(0)이 결과의 어디인지(마이크로초)
     * @param durationMs 결과의 길이
     * @param sha256     검증을 통과한 직후 결과 파일의 해시(RC-D052 (4))
     * @param modifiedAt 그때 결과 파일의 수정 시각. 완성본 이름으로 바꿔도 같다
     */
    record Merged(List<Long> offsets, long durationMs, long sizeBytes, String sha256, Instant modifiedAt) {
    }

    interface Work extends AutoCloseable {

        /** 모든 패킷을 훑고 시작과 끝을 디코딩한다. 병합할 파일을 순서대로 모두 검사한 뒤에 병합한다. */
        FileScan inspect(RecordingSegment segment) throws PostprocessException;

        /**
         * 검사한 파일 가운데 주어진 것을 재인코딩 없이 합친다.
         *
         * @param mustStop 약 1초마다 지금까지 쓴 크기로 부른다. true면 공간 부족으로 멈춘다
         */
        void merge(List<Long> segmentIds, LongPredicate mustStop) throws PostprocessException;

        /** 결과를 입력과 패킷마다 견주고 경계를 디코딩한다. 다르면 FAILED다. */
        Merged verify() throws PostprocessException;

        /** 결과를 완성본 이름으로 바꾼다. @return 녹화 루트 기준 상대 경로 */
        String publish() throws PostprocessException;

        @Override
        void close();
    }
}
