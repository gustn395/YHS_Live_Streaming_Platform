package com.yhs.livestreaming.broadcast.in.dto;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * BC-T003: 방송 생성 입력 규칙(BC-D024). BC-T079: 예상 memberId는 필수 양의 정수(BC-D077 (1)). strip → 빈 설명 null → 길이(code point)·금지 문자 검사 순서이고, 저장 값은 strip한 값이다.
 */
class BroadcastCreateRequestTest {

    /** 보조 평면 문자(UTF-16 두 단위, code point 하나). */
    private static final String EMOJI = "😀";

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static Set<String> invalidFields(BroadcastCreateRequest request) {
        return validator.validate(request).stream()
                .map(ConstraintViolation::getPropertyPath)
                .map(Object::toString)
                .collect(Collectors.toSet());
    }

    /** 예상 memberId가 정상인 요청(BC-D077). 제목·설명 규칙만 본다. */
    private static BroadcastCreateRequest request(String title, String description) {
        return new BroadcastCreateRequest(title, description, 1L);
    }

    @Test
    void expectedMemberIdIsRequiredAndPositive() { // BC-T079, BC-D077 (1)
        assertThat(invalidFields(new BroadcastCreateRequest("제목", null, null))).containsExactly("expectedMemberId");
        assertThat(invalidFields(new BroadcastCreateRequest("제목", null, 0L))).containsExactly("expectedMemberId");
        assertThat(invalidFields(new BroadcastCreateRequest("제목", null, -1L))).containsExactly("expectedMemberId");
        assertThat(invalidFields(new BroadcastCreateRequest("제목", null, 7L))).isEmpty();
    }

    @Test
    void stripsTitleAndDescriptionBeforeValidation() {
        BroadcastCreateRequest request = request("  개발 라이브 \t", "\n 설명\n줄바꿈 　");

        assertThat(request.title()).isEqualTo("개발 라이브");
        assertThat(request.description()).isEqualTo("설명\n줄바꿈");
        assertThat(invalidFields(request)).isEmpty();
    }

    @Test
    void blankDescriptionBecomesNull() {
        assertThat(request("제목", " \n\t ").description()).isNull();
        assertThat(request("제목", "").description()).isNull();
        assertThat(request("제목", null).description()).isNull();
        assertThat(invalidFields(request("제목", "   "))).isEmpty();
    }

    @Test
    void titleIsRequired() {
        assertThat(invalidFields(request(null, null))).containsExactly("title");
        assertThat(invalidFields(request("", null))).containsExactly("title");
        assertThat(invalidFields(request(" \t　 ", null))).containsExactly("title");
    }

    @Test
    void titleLengthIsCountedInCodePoints() {
        assertThat(invalidFields(request("가", null))).isEmpty();
        assertThat(invalidFields(request("가".repeat(150), null))).isEmpty();
        assertThat(invalidFields(request("가".repeat(151), null))).containsExactly("title");
        // 이모지 150개는 UTF-16으로 300자지만 code point 150개라 통과한다
        assertThat(invalidFields(request(EMOJI.repeat(150), null))).isEmpty();
        assertThat(invalidFields(request(EMOJI.repeat(151), null))).containsExactly("title");
        // 앞뒤 공백은 길이에 들어가지 않는다(strip 뒤 검사)
        assertThat(invalidFields(request("  " + "가".repeat(150) + "  ", null))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "\u0007", "\n", "\r", "\t", "\u007F", "​", "‍", "‮", "﻿"})
    void titleRejectsControlAndFormatCharacters(String forbidden) {
        assertThat(invalidFields(request("앞" + forbidden + "뒤", null))).containsExactly("title");
    }

    @Test
    void descriptionLengthIsCountedInCodePoints() {
        assertThat(invalidFields(request("제목", "가".repeat(500)))).isEmpty();
        assertThat(invalidFields(request("제목", "가".repeat(501)))).containsExactly("description");
        assertThat(invalidFields(request("제목", EMOJI.repeat(500)))).isEmpty();
        assertThat(invalidFields(request("제목", EMOJI.repeat(501)))).containsExactly("description");
        // 줄바꿈도 한 글자로 센다
        assertThat(invalidFields(request("제목", "가".repeat(250) + "\n" + "가".repeat(249))))
                .isEmpty();
        assertThat(invalidFields(request("제목", "가".repeat(250) + "\n" + "가".repeat(250))))
                .containsExactly("description");
    }

    @Test
    void descriptionAllowsLineBreaksAndTabs() {
        assertThat(invalidFields(request("제목", "첫 줄\n둘째 줄\r\n\t들여쓰기"))).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"\u0000", "\u0007", "\u000B", "\u000C", "\u007F", "\u0085", "​", "‍", "‮",
            "﻿"})
    void descriptionRejectsOtherControlAndFormatCharacters(String forbidden) {
        assertThat(invalidFields(request("제목", "앞" + forbidden + "뒤")))
                .containsExactly("description");
    }
}
