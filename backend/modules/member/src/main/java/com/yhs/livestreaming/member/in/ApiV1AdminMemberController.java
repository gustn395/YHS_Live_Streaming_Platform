package com.yhs.livestreaming.member.in;

import com.yhs.livestreaming.global.auth.AuthenticatedMember;
import com.yhs.livestreaming.global.auth.CurrentMember;
import com.yhs.livestreaming.member.app.admin.AdminMemberChangeService;
import com.yhs.livestreaming.member.app.admin.AdminMemberQueryService;
import com.yhs.livestreaming.member.app.admin.AdminMemberSearch;
import com.yhs.livestreaming.member.domain.AccountStatus;
import com.yhs.livestreaming.member.domain.AccountType;
import com.yhs.livestreaming.member.domain.MemberRole;
import com.yhs.livestreaming.member.in.dto.AdminMemberPageResponse;
import com.yhs.livestreaming.member.in.dto.AdminMemberResponse;
import com.yhs.livestreaming.member.in.dto.AdminRoleChangeRequest;
import com.yhs.livestreaming.member.in.dto.AdminStatusChangeRequest;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 회원 API(MB-W18, MB-D036~MB-D038). 경로 인가(ADMIN)는 global 보안 체인이 먼저 한다(G-D017). 변경 API의 요청 관리자는
 * 서비스가 잠금 안에서 다시 확인한다(MB-D037). 응답은 {@code Cache-Control: no-store}이고 이메일·검색어·사유는 로그에 남기지
 * 않는다.
 */
@RestController
@RequestMapping("/api/v1/admin/members")
public class ApiV1AdminMemberController implements ApiV1AdminMemberSpec {

    private final AdminMemberQueryService queryService;
    private final AdminMemberChangeService changeService;

    ApiV1AdminMemberController(AdminMemberQueryService queryService, AdminMemberChangeService changeService) {
        this.queryService = queryService;
        this.changeService = changeService;
    }

    @Override
    @GetMapping
    public ResponseEntity<AdminMemberPageResponse> search(@RequestParam(required = false) Integer page,
                                                          @RequestParam(required = false) Integer size,
                                                          @RequestParam(required = false) AccountStatus status,
                                                          @RequestParam(required = false) MemberRole role,
                                                          @RequestParam(required = false) AccountType accountType,
                                                          @RequestParam(required = false) String username,
                                                          @RequestParam(required = false) String email) {
        return noStore(AdminMemberPageResponse.from(queryService.search(
                new AdminMemberSearch(page, size, status, role, accountType, username, email))));
    }

    @Override
    @GetMapping("/{memberId}")
    public ResponseEntity<AdminMemberResponse> get(@PathVariable long memberId) {
        return noStore(AdminMemberResponse.from(queryService.get(memberId)));
    }

    @Override
    @PutMapping("/{memberId}/status")
    public ResponseEntity<AdminMemberResponse> changeStatus(@CurrentMember AuthenticatedMember me,
                                                            @PathVariable long memberId,
                                                            @Valid @RequestBody AdminStatusChangeRequest request) {
        return noStore(AdminMemberResponse.from(
                changeService.changeStatus(me.memberId(), memberId, request.status(), request.reason())));
    }

    @Override
    @PutMapping("/{memberId}/role")
    public ResponseEntity<AdminMemberResponse> changeRole(@CurrentMember AuthenticatedMember me,
                                                          @PathVariable long memberId,
                                                          @Valid @RequestBody AdminRoleChangeRequest request) {
        return noStore(AdminMemberResponse.from(
                changeService.changeRole(me.memberId(), memberId, request.role(), request.reason())));
    }

    private static <T> ResponseEntity<T> noStore(T body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
