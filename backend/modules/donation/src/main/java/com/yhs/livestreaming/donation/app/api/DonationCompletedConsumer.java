package com.yhs.livestreaming.donation.app.api;

/**
 * 후원 확정 이벤트의 소비 포트(DN-D013, DN-D043). donation이 정의하고 Chat이 구현한다. 구현체가 없어도 앱은 기동하며 전달은 보류된다(DN-D042).
 *
 * <p>구현체가 지켜야 할 것:
 * <ul>
 *   <li>같은 이벤트가 여러 번 올 수 있다. 다시 와도 한 번만 처리한다.</li>
 *   <li>{@link DonationDeliveryResult#CREATED}와 {@link DonationDeliveryResult#ALREADY_EXISTS}는 저장이나 기존 처리 확인이 <b>커밋된
 *       뒤에만</b> 돌려준다. 호출자는 이 값을 받은 뒤 별도 트랜잭션에서 전달 완료(SENT)를 저장한다. 그 저장이 실패하거나 그전에 서버가 꺼지면
 *       PENDING으로 남으므로, 성공을 돌려준 이벤트도 다시 올 수 있다.</li>
 *   <li>트랜잭션 없이 호출된다. 필요한 트랜잭션은 구현체가 시작하고 돌려주기 전에 끝낸다.</li>
 *   <li>다시 하면 될 수 있는 실패는 예외로 알린다. {@code null}은 계약 위반이며 일시 실패로 다룬다.</li>
 *   <li>제한된 시간 안에 끝낸다. 전달 스레드가 하나라 늦어지면 다른 이벤트도 기다린다.</li>
 * </ul>
 */
public interface DonationCompletedConsumer {

    DonationDeliveryResult consume(DonationCompletedEvent event);
}
