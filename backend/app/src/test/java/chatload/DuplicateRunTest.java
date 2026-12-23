package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** 전파 메시지에는 clientMessageId가 없다. 본문의 표식으로 어느 요청의 메시지인지 찾아야 한다. */
class DuplicateRunTest {

    private final DuplicateRun run = new DuplicateRun();
    private final StompConnection connection = new StompConnection(3, run);

    @Test
    void countsADeliveredMessageByTheMarkerInItsContent() {
        run.sent("id-0");
        run.sent("id-1");
        for (int i = 0; i < 2; i++) {
            run.message(connection, "MESSAGE\n\n{\"type\":\"CHAT_MESSAGE\",\"data\":{\"messageId\":9,\"content\":\"[d-1] x\"}}\0", 0);
        }
        run.message(connection, "MESSAGE\n\n{\"type\":\"CHAT_MESSAGE\",\"data\":{\"messageId\":8,\"content\":\"[w] x\"}}\0", 0);

        assertThat(run.deliveries("id-0")).hasSize(200).containsOnly(0);
        assertThat(run.deliveries("id-1").get(3)).isEqualTo(2);
        assertThat(run.deliveries("id-1").stream().mapToInt(Integer::intValue).sum()).isEqualTo(2);
    }
}
