package com.yhs.livestreaming.recording.app;

import java.util.List;

/**
 * 다시보기 목록 한 페이지. 삭제·탈퇴한 항목은 페이지를 읽은 뒤 뺀다. 그래서 {@code items}가 {@code size}보다 적거나 비어도 뒤 페이지가 있을
 * 수 있고, 전체 수에는 빠진 항목이 들어 있다(RC-D080 (4)).
 */
public record ReplayPage(List<Replay> items, int page, int size, long totalElements, int totalPages) {
}
