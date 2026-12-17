package chatload;

import static org.assertj.core.api.Assertions.assertThat;

import chatload.OverloadJudge.Client;
import chatload.OverloadJudge.Messages;
import chatload.OverloadJudge.Recovery;
import chatload.OverloadJudge.Result;
import chatload.OverloadJudge.Server;
import chatload.OverloadJudge.Verdict;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** CH-D065 판정. 연결 3개(0·1번이 번갈아 보낸다), 새 메시지 4건. */
class OverloadJudgeTest {

    private static final int CONNECTIONS = 3;
    private static final int MESSAGES = 4;

    private final int[] senders = {0, 1, 0, 1};
    private final boolean[] sent = {true, true, true, true};
    private final boolean[] rejected = new boolean[MESSAGES];
    private final int[] rows = {1, 1, 1, 1};
    private final boolean[] recovered = {true, true, true, true};
    private final DeliveryLedger ledger = new DeliveryLedger(CONNECTIONS, MESSAGES);
    private final boolean[] disconnected = new boolean[CONNECTIONS];
    private final Set<Integer> limitClosed = new HashSet<>();
    private long overloadRejections;
    private long lockTimeouts;
    private long queueMax = 100;
    private boolean drained = true;
    private boolean outOfMemory;
    private long busy;
    private long otherErrors;
    private long unidentified;
    private long mismatches;
    private long warmupProblems;
    private boolean withinSendLimit = true;
    private long notStarted;
    private Recovery recovery = new Recovery(0, 0, 0, 0);

    private void deliverAllExcept(int connection, int... messages) {
        for (int c = 0; c < CONNECTIONS; c++) {
            for (int m = 0; m < MESSAGES; m++) {
                int message = m;
                if (rows[m] > 0 && (c != connection || Arrays.stream(messages).noneMatch(each -> each == message))) {
                    ledger.received(c, m);
                }
            }
        }
    }

    private void reject(int message) {
        rejected[message] = true;
        rows[message] = 0;
        busy++;
        overloadRejections++;
    }

    private Verdict judge() {
        return OverloadJudge.judge(new Messages(senders, sent, rejected, rows, recovered), ledger,
                new Server(limitClosed, overloadRejections, lockTimeouts, queueMax, 100, drained, outOfMemory),
                new Client(disconnected, busy, otherErrors, unidentified, mismatches, warmupProblems, withinSendLimit,
                        notStarted),
                recovery);
    }

    private void assertFailed() {
        Verdict verdict = judge();
        assertThat(verdict.result()).as(verdict.toString()).isEqualTo(Result.FAILED);
        assertThat(verdict.reasons()).hasSize(1);
    }

    private void assertInvalid() {
        Verdict verdict = judge();
        assertThat(verdict.result()).as(verdict.toString()).isEqualTo(Result.INVALID);
        assertThat(verdict.reasons()).hasSize(1);
    }

    // ---- 허용 ----

    @Test
    void everythingStoredAndDeliveredPasses() {
        deliverAllExcept(-1);

        Verdict verdict = judge();

        assertThat(verdict.result()).isEqualTo(Result.PASS);
        assertThat(verdict.reasons()).isEmpty();
        assertThat(verdict.newSends()).isEqualTo(4);
        assertThat(verdict.newStored()).isEqualTo(4);
        assertThat(verdict.expectedDeliveries()).isEqualTo(12);
    }

    @Test
    void policyRejectionWithoutStorageIsAllowed() {
        reject(1);
        deliverAllExcept(-1);

        Verdict verdict = judge();

        assertThat(verdict.result()).isEqualTo(Result.PASS);
        assertThat(verdict.newRejected()).isEqualTo(1);
        assertThat(verdict.newStored()).isEqualTo(3);
        assertThat(verdict.expectedDeliveries()).isEqualTo(9);
    }

    @Test
    void rejectedRetryOfStoredMessageIsNotAFailure() { // 기존 행이 있고 첫 전송은 거부되지 않았다
        busy = 1;
        overloadRejections = 1;
        deliverAllExcept(-1);

        assertThat(judge().result()).isEqualTo(Result.PASS);
    }

    @Test
    void connectionClosedByTheServerLimitMayMissMessagesItCanRecover() {
        disconnected[2] = true;
        limitClosed.add(2);
        deliverAllExcept(2, 2, 3);

        Verdict verdict = judge();

        assertThat(verdict.result()).isEqualTo(Result.PASS);
        assertThat(verdict.limitDisconnects()).isEqualTo(1);
        assertThat(verdict.missingOnClosed()).isEqualTo(2);
        assertThat(verdict.missingOnKept()).isZero();
    }

    @Test
    void sendWithUnknownOutcomeIsAllowedOnlyWhenItsSenderWasClosedByTheLimit() {
        rows[3] = 0; // 보냈지만 저장도 오류도 확인되지 않았다
        deliverAllExcept(-1);
        assertFailed();

        disconnected[1] = true;
        limitClosed.add(1);

        assertThat(judge().result()).isEqualTo(Result.PASS);
        assertThat(judge().unknownWithSender()).isEqualTo(1);
    }

    @Test
    void messagesThatWereNeverSentAreNotCounted() {
        sent[3] = false;
        rows[3] = 0;
        deliverAllExcept(-1);

        assertThat(judge().result()).isEqualTo(Result.PASS);
        assertThat(judge().newSends()).isEqualTo(3);
    }

