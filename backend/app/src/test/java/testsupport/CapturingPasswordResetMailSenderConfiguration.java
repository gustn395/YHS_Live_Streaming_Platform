package testsupport;

import com.yhs.livestreaming.member.app.credential.PasswordResetDispatcher;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 재설정 메일 대역과 동기 작업 넘기기를 주입한다. 운영은 member 전용 실행기에서 비동기로 돌지만(MB-D034), 통합 테스트는 응답이
 * 끝났을 때 메일 결과가 정해져 있도록 같은 스레드에서 돌린다. 비동기 거부 처리는 서비스 단위 테스트가 확인한다.
 */
@TestConfiguration(proxyBeanMethods = false)
public class CapturingPasswordResetMailSenderConfiguration {

    @Bean
    @Primary
    CapturingPasswordResetMailSender capturingPasswordResetMailSender() {
        return new CapturingPasswordResetMailSender();
    }

    @Bean
    @Primary
    PasswordResetDispatcher synchronousPasswordResetDispatcher() {
        return Runnable::run;
    }
}
