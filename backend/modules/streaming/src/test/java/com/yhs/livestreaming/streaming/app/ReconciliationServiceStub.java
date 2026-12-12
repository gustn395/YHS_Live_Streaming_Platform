package com.yhs.livestreaming.streaming.app;

/** 실행기 테스트용: 주기마다 주어진 일을 한다. */
public class ReconciliationServiceStub extends StreamReconciliationService {

    private final Runnable cycle;

    public ReconciliationServiceStub(Runnable cycle) {
        super(null, null, null, null, null, null, null, null, null);
        this.cycle = cycle;
    }

    @Override
    public void reconcile() {
        cycle.run();
    }
}
