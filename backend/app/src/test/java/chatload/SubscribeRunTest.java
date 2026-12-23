package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;

class SubscribeRunTest {

    private final SubscribeRun run = new SubscribeRun();

    private static String frame(String marker) {
        return "MESSAGE\n\n{\"content\":\"" + marker + " 본문\"}";
    }

    /** 다시 연결한 뒤에는 이전 연결의 프레임과 이전 확인의 늦은 프레임을 세지 않는다. */
    @Test
    void countsOnlyTheCurrentProbeOnTheCurrentConnection() {
        StompConnection before = new StompConnection(0, run);
        StompConnection after = new StompConnection(0, run);
        String first = run.beginProbe(List.of(before));
        run.message(before, frame(first), 1);
        assertThat(run.probed()).containsExactly(0);

        String second = run.beginProbe(List.of(after));
        run.message(before, frame(first), 2);
        run.message(before, frame(second), 3);
        run.message(after, frame(first), 4);
        assertThat(run.probed()).as("이전 연결·이전 확인").isEmpty();
        run.message(after, frame(second), 5);
        assertThat(run.probed()).containsExactly(0);
    }

    /** 같은 연결이 이번 확인을 두 번 받으면 중복으로 드러나야 한다. */
    @Test
    void keepsDuplicatesOfTheCurrentProbe() {
        StompConnection connection = new StompConnection(0, run);
        String marker = run.beginProbe(List.of(connection));
        run.message(connection, frame(marker), 1);
        run.message(connection, frame(marker), 2);

        assertThat(run.probed()).containsExactly(0, 0);
    }
}
