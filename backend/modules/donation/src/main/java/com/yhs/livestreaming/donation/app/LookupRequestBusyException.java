package com.yhs.livestreaming.donation.app;

/** 동시에 저장하는 조회 예약이 한도에 닿아 이 알림을 처리하지 않았다(DN-D060). DB를 쓰지 않았고 예약도 남지 않았다. */
public class LookupRequestBusyException extends RuntimeException {

    public LookupRequestBusyException() {
        super("조회 예약의 동시 처리 한도를 넘었다");
    }
}