    @Test
    void rowOfASendStartedAfterTheEvidenceWasFixedIsNotCounted() {
        sent[3] = false;
        recovered[3] = false;
        ledger.received(0, 3); // 일부 연결만 받았다
        rows[3] = 0;
        deliverAllExcept(-1);
        rows[3] = 1;

        assertThat(judge().result()).isEqualTo(Result.PASS);
        assertThat(judge().newStored()).isEqualTo(3);
    }

    // ---- 실패 ----

    @Test
    void disconnectWithoutServerEvidenceFails() {
        disconnected[2] = true;
        deliverAllExcept(-1);

        assertFailed();
        assertThat(judge().otherDisconnects()).isEqualTo(1);
    }

    @Test
    void rejectedSendThatWasStoredFails() {
        reject(1);
        rows[1] = 1;
        deliverAllExcept(-1);
        assertFailed();
    }

    @Test
    void missingDeliveryOnAKeptConnectionFailsEvenWhenRecoverable() {
        deliverAllExcept(2, 1);
        assertFailed();
    }

    @Test
    void duplicateDeliveryFailsEvenOnAClosedConnection() {
        disconnected[2] = true;
        limitClosed.add(2);
        deliverAllExcept(-1);
        ledger.received(2, 0);
        assertFailed();
    }

    @Test
    void missedMessageThatAfterQueryDoesNotReturnFails() {
        disconnected[2] = true;
        limitClosed.add(2);
        recovered[3] = false;
        deliverAllExcept(2, 3);
        assertFailed();
    }

    @Test
    void storedTwiceFails() {
        rows[0] = 2;
        deliverAllExcept(-1);
        assertFailed();
    }

    @Test
    void deliveredWithoutARowFails() {
        reject(1);
        deliverAllExcept(-1);
        ledger.received(0, 1);
        assertFailed();
    }

    @Test
    void busyWithoutAServerOverloadDecisionFails() { // 같은 코드를 방송 잠금 대기 초과도 쓴다(CH-D021)
        reject(1);
        overloadRejections = 0;
        deliverAllExcept(-1);
        assertFailed();
    }

    @Test
    void eachOtherProblemFailsOnItsOwn() {
        deliverAllExcept(-1);
        lockTimeouts = 1;
        assertFailed();
        lockTimeouts = 0;
        otherErrors = 1;
        assertFailed();
        otherErrors = 0;
        mismatches = 1;
        assertFailed();
        mismatches = 0;
        queueMax = 101;
        assertFailed();
        queueMax = 100;
        drained = false;
        assertFailed();
        drained = true;
        outOfMemory = true;
        assertFailed();
        outOfMemory = false;
        for (Recovery broken : new Recovery[] {new Recovery(1, 0, 0, 0), new Recovery(0, 1, 0, 0),
                new Recovery(0, 0, 1, 0), new Recovery(0, 0, 0, 1)}) {
            recovery = broken;
            assertFailed();
        }
    }

    // ---- 판정 불가 ----

    @Test
    void runIsInvalidWhenTheToolOrWarmupBrokeTheConditions() {
        deliverAllExcept(-1);
        warmupProblems = 1;
        assertInvalid();
        warmupProblems = 0;
        withinSendLimit = false;
        assertInvalid();
        withinSendLimit = true;
        unidentified = 1;
        assertInvalid();
    }

    @Test
    void confirmedFailureWinsOverInvalid() {
        deliverAllExcept(-1);
        unidentified = 1;
        otherErrors = 1;
        assertThat(judge().result()).isEqualTo(Result.FAILED);
        assertThat(judge().reasons()).hasSize(2);
    }

    @Test
    void storedMessageMissingFromAfterQueryFailsEvenWhenNobodyWasDisconnected() {
        deliverAllExcept(-1);
        recovered[2] = false;

        assertFailed();
        assertThat(judge().notInAfterQuery()).isEqualTo(1);
    }

    @Test
    void serverRejectionWithoutNoticeIsInvalidWhenASenderWasClosed() {
        deliverAllExcept(-1);
        overloadRejections = 1; // 재전송을 거부했는데 개인 오류가 오지 않았다
        assertFailed();

        disconnected[0] = true; // 끊긴 발신자는 거부 통지를 받을 수 없다
        limitClosed.add(0);
        assertInvalid(); // 빠진 통지가 끊긴 발신자의 것인지 유지된 발신자의 것인지 알 수 없다

        otherErrors = 1;
        assertThat(judge().result()).isEqualTo(Result.FAILED);
    }

    @Test
    void closedSenderAloneDoesNotMakeTheRunInvalid() {
        deliverAllExcept(-1);
        overloadRejections = 1;
        busy = 1;
        disconnected[0] = true;
        limitClosed.add(0);

        assertThat(judge().result()).isEqualTo(Result.PASS);
    }

    @Test
    void sendsThatDidNotStartOnAKeptConnectionMakeTheRunInvalid() { // 정한 부하를 주지 못했다
        deliverAllExcept(-1);
        notStarted = 1;
        assertInvalid();

        overloadRejections = 1; // 근거를 읽는 사이에 시작한 SEND가 거부됐을 수 있다
        assertThat(judge().result()).isEqualTo(Result.INVALID);
    }

    @Test
    void runWithoutServerSamplesIsInvalid() { // 최종 상한을 지켰는지 알 수 없다
        deliverAllExcept(-1);
        queueMax = -1;

        assertInvalid();
    }
}
