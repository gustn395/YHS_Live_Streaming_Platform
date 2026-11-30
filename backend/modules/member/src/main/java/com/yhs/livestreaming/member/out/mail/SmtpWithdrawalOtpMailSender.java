package com.yhs.livestreaming.member.out.mail;

import com.yhs.livestreaming.member.app.withdrawal.WithdrawalOtpMailSender;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import org.springframework.mail.MailException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * 탈퇴 OTP 메일 발송 어댑터(MB-D046). 로그인 OTP 메일({@link SmtpOtpMailSender})과 같은 SMTP·발신 주소를 쓰고 제목·본문만 다르다.
 * 동기 발송, 자동 재시도 없음. 실패는 {@link OtpDeliveryException}(원인·메일 주소·OTP 없음)으로 바꾸고 로그를 남기지 않는다.
 */
public class SmtpWithdrawalOtpMailSender implements WithdrawalOtpMailSender {

    static final String SUBJECT = "[YHS Live] 회원 탈퇴 인증 번호";
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Seoul"));

    private final JavaMailSender mailSender;
    private final MemberOtpMailProperties properties;

    public SmtpWithdrawalOtpMailSender(JavaMailSender mailSender, MemberOtpMailProperties properties) {
        this.mailSender = mailSender;
        this.properties = properties;
    }

    @Override
    public void send(String email, String code, Instant expiresAt) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(properties.from());
        message.setTo(email);
        message.setSubject(SUBJECT);
        message.setText("회원 탈퇴 인증 번호: " + code + "\n\n"
                + "이 번호는 " + TIME.format(expiresAt) + "(한국 시간)까지 쓸 수 있습니다.\n"
                + "탈퇴하면 계정 정보가 바로 지워지고 되돌릴 수 없습니다.\n"
                + "본인이 요청하지 않았다면 이 메일을 무시하고 모든 기기에서 로그아웃해 주세요.");
        try {
            mailSender.send(message);
        } catch (MailException | IllegalStateException ex) {
            throw new OtpDeliveryException();
        }
    }
}
