package com.yhs.livestreaming.member.out.redis;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.credential.CredentialChangeStore;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * Redis 자격 처리(MB-D035 ①⑤, MB-D032). {@code credential_change.lua} 한 번으로 확인을 끝낸 뒤 폐기·삭제한다. Redis 오류·결과
 * 미확인·모르는 결과는 {@link LoginSessionStoreUnavailableException}(503)으로 바꿔 호출자 트랜잭션이 롤백되게 한다.
 */
@Component
public class RedisCredentialChangeStore implements CredentialChangeStore {

    private static final DefaultRedisScript<Long> CHANGE = RedisLuaScripts.load("credential_change", Long.class);

    private final StringRedisTemplate redis;

    public RedisCredentialChangeStore(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public Result applyChange(long memberId, String keepSessionId) {
        return run(memberId, "change", RedisLoginSessionStore.SESSION_PREFIX + keepSessionId, keepSessionId);
    }

    @Override
    public Result applyReset(long memberId, String resetTokenHash) {
        return run(memberId, "reset", RedisKeys.passwordReset(resetTokenHash), resetTokenHash);
    }

    private Result run(long memberId, String mode, String targetKey, String target) {
        Long result;
        try {
            result = redis.execute(CHANGE,
                    List.of(RedisKeys.memberSessions(memberId), RedisKeys.otpMember(memberId, "current"),
                            RedisKeys.passwordResetMember(memberId, "current"), targetKey),
                    mode, Long.toString(memberId), target, RedisLoginSessionStore.SESSION_PREFIX,
                    RedisLoginSessionStore.REFRESH_PREFIX, RedisKeys.OTP_CHALLENGE_PREFIX, RedisKeys.PASSWORD_RESET_PREFIX);
        } catch (DataAccessException ex) {
            throw new LoginSessionStoreUnavailableException("자격 처리 저장소를 사용할 수 없다", ex);
        }
        if (result == null) {
            throw new LoginSessionStoreUnavailableException("자격 처리 결과를 확인할 수 없다", null);
        }
        // 코드는 credential_change.lua 머리말과 같다. 모르는 값(자료형 오류 -2 포함)은 실패로 본다(롤백).
        long code = result;
        if (code == 1L) {
            return Result.APPLIED;
        }
        if (code == -1L) {
            return Result.CURRENT_SESSION_MISSING;
        }
        if (code == -3L) {
            return Result.TOKEN_INVALID;
        }
        throw new LoginSessionStoreUnavailableException("자격 처리 결과를 해석할 수 없다", null);
    }
}
