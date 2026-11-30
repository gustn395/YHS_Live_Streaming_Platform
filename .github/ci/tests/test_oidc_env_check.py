"""oidc_env_check 테스트. 원본: docs/frontend/decisions.md FE-D071 (5), 기대값 표는 docs/frontend/test-spec.md FE-T072.

Backend가 실제 Google로 서버 간 요청(token·JWKS)을 보내지 않게, Backend 기동 전에 Google 엔드포인트 설정이
OIDC 스텁의 Endpoint별 기대값과 정확히 같은지 확인한다. 접두사·대소문자·공백·끝 `/` 보정은 하지 않는다.
"""

import contextlib
import io
import unittest

import oidc_env_check as ec

BASE = "http://127.0.0.1:18098"
GOOD = {
    "OIDC_STUB_PORT": "18098",
    "MEMBER_OAUTH_PUBLIC_BASE_URL": "http://localhost:4173",
    "MEMBER_OAUTH_GOOGLE_AUTHORIZATIONURI": f"{BASE}/authorize",
    "MEMBER_OAUTH_GOOGLE_TOKENURI": f"{BASE}/token",
    "MEMBER_OAUTH_GOOGLE_JWKSETURI": f"{BASE}/jwks",
    "MEMBER_OAUTH_GOOGLE_ISSUERURI": BASE,
    "E2E_OIDC_STUB_URL": BASE,
    "OIDC_STUB_REDIRECT_URI": "http://localhost:4173/api/v1/auth/oauth2/code/google",
}


def env(**overrides):
    data = dict(GOOD)
    for key, value in overrides.items():
        if value is None:
            data.pop(key, None)
        else:
            data[key] = value
    return data


class CheckTest(unittest.TestCase):
    def test_exact_values_pass(self):
        self.assertEqual(ec.check(env()), [])

    def test_expected_values_follow_port_and_public_base(self):
        other = env(OIDC_STUB_PORT="19000", MEMBER_OAUTH_PUBLIC_BASE_URL="http://localhost:5173",
                    MEMBER_OAUTH_GOOGLE_AUTHORIZATIONURI="http://127.0.0.1:19000/authorize",
                    MEMBER_OAUTH_GOOGLE_TOKENURI="http://127.0.0.1:19000/token",
                    MEMBER_OAUTH_GOOGLE_JWKSETURI="http://127.0.0.1:19000/jwks",
                    MEMBER_OAUTH_GOOGLE_ISSUERURI="http://127.0.0.1:19000",
                    E2E_OIDC_STUB_URL="http://127.0.0.1:19000",
                    OIDC_STUB_REDIRECT_URI="http://localhost:5173/api/v1/auth/oauth2/code/google")
        self.assertEqual(ec.check(other), [])

    def test_near_miss_values_fail(self):
        cases = {
            "MEMBER_OAUTH_GOOGLE_TOKENURI": [f"{BASE}/token/", f"{BASE}/token?x=1", "http://localhost:18098/token",
                                             "https://127.0.0.1:18098/token", f"{BASE}/tokens", f" {BASE}/token",
                                             f"{BASE}/token ", "https://www.googleapis.com/oauth2/v4/token",
                                             f"{BASE}/TOKEN", ""],
            "MEMBER_OAUTH_GOOGLE_AUTHORIZATIONURI": [f"{BASE}/authorize/", "https://accounts.google.com/o/oauth2/v2/auth"],
            "MEMBER_OAUTH_GOOGLE_JWKSETURI": [f"{BASE}/jwks/", "https://www.googleapis.com/oauth2/v3/certs"],
            "MEMBER_OAUTH_GOOGLE_ISSUERURI": [f"{BASE}/", "https://accounts.google.com"],
            "E2E_OIDC_STUB_URL": [f"{BASE}/"],
            "OIDC_STUB_REDIRECT_URI": ["http://localhost:4173/api/v1/auth/oauth2/code/google/",
                                       "http://127.0.0.1:4173/api/v1/auth/oauth2/code/google"],
        }
        for name, values in cases.items():
            for value in values:
                self.assertEqual(ec.check(env(**{name: value})), [name], f"{name}={value!r}")

    def test_missing_variable_fails(self):
        for name in GOOD:
            if name in ("OIDC_STUB_PORT", "MEMBER_OAUTH_PUBLIC_BASE_URL"):
                continue
            self.assertEqual(ec.check(env(**{name: None})), [name], name)

    def test_bad_basis_fails(self):
        for port in (None, "", "x", "0", "65536", "-1", " 18098", "18098 ", "+18098", "1e3", "١٨٠٩٨"):
            self.assertIn("OIDC_STUB_PORT", ec.check(env(OIDC_STUB_PORT=port)), repr(port))
        for base in (None, "", "http://localhost:4173/"):
            self.assertIn("MEMBER_OAUTH_PUBLIC_BASE_URL", ec.check(env(MEMBER_OAUTH_PUBLIC_BASE_URL=base)), repr(base))

    def test_port_below_1024_fails_like_the_stub(self):
        # 스텁(readOidcStubConfig)과 같은 범위 1024~65535
        self.assertIn("OIDC_STUB_PORT", ec.check(env(OIDC_STUB_PORT="80")))
        self.assertIn("OIDC_STUB_PORT", ec.check(env(OIDC_STUB_PORT="1023")))

    def test_higher_priority_spring_sources_must_not_set_oauth(self):
        # SPRING_APPLICATION_JSON·JVM 옵션의 -D는 OS 환경변수보다 우선해 위 값을 덮어쓸 수 있다
        mail_only = '{"spring":{"mail":{"properties":{"mail.smtp.localhost":"localhost"}}}}'
        self.assertEqual(ec.check(env(SPRING_APPLICATION_JSON=mail_only)), [])
        for value in ('{"member":{"oauth":{"google":{"token-uri":"https://x"}}}}',
                      '{"member.oauth.google.token-uri":"https://x"}', '{"MEMBER":{"OAuth":{}}}', "{oops", "[]"):
            self.assertEqual(ec.check(env(SPRING_APPLICATION_JSON=value)), ["SPRING_APPLICATION_JSON"], value)
        for name in ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "JAVA_OPTS", "_JAVA_OPTIONS"):
            self.assertEqual(ec.check(env(**{name: "-Xmx512m"})), [], name)
            self.assertEqual(ec.check(env(**{name: "-Xmx512m -Dmember.oauth.google.token-uri=https://x"})), [name], name)

    def test_all_mismatches_are_reported(self):
        bad = env(MEMBER_OAUTH_GOOGLE_TOKENURI="x", MEMBER_OAUTH_GOOGLE_JWKSETURI="y")
        self.assertEqual(ec.check(bad), ["MEMBER_OAUTH_GOOGLE_TOKENURI", "MEMBER_OAUTH_GOOGLE_JWKSETURI"])


class MainTest(unittest.TestCase):
    def run_main(self, environment):
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(buf):
            code = ec.main(env=environment)
        return code, buf.getvalue()

    def test_pass(self):
        code, out = self.run_main(env())
        self.assertEqual(code, 0)
        self.assertIn("oidc-env-check: passed=True", out)

    def test_failure_prints_names_only(self):
        code, out = self.run_main(env(MEMBER_OAUTH_GOOGLE_TOKENURI="https://www.googleapis.com/oauth2/v4/token"))
        self.assertEqual(code, 1)
        self.assertIn("MEMBER_OAUTH_GOOGLE_TOKENURI", out)
        self.assertNotIn("googleapis", out)
        self.assertNotIn("127.0.0.1", out)


if __name__ == "__main__":
    unittest.main()
