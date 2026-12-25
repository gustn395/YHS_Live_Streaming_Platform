package com.yhs.livestreaming.donation.app;

import java.util.List;

/** 공개 후원 목록 한 페이지(DN-D048). {@code nextCursor}는 {@code hasNext}가 참일 때만 있고 아니면 null이다. */
public record PublicDonationPage(List<PublicDonationItem> items, String nextCursor, boolean hasNext) {
}
