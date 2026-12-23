package chatload;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.TimeoutException;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 재연결한 화면이 놓친 기록을 이어서 조회하는 절차(FE-D167 (4), {@code frontend/src/features/chat/chatRecovery.ts}). */
final class HistoryRecovery {

    static final int MAX_PAGES = 10;
    static final long LIMIT_NANOS = 15_000_000_000L;
    private static final Pattern MESSAGE_ID = Pattern.compile("\"messageId\":(\\d+)");
    private static final Pattern NEXT = Pattern.compile("\"nextCursor\":(\\d+)");

    interface Pages {

        /** {@code after} 뒤의 한 쪽. 본문까지 {@code limitNanos} 안에 받지 못하면 TimeoutException이다. */
        String load(long after, long limitNanos) throws Exception;
    }

    /** {@code finishedNanos}는 마지막 쪽을 받아 복구를 마친 시각이다. */
    record Recovered(Set<Long> messageIds, long finishedNanos) {
    }

    private HistoryRecovery() {
    }

    /** 한도를 넘으면 예외다. 화면은 이때 최신 기록으로 목록을 다시 만들지만, 놓친 기록을 이어 받은 것이 아니므로 복구로 세지 않는다. */
    static Recovered recover(Pages pages, long after, LongSupplier clock) throws Exception {
        long deadline = clock.getAsLong() + LIMIT_NANOS;
        Set<Long> found = new HashSet<>();
        long cursor = after;
        for (int page = 0; page < MAX_PAGES; page++) {
            String body = null;
            try {
                body = pages.load(cursor, deadline - clock.getAsLong());
            } catch (TimeoutException late) {
                // 아래에서 전체 시간 초과로 처리한다
            }
            long received = clock.getAsLong();
            if (body == null || received - deadline >= 0) {
                throw new IllegalStateException("전체 15초 초과");
            }
            found.addAll(ids(body));
            OptionalLong next = next(body);
            if (next.isEmpty()) {
                return new Recovered(found, received);
            }
            cursor = next.getAsLong();
        }
        throw new IllegalStateException("10쪽 초과");
    }

    static OptionalLong next(String body) {
        Matcher next = NEXT.matcher(body);
        return next.find() ? OptionalLong.of(Long.parseLong(next.group(1))) : OptionalLong.empty();
    }

    static List<Long> ids(CharSequence text) {
        List<Long> found = new ArrayList<>();
        Matcher id = MESSAGE_ID.matcher(text);
        while (id.find()) {
            found.add(Long.parseLong(id.group(1)));
        }
        return found;
    }
}
