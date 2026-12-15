package com.yhs.livestreaming.chat.app;

import java.util.List;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;

/** 시작·커밋·롤백을 순서 목록에 남기는 트랜잭션 관리자 대역. 커밋 전에 롤백 표시가 있으면 롤백으로 기록한다. */
final class RecordingTransactionManager implements PlatformTransactionManager {

    private final List<String> events;

    RecordingTransactionManager(List<String> events) {
        this.events = events;
    }

    @Override
    public TransactionStatus getTransaction(TransactionDefinition definition) {
        events.add("begin");
        return new SimpleTransactionStatus(true);
    }

    @Override
    public void commit(TransactionStatus status) {
        events.add(status.isRollbackOnly() ? "rollback" : "commit");
    }

    @Override
    public void rollback(TransactionStatus status) {
        events.add("rollback");
    }
}
