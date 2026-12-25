package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * RF-04 측정 도구의 순수 규칙: 측정 소스 식별(RF-D022 (9)), 전후 교차 순서(④ DQ2), 서버 고정 시나리오(④ DQ1 — `--server-env` 허용
 * 목록을 넓히지 않는다).
 */
class PerfRf04SupportTest {

    @Test
    void 작업_트리_변경_목록에서_경로만_뽑는다() {
        List<String> paths = PerfRf04Main.changedPaths(String.join("\n",
                " M backend/app/build.gradle.kts",
                "?? backend/app/src/loadTest/java/perfload/PerfStats.java",
                "R  backend/a.sql -> backend/b.sql",
                ""));

        assertThat(paths).containsExactly("backend/app/build.gradle.kts",
                "backend/app/src/loadTest/java/perfload/PerfStats.java", "backend/b.sql");
    }

    @Test
    void 실제_git_출력의_첫_줄_상태_칸_공백을_지우지_않는다(@TempDir Path repository) throws Exception {
        String dir = repository.toString();
        PerfRf04Main.git(dir, "init", "-q");
        Files.writeString(repository.resolve("tracked.txt"), "a");
        PerfRf04Main.git(dir, "add", "tracked.txt");
        PerfRf04Main.git(dir, "-c", "user.name=rf04", "-c", "user.email=rf04@example.com", "commit", "-q", "-m", "init");
        Files.writeString(repository.resolve("tracked.txt"), "b");

        String status = PerfRf04Main.git(dir, "status", "--porcelain");

        assertThat(PerfRf04Main.changedPaths(status)).containsExactly("tracked.txt");
    }

    @Test
    void 교차_순서는_실행마다_시작_변형을_바꾼다() {
        List<String> variants = List.of("none", "c1", "c2");

        assertThat(PerfRf04Main.rotate(variants, 1)).containsExactly("none", "c1", "c2");
        assertThat(PerfRf04Main.rotate(variants, 2)).containsExactly("c2", "c1", "none");
        assertThat(PerfRf04Main.rotate(variants, 3)).containsExactly("none", "c1", "c2");
    }

    @Test
    void 교차_순서에서_각_변형이_처음에_오는_횟수가_같아진다() {
        List<String> firsts = new ArrayList<>();
        for (int run = 1; run <= 4; run++) {
            firsts.add(PerfRf04Main.rotate(List.of("before", "after"), run).get(0));
        }

        assertThat(firsts).containsExactly("before", "after", "before", "after");
    }

    @Test
    void pg_trgm_추가_측정_묶음을_인자로_받는다() {
        assertThat(PerfRf04Main.Options.parse(new String[] {"--suite=trgm", "--dist=E2"}).suite()).isEqualTo("trgm");
    }

    @Test
    void pg_trgm_검색어는_단어_경계_사례와_공백_없는_세_글자_이상_사례를_함께_둔다() {
        // R3 Q2 추가 조건: "희귀 게임"·"0 게임"은 단어 경계 영향을 받으므로 공백 없는 3글자 이상 검색어도 넣는다
        assertThat(PerfRf04Main.TRGM_SEARCHES.values()).contains("없는검색어", "희귀", "게임", "희귀 게임", "0 게임");
        assertThat(PerfRf04Main.TRGM_SEARCHES.values())
                .filteredOn(keyword -> !keyword.contains(" ") && keyword.length() >= 3 && !keyword.equals("없는검색어"))
                .hasSizeGreaterThanOrEqualTo(2);
    }

    @Test
    void 기본_시나리오는_주기_작업을_모두_끈다() {
        assertThat(PerfServerMain.scenarioOptions("baseline")).isEqualTo(PerfServerMain.SCHEDULERS_OFF);
    }

    @Test
    void 풀_시나리오는_정해진_크기만_받는다() {
        assertThat(PerfServerMain.scenarioOptions("pool-20")).contains("--spring.datasource.hikari.maximum-pool-size=20");
        assertThatThrownBy(() -> PerfServerMain.scenarioOptions("pool-7")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PerfServerMain.scenarioOptions("anything")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void 시나리오는_같은_설정_키를_두_번_넘기지_않는다() {
        for (String scenario : PerfServerMain.SCENARIOS) {
            List<String> keys = PerfServerMain.scenarioOptions(scenario).stream()
                    .map(option -> option.substring(2, option.indexOf('='))).toList();

            assertThat(keys).as(scenario).doesNotHaveDuplicates();
        }
    }

    @Test
    void 시나리오는_측정_격리_설정을_바꾸지_못한다() {
        Set<String> allowed = Set.of("broadcast.auto-end.enabled", "broadcast.reconciliation.enabled",
                "streaming.reconciliation.enabled", "donation.reconciliation.enabled", "donation.outbox.enabled",
                "chat.presence.enabled", "chat.retention.cleanup.enabled",
                "member.cleanup.enabled", "member.cleanup.interval", "spring.datasource.hikari.maximum-pool-size",
                "spring.task.scheduling.pool.size", "streaming.mediamtx.api-base-url");
        for (String scenario : PerfServerMain.SCENARIOS) {
            for (String option : PerfServerMain.scenarioOptions(scenario)) {
                assertThat(option.substring(2, option.indexOf('='))).as(scenario).isIn(allowed);
                if (option.startsWith("--streaming.mediamtx.api-base-url=")) { // RF-07 대역은 루프백만(RF-D025 (1))
                    assertThat(option).as(scenario).startsWith("--streaming.mediamtx.api-base-url=http://127.0.0.1:");
                }
            }
        }
    }
}
