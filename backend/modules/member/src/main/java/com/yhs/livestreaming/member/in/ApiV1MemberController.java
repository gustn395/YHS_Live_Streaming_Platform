package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.global.error.BusinessException;
import com.yhs.livestreaming.global.error.CommonErrorCode;
import com.yhs.livestreaming.global.security.csrf.CsrfTokenRenewer;
import com.yhs.livestreaming.member.app.MemberErrorCode;
import com.yhs.livestreaming.member.app.credential.NewPasswordRejectedException;
import com.yhs.livestreaming.member.app.credential.PasswordChangeService;
import com.yhs.livestreaming.member.app.login.LogoutAllService;
import com.yhs.livestreaming.member.app.profile.MemberProfile;
import com.yhs.livestreaming.member.app.profile.MemberProfileService;
import com.yhs.livestreaming.member.app.withdrawal.WithdrawalService;
import com.yhs.livestreaming.member.in.dto.ExpectedMemberRequest;
import com.yhs.livestreaming.member.in.dto.MemberProfileResponse;
import com.yhs.livestreaming.member.in.dto.NicknameUpdateRequest;
import com.yhs.livestreaming.member.in.dto.PasswordChangeRequest;
import com.yhs.livestreaming.member.in.dto.WithdrawalOtpResponse;
import com.yhs.livestreaming.member.in.dto.WithdrawalRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import java.time.Instant;
import java.util.function.Supplier;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 내 정보 API(MB-W15, MB-D028), 비밀번호 변경(MB-D033), 모든 기기 로그아웃(MB-D039), 회원 탈퇴(MB-D045·D046). 공개 경로가 아니므로 global 보안 체인이 Access 쿠키와 로그인 세션을 먼저 검증한다(G-D004,
 * G-D007). 계정 상태 때문에 세션을 폐기한 경우(401·403)에만 인증 쿠키를 지운다(Refresh와 같은 처리, MB-D020).
 */
@RestController
@RequestMapping("/api/v1/members")
public class ApiV1MemberController implements ApiV1MemberSpec {

    private final MemberProfileService profileService;
    private final PasswordChangeService passwordChangeService;
    private final LogoutAllService logoutAllService;
    private final WithdrawalService withdrawalService;
    private final AuthCookieWriter cookies;
    private final CsrfTokenRenewer csrfTokenRenewer;

    ApiV1MemberController(MemberProfileService profileService, PasswordChangeService passwordChangeService,
                          LogoutAllService logoutAllService, WithdrawalService withdrawalService,
                          AuthCookieWriter cookies, CsrfTokenRenewer csrfTokenRenewer) {
        this.profileService = profileService;
        this.passwordChangeService = passwordChangeService;
        this.logoutAllService = logoutAllService;
        this.withdrawalService = withdrawalService;
        this.cookies = cookies;
        this.csrfTokenRenewer = csrfTokenRenewer;
    }

    @Override
    @GetMapping("/me")
    public ResponseEntity<MemberProfileResponse> getMyProfile(@CurrentMember AuthenticatedMember me,
                                                              HttpServletResponse httpResponse) {
        return ResponseEntity.ok(MemberProfileResponse.from(
                clearingCookiesOnRevoke(httpResponse, () -> profileService.getMyProfile(me))));
    }

    @Override
    @PatchMapping("/me")
    public ResponseEntity<MemberProfileResponse> changeNickname(@CurrentMember AuthenticatedMember me,
                                                                @Valid @RequestBody NicknameUpdateRequest request,
                                                                HttpServletResponse httpResponse) {
        return ResponseEntity.ok(MemberProfileResponse.from(clearingCookiesOnRevoke(httpResponse,
                () -> profileService.changeNickname(me, request.expectedMemberId(), request.nickname()))));
    }

