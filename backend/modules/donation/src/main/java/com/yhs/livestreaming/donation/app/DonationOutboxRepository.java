package com.yhs.livestreaming.donation.app;

import com.yhs.livestreaming.donation.app.api.DonationCompletedEvent;

/** 후원 확정 이벤트의 Outbox 저장소 포트(DN-D011). 전달 상태를 읽고 바꾸는 일은 전달기 작업(DN-BE-05)이 더한다. */
public interface DonationOutboxRepository {

    /** 전달 대기(PENDING) 행을 저장한다. 후원 확정 트랜잭션 안에서 부른다(DN-D011 (3)). */
    void append(DonationCompletedEvent event);
}
