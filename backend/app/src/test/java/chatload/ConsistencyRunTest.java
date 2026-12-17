package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.ConsistencyRun.Tally;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** 확인 메시지의 수신 대조(CH-D058 (5)·(6)). 묶음 하나는 확인 메시지 10건이다. */
class ConsistencyRunTest {

    private final ConsistencyRun run = new ConsistencyRun(0);

    private void receive(String session, int probe) {
        run.message(null, "MESSAGE\ndestination:/topic/chat/1\nsubscription:c1\nmessage-id:" + session
                + "-77\n\n{\"type\":\"CHAT_MESSAGE\",\"data\":{\"messageId\":5,\"content\":\"[probe-" + probe + "]\"}}\0", 0);
    }

    @Test
    void oneMissingAndOneDuplicateProbeOfASubscriptionDoNotCancelOut() { // 받은 수는 10건으로 같다
        int first = run.expectProbes();
        for (int i = 0; i < 9; i++) {
            receive("s1", first + i);
        }
        receive("s1", first);

        assertThat(run.tally(Set.of("s1/c1"))).isEqualTo(new Tally(10, 1, 1, 0, 0));
    }

    @Test
    void probesOfAnEarlierCheckDoNotCountInTheCurrentOne() {
        int earlier = run.expectProbes();
        run.tally(Set.of("s1/c1"));
        receive("s1", earlier); // 수집이 끝난 뒤, 다음 확인 전에 왔다
        int first = run.expectProbes();
        receive("s1", earlier + 1);
        receive("s2", earlier + 1);
        for (int i = 0; i < 10; i++) {
            receive("s1", first + i);
        }

        assertThat(run.tally(Set.of("s1/c1"))).isEqualTo(new Tally(10, 0, 0, 0, 0));
        assertThat(run.lateProbes()).isEqualTo(3);
    }

    @Test
    void aProbeReachingAnUnregisteredSubscriptionIsCounted() {
        int first = run.expectProbes();
        receive("s2", first);
        receive("s2", first + 1);

        assertThat(run.tally(Set.of())).isEqualTo(new Tally(0, 0, 0, 1, 2));
    }

    @Test
    void personalErrorIsAFailureEvenBeforeAnyProbeWasSent() {
        run.message(null, "MESSAGE\ndestination:/user/queue/errors\nsubscription:e\nmessage-id:s1-3\n\n"
                + "{\"clientMessageId\":\"x\",\"code\":\"CHAT_SEND_RATE_LIMITED\"}\0", 0);

        assertThat(run.failures()).isEqualTo(1);
    }
}
