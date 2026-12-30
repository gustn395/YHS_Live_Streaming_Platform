package com.yhs.livestreaming.recording.out;

import com.yhs.livestreaming.recording.app.UploadJob;
import com.yhs.livestreaming.recording.domain.RecordingResult;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

interface UploadJpaRepository extends JpaRepository<RecordingResult, Long> {

    @Query("""
            select new com.yhs.livestreaming.recording.app.UploadJob(r.id, r.broadcastId, r.ownerId, r.streamPathId,
                s.processToken, s.relativePath, s.sizeBytes, s.sha256, s.fileModifiedAt, s.objectEtag)
            from Recording r join RecordingResult s on s.recordingId = r.id and s.processToken = r.processToken
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PROCESSED
                and s.relativePath is not null
            order by r.ingestFinishedAt, r.id""")
    List<UploadJob> findUploadable();

    @Query("""
            select new com.yhs.livestreaming.recording.app.UploadJob(r.id, r.broadcastId, r.ownerId, r.streamPathId,
                s.processToken, s.relativePath, s.sizeBytes, s.sha256, s.fileModifiedAt, s.objectEtag)
            from Recording r join RecordingResult s on s.recordingId = r.id and s.processToken = r.processToken
            where (r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PUBLISHED
                    or s.localCleaningStartedAt is not null)
                and s.objectKey is not null and s.localCleanedAt is null and r.deletedAt is null
            order by r.publishedAt, r.id""")
    List<UploadJob> findUncleaned();

    @Query("""
            select new com.yhs.livestreaming.recording.app.UploadJob(r.id, r.broadcastId, r.ownerId, r.streamPathId,
                s.processToken, s.relativePath, s.sizeBytes, s.sha256, s.fileModifiedAt, s.objectEtag)
            from Recording r join RecordingResult s on s.recordingId = r.id and s.processToken = r.processToken
            where r.status = com.yhs.livestreaming.recording.domain.RecordingStatus.PUBLISHED
                and s.objectKey is not null
            order by r.id""")
    List<UploadJob> findPublished();

    List<RecordingResult> findByObjectMissingAtIsNotNull();
}
