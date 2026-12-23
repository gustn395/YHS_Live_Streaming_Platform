package chatload;

import java.net.ConnectException;
import java.nio.channels.ClosedChannelException;
import java.util.List;

/** 화면의 채팅 재연결 정책(FE-D164, {@code frontend/src/features/chat/chatReconnect.ts})과 결과 집계. */
final class ReconnectPlan {

    /** 연속 실패가 이만큼이면 멈춘다. 끊긴 것이 첫 실패라 다시 연결하는 시도는 최대 9번이다. */
    static final int MAX_FAILURES = 10;
    /** 연결이 이만큼 유지되면 실패 횟수를 되돌린다. */
    static final long STABLE_MILLIS = 30_000;
    private static final long MAX_DELAY_MILLIS = 30_000;

    /**
     * 연결 하나의 결과. 시각은 끊긴 때부터의 µs이고, 복구하지 못했으면 -1이다. {@code history}는 놓친 기록까지 받은 때다. {@code confirmed}는
     * 연결에 성공한 시도의 회원 확인 결과다. 비로그인이면 null, 연결하지 못한 회원이면 false다. 확인하지 못하면 화면은 읽기 전용이다(FE-D165 (4)).
     */
    record Client(int attempts, long receiptMicros, long historyMicros, Boolean confirmed) {

        private boolean connected() {
            return receiptMicros >= 0;
        }
    }

    /**
     * 세 복구율을 따로 둔다: 연결(RECEIPT까지), 기록, 전송할 수 있는 회원({@code canSend / members}). {@code allRecoveredMicros}는 마지막
     * 연결이 기록까지 복구한 때이고, 하나라도 복구하지 못했으면 -1이다.
     */
    record Summary(int clients, double firstAttemptPercent, double connectedPercent, double historyPercent, long members,
                   long canSend, long readOnlyMembers, long unrecovered, long attempts, int maxAttempts,
                   long allRecoveredMicros) {
    }

    private ReconnectPlan() {
    }

    static long delayMillis(int failures, double random) {
        return Math.round(Math.min(1_000L << (failures - 1), MAX_DELAY_MILLIS) * (0.5 + random / 2));
    }

    static boolean stops(int failures) {
        return failures >= MAX_FAILURES;
    }

    static Summary summarize(List<Client> clients) {
        long recovered = clients.stream().filter(Client::connected).count();
        long first = clients.stream().filter(client -> client.connected() && client.attempts() == 1).count();
        long history = clients.stream().filter(client -> client.historyMicros() >= 0).count();
        boolean complete = history == clients.size();
        List<Client> members = clients.stream().filter(client -> client.confirmed() != null).toList();
        long canSend = members.stream().filter(client -> client.connected() && client.confirmed()).count();
        long readOnly = members.stream().filter(client -> client.connected() && !client.confirmed()).count();
        return new Summary(clients.size(), 100.0 * first / clients.size(), 100.0 * recovered / clients.size(),
                100.0 * history / clients.size(), members.size(), canSend, readOnly,
                clients.size() - recovered, clients.stream().mapToLong(Client::attempts).sum(),
                clients.stream().mapToInt(Client::attempts).max().orElse(0),
                complete ? clients.stream().mapToLong(Client::historyMicros).max().orElse(-1) : -1);
    }

    static String failure(String stage, Throwable failed) {
        Throwable cause = failed;
        while (cause.getCause() != null) {
            if (cause instanceof ConnectException && cause.getCause() instanceof ClosedChannelException) {
                return stage + ": 연결 거부"; // HTTP 요청을 보내기 전이라 응답 코드가 없다
            }
            cause = cause.getCause();
        }
        return stage + ": " + (cause instanceof IllegalStateException ? cause.getMessage()
                : cause.getClass().getSimpleName());
    }
}
