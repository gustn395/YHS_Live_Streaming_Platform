package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.app.UploadRepository;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Repository;

/** {@link UploadRepository}의 JPA 구현. */
@Repository
public class UploadRepositoryAdapter implements UploadRepository {

    private final UploadJpaRepository results;

    public UploadRepositoryAdapter(UploadJpaRepository results) {
        this.results = results;
    }

    @Override
    public List<UploadJob> findUploadable() {
        return results.findUploadable();
    }

    @Override
    public List<UploadJob> findUncleaned() {
        return results.findUncleaned();
    }

    @Override
    public Optional<RecordingResult> findResult(long recordingId) {
        return results.findById(recordingId);
    }

    @Override
    public long sumStoredBytes() {
        return results.sumStoredBytes();
    }
}
