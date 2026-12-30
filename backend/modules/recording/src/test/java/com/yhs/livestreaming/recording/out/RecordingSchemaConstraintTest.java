package com.yhs.livestreaming.recording.out;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * V20261227_5 스키마 제약(RC-T003·RC-T004·RC-T012의 DB 몫). 엔티티를 거치지 않고 SQL로 넣어 DB가 스스로 막는지 본다. 각 줄은 정상 행에서
 * 바꿀 열이다.
 */
@DataJpaTest(properties = "spring.jpa.hibernate.ddl-auto=validate")
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@Testcontainers
class RecordingSchemaConstraintTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:17-alpine");

    private static final String HEX = "0123456789abcdef0123456789abcdef";
    private static final String FILE = "'live/" + HEX + "/2026-12-27_09-00-00-000001_Z.mp4'";

    @Autowired
    private JdbcTemplate jdbc;

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM recording_segments");
        jdbc.update("DELETE FROM recordings");
    }

    private void recording(long id, String changes) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("id", Long.toString(id));
        row.put("broadcast_id", Long.toString(id));
        row.put("owner_id", "20");
        row.put("stream_path_id", "'" + HEX + "'");
        row.put("status", "'RECORDING'");
        row.put("admitted", "true");
        row.put("boundary_state", "'NOT_REQUESTED'");
        insert("recordings", row, changes);
    }

    private void segment(String changes) {
        Map<String, String> row = new LinkedHashMap<>();
        row.put("recording_id", "1");
        row.put("relative_path", FILE);
        row.put("start_order", "1");
        row.put("started_at", "now()");
        row.put("registered_after_stop", "false");
        insert("recording_segments", row, changes);
    }

    private void insert(String table, Map<String, String> row, String changes) {
        for (String change : changes.isEmpty() ? new String[0] : changes.split(";")) {
            String[] pair = change.split("=", 2);
            row.put(pair[0].trim(), pair[1].trim());
        }
        row.put("created_at", "now()");
        row.put("updated_at", "now()");
        jdbc.update("INSERT INTO " + table + " (" + String.join(", ", row.keySet()) + ") VALUES ("
                + String.join(", ", row.values()) + ")");
    }

    private static final String STOP = "stop_reason='DISK_LOW';stop_requested_at=now();stop_requested_duration_ms=0;"
            + "stop_requested_bytes=0;";

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            STOP + "boundary_state='DETERMINED';boundary_order=5",
            STOP + "boundary_state='UNDETERMINED'",
            STOP + "boundary_state='NONE';status='UNAVAILABLE';admitted=false",
            STOP + "boundary_state='NONE';status='UNAVAILABLE';stop_applied_at=now();stop_config_removed_at=now()",
            STOP + "boundary_state='UNDETERMINED';admitted=false",
            "ingest_finished_at=now()"})
    void acceptsConsistentRecordings(String changes) {
        assertThatCode(() -> recording(1, changes)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "status='DONE'",
            "stream_path_id='0123456789ABCDEF0123456789ABCDEF'",
            "stop_reason='DISK_LOW'",
            "stop_applied_at=now()",
            "stop_config_removed_at=now()",
            "boundary_state='UNDETERMINED'",
            "boundary_order=5",
            "status='UNAVAILABLE'",
            "admitted=false",
            "stop_reason='DISK_LOW';stop_requested_at=now();boundary_state='UNDETERMINED'",
            STOP + "boundary_state='NOT_REQUESTED'",
            STOP + "boundary_state='UNDETERMINED';stop_requested_duration_ms=-1",
            STOP + "boundary_state='UNDETERMINED';stop_requested_bytes=-1",
            STOP + "boundary_state='UNDETERMINED';stop_reason='OTHER'",
            STOP + "boundary_state='DETERMINED'",
            STOP + "boundary_state='DETERMINED';boundary_order=0",
            STOP + "boundary_state='UNDETERMINED';boundary_order=5",
            STOP + "boundary_state='UNDETERMINED';status='UNAVAILABLE'",
            STOP + "boundary_state='NONE'",
            STOP + "boundary_state='UNDETERMINED';ingest_finished_at=now()",
            STOP + "boundary_state='DETERMINED';boundary_order=5;admitted=false",
            STOP + "boundary_state='NONE';status='UNAVAILABLE';admitted=false;stop_reason='SIZE_LIMIT'"})
    void rejectsContradictoryRecordings(String changes) {
        assertThatThrownBy(() -> recording(1, changes)).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static final String SETTLED = "process_token='t';process_started_at=now();ingest_finished_at=now();";

    /** RC-BE-06이 더한 상태(RC-T070·RC-T072·RC-T073). */
    @ParameterizedTest
    @ValueSource(strings = {
            STOP + "boundary_state='UNDETERMINED';boundary_forced=true;ingest_finished_at=now();"
                    + "ingest_hold='BOUNDARY_UNKNOWN'",
            STOP + SETTLED + "boundary_state='UNDETERMINED';boundary_forced=true;ingest_hold='BOUNDARY_UNKNOWN';"
                    + "status='WITHHELD';hold_reason='BOUNDARY_UNKNOWN';stop_config_removed_at=now()",
            SETTLED + "status='WITHHELD';hold_reason='LOST';ingest_hold='LOST'",
            SETTLED + "status='FAILED';failed_stage='INTERRUPTED';failed_elapsed_ms=0;failure_count=1;"
                    + "next_retry_at=now()",
            SETTLED + "status='WITHHELD';hold_reason='LOST';published_at=now();withdrawn_at=now()"})
    void acceptsRecoveryStates(String changes) {
        assertThatCode(() -> recording(1, changes)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            STOP + "boundary_state='UNDETERMINED';ingest_finished_at=now();ingest_hold='LOST'",
            "ingest_hold='OTHER'",
            "failure_count=-1",
            "source_missing_ms=-1",
            "boundary_forced=true",
            SETTLED + "status='WITHHELD';hold_reason='LOST';published_at=now()",
            SETTLED + "status='PUBLISHED'",
            "withdrawn_at=now()"})
    void rejectsContradictoryRecoveryStates(String changes) {
        assertThatThrownBy(() -> recording(1, changes)).isInstanceOf(DataIntegrityViolationException.class);
    }

    /** 이전 버전은 새 열을 모른다. 되돌린 뒤 그 버전이 상태를 바꿔도 제약에 걸리지 않아야 한다. */
    @Test
    void thePreviousVersionCanReopenAFailureThatWasWaitingForARetry() {
        recording(1, SETTLED + "status='FAILED';failed_stage='MERGE';failed_elapsed_ms=0;failure_count=2;"
                + "next_retry_at=now()");

        assertThatCode(() -> jdbc.update("UPDATE recordings SET status = 'RECORDING', failed_stage = NULL, "
                + "failed_elapsed_ms = NULL, process_token = NULL, process_started_at = NULL, "
                + "ingest_finished_at = NULL, result_invalidated_at = now()")).doesNotThrowAnyException();
    }

    @Test
    void allowsOneRecordingPerBroadcast() {
        recording(1, "");

        assertThatThrownBy(() -> recording(2, "broadcast_id=1")).isInstanceOf(DataIntegrityViolationException.class);
    }

    private static final String CLOSED = "closed_at=now();close_evidence='HOOK';size_bytes=1;modified_at=now();";

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            CLOSED,
            CLOSED + "duration_ms=0;duration_source='HOOK'",
            CLOSED + "duration_ms=9;duration_source='ESTIMATED'",
            CLOSED + "close_evidence='INDIRECT';duration_ms=9;duration_source='ESTIMATED'",
            CLOSED + "excess_deleted_at=now()"})
    void acceptsConsistentSegments(String changes) {
        recording(1, "");

        assertThatCode(() -> segment(changes)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "recording_id=99",
            "registered_after_stop=NULL",
            "relative_path='live/" + HEX + "/../x_Z.mp4'",
            "relative_path='/etc/passwd'",
            "start_order=0",
            "closed_at=now()",
            "size_bytes=1",
            "duration_ms=5;duration_source='ESTIMATED'",
            "excess_deleted_at=now()",
            CLOSED + "size_bytes=-1",
            CLOSED + "close_evidence='OTHER'",
            CLOSED + "duration_ms=5",
            CLOSED + "duration_source='HOOK'",
            CLOSED + "duration_ms=-1;duration_source='HOOK'",
            CLOSED + "close_evidence='INDIRECT';duration_ms=5;duration_source='HOOK'"})
    void rejectsContradictorySegments(String changes) {
        recording(1, "");

        assertThatThrownBy(() -> segment(changes)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void rejectsTheSameFileOrTheSameOrderTwice() {
        recording(1, "");
        recording(2, "");
        segment("");

        assertThatThrownBy(() -> segment("recording_id=2")).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> segment("relative_path='live/" + HEX + "/2026-12-27_09-00-00-000002_Z.mp4'"))
                .isInstanceOf(DataIntegrityViolationException.class);
    }
}
