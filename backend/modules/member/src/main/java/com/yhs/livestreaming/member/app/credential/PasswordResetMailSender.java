package com.yhs.livestreaming.member.app.credential;

/** 재설정 링크 메일 발송 포트(MB-D034). 구현은 메일 주소·링크를 로그에 남기지 않는다. 실패는 예외로 알린다. */
@FunctionalInterface
public interface PasswordResetMailSender {

    void send(String email, String link);
}
