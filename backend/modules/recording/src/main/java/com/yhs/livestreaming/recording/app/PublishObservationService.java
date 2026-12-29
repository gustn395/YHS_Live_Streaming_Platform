package com.yhs.livestreaming.recording.app;

import java.util.Optional;
import java.util.function.LongSupplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 송출 관찰 한 회차(RC-D040). 목록을 트랜잭션 밖에서 읽고, 빠짐없이 읽었을 때만 저장한다. 읽지 못한 회차는 저장하지 않으므로 다음 관찰과의
 * 간격으로 드러난다.
 */
@Service
public class PublishObservationService {

    private static final Logger log = LoggerFactory.getLogger(PublishObservationService.class);
    private final RecordingMediaControl media;
    private final PublishObservationStore store;
    private final RecordingActivity activity;
    private final LongSupplier nanos;
    private boolean failing;

    @Autowired
    public PublishObservationService(RecordingMediaControl media, PublishObservationStore store,
                                     RecordingActivity activity) {
        this(media, store, activity, System::nanoTime);
    }

    PublishObservationService(RecordingMediaControl media, PublishObservationStore store, RecordingActivity activity,
                              LongSupplier nanos) {
        this.nanos = nanos;
        this.media = media;
        this.store = store;
        this.activity = activity;
    }

    /** 한 스레드에서만 부른다. */
    public void observe() {
        long askedAt = nanos.getAsLong();
        Optional<PathListing> listing = media.listPaths();
        if (listing.isEmpty() != failing) {
            failing = listing.isEmpty();
            if (failing) {
                log.warn("송출 목록을 읽지 못했다. 이 동안의 송출 여부는 모름으로 남는다");
            } else {
                log.info("송출 목록을 다시 읽는다");
            }
        }
        if (listing.isEmpty()) {
            activity.unknown();
            return;
        }
        store.record(listing.get());
        activity.update(listing.get(), askedAt);
    }
}
