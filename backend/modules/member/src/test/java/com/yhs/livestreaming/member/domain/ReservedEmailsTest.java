package com.yhs.livestreaming.member.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/** MB-T125: 예약 도메인 판정과 가입 DTO의 정규식이 같은 규칙인지(MB-D045 ⑦). */
class ReservedEmailsTest {

    @Test
    void invalidTopLevelDomainIsReservedAndTheRegexAgrees() {
        List<String> reserved = List.of("withdrawn-1@withdrawn.invalid", "a@INVALID", " a@b.c.Invalid ", "a@invalid");
        List<String> allowed = List.of("a@example.com", "a@invalid.com", "invalid@example.com", "a@notinvalid",
                "a@example.invalidx");

        for (String email : reserved) {
            assertThat(ReservedEmails.isReserved(email)).as(email).isTrue();
            assertThat(email.strip().toLowerCase(Locale.ROOT).matches(ReservedEmails.NOT_RESERVED_REGEXP)).as(email)
                    .isFalse();
        }
        for (String email : allowed) {
            assertThat(ReservedEmails.isReserved(email)).as(email).isFalse();
            assertThat(email.matches(ReservedEmails.NOT_RESERVED_REGEXP)).as(email).isTrue();
        }
    }
}
