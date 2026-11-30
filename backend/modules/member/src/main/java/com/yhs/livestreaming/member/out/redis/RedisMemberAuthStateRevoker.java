package com.yhs.livestreaming.member.out.redis;

import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.member.app.session.MemberAuthStateRevoker;
import java.util.List;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

/**
 * 회원 단위 인증 상태 정리(MB-D038, MB-D039, MB-D045 ④, MB-D046 ②). {@code member_auth_revoke.lua} 한 번으로 확인을 끝낸 뒤 범위에 따라 지운다.
 * Redis 오류·결과 미확인·모르는 결과(자료형 오류 -2 포함)는 {@link LoginSessionStoreUnavailableException}(503)으로 바꾼다.
 */
@Component
public class RedisMemberAuthStateRevoker implements MemberAuthStateRevoker {

    private static final DefaultRedisScript<Long> REVOKE = RedisLuaScripts.load("member_auth_revoke", Long.class);

    private final StringRedisTemplate redis;

    public RedisMemberAuthStateRevoker(StringRedisTemplate redis) {
        this.redis = redis;
    }

    @Override
    public void revoke(long memberId, Scope scope) {
        Long result;
        try {
            result = redis.execute(REVOKE,
                    List.of(RedisKeys.memberSessions(memberId), RedisKeys.otpMember(memberId, "current"),
                            RedisKeys.passwordResetMember(memberId, "current"),
                            RedisKeys.withdrawalOtp(memberId)),
                    scope.name(), Long.toString(memberId), RedisLoginSessionStore.SESSION_PREFIX,
                    RedisLoginSessionStore.REFRESH_PREFIX, RedisKeys.OTP_CHALLENGE_PREFIX, RedisKeys.PASSWORD_RESET_PREFIX);
        } catch (DataAccessException ex) {
            throw new LoginSessionStoreUnavailableException("인증 상태 정리 저장소를 사용할 수 없다", ex);
        }
        if (result == null) {
            throw new LoginSessionStoreUnavailableException("인증 상태 정리 결과를 확인할 수 없다", null);
        }
        if (result != 1L) {
            throw new LoginSessionStoreUnavailableException("인증 상태 정리 결과를 해석할 수 없다", null);
        }
    }
}
