package com.yhs.livestreaming.broadcast.in;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;

/** RF-02 F04: 409 응답은 공통 팩토리로 바꾼 뒤에도 기존 조립(BC-D030)과 필드·값이 같다(G-D003). */
class BroadcastProblemShapeTest {

    @Test
    void changeConflictKeepsTheExistingProblemShape() {
        ResponseEntity<ProblemDetail> response = new ApiV1BroadcastController(null)
                .handleChangeConflict(new OptimisticLockingFailureException("version"));

        ProblemDetail expected = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT,
                "방송이 변경되었습니다. 최신 상태를 확인한 뒤 다시 요청해 주세요.");
        expected.setProperty("code", "BROADCAST_CHANGE_CONFLICT");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(response.getBody()).isEqualTo(expected);
        assertThat(response.getBody().getProperties()).containsOnlyKeys("code");
    }
}
