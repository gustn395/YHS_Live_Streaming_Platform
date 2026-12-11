package com.yhs.livestreaming.streaming.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.broadcast.app.api.BroadcastQueryApi;
import com.yhs.livestreaming.broadcast.app.api.BroadcastState;
import com.yhs.livestreaming.broadcast.app.api.BroadcastStatusView;
import com.yhs.livestreaming.broadcast.app.api.PublishAllowance;
import com.yhs.livestreaming.streaming.domain.StreamSession;
import com.yhs.livestreaming.streaming.domain.StreamSessionStatus;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionOperations;

/**
 * MediaMTX 외부 HTTP 인증 판정(ST-D019 (4)·ST-D020·ST-D021). ST-T003(자격증명 검증), ST-T004(경로·송출 허용), ST-T006(거부 시 상태
 * 유지), ST-T012(action 판정), ST-T015(read 상태별). 1회 사용의 실제 동시성은 PostgreSQL 통합 테스트(ST-T037)가 본다.
 */
class PublishAuthorizationServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T12:00:00Z");
    private static final long BROADCAST = 10L;
    private static final long OWNER = 20L;
    private static final String PATH_ID = "0123456789abcdef0123456789abcdef";
    private static final String PATH = "live/" + PATH_ID;
    private static final UUID SESSION = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final String CONNECTION = "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b";
    private static final String API_SECRET = "api-secret-0123456789abcdefghijklm";
    private static final PublishProperties PROPERTIES = new PublishProperties("auth-secret-0123456789abcdefghijk",
            API_SECRET, null, null, null);

    private final FakeSessions sessions = new FakeSessions();
    private final FakeBroadcasts broadcasts = new FakeBroadcasts();
    private PublishCredentials.Issued credential;

    @BeforeEach
    void setUp() {
        credential = PublishCredentials.issue();
        sessions.put(StreamSession.prepare(SESSION, BROADCAST, OWNER, credential.hash(), NOW.plusSeconds(300)));
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.READY, null, PATH_ID);
        broadcasts.allowance = PublishAllowance.ALLOWED;
    }

    private PublishAuthorizationService service(Instant now) {
        return new PublishAuthorizationService(sessions, broadcasts, PROPERTIES, Clock.fixed(now, ZoneOffset.UTC),
                TransactionOperations.withoutTransaction());
    }

    private MediaMtxAuthResult publish(String token, String path, String id) {
        return service(NOW).authorize(new MediaMtxAuthRequest("192.168.0.20", "", "", token, "publish", path, id));
    }

    private StreamSession session() {
        return sessions.findById(SESSION).orElseThrow();
    }

    // ---- publish: 1회 사용 전이 (ST-D020 (3)) ----

    @Test
    void offerWithSessionIdMovesPreparingToConnectingAndRecordsConnection() {
        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.ALLOWED);

        assertThat(session().getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
        assertThat(session().getConnectionId()).isEqualTo(CONNECTION);
        assertThat(sessions.flushes).isEqualTo(1);
    }

    @Test
    void connectionIdIsStoredInCanonicalLowercase() {
        assertThat(publish(credential.value(), PATH, CONNECTION.toUpperCase())).isEqualTo(MediaMtxAuthResult.ALLOWED);

        assertThat(session().getConnectionId()).isEqualTo(CONNECTION);
    }

    @Test
    void sameCredentialIsRejectedAfterFirstUse() {
        publish(credential.value(), PATH, CONNECTION);

        assertThat(publish(credential.value(), PATH, "00000000-0000-4000-8000-0000000000aa"))
                .isEqualTo(MediaMtxAuthResult.DENIED_CREDENTIAL);
        assertThat(session().getConnectionId()).isEqualTo(CONNECTION);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void requestWithoutSessionIdIsCheckedButChangesNothing(String id) { // 페이지·OPTIONS
        assertThat(publish(credential.value(), PATH, id)).isEqualTo(MediaMtxAuthResult.ALLOWED);

        assertThat(session().getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(sessions.flushes).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {"not-a-uuid", "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4", "1-1-1-1-1",
            "6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b0", "{6b1f2a3c-4d5e-4f60-8a7b-9c0d1e2f3a4b}"})
    void nonCanonicalConnectionIdIsRejectedWithoutChange(String id) {
        assertThat(publish(credential.value(), PATH, id)).isEqualTo(MediaMtxAuthResult.DENIED_CONNECTION_ID);
        assertUnchanged();
    }

    // ---- publish: 거부는 상태를 바꾸지 않는다 (ST-D020 (4)·(5), ST-T006) ----

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"wrong", "user:pass", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    void missingMalformedOrUnknownCredentialIsRejected(String token) {
        assertThat(publish(token, PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_CREDENTIAL);
        assertUnchanged();
    }

    @Test
    void credentialInUserPasswordFieldsIsNotAccepted() { // Bearer에 콜론이 있으면 user·pass로 갈린다(module.md 1.4)
        MediaMtxAuthResult result = service(NOW).authorize(new MediaMtxAuthRequest("192.168.0.20", "x",
                credential.value(), null, "publish", PATH, CONNECTION));

        assertThat(result).isEqualTo(MediaMtxAuthResult.DENIED_CREDENTIAL);
        assertUnchanged();
    }

    @Test
    void expiredCredentialIsRejectedAndSessionStaysPreparing() { // now == expiresAt이면 만료(ST-D013)
        MediaMtxAuthResult result = service(NOW.plusSeconds(300)).authorize(
                new MediaMtxAuthRequest("192.168.0.20", "", "", credential.value(), "publish", PATH, CONNECTION));

        assertThat(result).isEqualTo(MediaMtxAuthResult.DENIED_EXPIRED);
        assertUnchanged();
    }

    @ParameterizedTest
    @ValueSource(strings = {"live/fedcba9876543210fedcba9876543210", "live/0123456789ABCDEF0123456789ABCDEF",
            "live/0123456789abcdef0123456789abcdef/x", "other/0123456789abcdef0123456789abcdef", "", "live/"})
    void otherBroadcastPathIsRejected(String path) {
        assertThat(publish(credential.value(), path, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_PATH);
        assertUnchanged();
    }

    @ParameterizedTest
    @EnumSource(value = PublishAllowance.class, names = "ALLOWED", mode = EnumSource.Mode.EXCLUDE)
    void publishNotAllowedIsRejected(PublishAllowance allowance) {
        broadcasts.allowance = allowance;

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_BROADCAST);
        assertUnchanged();
    }

    @Test
    void offerForInterruptedBroadcastIsAllowed() { // 재연결(ST-D034 (1)). 마감은 송출 허용이 판정한다
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.INTERRUPTED, NOW.plusSeconds(60),
                PATH_ID);

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.ALLOWED);
        assertThat(session().getStatus()).isEqualTo(StreamSessionStatus.CONNECTING);
    }

    @Test
    void offerAfterReconnectDeadlineIsRejected() {
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.INTERRUPTED, NOW, PATH_ID);
        broadcasts.allowance = PublishAllowance.RECONNECT_DEADLINE_PASSED;

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_BROADCAST);
        assertUnchanged();
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"LIVE", "ENDED"})
    void allowedButLiveOrEndedIsRejected(BroadcastState state) { // 두 조회 사이에 상태가 바뀐 경우
        broadcasts.status = new BroadcastStatusView(BROADCAST, OWNER, state, null, PATH_ID);

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_BROADCAST);
        assertUnchanged();
    }

    @Test
    void missingBroadcastIsRejected() {
        broadcasts.status = null;

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_BROADCAST);
        assertUnchanged();
    }

    @ParameterizedTest
    @EnumSource(value = StreamSessionStatus.class, names = "PREPARING", mode = EnumSource.Mode.EXCLUDE)
    void sessionNotPreparingIsRejected(StreamSessionStatus status) {
        StreamSession other = StreamSession.prepare(SESSION, BROADCAST, OWNER, credential.hash(), NOW.plusSeconds(300));
        switch (status) {
            case CONNECTING -> other.markConnecting(CONNECTION);
            case ACTIVE -> {
                other.markConnecting(CONNECTION);
                other.markActive(NOW);
            }
            case STOPPING -> {
                other.markConnecting(CONNECTION);
                other.markActive(NOW);
                other.requestStop();
            }
            case CLOSED -> other.close(NOW);
            case FAILED -> other.fail(NOW);
            default -> throw new IllegalStateException();
        }
        sessions.put(other);

        assertThat(publish(credential.value(), PATH, "00000000-0000-4000-8000-0000000000aa"))
                .isEqualTo(MediaMtxAuthResult.DENIED_CREDENTIAL);
        assertThat(session().getStatus()).isEqualTo(status);
        assertThat(sessions.flushes).isZero();
    }

    // ---- publish: 소비 트랜잭션 재검증 (④ 보완: 상태·만료 재검증, 커밋 뒤 허용) ----

    @Test
    void consumptionRechecksStateInsideTransaction() {
        sessions.onReread = session -> session.fail(NOW); // 첫 조회 뒤, 소비 트랜잭션 전에 다른 쪽이 대체

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_CREDENTIAL);
        assertThat(session().getStatus()).isEqualTo(StreamSessionStatus.FAILED);
        assertThat(sessions.flushes).isZero();
    }

    @Test
    void consumptionRechecksExpiryInsideTransaction() {
        Instant edge = NOW.plusSeconds(300);
        MutableClock clock = new MutableClock(edge.minusNanos(1_000));
        sessions.onReread = session -> clock.now = edge; // 첫 검증과 소비 사이에 만료 시각 도달
        PublishAuthorizationService service = new PublishAuthorizationService(sessions, broadcasts, PROPERTIES, clock,
                TransactionOperations.withoutTransaction());

        MediaMtxAuthResult result = service.authorize(
                new MediaMtxAuthRequest("192.168.0.20", "", "", credential.value(), "publish", PATH, CONNECTION));

        assertThat(result).isEqualTo(MediaMtxAuthResult.DENIED_EXPIRED);
        assertUnchanged();
    }

    @Test
    void optimisticConflictIsRejected() {
        sessions.conflictOnFlush = true;

        assertThat(publish(credential.value(), PATH, CONNECTION)).isEqualTo(MediaMtxAuthResult.DENIED_CONFLICT);
    }

    // ---- read (ST-D021, ST-T015) ----

    private MediaMtxAuthResult read(String path) {
        return service(NOW).authorize(new MediaMtxAuthRequest("192.168.0.30", "", "", null, "read", path, CONNECTION));
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"LIVE", "INTERRUPTED"})
    void readIsAllowedWhileLiveOrInterrupted(BroadcastState state) {
        broadcasts.byPath = new BroadcastStatusView(BROADCAST, OWNER, state, null, PATH_ID);

        assertThat(read(PATH)).isEqualTo(MediaMtxAuthResult.ALLOWED);
        assertThat(broadcasts.pathQueries).containsExactly(PATH_ID);
        assertUnchanged();
    }

    @ParameterizedTest
    @EnumSource(value = BroadcastState.class, names = {"READY", "ENDED"})
    void readIsRejectedWhenReadyOrEnded(BroadcastState state) {
        broadcasts.byPath = new BroadcastStatusView(BROADCAST, OWNER, state, null, PATH_ID);

        assertThat(read(PATH)).isEqualTo(MediaMtxAuthResult.DENIED_READ);
    }

    @Test
    void readIsRejectedForMissingOrDeletedBroadcast() {
        broadcasts.byPath = null;

        assertThat(read(PATH)).isEqualTo(MediaMtxAuthResult.DENIED_READ);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"live/0123456789ABCDEF0123456789ABCDEF", "live/smoke", "x/0123456789abcdef0123456789abcdef"})
    void readWithMalformedPathIsRejectedWithoutQuery(String path) {
        broadcasts.byPath = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.LIVE, null, PATH_ID);

        assertThat(read(path)).isEqualTo(MediaMtxAuthResult.DENIED_READ);
        assertThat(broadcasts.pathQueries).isEmpty();
    }

    @Test
    void publishCredentialDoesNotGrantReadOfNonLiveBroadcast() { // Publish·Read 권한 분리
        broadcasts.byPath = new BroadcastStatusView(BROADCAST, OWNER, BroadcastState.READY, null, PATH_ID);

        MediaMtxAuthResult result = service(NOW).authorize(
                new MediaMtxAuthRequest("192.168.0.30", "", "", credential.value(), "read", PATH, CONNECTION));

        assertThat(result).isEqualTo(MediaMtxAuthResult.DENIED_READ);
        assertUnchanged();
    }

    // ---- api (ST-D019 (4)) ----

    private MediaMtxAuthResult api(String ip, String user, String password) {
        return service(NOW).authorize(new MediaMtxAuthRequest(ip, user, password, null, "api", "", null));
    }

    @Test
    void apiIsAllowedWithControlSecretFromAllowedNetwork() {
        assertThat(api("127.0.0.1", PublishProperties.CONTROL_API_USER, API_SECRET)).isEqualTo(MediaMtxAuthResult.ALLOWED);
        assertThat(api("10.251.0.1", PublishProperties.CONTROL_API_USER, API_SECRET)).isEqualTo(MediaMtxAuthResult.ALLOWED);
        assertThat(broadcasts.pathQueries).isEmpty();
        assertThat(sessions.lookups).isZero(); // DB를 다시 부르지 않는다
    }

    @Test
    void apiIsRejectedWithWrongSecretUserOrNetwork() {
        assertThat(api("127.0.0.1", PublishProperties.CONTROL_API_USER, API_SECRET + "x"))
                .isEqualTo(MediaMtxAuthResult.DENIED_API);
        assertThat(api("127.0.0.1", PublishProperties.CONTROL_API_USER, "")).isEqualTo(MediaMtxAuthResult.DENIED_API);
        assertThat(api("127.0.0.1", PublishProperties.CONTROL_API_USER, null)).isEqualTo(MediaMtxAuthResult.DENIED_API);
        assertThat(api("127.0.0.1", "admin", API_SECRET)).isEqualTo(MediaMtxAuthResult.DENIED_API);
        assertThat(api("127.0.0.1", null, API_SECRET)).isEqualTo(MediaMtxAuthResult.DENIED_API);
        assertThat(api("192.168.0.20", PublishProperties.CONTROL_API_USER, API_SECRET))
                .isEqualTo(MediaMtxAuthResult.DENIED_API);
        assertThat(api(null, PublishProperties.CONTROL_API_USER, API_SECRET)).isEqualTo(MediaMtxAuthResult.DENIED_API);
    }

    @Test
    void authRequestSecretDoesNotGrantApi() { // 방향별 비밀 분리
        assertThat(api("127.0.0.1", PublishProperties.CONTROL_API_USER, PROPERTIES.authSecret()))
                .isEqualTo(MediaMtxAuthResult.DENIED_API);
    }

    // ---- 그 밖의 action (ST-D019 (4)) ----

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"playback", "metrics", "pprof", "PUBLISH", "Read"})
    void unsupportedActionIsRejected(String action) {
        MediaMtxAuthResult result = service(NOW).authorize(new MediaMtxAuthRequest("127.0.0.1",
                PublishProperties.CONTROL_API_USER, API_SECRET, credential.value(), action, PATH, CONNECTION));

        assertThat(result).isEqualTo(MediaMtxAuthResult.DENIED_ACTION);
        assertUnchanged();
    }

    @Test
    void requestToStringHidesPasswordAndToken() {
        String text = new MediaMtxAuthRequest("127.0.0.1", "u", "pw-secret-value", "token-secret-value", "publish", PATH,
                CONNECTION).toString();

        assertThat(text).doesNotContain("pw-secret-value").doesNotContain("token-secret-value");
    }

    private void assertUnchanged() {
        assertThat(session().getStatus()).isEqualTo(StreamSessionStatus.PREPARING);
        assertThat(session().getConnectionId()).isNull();
        assertThat(sessions.flushes).isZero();
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }

    /** 메모리 저장소 대역. 해시 조회(1차)와 ID 재조회(소비 트랜잭션)를 구분해 그 사이 변화를 흉내 낸다. */
    private static final class FakeSessions implements StreamSessionRepository {
        final Map<UUID, StreamSession> byId = new HashMap<>();
        int flushes;
        int lookups;
        boolean conflictOnFlush;
        java.util.function.Consumer<StreamSession> onReread;

        void put(StreamSession session) {
            byId.put(session.getId(), session);
        }

        @Override
        public StreamSession save(StreamSession session) {
            throw new UnsupportedOperationException();
        }

        @Override
        public StreamSession saveAndFlush(StreamSession session) {
            if (conflictOnFlush) {
                throw new StreamSessionConflictException(new RuntimeException("stale"));
            }
            flushes++;
            byId.put(session.getId(), session);
            return session;
        }

        @Override
        public Optional<StreamSession> findById(UUID id) {
            lookups++;
            StreamSession found = byId.get(id);
            if (found != null && onReread != null) {
                java.util.function.Consumer<StreamSession> hook = onReread;
                onReread = null;
                hook.accept(found);
            }
            return Optional.ofNullable(found);
        }

        @Override
        public Optional<StreamSession> findValidByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findByConnectionId(String connectionId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findByBroadcastId(long broadcastId) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findConnectedAfter(UUID after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public java.util.List<StreamSession> findExpiredPreparingAfter(java.time.Instant now, UUID after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public Optional<StreamSession> findByCredentialHash(String credentialHash) {
            lookups++;
            return byId.values().stream().filter(s -> s.getCredentialHash().equals(credentialHash)).findFirst();
        }
    }

    private static final class FakeBroadcasts implements BroadcastQueryApi {
        BroadcastStatusView status;
        BroadcastStatusView byPath;
        PublishAllowance allowance;
        final java.util.List<String> pathQueries = new java.util.ArrayList<>();

        @Override
        public Optional<BroadcastStatusView> findStatus(long broadcastId) {
            return broadcastId == BROADCAST ? Optional.ofNullable(status) : Optional.empty();
        }

        @Override
        public Optional<BroadcastStatusView> findStatusByStreamPathId(String streamPathId) {
            pathQueries.add(streamPathId);
            return Optional.ofNullable(byPath).filter(view -> view.streamPathId().equals(streamPathId));
        }

        @Override
        public java.util.List<com.yhs.livestreaming.broadcast.app.api.LiveBroadcast> findLiveBroadcasts(long after, int limit) {
            throw new UnsupportedOperationException();
        }

        @Override
        public PublishAllowance checkPublishAllowance(long broadcastId, long memberId) {
            return broadcastId == BROADCAST && memberId == OWNER ? allowance : PublishAllowance.NOT_FOUND;
        }
    }
}
