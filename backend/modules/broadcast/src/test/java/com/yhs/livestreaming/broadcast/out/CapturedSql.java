package com.yhs.livestreaming.broadcast.out;

import java.util.ArrayList;
import java.util.List;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/**
 * Hibernate가 실제로 만든 SQL을 모은다(테스트 전용). {@code hibernate.session_factory.statement_inspector} 속성으로 등록하며,
 * 바인딩 값은 들어 있지 않고 자리표시자({@code ?})만 남는다. 공개 목록 쿼리의 ILIKE·ESCAPE·바인딩 확인(BC-D032)과
 * 성능 측정 SQL을 실제 생성 SQL과 맞추는 데(BC-D034) 쓴다.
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

    /** 모은 SQL 전체, 실행 순서대로. 이력 컬렉션의 UPDATE → INSERT 순서와 삭제·재삽입 여부 확인(BC-D059)에 쓴다. */
    static List<String> statements() {
        synchronized (STATEMENTS) {
            return List.copyOf(STATEMENTS);
        }
    }

    /** {@code from broadcasts}를 읽는 SQL만, 실행 순서대로. */
    static List<String> broadcastQueries() {
        synchronized (STATEMENTS) {
            return STATEMENTS.stream().filter(sql -> sql.toLowerCase().contains("from broadcasts")).toList();
        }
    }
}
