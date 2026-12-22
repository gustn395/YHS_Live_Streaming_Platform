package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

/** RF-04 ④ 설계 DQ3 보완(R2 Q1): 계획 수집 구간의 허용 범위·해제 보장·보고서 문장 정리. */
class PlanCaptureTest {

    @Test
    void 계획_수집은_허용_묶음과_백그라운드_작업을_끈_기준_시나리오에서만_된다() {
        PlanCapture.requireAllowed("list", "baseline");
        PlanCapture.requireAllowed("cleanup", "baseline");
        PlanCapture.requireAllowed("f52", "baseline");
        PlanCapture.requireAllowed("trgm", "baseline");

        assertThatThrownBy(() -> PlanCapture.requireAllowed("refresh", "baseline"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PlanCapture.requireAllowed("concurrency", "baseline"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PlanCapture.requireAllowed("list", "scheduler-1"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 수집_중에는_공개_방송_조회만_보낼_수_있다() {
        PlanCapture.requireRequestAllowed(false, "POST", "/api/v1/auth/login");
        PlanCapture.requireRequestAllowed(true, "GET", "/api/v1/broadcasts?page=0&size=20");

        assertThatThrownBy(() -> PlanCapture.requireRequestAllowed(true, "POST", "/api/v1/auth/refresh"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PlanCapture.requireRequestAllowed(true, "GET", "/api/v1/auth/csrf"))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> PlanCapture.requireRequestAllowed(true, "GET", "/api/v1/members/me"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void 본문이_실패해도_계획_로깅을_끄고_수집_표시를_내린다() {
        List<Boolean> toggles = new ArrayList<>();
        AtomicBoolean active = new AtomicBoolean();

        assertThatThrownBy(() -> PlanCapture.run(toggles::add, active, () -> {
            assertThat(active).isTrue();
            throw new IllegalStateException("측정 실패");
        })).hasMessage("측정 실패");

        assertThat(toggles).containsExactly(true, false);
        assertThat(active).isFalse();
    }

    @Test
    void 끄기가_실패하면_본문_예외에_덧붙이고_표시는_내린다() {
        AtomicBoolean active = new AtomicBoolean();

        assertThatThrownBy(() -> PlanCapture.run(enabled -> {
            if (!enabled) {
                throw new IllegalStateException("끄기 실패");
            }
        }, active, () -> {
            throw new IllegalStateException("측정 실패");
        })).hasMessage("측정 실패").satisfies(error -> assertThat(error.getSuppressed()).hasSize(1));

        assertThat(active).isFalse();
    }

    @Test
    void 정상_종료면_본문_결과를_돌려준다() throws Exception {
        List<Boolean> toggles = new ArrayList<>();

        assertThat(PlanCapture.run(toggles::add, new AtomicBoolean(), () -> 7)).isEqualTo(7);
        assertThat(toggles).containsExactly(true, false);
    }

    @Test
    void 아주_긴_문자열_상수도_지운다() {
        String text = "select 1 where x = '" + "a".repeat(50_000) + "'";

        assertThat(PlanCapture.redact(text)).isEqualTo("select ? where x = ?");
    }

    @Test
    void 보고서용_문장에서_문자열과_숫자_상수를_지우고_바인딩_자리와_식별자는_둔다() {
        String text = "select b1_0.id,b1_0.title from broadcasts b1_0 where b1_0.status in ('LIVE','INTERRUPTED') "
                + "and b1_0.title ilike $1 escape '\\' and b1_0.owner_id=42 and b1_0.note='it''s secret' "
                + "offset $2 rows fetch first 20 rows only";

        String redacted = PlanCapture.redact(text);

        assertThat(redacted).isEqualTo("select b1_0.id,b1_0.title from broadcasts b1_0 where b1_0.status in (?,?) "
                + "and b1_0.title ilike $1 escape ? and b1_0.owner_id=? and b1_0.note=? "
                + "offset $2 rows fetch first ? rows only");
    }
}
