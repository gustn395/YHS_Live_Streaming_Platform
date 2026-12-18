package chatload;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 과부하 측정 한 번의 판정(CH-D065). 정책에 따른 {@code CHAT_SEND_BUSY} 거부와 버퍼·전송 시간 한도로 끊긴 연결은 허용하고 그 밖의 실패는
 * 허용하지 않는다. 거부와 종료는 서버가 남긴 근거가 있을 때만 정책에 따른 것으로 본다. 지연과 처리량은 판정하지 않는다.
 */
final class OverloadJudge {

    enum Result { PASS, FAILED, INVALID }

    /**
     * 새 메시지(재전송이 아닌 SEND)마다 모은 사실. 메시지 {@code m}은 연결 {@code senders[m]}이 보냈다.
     *
     * @param sent 실제로 보내기 시작했는지
     * @param rejected 그 첫 전송이 {@code CHAT_SEND_BUSY}를 받았는지(재전송의 거부는 넣지 않는다)
     * @param rows DB에 있는 행 수
     * @param recovered 끝난 뒤 {@code after} 조회에 나왔는지
     */
    record Messages(int[] senders, boolean[] sent, boolean[] rejected, int[] rows, boolean[] recovered) {
    }

    /** @param limitClosed 서버가 버퍼·전송 시간 한도로 끊었다고 기록한 연결 번호 */
    record Server(Set<Integer> limitClosed, long overloadRejections, long lockTimeouts, long outboundQueueMax,
                  long queueCapacity, boolean drained, boolean outOfMemory) {
    }

    /**
     * @param busy 새 전송과 재전송이 받은 {@code CHAT_SEND_BUSY} 수
     * @param notStarted 유지된 연결이 근거를 확정할 때까지 보내기 시작하지 못한 SEND 수(재전송 포함)
     */
    record Client(boolean[] disconnected, long busy, long otherErrors, long unidentifiedErrors, long identityMismatches,
                  long warmupProblems, boolean withinSendLimit, long notStarted) {
    }

    /** 부하가 끝난 뒤 다시 연결하고 정상 전송을 확인한 결과. */
    record Recovery(long reconnectFailures, long missing, long duplicates, long errors) {
    }

    record Verdict(Result result, List<String> reasons, long newSends, long newStored, long newRejected,
                   long unknownWithSender, long expectedDeliveries, long missingOnKept, long missingOnClosed,
                   long duplicates, long limitDisconnects, long otherDisconnects, long notInAfterQuery) {
    }

    private OverloadJudge() {
    }

