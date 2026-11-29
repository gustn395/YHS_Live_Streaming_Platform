package com.yhs.livestreaming.member.app.login;

import java.util.Optional;
import com.yhs.livestreaming.member.app.password.CredentialFingerprint;
import com.yhs.livestreaming.global.auth.LoginSessionStoreUnavailableException;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.security.jwt.AccessTokenIssuer;
import com.yhs.livestreaming.global.security.jwt.IssuedAccessToken;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.MemberRepository;
import com.yhs.livestreaming.member.app.session.LoginSessionStore;
import com.yhs.livestreaming.member.app.session.LoginSessionStore.CreateResult;
import com.yhs.livestreaming.member.app.session.NewLoginSession;
import com.yhs.livestreaming.member.app.otp.VerifiedOtp;
import com.yhs.livestreaming.member.app.session.RandomTokens;
import com.yhs.livestreaming.member.app.oauth.GoogleAccountRepository;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.Member;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * OTP 최종 인증 뒤 로그인 완료(MB-W08, MB-D003, MB-D011~D014).
 *
 * <p>순서와 중간 실패:
 * <ol>
 *     <li>회원 재조회·상태 재확인: 없음·PENDING 만료 → 401, DISABLED → 403(토큰 없음).</li>
 *     <li>PENDING이면 조건부 활성화 UPDATE(PENDING이고 만료 전일 때만). 0행이면 다시 조회해 ACTIVE일 때만 계속한다.</li>
 *     <li>Session ID·Refresh Token 생성 → Access Token 서명(메모리) → 세션·Refresh 해시 원자 저장. 키 충돌이면 새 값으로
 *     한 번 더, 저장 실패·결과 미확인이면 예외(인증 쿠키 미발급).</li>
 * </ol>
 * Challenge는 이 단계 전에 이미 소비됐다. 여기서 실패하면 회원은 다시 로그인해야 한다(활성화는 OTP로 이메일 소유가 확인된 뒤라
 * 남아도 정당하다).
 *
 * <p>세션 저장은 LOCAL·GOOGLE 모두 회원 행 배타 잠금 트랜잭션 안에서 한다(MB-D035 ③, MB-D040 ①): 잠금으로 다시 읽은 상태·
 * (GOOGLE은 이메일)·role만 믿는다. 인증 쿠키는 이 트랜잭션이 커밋된 뒤에만 발급된다(호출자가 반환값으로 쿠키를 쓴다).
 *
 * <p>커밋 실패 보상(MB-D040 ③): 새 sid는 {@code session_create}를 부르기 <b>전에</b> 보상 대상으로 기록한다. 그래서 저장 결과를
 * 확인하지 못한 경우(예외)와 저장 뒤 커밋이 실패하거나 결과를 확인하지 못한 경우 모두 그 sid를 소유 회원 확인 뒤 폐기한다. 명시적
 * 충돌(COLLISION)이면 아무것도 쓰지 않았으므로 그 sid를 대상에서 빼고 폐기하지 않는다(그 sid의 기존 세션을 지우지 않는다). 같은
 * 회원의 다른 세션은 건드리지 않는다. 보상이 실패해도 WARN만 남기고(sid·토큰 미기록) 처음 예외를 그대로 던진다. 남는 위험: 결과를
 * 확인하지 못한 Redis 명령이 보상 폐기보다 늦게 실행되면 쿠키 없는 세션이 절대 만료까지 남을 수 있다(토큰은 응답으로 나가지 않아
 * 쓸 수 없다).
 *
 * <p>이전 세션 폐기(MB-D041): 잠금 트랜잭션이 정상으로 끝난 뒤(커밋 완료, 이 서비스와 호출자에는 바깥 트랜잭션이 없다) 요청
 * 쿠키가 증명하는 이전 sid를 {@link PreviousSessionRevoker}로 폐기한다. 실패해도 로그인은 성공이고 쿠키는 그 뒤에 쓴다.
 */
public class LoginCompletionService {

    static final Duration SESSION_TTL = Duration.ofDays(7);

    private static final Logger log = LoggerFactory.getLogger(LoginCompletionService.class);

    private final MemberRepository members;
    private final LoginSessionStore sessions;
    private final AccessTokenIssuer accessTokens;
    private final Clock clock;
    private final GoogleAccountRepository googleAccounts;
    private final PreviousSessionRevoker previousSessions;

