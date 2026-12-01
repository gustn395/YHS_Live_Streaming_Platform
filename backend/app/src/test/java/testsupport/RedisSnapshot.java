package testsupport;

import java.util.Base64;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Redis 전체 키와 값(DUMP 직렬화)의 스냅숏. "아무것도 바꾸지 않음"을 키 이름이 아니라 값까지 비교해 확인한다(MB-D048 ③). TTL은
 * 비교하지 않는다.
 */
public final class RedisSnapshot {

    private RedisSnapshot() {
    }

    public static Map<String, String> of(StringRedisTemplate redis) {
        Map<String, String> snapshot = new TreeMap<>();
        for (String key : redis.keys("*")) {
            byte[] dump = redis.dump(key);
            snapshot.put(key, dump == null ? "<gone>" : Base64.getEncoder().encodeToString(dump));
        }
        return snapshot;
    }
}
