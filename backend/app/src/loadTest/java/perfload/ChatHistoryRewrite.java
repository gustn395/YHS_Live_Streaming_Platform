package perfload;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;

/**
 * 채팅 기록 쿼리의 변경 전후를 비교하려고, 켜져 있는 동안 Hibernate가 만든 채팅 기록 SQL만 변경 전(CH-D069 이전) SQL로 되돌린다(RF-08, 측정 서버
 * 전용). 변경 전: {@code broadcast_id = :b ... order by id}. 2026-12-23 본 측정은 운영 코드를 바꾸기 전이라 반대로 변경 전 SQL을 지금의 SQL로 바꿔
 * 쟀다. 비교한 두 SQL은 같다. 같은 날 16:24의 {@code after} 비교도 행 비교를 채택하기 전이라 반대
 * 방향으로 바꿔 쟀다. 지금은 운영 쿼리가 행 비교이고, 범위({@code between}) 쿼리를 되살려 비교한다. 꺼져 있어도 같은 프록시를 거치므로 두 변형의 계측 비용이 같다.
 */
final class ChatHistoryRewrite implements BeanPostProcessor {

    private static final Pattern CONDITION = Pattern.compile("(\\w+)\\.broadcast_id between \\? and \\?");
    private static final Pattern ORDER = Pattern.compile("order by (\\w+)\\.broadcast_id( desc| asc)?,\\w+\\.id( desc| asc)?");

    private static final Pattern AFTER = Pattern.compile(
            "(\\w+)\\.broadcast_id<=\\? and \\(\\w+\\.broadcast_id,\\w+\\.id\\)>\\(\\?,\\?\\)");

    private volatile boolean enabled;
    private volatile boolean between;

    void enable(boolean value) {
        enabled = value;
        between = false;
    }

    /** 재연결 복구(after) 쿼리만 행 비교를 채택하기 전의 범위 조건으로 되돌린다. 값의 개수와 순서는 지금 쿼리와 같다. */
    void useBetween() {
        enabled = false;
        between = true;
    }

    static String between(String sql) {
        if (!sql.startsWith("select ") || !sql.contains(" from chat_messages ") || !sql.contains(" order by ")
                || CONDITION.matcher(sql).find()) { // 최신·before 쿼리는 그대로 둔다
            return sql;
        }
        Matcher after = AFTER.matcher(sql);
        if (!after.find()) {
            throw new IllegalStateException("범위 조건으로 되돌릴 수 없는 복구 SQL: " + sql);
        }
        return after.replaceFirst("$1.broadcast_id between ? and ? and $1.id>?");
    }

    static String before(String sql) {
        if (!sql.startsWith("select ") || !sql.contains(" from chat_messages ") || !sql.contains(" order by ")) {
            return sql;
        }
        sql = between(sql);
        Matcher condition = CONDITION.matcher(sql);
        Matcher order = ORDER.matcher(sql);
        if (!condition.find() || !order.find()) { // 되살리지 못한 채 재면 같은 쿼리끼리 비교하게 된다
            throw new IllegalStateException("변경 전 쿼리를 되살릴 수 없는 채팅 기록 SQL: " + sql);
        }
        return CONDITION.matcher(ORDER.matcher(sql).replaceFirst("order by $1.id$2")).replaceFirst("$1.broadcast_id=?");
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        if (!(bean instanceof DataSource source)) {
            return bean;
        }
        return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class},
                (self, method, arguments) -> {
                    Object value = invoke(source, method, arguments);
                    return value instanceof Connection connection ? wrap(connection) : value;
                });
    }

    Connection wrap(Connection connection) {
        return (Connection) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {Connection.class},
                (self, method, arguments) -> {
                    if (between && method.getName().equals("prepareStatement")) {
                        Object[] changed = arguments.clone();
                        changed[0] = between((String) arguments[0]);
                        return invoke(connection, method, changed);
                    }
                    if (enabled && method.getName().equals("prepareStatement")) {
                        String rewritten = before((String) arguments[0]);
                        if (!rewritten.equals(arguments[0])) {
                            Object[] changed = arguments.clone();
                            changed[0] = rewritten;
                            return shifted((PreparedStatement) invoke(connection, method, changed));
                        }
                    }
                    return invoke(connection, method, arguments);
                });
    }

    /** 첫 두 값은 같은 방송 ID다. 하나만 넣고 나머지는 한 칸씩 당긴다. */
    private static PreparedStatement shifted(PreparedStatement statement) {
        return (PreparedStatement) Proxy.newProxyInstance(ChatHistoryRewrite.class.getClassLoader(),
                new Class<?>[] {PreparedStatement.class}, (self, method, arguments) -> {
                    boolean binding = method.getName().startsWith("set") && arguments != null && arguments.length >= 2
                            && arguments[0] instanceof Integer;
                    if (!binding) {
                        return invoke(statement, method, arguments);
                    }
                    int index = (int) arguments[0];
                    if (index == 2) {
                        return null;
                    }
                    Object[] next = arguments.clone();
                    next[0] = index == 1 ? 1 : index - 1;
                    return invoke(statement, method, next);
                });
    }

    private static Object invoke(Object target, java.lang.reflect.Method method, Object[] arguments) throws Throwable {
        try {
            return method.invoke(target, arguments);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
