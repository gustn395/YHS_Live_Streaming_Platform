package com.yhs.livestreaming.donation;

import static org.assertj.core.api.Assertions.assertThat;

import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentGateway;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** 실제 Toss를 부르지 않는 결제 대역(DN-D016). 기본은 요청한 그대로 승인하고, 조회하면 결제를 찾지 못한다. */
class StubPaymentGateway implements PaymentGateway {

    final List<PaymentApprovalCommand> calls = new CopyOnWriteArrayList<>();
    final List<String> lookups = new CopyOnWriteArrayList<>();
    volatile Function<PaymentApprovalCommand, PaymentApprovalResult> behavior;
    volatile Function<String, PaymentLookupResult> lookup;

    StubPaymentGateway() {
        reset();
    }

    void reset() {
        calls.clear();
        lookups.clear();
        behavior = StubPaymentGateway::approved;
        lookup = key -> new PaymentLookupResult.Uncertain("없는 결제");
    }

    static PaymentApprovalResult approved(PaymentApprovalCommand command) {
        return new PaymentApprovalResult.Approved(new GatewayPayment(command.paymentKey(), command.orderId(),
                GatewayPaymentStatus.DONE, command.amount(), "KRW", null, null, false));
    }

    @Override
    public PaymentApprovalResult approve(PaymentApprovalCommand command) {
        calls.add(command);
        return behavior.apply(command);
    }

    @Override
    public PaymentLookupResult findPayment(String paymentKey) {
        // 실제 앱의 빈으로 조립해도 조회하는 동안 DB 트랜잭션이 없어야 한다(DN-D031 (3))
        assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
        lookups.add(paymentKey);
        return lookup.apply(paymentKey);
    }

    @Override
    public Duration maxApprovalTime() {
        return Duration.ofSeconds(63);
    }
}
