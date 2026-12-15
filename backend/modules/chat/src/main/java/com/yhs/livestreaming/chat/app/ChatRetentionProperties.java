package com.yhs.livestreaming.chat.app;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 메시지 보관기간(CH-D013 (1)). Chat 모듈이 소유하는 설정이고 비밀 값이 아니라 기본값(30일)을 둔다. 0 이하면 모든 기록을 숨기는
 * 설정 오류이므로 기동에 실패한다. 기록 조회·메시지 삭제의 만료 판정과 만료 물리 삭제(CH-BE-10)가 같은 값을 쓴다.
 */
@ConfigurationProperties("chat.retention")
public record ChatRetentionProperties(Duration period) {

    public ChatRetentionProperties {
        period = period == null ? Duration.ofDays(30) : period;
        if (period.isZero() || period.isNegative()) {
            throw new IllegalArgumentException("chat.retention.period는 0보다 커야 한다");
        }
    }

    /**
     * 만료 기준 시각(CH-D013 (2)). 생성 시각이 이 값 이하인 메시지는 만료다. 호출자가 요청마다 한 번 읽은 현재 시각을 넘긴다. 보관기간을
     * 뺀 최종 값을 DB 정밀도(마이크로초)로 자른다. 자르지 않으면 JDBC 드라이버가 나노초를 반올림해 경계가 1µs 밀릴 수 있다.
     */
    public Instant expiryCutoff(Instant now) {
        return now.minus(period).truncatedTo(ChronoUnit.MICROS);
    }
}
