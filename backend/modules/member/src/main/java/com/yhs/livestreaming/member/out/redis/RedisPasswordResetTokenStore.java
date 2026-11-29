package com.yhs.livestreaming.member.out.redis;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.credential.PasswordResetTokenStore;
import com.yhs.livestreaming.member.app.limit.MemberLimitProperties;
import com.yhs.livestreaming.member.app.limit.MemberLimitProperties.ResetIssue;
import java.time.Duration;
import java.util.List;
import java.util.OptionalLong;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis 재설정 토큰 저장소(MB-D034 ②).
 * <ul>
 *     <li>{@code auth:pwreset:{sha256(token)}} HASH memberId, 30분.</li>
 *     <li>{@code auth:pwreset:member:{id}:current} 현재 토큰 해시(같은 30분), {@code :last-issued} 60초 간격,
 *     {@code :issue:1h}·{@code :issue:24h} 발급 수.</li>
 * </ul>
 * 발급은 {@code password_reset_issue.lua}로 원자 처리한다. Redis 오류는 {@link LoginSessionStoreUnavailableException}이다.
 */
@Component
public class RedisPasswordResetTokenStore implements PasswordResetTokenStore {

    static final Duration TOKEN_TTL = Duration.ofMinutes(30);
    private static final DefaultRedisScript<Long> ISSUE = RedisLuaScripts.load("password_reset_issue", Long.class);

    private final StringRedisTemplate redis;
    private final ResetIssue limits;

    public RedisPasswordResetTokenStore(StringRedisTemplate redis, MemberLimitProperties limits) {
        this.redis = redis;
        this.limits = limits.passwordResetIssue();
    }

    @Override
    public IssueResult issue(long memberId, String tokenHash) {
        Long result;
        try {
            result = redis.execute(ISSUE,
                    List.of(RedisKeys.passwordResetMember(memberId, "current"),
                            RedisKeys.passwordResetMember(memberId, "last-issued"),
                            RedisKeys.passwordResetMember(memberId, "issue:1h"),
                            RedisKeys.passwordResetMember(memberId, "issue:24h"), RedisKeys.passwordReset(tokenHash)),
                    Long.toString(memberId), tokenHash, Long.toString(TOKEN_TTL.toMillis()),
                    Long.toString(limits.interval().toMillis()), Integer.toString(limits.hourlyMax()),
                    Integer.toString(limits.dailyMax()), Long.toString(Duration.ofHours(1).toMillis()),
                    Long.toString(Duration.ofHours(24).toMillis()), RedisKeys.PASSWORD_RESET_PREFIX);
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        }
        if (result == null) {
            throw new LoginSessionStoreUnavailableException("재설정 토큰 발급 결과를 확인할 수 없다", null);
        }
        long code = result;
        if (code == 1L) {
            return IssueResult.ISSUED;
        }
        if (code == 0L) {
            return IssueResult.LIMITED;
        }
        throw new LoginSessionStoreUnavailableException("재설정 토큰 발급 결과를 해석할 수 없다", null);
    }

    @Override
    public OptionalLong findMember(String tokenHash) {
        try {
            Object member = redis.opsForHash().get(RedisKeys.passwordReset(tokenHash), "memberId");
            if (member == null) {
                return OptionalLong.empty();
            }
            long memberId = Long.parseLong((String) member);
            String current = redis.opsForValue().get(RedisKeys.passwordResetMember(memberId, "current"));
            return tokenHash.equals(current) ? OptionalLong.of(memberId) : OptionalLong.empty();
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        } catch (NumberFormatException | ClassCastException ex) {
            return OptionalLong.empty();
        }
    }

    @Override
    public void discard(String tokenHash) {
        try {
            Object member = redis.opsForHash().get(RedisKeys.passwordReset(tokenHash), "memberId");
            redis.delete(RedisKeys.passwordReset(tokenHash));
            if (member != null) {
                String pointer = RedisKeys.passwordResetMember(Long.parseLong((String) member), "current");
                if (tokenHash.equals(redis.opsForValue().get(pointer))) {
                    redis.delete(pointer);
                }
            }
        } catch (DataAccessException ex) {
            throw unavailable(ex);
        } catch (NumberFormatException | ClassCastException ex) {
            // 형식이 깨진 토큰 키는 이미 지웠다
        }
    }

    private static LoginSessionStoreUnavailableException unavailable(DataAccessException ex) {
        return new LoginSessionStoreUnavailableException("재설정 토큰 저장소를 사용할 수 없다", ex);
    }
}
