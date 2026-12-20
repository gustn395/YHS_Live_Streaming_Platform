package com.yhs.livestreaming.member;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;
import testsupport.AppIntegrationTest;

/** MB-T060: 내 정보 API Spec이 실제 동작과 맞는다(MB-D028, G-D008). 실제 응답은 MemberProfileApiIntegrationTest가 확인한다. */
@SpringBootTest(properties = {"springdoc.api-docs.enabled=true", "springdoc.swagger-ui.enabled=true"})
@AutoConfigureMockMvc
@AppIntegrationTest
class MemberOpenApiIntegrationTest {

    private static final String GET_ME = "$.paths['/api/v1/members/me'].get";
    private static final String PATCH_ME = "$.paths['/api/v1/members/me'].patch";
    private static final String PROBLEM = ".content['application/problem+json'].schema['$ref']";
    private static final String PROBLEM_REF = "#/components/schemas/ProblemDetail";

    @Autowired
    private MockMvc mockMvc;

    @Test
    void passwordChangeSpecDocumentsActualResponses() throws Exception { // MB-T082
        String change = "$.paths['/api/v1/members/me/password'].put";
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(change + ".tags[0]").value("Member"))
                // 쿠키와 CSRF가 모두 필요하다: 요구사항 객체 하나(MemberOpenApiConfig)
                .andExpect(jsonPath(change + ".security.length()").value(1))
                .andExpect(jsonPath(change + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(change + ".security[0].csrfHeader").exists())
                .andExpect(jsonPath(change + ".responses['204']").exists())
                .andExpect(jsonPath(change + ".responses['204'].content").doesNotExist())
                .andExpect(jsonPath(change + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(change + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(change + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(change + ".responses['409']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(change + ".responses['429']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(change + ".responses['503']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(change + ".parameters").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.PasswordChangeRequest.properties.currentPassword").exists())
                .andExpect(jsonPath("$.components.schemas.PasswordChangeRequest.properties.newPassword").exists());
    }

    @Test
    void myProfileSpecsDocumentActualResponses() throws Exception { // MB-T060
        mockMvc.perform(get("/v3/api-docs"))
                .andExpect(status().isOk())
                .andExpect(jsonPath(GET_ME + ".tags[0]").value("Member"))
                .andExpect(jsonPath(GET_ME + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(GET_ME + ".responses['200']").exists())
                .andExpect(jsonPath(GET_ME + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(GET_ME + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(GET_ME + ".responses['503']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(GET_ME + ".parameters").doesNotExist())
                .andExpect(jsonPath(PATCH_ME + ".tags[0]").value("Member"))
                // 쿠키와 CSRF가 모두 필요하다: 요구사항 객체 하나(MemberOpenApiConfig, module.md 내 정보 절)
                .andExpect(jsonPath(PATCH_ME + ".security.length()").value(1))
                .andExpect(jsonPath(PATCH_ME + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(PATCH_ME + ".security[0].csrfHeader").exists())
                .andExpect(jsonPath(GET_ME + ".security.length()").value(1))
                .andExpect(jsonPath(GET_ME + ".security[0].csrfHeader").doesNotExist())
                .andExpect(jsonPath(PATCH_ME + ".responses['200']").exists())
                .andExpect(jsonPath(PATCH_ME + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(PATCH_ME + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(PATCH_ME + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(PATCH_ME + ".responses['409']" + PROBLEM).value(PROBLEM_REF)) // MB-D055
                .andExpect(jsonPath(PATCH_ME + ".responses['409'].description",
                        org.hamcrest.Matchers.containsString("MEMBER_EXPECTED_MEMBER_MISMATCH")))
                .andExpect(jsonPath(PATCH_ME + ".responses['503']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(PATCH_ME + ".parameters").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.MemberProfileResponse.properties.memberId").exists())
                .andExpect(jsonPath("$.components.schemas.MemberProfileResponse.properties.username").exists())
                .andExpect(jsonPath("$.components.schemas.MemberProfileResponse.properties.accountStatus").exists())
                .andExpect(jsonPath("$.components.schemas.MemberProfileResponse.properties.passwordHash")
                        .doesNotExist())
                .andExpect(jsonPath("$.components.schemas.NicknameUpdateRequest.properties.nickname").exists())
                .andExpect(jsonPath("$.components.schemas.NicknameUpdateRequest.properties.expectedMemberId.type")
                        .value("integer"))
                .andExpect(jsonPath("$.components.schemas.NicknameUpdateRequest.required",
                        org.hamcrest.Matchers.hasItem("expectedMemberId")))
                .andExpect(jsonPath("$.components.schemas.NicknameUpdateRequest.properties.username")
                        .doesNotExist());
    }

    @Test
    void withdrawalSpecsDocumentActualResponses() throws Exception { // MB-T127, MB-D045·MB-D046
        String otp = "$.paths['/api/v1/members/me/withdrawal/otp'].post";
        String withdraw = "$.paths['/api/v1/members/me/withdrawal'].post";
        var result = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        for (String operation : new String[] {otp, withdraw}) {
            // 쿠키와 CSRF가 모두 필요하다: 요구사항 객체 하나(MemberOpenApiConfig)
            result.andExpect(jsonPath(operation + ".tags[0]").value("Member"))
                    .andExpect(jsonPath(operation + ".security.length()").value(1))
                    .andExpect(jsonPath(operation + ".security[0].accessTokenCookie").exists())
                    .andExpect(jsonPath(operation + ".security[0].csrfHeader").exists())
                    .andExpect(jsonPath(operation + ".parameters").doesNotExist());
        }
        result.andExpect(jsonPath(otp + ".responses['202']").exists());
        for (String code : new String[] {"400", "401", "403", "429", "503"}) {
            result.andExpect(jsonPath(otp + ".responses['" + code + "']" + PROBLEM).value(PROBLEM_REF));
        }
        result.andExpect(jsonPath(withdraw + ".responses['204']").exists())
                .andExpect(jsonPath(withdraw + ".responses['204'].content").doesNotExist());
        for (String code : new String[] {"400", "401", "403", "409", "429", "503"}) {
            result.andExpect(jsonPath(withdraw + ".responses['" + code + "']" + PROBLEM).value(PROBLEM_REF));
        }
        result.andExpect(jsonPath("$.components.schemas.WithdrawalRequest.properties.password").exists())
                .andExpect(jsonPath("$.components.schemas.WithdrawalRequest.properties.otp").exists())
                .andExpect(jsonPath("$.components.schemas.WithdrawalRequest.properties.exactlyOneProof").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.WithdrawalOtpResponse.properties.otpExpiresAt").exists());
    }

    @Test
    void adminAndLogoutAllSpecsDocumentActualResponses() throws Exception { // MB-T099
        String list = "$.paths['/api/v1/admin/members'].get";
        String one = "$.paths['/api/v1/admin/members/{memberId}'].get";
        String status = "$.paths['/api/v1/admin/members/{memberId}/status'].put";
        String role = "$.paths['/api/v1/admin/members/{memberId}/role'].put";
        String logoutAll = "$.paths['/api/v1/members/me/sessions/revoke-all'].post";
        var result = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        for (String read : new String[] {list, one}) {
            result.andExpect(jsonPath(read + ".tags[0]").value("Admin Member"))
                    .andExpect(jsonPath(read + ".security.length()").value(1))
                    .andExpect(jsonPath(read + ".security[0].accessTokenCookie").exists())
                    .andExpect(jsonPath(read + ".security[0].csrfHeader").doesNotExist())
                    .andExpect(jsonPath(read + ".responses['200']").exists())
                    .andExpect(jsonPath(read + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                    .andExpect(jsonPath(read + ".responses['403']" + PROBLEM).value(PROBLEM_REF));
        }
        result.andExpect(jsonPath(list + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(list + ".parameters[?(@.name == 'username')]").exists())
                .andExpect(jsonPath(list + ".parameters[?(@.name == 'status')]").exists())
                .andExpect(jsonPath(one + ".responses['404']" + PROBLEM).value(PROBLEM_REF));
        for (String change : new String[] {status, role}) {
            // 쿠키와 CSRF가 모두 필요하다: 요구사항 객체 하나(MemberOpenApiConfig)
            result.andExpect(jsonPath(change + ".tags[0]").value("Admin Member"))
                    .andExpect(jsonPath(change + ".security.length()").value(1))
                    .andExpect(jsonPath(change + ".security[0].accessTokenCookie").exists())
                    .andExpect(jsonPath(change + ".security[0].csrfHeader").exists())
                    .andExpect(jsonPath(change + ".responses['200']").exists());
            for (String code : new String[] {"400", "401", "403", "404", "409", "500", "503"}) {
                result.andExpect(jsonPath(change + ".responses['" + code + "']" + PROBLEM).value(PROBLEM_REF));
            }
        }
        result.andExpect(jsonPath(logoutAll + ".tags[0]").value("Member"))
                .andExpect(jsonPath(logoutAll + ".security.length()").value(1))
                .andExpect(jsonPath(logoutAll + ".security[0].accessTokenCookie").exists())
                .andExpect(jsonPath(logoutAll + ".security[0].csrfHeader").exists())
                .andExpect(jsonPath(logoutAll + ".responses['204']").exists())
                .andExpect(jsonPath(logoutAll + ".responses['401']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(logoutAll + ".responses['403']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(logoutAll + ".responses['503']" + PROBLEM).value(PROBLEM_REF))
                .andExpect(jsonPath(logoutAll + ".parameters").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.AdminMemberResponse.properties.email").exists())
                .andExpect(jsonPath("$.components.schemas.AdminMemberResponse.properties.createdAt").exists())
                .andExpect(jsonPath("$.components.schemas.AdminMemberResponse.properties.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.components.schemas.AdminMemberPageResponse.properties.totalElements").exists())
                .andExpect(jsonPath("$.components.schemas.AdminStatusChangeRequest.properties.reason").exists())
                .andExpect(jsonPath("$.components.schemas.AdminRoleChangeRequest.properties.role").exists());
    }

    @Test
    void expectedMemberIdIsARequiredBodyFieldWithDocumentedErrors() throws Exception { // MB-T132, MB-D048
        String logoutAll = "$.paths['/api/v1/members/me/sessions/revoke-all'].post";
        String otp = "$.paths['/api/v1/members/me/withdrawal/otp'].post";
        String withdraw = "$.paths['/api/v1/members/me/withdrawal'].post";
        var result = mockMvc.perform(get("/v3/api-docs")).andExpect(status().isOk());
        for (String operation : new String[] {logoutAll, otp, withdraw}) {
            result.andExpect(jsonPath(operation + ".requestBody.required").value(true))
                    .andExpect(jsonPath(operation + ".requestBody.content['application/json'].schema['$ref']").exists())
                    .andExpect(jsonPath(operation + ".responses['400']" + PROBLEM).value(PROBLEM_REF))
                    .andExpect(jsonPath(operation + ".responses['409']" + PROBLEM).value(PROBLEM_REF))
                    .andExpect(jsonPath(operation + ".responses['409'].description")
                            .value(org.hamcrest.Matchers.containsString("MEMBER_EXPECTED_MEMBER_MISMATCH")));
        }
        for (String schema : new String[] {"ExpectedMemberRequest", "WithdrawalRequest"}) {
            String base = "$.components.schemas." + schema;
            result.andExpect(jsonPath(base + ".required").value(org.hamcrest.Matchers.hasItem("expectedMemberId")))
                    .andExpect(jsonPath(base + ".properties.expectedMemberId.type").value("integer"))
                    .andExpect(jsonPath(base + ".properties.expectedMemberId.format").value("int64"));
        }
    }
}
