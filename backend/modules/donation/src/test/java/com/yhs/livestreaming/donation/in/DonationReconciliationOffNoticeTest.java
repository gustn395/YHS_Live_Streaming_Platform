package com.yhs.livestreaming.donation.in;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import com.yhs.livestreaming.donation.app.DonationReconciliationService;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/** DN-T070: 대사가 꺼진 채 기동하면 무엇이 멈추는지 한 번 알린다(DN-D061). */
@ExtendWith(OutputCaptureExtension.class)
class DonationReconciliationOffNoticeTest {

    @ParameterizedTest
    @CsvSource({"false, 1", "off, 1", "true, 0", ", 0"})
    void warnsOnceOnlyWhenTheRunnerIsMissing(String enabled, int expected, CapturedOutput output) {
        ApplicationContextRunner runner = new ApplicationContextRunner()
                .withBean(DonationReconciliationService.class, () -> mock(DonationReconciliationService.class))
                .withUserConfiguration(DonationReconciliationOffNotice.class, DonationReconciliationRunner.class);
        if (enabled != null) {
            runner = runner.withPropertyValues("donation.reconciliation.enabled=" + enabled);
        }
        runner.run(context -> {
            assertThat(warnings(output)).as("기동이 끝나기 전").isEmpty();
            for (int i = 0; i < 2; i++) { // 이벤트가 다시 와도 한 번만 남긴다
                context.publishEvent(new ApplicationReadyEvent(new SpringApplication(), new String[0],
                        context.getSourceApplicationContext(), Duration.ZERO));
            }
        });

        assertThat(warnings(output)).hasSize(expected).allSatisfy(line -> assertThat(line)
                .contains("donation.reconciliation.enabled", "Webhook", "저장되지만 처리되지 않는다", "주문 만료",
                        "UNKNOWN 복구", "외부 취소 감지"));
    }

    private static List<String> warnings(CapturedOutput output) {
        return output.getAll().lines().filter(line -> line.contains("WARN") && line.contains("대사가 꺼져")).toList();
    }
}