    /** 비밀번호 변경(MB-D033): 성공하면 204이고 이 브라우저의 쿠키·CSRF 토큰은 그대로다. 다른 세션은 서비스가 폐기한다. */
    @Override
    @PutMapping("/me/password")
    public ResponseEntity<Void> changePassword(@CurrentMember AuthenticatedMember me,
                                               @Valid @RequestBody PasswordChangeRequest request,
                                               HttpServletResponse httpResponse) {
        clearingCookiesOnRevoke(httpResponse, () -> {
            passwordChangeService.change(me, request.currentPassword(), request.newPassword());
            return null;
        });
        return ResponseEntity.noContent().build();
    }

    /**
     * 모든 기기 로그아웃(MB-D039): 이 브라우저를 포함한 모든 로그인 세션과 진행 중 OTP Challenge를 폐기하고, 인증 쿠키를 지우고 CSRF
     * 토큰을 새로 만든다(로그아웃과 같음, MB-D022·G-D014). 폐기에 실패하거나 예상 memberId가 다르면(409, MB-D048) 예외로 끝나
     * 쿠키·CSRF 토큰이 그대로 남는다.
     */
    @Override
    @PostMapping("/me/sessions/revoke-all")
    public ResponseEntity<Void> logoutAll(@CurrentMember AuthenticatedMember me,
                                          @Valid @RequestBody ExpectedMemberRequest request,
                                          HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        logoutAllService.logoutAll(me, request.expectedMemberId());
        cookies.clearAll(httpResponse);
        csrfTokenRenewer.renew(httpRequest, httpResponse);
        return ResponseEntity.noContent().build();
    }

    /** 탈퇴 인증 번호 발송(MB-D046 ①): GOOGLE 회원의 현재 이메일로 보내고 202와 만료 시각을 돌려준다. */
    @Override
    @PostMapping("/me/withdrawal/otp")
    public ResponseEntity<WithdrawalOtpResponse> issueWithdrawalOtp(@CurrentMember AuthenticatedMember me,
                                                                    @Valid @RequestBody ExpectedMemberRequest request,
                                                                    HttpServletResponse httpResponse) {
        Instant expiresAt = clearingCookiesOnRevoke(httpResponse,
                () -> withdrawalService.issueOtp(me, request.expectedMemberId()));
        return ResponseEntity.accepted().body(new WithdrawalOtpResponse(expiresAt));
    }

    /**
     * 회원 탈퇴(MB-D045): 본인 확인 뒤 탈퇴하고, 인증 쿠키를 지우고 CSRF 토큰을 새로 만든다(모든 기기 로그아웃과 같음, MB-D039).
     * 실패하면 예외로 끝나 쿠키·CSRF 토큰이 그대로 남는다(계정 상태 때문에 세션을 폐기한 401·403만 인증 쿠키를 지운다).
     */
    @Override
    @PostMapping("/me/withdrawal")
    public ResponseEntity<Void> withdraw(@CurrentMember AuthenticatedMember me,
                                         @Valid @RequestBody WithdrawalRequest request,
                                         HttpServletRequest httpRequest, HttpServletResponse httpResponse) {
        clearingCookiesOnRevoke(httpResponse, () -> {
            withdrawalService.withdraw(me, request.expectedMemberId(), request.password(), request.otp());
            return null;
        });
        cookies.clearAll(httpResponse);
        csrfTokenRenewer.renew(httpRequest, httpResponse);
        return ResponseEntity.noContent().build();
    }

    @ExceptionHandler(NewPasswordRejectedException.class)
    ResponseEntity<ProblemDetail> newPasswordRejected(NewPasswordRejectedException ex) {
        return NewPasswordProblems.of(ex);
    }

    private <T> T clearingCookiesOnRevoke(HttpServletResponse httpResponse, Supplier<T> call) {
        try {
            return call.get();
        } catch (BusinessException ex) {
            if (ex.errorCode() == MemberErrorCode.ACCOUNT_DISABLED || ex.errorCode() == CommonErrorCode.UNAUTHENTICATED) {
                cookies.clearTokens(httpResponse);
            }
            throw ex;
        }
    }
}
