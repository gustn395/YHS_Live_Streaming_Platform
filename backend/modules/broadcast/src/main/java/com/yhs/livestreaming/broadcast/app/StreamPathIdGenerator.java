package com.yhs.livestreaming.broadcast.app;

import java.util.UUID;
import org.springframework.stereotype.Component;

/**
 * 송출 경로 식별자 생성기(BC-D018): UUID v4(122비트 난수)를 하이픈 없는 소문자 hex 32자로 만든다. 비밀 값이 아니며(BC-D006)
 * 유일성은 DB UNIQUE 제약이 최종 보장한다. 방송 생성 흐름(BC-W02)이 사용한다.
 */
@Component
public class StreamPathIdGenerator {

    public String generate() {
        return UUID.randomUUID().toString().replace("-", "");
    }
}