    public LoginCompletionService(MemberRepository members, LoginSessionStore sessions,
                                  AccessTokenIssuer accessTokens, Clock clock, GoogleAccountRepository googleAccounts,
                                  PreviousSessionRevoker previousSessions) {
        this.members = members;
        this.sessions = sessions;
        this.accessTokens = accessTokens;
        this.clock = clock;
        this.googleAccounts = googleAccounts;
        this.previousSessions = previousSessions;
    }

    public CompletedLogin complete(VerifiedOtp verified, PreviousSession previous) {
        Instant now = clock.instant();
        long memberId = verified.memberId();
        Member member = loginAllowed(members.findById(memberId), now);
        if (member.getAccountType() == AccountType.GOOGLE) {
            String deliveryEmail = verified.deliveryEmail();
            confirmGoogle(member, deliveryEmail, now);
            return completeLocked(memberId, now, locked -> completeGoogle(locked, deliveryEmail, now), previous);
        }
        requireSameCredential(member, verified);
        if (member.getAccountStatus() == AccountStatus.PENDING) {
            // 활성화는 잠금 밖에서 따로 커밋한다(만료 전 PENDING 조건부 UPDATE). OTP로 이메일 소유가 확인됐으므로 뒤의 세션
            // 저장이 실패해도 활성화는 남는다(다시 로그인하면 된다, MB-D035 ③)
            int rows = members.activatePending(memberId, now.minus(Member.PENDING_TTL), now);
            if (rows != 1) {
                Member reloaded = loginAllowed(members.findById(memberId), now);
                if (reloaded.getAccountStatus() != AccountStatus.ACTIVE) {
                    throw rejected(MemberErrorCode.LOGIN_FAILED);
                }
            }
        }
        return completeLocked(memberId, now, locked -> completeLocal(locked, verified, now), previous);
    }

    /**
     * 회원 행 잠금 트랜잭션에서 {@code recheck}로 다시 확인한 회원에게 세션을 저장하고, 트랜잭션이 예외로 끝나면 저장했을 수 있는
     * 새 세션을 보상 폐기한다(MB-D040 ③). 트랜잭션이 정상으로 끝나면(커밋 완료) 요청 쿠키가 증명하는 이전 세션을 best-effort로
     * 폐기한다(MB-D041 ②). 실패 경로에서는 이전 세션을 건드리지 않는다.
     */
    private CompletedLogin completeLocked(long memberId, Instant now,
                                          Function<Optional<Member>, Member> recheck, PreviousSession previous) {
        List<String> candidates = new ArrayList<>();
        IssuedSession issued;
        try {
            issued = members.withLockedMember(memberId, locked -> {
                Member member = recheck.apply(locked);
                return issueSession(member.getId(), member.getRole().name(), now, candidates);
            });
        } catch (RuntimeException ex) {
            compensate(candidates, memberId);
            throw ex;
        }
        previousSessions.revokeQuietly(previous, issued.sessionId());
        return issued.login();
    }

    /** 잠금 트랜잭션에서 저장한 새 세션: 응답에 쓸 로그인 결과와 이전 세션 폐기에서 뺄 새 sid. */
    private record IssuedSession(CompletedLogin login, String sessionId) {
    }

    private void compensate(List<String> candidates, long memberId) {
        for (String sessionId : candidates) {
            try {
                sessions.revoke(sessionId, memberId);
            } catch (RuntimeException ex) {
                log.warn("로그인 완료 실패 뒤 새 세션 보상 폐기에 실패했다: memberId={}, cause={}", memberId,
                        ex.getClass().getSimpleName());
            }
        }
    }

