package com.yhs.livestreaming.member.app.login;

import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import com.yhs.livestreaming.member.app.session.RefreshTokenRecord;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OTP 로그인 완료 뒤 이전 로그인 세션 폐기(MB-W19, MB-D041). 새 세션 저장 트랜잭션이 커밋된 뒤, 새 인증 쿠키를 쓰기 전에
 * 부른다(호출 시점은 {@link LoginCompletionService}가 맡는다).
 * <ul>
 *     <li>대상: 요청 쿠키가 증명하는 sid뿐이다. Access 주체의 sid와 Refresh 해시로 찾은 sid(USED 포함)를 모으고, 중복을 빼며,
 *     새로 발급한 sid는 뺀다. 다른 기기의 세션은 건드리지 않는다.</li>
 *     <li>폐기는 sid마다 소유 회원 확인 뒤 한다({@link LoginSessionStore#revoke}). 새로 로그인한 회원과 소유자가 달라도
 *     폐기한다. {@code NOT_FOUND}·{@code MEMBER_MISMATCH}는 정상 결과다.</li>
 *     <li>best-effort: 이 메서드는 예외를 던지지 않는다. Refresh 탐색이 실패해도 Access sid는 폐기하고, sid 하나의 폐기가
 *     실패해도 나머지를 진행한다. 실패·결과 미확인은 경로와 예외 클래스 이름만 WARN으로 남기고(sid·토큰·회원 정보 미기록)
 *     자동 재시도하지 않는다. 남는 위험은 MB-D041 ⑤.</li>
 * </ul>
 * 대상 찾기 규칙(Access 주체 + Refresh 해시, USED 포함, 소유자 확인 폐기)은 {@link LogoutService}와 같다(MB-D022). 한쪽 규칙을
 * 바꾸면 다른 쪽도 확인한다. 로그아웃은 실패를 전파하고(503) 여기서는 삼킨다는 점만 다르다.
 */
public class PreviousSessionRevoker {

    private static final Logger log = LoggerFactory.getLogger(PreviousSessionRevoker.class);

    private final LoginSessionStore sessions;

    public PreviousSessionRevoker(LoginSessionStore sessions) {
        this.sessions = sessions;
    }

    public void revokeQuietly(PreviousSession previous, String newSessionId) {
        Map<String, Target> targets = new LinkedHashMap<>();
        if (previous.access() != null) {
            targets.put(previous.access().sessionId(), new Target(previous.access().memberId(), Path.ACCESS));
        }
        findRefresh(previous.refreshToken())
                .ifPresent(found -> targets.putIfAbsent(found.sessionId(), new Target(found.memberId(), Path.REFRESH)));
        targets.remove(newSessionId);
        targets.forEach(this::revoke);
    }

    private Optional<RefreshTokenRecord> findRefresh(String rawRefreshToken) {
        if (!RandomTokens.isWellFormed(rawRefreshToken)) {
            return Optional.empty();
        }
        try {
            return sessions.findRefresh(RandomTokens.sha256Hex(rawRefreshToken));
        } catch (RuntimeException ex) {
            warn("탐색", Path.REFRESH, ex);
            return Optional.empty();
        }
    }

    private void revoke(String sessionId, Target target) {
        try {
            sessions.revoke(sessionId, target.memberId());
        } catch (RuntimeException ex) {
            warn("폐기", target.path(), ex);
        }
    }

    private static void warn(String step, Path path, RuntimeException ex) {
        log.warn("로그인 완료 뒤 이전 세션 {}에 실패했다(로그인은 성공): path={}, cause={}", step, path,
                ex.getClass().getSimpleName());
    }

    private enum Path {
        ACCESS,
        REFRESH
    }

    private record Target(long memberId, Path path) {
    }
}
