package testsupport;

import com.yhs.livestreaming.member.app.credential.PasswordResetMailSender;
import java.util.ArrayList;
import java.util.List;

/** 통합 테스트용 재설정 메일 대역(MB-D034): 실제 SMTP를 부르지 않고 보낸 링크를 기록한다. */
public class CapturingPasswordResetMailSender implements PasswordResetMailSender {

    public record SentLink(String email, String link) {
    }

    private final List<SentLink> sent = new ArrayList<>();

    @Override
    public synchronized void send(String email, String link) {
        sent.add(new SentLink(email, link));
    }

    public synchronized List<SentLink> sent() {
        return List.copyOf(sent);
    }

    /** 마지막으로 보낸 링크의 토큰(fragment {@code #token=} 뒤). */
    public synchronized String lastTokenFor(String email) {
        for (int i = sent.size() - 1; i >= 0; i--) {
            if (sent.get(i).email().equals(email)) {
                String link = sent.get(i).link();
                return link.substring(link.indexOf("#token=") + "#token=".length());
            }
        }
        throw new AssertionError("보낸 재설정 링크 없음: " + email);
    }

    public synchronized void reset() {
        sent.clear();
    }
}
