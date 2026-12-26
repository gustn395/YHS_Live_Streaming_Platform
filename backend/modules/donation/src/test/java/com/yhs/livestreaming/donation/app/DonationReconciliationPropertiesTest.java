package com.yhs.livestreaming.donation.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

/** DN-T051: 대사 설정의 기본값은 정책 값(DN-D031 (1))이고 잘못된 값이면 기동하지 않는다. */
class DonationReconciliationPropertiesTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(Config.class);

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(DonationReconciliationProperties.class)
    static class Config {
    }

    @Test
    void defaultsAreThePolicyValues() {
        runner.run(context -> assertThat(context.getBean(DonationReconciliationProperties.class)).isEqualTo(
                new DonationReconciliationProperties(Duration.ofSeconds(30), Duration.ofMinutes(2), 50)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"interval=0s", "interval=-1s", "stuck-after=0s", "batch-size=0", "batch-size=-1"})
    void invalidValuesStopTheStartup(String property) {
        runner.withPropertyValues("donation.reconciliation." + property)
                .run(context -> assertThat(context).hasFailed());
    }

    /** 기준은 고정값이 아니라 설정된 승인 타임아웃이다(DN-D031 (6)). */
    @Test
    void stuckTimeMustBeLongerThanTheConfiguredApprovalTime() {
        assertThatThrownBy(() -> service(Duration.ofMinutes(2), Duration.ofMinutes(2)))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("donation.reconciliation.stuck-after");
        assertThatThrownBy(() -> service(Duration.ofMinutes(2), Duration.ofMinutes(3)))
                .isInstanceOf(IllegalStateException.class);
        assertThatCode(() -> service(Duration.ofMinutes(2), Duration.ofSeconds(63))).doesNotThrowAnyException();
    }

    private static DonationReconciliationService service(Duration stuckAfter, Duration maxApprovalTime) {
        PaymentGateway gateway = mock(PaymentGateway.class);
        given(gateway.maxApprovalTime()).willReturn(maxApprovalTime);
        return new DonationReconciliationService(mock(DonationOrderRepository.class),
                mock(DonationSettlementService.class), mock(DonationLookupRequestService.class), gateway,
                new DonationReconciliationProperties(null, stuckAfter, null), mock(PlatformTransactionManager.class),
                Clock.systemUTC());
    }
}
