package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatRateLimitProperties;
import com.yhs.livestreaming.chat.app.ChatSendRateLimitUnavailableException;
import com.yhs.livestreaming.chat.app.ChatSendRateLimiter;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/**
 * Redis 슬라이딩 창 로그 전송 제한(CH-D025). 회원 키 하나({@value #KEY_PREFIX}{memberId})에 허용한 시도를 기록한다. 판정·기록은
 * {@code redis/chat/send_rate_limit.lua} 한 번으로 원자적이고 시각은 Redis 서버 시각이다(시각 인자는 보내지 않는다).
 *
 * <p>Redis 오류, null·예상 밖 결과는 {@link ChatSendRateLimitUnavailableException}이다(fail-closed, CH-D027 (2)). 다시 부르지 않는다.
 */
@Component
@EnableConfigurationProperties(ChatRateLimitProperties.class)
public class RedisChatSendRateLimiter implements ChatSendRateLimiter {

    static final String KEY_PREFIX = "chat:send-rate:";

    /** 운영 어댑터가 보내는 고정 시각 인자: 비어 있으면 스크립트가 Redis TIME을 쓴다. */
    private static final String REDIS_TIME = "";

    @SuppressWarnings("rawtypes")
    static final DefaultRedisScript<List> SCRIPT = new DefaultRedisScript<>();

    static {
        SCRIPT.setScriptSource(new ResourceScriptSource(new ClassPathResource("redis/chat/send_rate_limit.lua")));
        SCRIPT.setResultType(List.class);
    }

    private final StringRedisTemplate redis;
    private final ChatRateLimitProperties limits;
    private final Supplier<UUID> attemptIds;

    @Autowired
    public RedisChatSendRateLimiter(StringRedisTemplate redis, ChatRateLimitProperties limits) {
        this(redis, limits, UUID::randomUUID);
    }

    /** 시도 ID 생성만 바꿀 수 있는 생성자(테스트용). 시각은 바꿀 수 없다. */
    RedisChatSendRateLimiter(StringRedisTemplate redis, ChatRateLimitProperties limits, Supplier<UUID> attemptIds) {
        this.redis = redis;
        this.limits = limits;
        this.attemptIds = attemptIds;
    }

    @Override
    public boolean tryAcquire(long memberId) {
        Object result;
        try {
            result = redis.execute(SCRIPT, List.of(KEY_PREFIX + memberId), attemptIds.get().toString(),
                    Integer.toString(limits.shortLimit()), Long.toString(limits.shortWindowMicros()),
                    Integer.toString(limits.longLimit()), Long.toString(limits.longWindowMicros()),
                    Long.toString(limits.ttlMillis()), REDIS_TIME);
        } catch (RuntimeException failure) { // Spring이 DataAccessException으로 바꾸지 않는 클라이언트 오류도 판정 불가다
            throw new ChatSendRateLimitUnavailableException(failure.getClass().getName());
        }
        if (result == null) {
            throw new ChatSendRateLimitUnavailableException("null-result");
        }
        if (!(result instanceof List<?> values) || values.size() != 2 || !(values.get(0) instanceof Long allowed)
                || !(values.get(1) instanceof Long) || (allowed != 0L && allowed != 1L)) {
            throw new ChatSendRateLimitUnavailableException("unexpected-result");
        }
        return allowed == 1L;
    }
}
