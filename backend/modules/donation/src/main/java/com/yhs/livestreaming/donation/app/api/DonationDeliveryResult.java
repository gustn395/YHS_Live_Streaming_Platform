package com.yhs.livestreaming.donation.app.api;

/** 소비자가 후원 확정 이벤트를 처리한 결과(DN-D043). 일시 실패는 값이 아니라 예외로 알린다. */
public enum DonationDeliveryResult {
    /** 이번 호출이 저장했고 그 저장이 커밋됐다. */
    CREATED,
    /** 같은 이벤트를 이미 처리했음을 커밋된 데이터로 확인했다. */
    ALREADY_EXISTS,
    /** 다시 보내도 처리할 수 없다. 전달을 끝낸다. 자세한 이유는 소비자가 로그로 남긴다. */
    REJECTED
}
