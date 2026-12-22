package com.yhs.livestreaming.streaming.out;

import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Hibernate가 실제로 만든 SQL을 모은다(테스트 전용). {@code hibernate.session_factory.statement_inspector} 속성으로 등록하며,
 * 바인딩 값은 들어 있지 않고 자리표시자({@code ?})만 남는다. 연결 식별자 조회 인덱스 회귀 검증(RF-D028)에서 Repository가 만든
 * SQL을 그대로 다시 실행하는 데 쓴다.
 */
public class CapturedSql implements StatementInspector {

    private static final List<String> STATEMENTS = new ArrayList<>();

    @Override
    public String inspect(String sql) {
        synchronized (STATEMENTS) {
            STATEMENTS.add(sql);
        }
        return sql;
    }

    static void clear() {
        synchronized (STATEMENTS) {
            STATEMENTS.clear();
        }
    }

    /** {@code from stream_sessions}를 읽는 SQL만, 실행 순서대로. */
    static List<String> sessionQueries() {
        synchronized (STATEMENTS) {
            return STATEMENTS.stream().filter(sql -> sql.toLowerCase().contains("from stream_sessions")).toList();
        }
    }
}
