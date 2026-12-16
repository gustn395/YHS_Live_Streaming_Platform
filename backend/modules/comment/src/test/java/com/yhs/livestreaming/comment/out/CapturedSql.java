package com.yhs.livestreaming.comment.out;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.hibernate.resource.jdbc.spi.StatementInspector;

/** Hibernate가 실제로 만든 SQL을 모은다(테스트 전용). 바인딩 값 대신 자리표시자({@code ?})만 남는다. */
public class CapturedSql implements StatementInspector {

    static final List<String> STATEMENTS = new CopyOnWriteArrayList<>();

    @Override
    public String inspect(String sql) {
        STATEMENTS.add(sql);
        return sql;
    }
}