    /**
     * GOOGLE(MB-D040 ①): 회원 행 배타 잠금으로 다시 읽은 값만 믿는다. GOOGLE·ACTIVE이고 회원 이메일이 이번 Challenge의 수신 주소와
     * 같을 때만 세션을 저장한다(아니면 401, DISABLED는 403). 비밀번호 자격 지문은 비교하지 않는다.
     */
    private Member completeGoogle(Optional<Member> locked, String deliveryEmail, Instant now) {
        Member member = loginAllowed(locked, now);
        if (member.getAccountType() != AccountType.GOOGLE || member.getAccountStatus() != AccountStatus.ACTIVE
                || !member.getEmail().equals(deliveryEmail)) {
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
        return member;
    }

    /**
     * LOCAL(MB-D035 ③): 회원 행 배타 잠금으로 다시 읽은 값만 믿는다. LOCAL·ACTIVE이고 현재 해시의 지문이 Challenge 지문과 같을
     * 때만 세션을 저장한다. 활성화가 먼저 커밋돼 ACTIVE가 된 뒤 비밀번호가 재설정됐어도 여기서 거부된다. 비밀번호 변경·재설정의
     * UPDATE는 이 트랜잭션이 끝날 때까지 기다리므로, 여기서 만든 세션은 변경 쪽 자격 Lua가 색인으로 찾아 폐기한다.
     */
    private Member completeLocal(Optional<Member> locked, VerifiedOtp verified, Instant now) {
        Member member = loginAllowed(locked, now);
        if (member.getAccountType() != AccountType.LOCAL || member.getAccountStatus() != AccountStatus.ACTIVE) {
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
        requireSameCredential(member, verified);
        return member;
    }

    private static void requireSameCredential(Member member, VerifiedOtp verified) {
        String expected = verified.credentialFingerprint();
        if (expected == null || !expected.equals(CredentialFingerprint.of(member.getPasswordHash()))) {
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
    }

    /**
     * GOOGLE(MB-D025): OTP를 받은 주소(Challenge의 수신 주소)가 이제 서비스가 확인한 이메일이다. PENDING은 활성화와 함께,
     * ACTIVE는 바뀐 경우에만 회원·연결 행 이메일을 같은 트랜잭션으로 갱신한다. 조건부 갱신이 0행이면 상태를 다시 확인한다.
     * 갱신 뒤 로그인 세션 저장이 실패하면 LOCAL 활성화와 같이 DB 변경은 남고 인증 쿠키는 발급하지 않는다(다시 로그인).
     */
    private Member confirmGoogle(Member member, String deliveryEmail, Instant now) {
        long memberId = member.getId();
        if (deliveryEmail == null || deliveryEmail.isBlank()) {
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
        if (member.getAccountStatus() == AccountStatus.PENDING) {
            if (googleAccounts.activatePending(memberId, deliveryEmail, now.minus(Member.PENDING_TTL), now) == 1) {
                return active(loginAllowed(members.findById(memberId), now));
            }
            member = active(loginAllowed(members.findById(memberId), now));
        }
        if (!deliveryEmail.equals(member.getEmail())
                && googleAccounts.updateActiveEmail(memberId, deliveryEmail, now) != 1) {
            active(loginAllowed(members.findById(memberId), now));
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
        return member;
    }

    private static Member active(Member member) {
        if (member.getAccountStatus() != AccountStatus.ACTIVE) {
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
        return member;
    }

    private IssuedSession issueSession(long memberId, String role, Instant now, List<String> candidates) {
        Instant expiresAt = now.plus(SESSION_TTL);
        for (int attempt = 0; attempt < 2; attempt++) {
            String sessionId = RandomTokens.newToken();
            String refreshToken = RandomTokens.newToken();
            IssuedAccessToken accessToken = accessTokens.issue(memberId, role, sessionId, expiresAt);
            candidates.add(sessionId); // 결과를 확인하지 못해도 보상 대상이 남도록 저장 호출 전에 기록한다
            CreateResult result = sessions.create(
                    new NewLoginSession(sessionId, memberId, RandomTokens.sha256Hex(refreshToken), expiresAt));
            if (result == CreateResult.CREATED) {
                return new IssuedSession(new CompletedLogin(memberId, role, accessToken, refreshToken, expiresAt),
                        sessionId);
            }
            candidates.remove(sessionId); // 명시적 충돌: 아무것도 쓰지 않았다. 그 sid의 기존 세션은 지우지 않는다
        }
        throw new LoginSessionStoreUnavailableException("로그인 세션 키 충돌이 반복됐다", null);
    }

    private static Member loginAllowed(Optional<Member> found, Instant now) {
        Member member = found.orElseThrow(() -> rejected(MemberErrorCode.LOGIN_FAILED));
        if (member.getAccountStatus() == AccountStatus.DISABLED) {
            throw rejected(MemberErrorCode.ACCOUNT_DISABLED);
        }
        if (member.isPendingExpired(now)) {
            throw rejected(MemberErrorCode.LOGIN_FAILED);
        }
        return member;
    }

    private static BusinessException rejected(MemberErrorCode code) {
        return new BusinessException(code, code.detail());
    }
}
