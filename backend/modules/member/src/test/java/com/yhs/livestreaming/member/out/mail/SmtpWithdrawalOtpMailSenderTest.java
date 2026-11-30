package com.yhs.livestreaming.member.out.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Properties;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.testcontainers.containers.GenericContainer;

/**
 * MB-T120(SMTP): 탈퇴 OTP 메일(MB-D046). 실제 발송은 Mailpit(Testcontainers)으로 확인하고, 실패는 원인·주소·OTP 없는
 * {@link OtpDeliveryException}이다.
 */
class SmtpWithdrawalOtpMailSenderTest {

    private static final String TO = "google@example.com";
    private static final Instant EXPIRES = Instant.parse("2026-11-30T10:05:00Z");

    static final GenericContainer<?> mailpit =
            new GenericContainer<>("axllent/mailpit:v1.21.0").withExposedPorts(1025, 8025);

    static {
        mailpit.start();
    }

    @Test
    void sendsAWithdrawalCodeThroughSmtp() throws Exception {
        sender(mailpit.getHost(), mailpit.getMappedPort(1025)).send(TO, "0731", EXPIRES);

        String base = "http://" + mailpit.getHost() + ":" + mailpit.getMappedPort(8025);
        String messages = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(base + "/api/v1/messages"))
                .build(), HttpResponse.BodyHandlers.ofString()).body();
        assertThat(messages).contains(TO);
        String id = messages.replaceAll("(?s).*\"ID\":\"([^\"]+)\".*", "$1");
        String body = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(base + "/api/v1/message/" + id))
                .build(), HttpResponse.BodyHandlers.ofString()).body();
        assertThat(body).contains("0731").contains("탈퇴");
    }

    @Test
    void refusedConnectionIsADeliveryFailureWithoutDetails() {
        assertThatThrownBy(() -> sender("127.0.0.1", 1).send(TO, "0731", EXPIRES))
                .isInstanceOf(OtpDeliveryException.class)
                .hasNoCause()
                .satisfies(ex -> assertThat(String.valueOf(ex.getMessage())).doesNotContain(TO).doesNotContain("0731"));
    }

    private static SmtpWithdrawalOtpMailSender sender(String host, int port) {
        JavaMailSenderImpl mail = new JavaMailSenderImpl();
        mail.setHost(host);
        mail.setPort(port);
        Properties properties = new Properties();
        properties.put("mail.smtp.connectiontimeout", "2000");
        properties.put("mail.smtp.timeout", "2000");
        properties.put("mail.smtp.writetimeout", "2000");
        mail.setJavaMailProperties(properties);
        return new SmtpWithdrawalOtpMailSender(mail, new MemberOtpMailProperties("no-reply@example.com"));
    }
}
