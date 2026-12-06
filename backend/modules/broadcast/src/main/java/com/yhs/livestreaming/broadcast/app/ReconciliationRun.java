package com.yhs.livestreaming.broadcast.app;

/**
 * 기동 뒤 1회 LIVE 대사의 실행 하나(BC-D064). 한 스레드에서 {@link #step()}을 반복해 부르며, 대상이 모두 끝나면
 * {@link #isFinished()}가 참이 된다. 끝난 뒤에는 전체 LIVE 스냅샷을 다시 만들지 않는다.
 */
public interface ReconciliationRun {

    /** 한 단계: 처음이면 대상 스냅샷을 만들고, 백오프가 끝난 대상을 최대 100건 처리한다(BC-D066 (4)). */
    void step();

    /** 초기화했고 남은 대상이 없으면 참. 초기화 전에는 거짓이다. */
    boolean isFinished();
}
