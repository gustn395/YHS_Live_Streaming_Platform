package com.yhs.livestreaming.donation;

import com.yhs.livestreaming.donation.app.GatewayPayment;
import com.yhs.livestreaming.donation.app.GatewayPaymentStatus;
import com.yhs.livestreaming.donation.app.PaymentApprovalCommand;
import com.yhs.livestreaming.donation.app.PaymentApprovalResult;
import com.yhs.livestreaming.donation.app.PaymentGateway;
import com.yhs.livestreaming.donation.app.PaymentLookupResult;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

/** 실제 Toss를 부르지 않는 결제 대역(DN-D016). 기본은 요청한 그대로 승인한다. */
class StubPaymentGateway implements PaymentGateway {

    final List<PaymentApprovalCommand> calls = new CopyOnWriteArrayList<>();
    volatile Function<PaymentApprovalCommand, PaymentApprovalResult> behavior;

    StubPaymentGateway() {
        reset();
    }

    void reset() {
        calls.clear();
        behavior = StubPaymentGateway::approved;
    }

    static PaymentApprovalResult approved(PaymentApprovalCommand command) {
        return new PaymentApprovalResult.Approved(new GatewayPayment(command.paymentKey(), command.orderId(),
                GatewayPaymentStatus.DONE, command.amount(), "KRW"));
    }

    @Override
    public PaymentApprovalResult approve(PaymentApprovalCommand command) {
        calls.add(command);
        return behavior.apply(command);
    }

    @Override
    public PaymentLookupResult findPayment(String paymentKey) {
        throw new UnsupportedOperationException();
    }
}
