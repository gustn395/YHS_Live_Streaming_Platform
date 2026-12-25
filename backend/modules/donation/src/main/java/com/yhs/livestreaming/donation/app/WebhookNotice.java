package com.yhs.livestreaming.donation.app;

/**
 * 결제 상태가 바뀌었다는 외부 알림. 발신자를 확인할 수 없어 저장된 주문과 비교하는 데만 쓴다(DN-D054, DN-D058).
 *
 * @param status 알림에 적힌 결제 상태. 예약을 생략할지 정하는 데만 쓰고 결제 상태 판정에는 쓰지 않는다
 */
public record WebhookNotice(String orderId, String paymentKey, String status) {

    /** 외부에서 받은 값이라 어떤 값도 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "WebhookNotice[***]";
    }
}