    static Verdict judge(Messages messages, DeliveryLedger ledger, Server server, Client client, Recovery recovery) {
        long newSends = 0;
        long newStored = 0;
        long newRejected = 0;
        long rejectedButStored = 0;
        long storedTwice = 0;
        long unexplained = 0;
        long unknownWithSender = 0;
        long expected = 0;
        long missingOnKept = 0;
        long missingOnClosed = 0;
        long notInAfterQuery = 0;
        boolean senderClosed = false;
        long duplicates = 0;
        long withoutRow = 0;
        boolean[] disconnected = client.disconnected();
        for (int message = 0; message < messages.sent().length; message++) {
            if (!messages.sent()[message]) {
                continue;
            }
            newSends++;
            senderClosed |= disconnected[messages.senders()[message]];
            int rows = messages.rows()[message];
            boolean rejected = messages.rejected()[message];
            newRejected += rejected ? 1 : 0;
            if (rows > 0) {
                newStored++;
                rejectedButStored += rejected ? 1 : 0;
                storedTwice += rows > 1 ? 1 : 0;
                expected += disconnected.length;
                notInAfterQuery += messages.recovered()[message] ? 0 : 1;
            } else if (!rejected && disconnected[messages.senders()[message]]) {
                unknownWithSender++; // 연결이 끊겨 결과를 받을 수 없었다. 끊긴 이유는 아래에서 따로 본다
            } else if (!rejected) {
                unexplained++;
            }
            for (int connection = 0; connection < disconnected.length; connection++) {
                int received = ledger.state(connection, message);
                duplicates += received > 1 ? 1 : 0;
                if (rows == 0) {
                    withoutRow += received > 0 ? 1 : 0;
                } else if (received == 0 && disconnected[connection]) {
                    missingOnClosed++;
                } else if (received == 0) {
                    missingOnKept++;
                }
            }
        }
        long limitDisconnects = 0;
        long otherDisconnects = 0;
        for (int connection = 0; connection < disconnected.length; connection++) {
            if (disconnected[connection]) {
                boolean limit = server.limitClosed().contains(connection);
                limitDisconnects += limit ? 1 : 0;
                otherDisconnects += limit ? 0 : 1;
            }
        }

        List<String> failures = new ArrayList<>();
        add(failures, "거부한 SEND가 저장됨", rejectedButStored);
        add(failures, "같은 메시지가 두 번 저장됨", storedTwice);
        add(failures, "저장도 거부도 확인되지 않음", unexplained);
        add(failures, "유지된 연결의 누락", missingOnKept);
        add(failures, "중복 전달", duplicates);
        add(failures, "저장되지 않은 메시지 전달", withoutRow);
        add(failures, "저장됐지만 after 조회에 없는 메시지", notInAfterQuery);
        add(failures, "서버의 한도 초과 근거가 없는 끊김", otherDisconnects);
        add(failures, "서버의 과부하 판정 근거가 없는 BUSY", Math.max(0, client.busy() - server.overloadRejections()));
        long withoutNotice = Math.max(0, server.overloadRejections() - client.busy());
        // 끊긴 발신자는 통지를 받을 수 없고, 늦게 시작한 SEND의 거부는 통지에서 뺐다. 서버는 거부를 발신자별로 세지 않아 누구의 것인지 알 수 없다
        boolean noticeUnknowable = senderClosed || client.notStarted() > 0;
        if (!noticeUnknowable) {
            add(failures, "통지가 오지 않은 과부하 거부", withoutNotice);
        }
        add(failures, "저장 잠금 대기 초과", server.lockTimeouts());
        add(failures, "그 밖의 오류", client.otherErrors());
        add(failures, "식별자 불일치", client.identityMismatches());
        add(failures, "최종 대기열 상한 초과", Math.max(0, server.outboundQueueMax() - server.queueCapacity()));
        add(failures, "부하 뒤 대기열이 비지 않음", server.drained() ? 0 : 1);
        add(failures, "힙 고갈", server.outOfMemory() ? 1 : 0);
        add(failures, "재연결 실패", recovery.reconnectFailures());
        add(failures, "복구 뒤 누락", recovery.missing());
        add(failures, "복구 뒤 중복", recovery.duplicates());
        add(failures, "복구 뒤 오류", recovery.errors());
        List<String> reasons = new ArrayList<>(failures);
        add(reasons, "워밍업의 끊김·오류·미전달", client.warmupProblems());
        add(reasons, "도구가 전송 제한을 넘겨 보냄", client.withinSendLimit() ? 0 : 1);
        add(reasons, "유지된 연결이 시작하지 못한 SEND", client.notStarted());
        if (noticeUnknowable) {
            add(reasons, "통지를 받지 못한 까닭을 알 수 없는 과부하 거부", withoutNotice);
        }
        add(reasons, "어느 SEND인지 알 수 없는 오류", client.unidentifiedErrors());
        add(reasons, "서버 자원 표본 없음(상한 확인 불가)", server.outboundQueueMax() < 0 ? 1 : 0);
        Result result = !failures.isEmpty() ? Result.FAILED : reasons.isEmpty() ? Result.PASS : Result.INVALID;
        return new Verdict(result, List.copyOf(reasons), newSends, newStored, newRejected, unknownWithSender, expected,
                missingOnKept, missingOnClosed, duplicates, limitDisconnects, otherDisconnects, notInAfterQuery);
    }

    private static void add(List<String> reasons, String what, long count) {
        if (count > 0) {
            reasons.add(what + " " + count);
        }
    }
}
