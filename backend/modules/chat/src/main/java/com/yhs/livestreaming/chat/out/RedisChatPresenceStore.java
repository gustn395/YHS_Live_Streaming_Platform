package com.yhs.livestreaming.chat.out;

import com.yhs.livestreaming.chat.app.ChatPresenceProperties;
import com.yhs.livestreaming.chat.app.ChatPresenceStore;
import com.yhs.livestreaming.chat.app.ChatPresenceUnavailableException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.scripting.support.ResourceScriptSource;
import org.springframework.stereotype.Component;

/**
 * Redis 접속 기록(CH-D045). 방송 키 하나({@value #KEY_PREFIX}{broadcastId})의 ZSET에 연결 ID와 만료 시각(ms)을 둔다. 교체와 키 만료
 * 설정은 {@code redis/chat/presence_replace.lua} 한 번으로 원자적이고, 시각은 Redis 서버 시각이다(시각 인자는 비워 보낸다).
 *
 * <p>Redis 오류, null·예상 밖 결과는 {@link ChatPresenceUnavailableException}이다. 다시 부르지 않는다.
 */
@Component
@EnableConfigurationProperties(ChatPresenceProperties.class)
public class RedisChatPresenceStore implements ChatPresenceStore {

    static final String KEY_PREFIX = "chat:presence:";
    static final DefaultRedisScript<Long> REPLACE = script("redis/chat/presence_replace.lua");
    static final DefaultRedisScript<Long> COUNT = script("redis/chat/presence_count.lua");

    /** 비어 있으면 스크립트가 Redis TIME을 쓴다. 테스트의 스크립트 직접 실행만 값을 넣는다. */
    private static final String REDIS_TIME = "";

    private final StringRedisTemplate redis;
    private final String ttlMillis;

    public RedisChatPresenceStore(StringRedisTemplate redis, ChatPresenceProperties properties) {
        this.redis = redis;
        this.ttlMillis = Long.toString(properties.ttl().toMillis());
    }

    @Override
    public void replace(long broadcastId, Collection<String> connectionIds) {
        List<String> args = new ArrayList<>(connectionIds.size() + 2);
        args.add(ttlMillis);
        args.add(REDIS_TIME);
        args.addAll(connectionIds);
        execute(REPLACE, broadcastId, args);
    }

    @Override
    public long count(long broadcastId) {
        return execute(COUNT, broadcastId, List.of(REDIS_TIME));
    }

    private long execute(DefaultRedisScript<Long> script, long broadcastId, List<String> args) {
        Long result;
        try {
            result = redis.execute(script, List.of(KEY_PREFIX + broadcastId), args.toArray());
        } catch (RuntimeException failure) { // Spring이 DataAccessException으로 바꾸지 않는 클라이언트 오류도 같다
            throw new ChatPresenceUnavailableException(failure.getClass().getName());
        }
        if (result == null || result < 0) {
            throw new ChatPresenceUnavailableException("unexpected-result");
        }
        return result;
    }

    private static DefaultRedisScript<Long> script(String path) {
        DefaultRedisScript<Long> script = new DefaultRedisScript<>();
        script.setScriptSource(new ResourceScriptSource(new ClassPathResource(path)));
        script.setResultType(Long.class);
        return script;
    }
}
