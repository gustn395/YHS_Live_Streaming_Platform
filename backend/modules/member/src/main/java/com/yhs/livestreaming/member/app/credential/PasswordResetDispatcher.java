package com.yhs.livestreaming.member.app.credential;

/**
 * 재설정 요청 작업을 요청 스레드 밖으로 넘기는 포트(MB-D034 ①). 구현은 member 전용 실행기(제한된 큐)다. 넘기지 못하면(큐 포화 등)
 * 예외를 던지고, 호출자는 응답을 바꾸지 않는다.
 */
@FunctionalInterface
public interface PasswordResetDispatcher {

    void dispatch(Runnable job);
}
