package com.yhs.livestreaming.streaming.app;

import com.yhs.livestreaming.broadcast.app.api.ActiveStreamLookup;
import com.yhs.livestreaming.broadcast.app.api.ActiveStreamStatus;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;

/**
 * broadcast 대사 포트 구현(BC-D007·BC-D063, ST-D015). 송출 세션을 DB에서 먼저 읽고(조회 트랜잭션은 Repository 호출에서 끝난다) 그
 * 뒤에 미디어 서버를 조회한다. 읽기 전용이며 세션·미디어 상태를 바꾸지 않는다. 조건 없이 등록한다(ST-D017).
 */
@Component
public class StreamActivityLookup implements ActiveStreamLookup {

    private static final Logger log = LoggerFactory.getLogger(StreamActivityLookup.class);

    private final StreamSessionRepository sessions;
    private final MediaSessionReader mediaSessions;

    public StreamActivityLookup(StreamSessionRepository sessions, MediaSessionReader mediaSessions) {
        this.sessions = sessions;
        this.mediaSessions = mediaSessions;
    }

    @Override
    public ActiveStreamStatus findActiveStream(long broadcastId, UUID streamSessionId) {
        Optional<StreamSession> found;
        try {
            found = sessions.findById(streamSessionId);
        } catch (DataAccessException ex) {
            log.warn("송출 세션 조회 실패로 활성 판정 불가: cause={}",
                    NestedExceptionUtils.getMostSpecificCause(ex).getClass().getName());
            return ActiveStreamStatus.UNAVAILABLE;
        }
        if (found.isEmpty() || found.get().getBroadcastId() != broadcastId) {
            return ActiveStreamStatus.INACTIVE;
        }
        StreamSession session = found.get();
        return switch (session.getStatus()) {
            case PREPARING, CLOSED, FAILED -> ActiveStreamStatus.INACTIVE;
            case CONNECTING, ACTIVE, STOPPING -> judgeByMediaServer(session);
        };
    }

    private ActiveStreamStatus judgeByMediaServer(StreamSession session) {
        UUID connectionId = parseConnectionId(session.getConnectionId());
        if (connectionId == null) {
            log.warn("연결 식별자가 없거나 UUID가 아니어서 활성 판정 불가: status={}", session.getStatus());
            return ActiveStreamStatus.UNAVAILABLE;
        }
        return switch (mediaSessions.findPublishSession(connectionId)) {
            case PUBLISHING -> ActiveStreamStatus.ACTIVE;
            case ABSENT -> ActiveStreamStatus.INACTIVE;
            case UNKNOWN, UNAVAILABLE -> ActiveStreamStatus.UNAVAILABLE;
        };
    }

    private static UUID parseConnectionId(String value) {
        if (value == null) {
            return null;
        }
        try {
            UUID parsed = UUID.fromString(value);
            // UUID.fromString은 짧은 구획도 받으므로 정규 표기와 같은지 확인한다
            return parsed.toString().equalsIgnoreCase(value) ? parsed : null;
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }
}
