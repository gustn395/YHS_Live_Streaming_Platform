package perfload;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ChatHistoryRewriteTest {

    /** 운영 Repository가 만드는 SQL의 모양을 손으로 적은 것. 실제 SQL이 이 모양에서 벗어나면 측정 도구가 멈춘다. */
    private static final String CURRENT = "select cm1_0.id,cm1_0.broadcast_id from chat_messages cm1_0 where "
            + "cm1_0.broadcast_id between ? and ? and cm1_0.id<? and cm1_0.deleted_at is null and cm1_0.created_at>? "
            + "order by cm1_0.broadcast_id desc,cm1_0.id desc fetch first ? rows only";
    private static final String BEFORE = "select cm1_0.id,cm1_0.broadcast_id from chat_messages cm1_0 where "
            + "cm1_0.broadcast_id=? and cm1_0.id<? and cm1_0.deleted_at is null and cm1_0.created_at>? "
            + "order by cm1_0.id desc fetch first ? rows only";

    private static final String AFTER = "select cm1_0.id,cm1_0.broadcast_id from chat_messages cm1_0 where "
            + "cm1_0.broadcast_id<=? and (cm1_0.broadcast_id,cm1_0.id)>(?,?) and cm1_0.deleted_at is null and "
            + "cm1_0.created_at>? order by cm1_0.broadcast_id,cm1_0.id fetch first ? rows only";

    /** 변경 전 쿼리를 되살린다: 방송은 등호로, 정렬은 ID만. */
    @Test
    void restoresTheQueryBeforeTheChange() {
        assertThat(ChatHistoryRewrite.before(CURRENT)).isEqualTo(BEFORE);
        assertThat(ChatHistoryRewrite.before(AFTER)).isEqualTo(BEFORE.replace("id<?", "id>?").replace(" desc", ""));
    }

    /** 복구 쿼리만 범위 조건으로 되돌리고, 최신·before 쿼리는 그대로 둔다. */
    @Test
    void restoresTheRangeOnlyForTheRecoveryQuery() {
        assertThat(ChatHistoryRewrite.between(AFTER)).isEqualTo(CURRENT.replace("id<?", "id>?").replace(" desc", ""));
        assertThat(ChatHistoryRewrite.between(CURRENT)).isEqualTo(CURRENT);
        assertThatThrownBy(() -> ChatHistoryRewrite.between(AFTER.replace("<=?", "=?")))
                .isInstanceOf(IllegalStateException.class);
    }

    /** 운영 쿼리가 바뀌어 되살리지 못하면, 같은 쿼리끼리 비교하지 않도록 멈춘다. */
    @Test
    void rejectsAnUnknownHistoryQuery() {
        assertThatThrownBy(() -> ChatHistoryRewrite.before(BEFORE)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void leavesOtherStatementsAlone() {
        String update = "update chat_messages cm1_0 set deleted_at=? where cm1_0.id=? and cm1_0.broadcast_id=?";
        assertThat(ChatHistoryRewrite.before(update)).isEqualTo(update);
        String comments = "select c1_0.id from comments c1_0 where c1_0.broadcast_id=? order by c1_0.id desc";
        assertThat(ChatHistoryRewrite.before(comments)).isEqualTo(comments);
    }

    /** 두 번째 방송 ID는 넣지 않고 뒤의 값은 한 칸씩 당긴다. 당기지 않으면 커서와 만료 기준이 뒤바뀐다. */
    @Test
    void bindsTheBroadcastOnceAndShiftsTheRest() throws Exception {
        List<String> bound = new ArrayList<>();
        List<String> prepared = new ArrayList<>();
        PreparedStatement statement = (PreparedStatement) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (self, method, arguments) -> {
                    bound.add(method.getName() + arguments[0] + "=" + arguments[1]);
                    return null;
                });
        Connection connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Connection.class}, (self, method, arguments) -> {
                    prepared.add((String) arguments[0]);
                    return statement;
                });

        ChatHistoryRewrite rewrite = new ChatHistoryRewrite();
        rewrite.enable(true);
        PreparedStatement rewritten = rewrite.wrap(connection).prepareStatement(CURRENT);
        rewritten.setLong(1, 7);
        rewritten.setLong(2, 7);
        rewritten.setLong(3, 900);
        rewritten.setInt(5, 31);
        rewrite.enable(false);
        rewrite.wrap(connection).prepareStatement(CURRENT).setLong(3, 900);

        assertThat(bound).containsExactly("setLong1=7", "setLong2=900", "setInt4=31", "setLong3=900");
        assertThat(prepared).containsExactly(BEFORE, CURRENT);
    }
}
