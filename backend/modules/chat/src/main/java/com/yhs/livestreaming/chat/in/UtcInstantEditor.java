package com.yhs.livestreaming.chat.in;

import java.beans.PropertyEditorSupport;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.regex.Pattern;

/**
 * 기록 조회 {@code from}의 엄격한 UTC 시각 변환(CH-D081). Spring 기본 변환은 숫자(epoch)와 RFC 1123도 받고, {@link Instant#parse}는
 * {@code 24:00:00}·윤초를 다른 시각으로 바꿔 받는다. 그래서 형식을 먼저 확인하고, 없는 날짜·시각을 거부하는 {@link LocalDateTime#parse}로 읽는다.
 */
class UtcInstantEditor extends PropertyEditorSupport {

    /** 연도 4자리라 DB가 저장할 수 없는 시각이 들어오지 않는다. */
    private static final Pattern FORMAT =
            Pattern.compile("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d{1,9})?Z");

    /** @throws IllegalArgumentException 형식이 다르거나 실제로 없는 날짜·시각 */
    @Override
    public void setAsText(String text) {
        if (text == null || !FORMAT.matcher(text).matches()) {
            throw new IllegalArgumentException("UTC 시각 형식이 아니다");
        }
        try {
            setValue(LocalDateTime.parse(text.substring(0, text.length() - 1)).toInstant(ZoneOffset.UTC));
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException("없는 날짜·시각이다", e);
        }
    }
}
