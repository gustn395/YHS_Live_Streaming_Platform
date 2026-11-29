package com.yhs.livestreaming.member.out.mail;

import com.yhs.livestreaming.member.app.credential.PasswordResetMailSender;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * SMTP 재설정 링크 메일 어댑터(MB-D034). OTP 메일과 같은 SMTP·발신 주소를 쓰고 자동 재시도는 없다. 실패는
 * {@link OtpDeliveryException}(원인·주소·링크 없음)으로 알리고 로그를 남기지 않는다.
 */
public class SmtpPasswordResetMailSender implements PasswordResetMailSender {

    static final String SUBJECT = "[YHS Live] 비밀번호 재설정";

    private final JavaMailSender mailSender;
    private final MemberOtpMailProperties properties;

    public SmtpPasswordResetMailSender(JavaMailSender mailSender, MemberOtpMailProperties properties) {
        this.mailSender = mailSender;
        this.properties = properties;
    }

    @Override
    public void send(String email, String link) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(email);
        message.setSubject(SUBJECT);
        message.setText("아래 링크에서 새 비밀번호를 정해 주세요. 링크는 30분 동안 한 번만 쓸 수 있습니다.\n\n"
                + link + "\n\n"
                + "비밀번호를 재설정하면 모든 기기에서 로그아웃됩니다.\n"
                + "본인이 요청하지 않았다면 이 메일을 무시해 주세요. 비밀번호는 바뀌지 않습니다.");
        try {
            mailSender.send(message);
        } catch (MailException | IllegalStateException ex) {
            throw new OtpDeliveryException();
        }
    }
}
