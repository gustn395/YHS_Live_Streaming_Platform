"""oidc_stub_check 테스트. 원본: docs/frontend/decisions.md FE-D072, 기준 수치는 docs/frontend/test-spec.md FE-T072.

기준은 로그인 성공 수가 아니라 실제 OIDC 프로토콜 호출이다. 통계 파일은 스텁(frontend/e2e/support/oidcStub.ts)이
기동할 때 0으로 초기화하고 요청마다 원자적으로 다시 쓴다. 통계에는 횟수만 있고 실제 값(Token·Code 등)은 없다.
"""

import contextlib
import io
import json
import os
import shutil
import tempfile
import unittest

import oidc_stub_check as oc

MINIMUMS = {"authorization_ok": 3, "authorization_denied": 1, "token_ok": 2, "jwks_ok": 1}
GOOD = {"authorization_ok": 3, "authorization_denied": 1, "token_ok": 2, "jwks_ok": 1, "health": 4, "unexpected": 0}


def stats(**overrides):
    data = dict(GOOD)
    data.update(overrides)
    return data


class CheckTest(unittest.TestCase):
    def test_minimums_met_passes(self):
        self.assertTrue(oc.check(stats(), MINIMUMS).passed)

    def test_more_than_minimum_passes(self):
        # JWKS는 Backend 캐시 만료·새 kid로 다시 받을 수 있어 상한을 두지 않는다
        self.assertTrue(oc.check(stats(jwks_ok=3, authorization_ok=5, token_ok=4), MINIMUMS).passed)

    def test_each_minimum_is_enforced(self):
        for key, minimum in MINIMUMS.items():
            r = oc.check(stats(**{key: minimum - 1}), MINIMUMS)
            self.assertFalse(r.passed, key)
            self.assertIn(f"{key} 부족", r.problems)

    def test_unexpected_request_fails(self):
        r = oc.check(stats(unexpected=1), MINIMUMS)
        self.assertFalse(r.passed)
        self.assertIn("예상 밖 요청 있음", r.problems)

    def test_health_is_not_counted(self):
        self.assertFalse(oc.check(stats(authorization_ok=0, health=10), MINIMUMS).passed)

    def test_malformed_stats_fail(self):
        for bad in (None, [], {}, {k: v for k, v in GOOD.items() if k != "jwks_ok"},
                    stats(token_ok="2"), stats(token_ok=-1), stats(token_ok=True), stats(unexpected=0.0)):
            self.assertFalse(oc.check(bad, MINIMUMS).passed, bad)

    def test_minimums_must_be_positive(self):
        for key in MINIMUMS:
            self.assertFalse(oc.check(stats(), dict(MINIMUMS, **{key: 0})).passed, key)


class MainTest(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        self.addCleanup(shutil.rmtree, self.dir, True)
        self.summary = os.path.join(self.dir, "summary")

    def run_main(self, args):
        buf = io.StringIO()
        with contextlib.redirect_stdout(buf), contextlib.redirect_stderr(buf):
            code = oc.main(args, env={"GITHUB_STEP_SUMMARY": self.summary})
        return code, buf.getvalue()

    def stats_file(self, data, raw=False):
        path = os.path.join(self.dir, "stats.json")
        with open(path, "w", encoding="utf-8") as f:
            f.write(data if raw else json.dumps(data))
        return path

    def args(self, path, **overrides):
        values = {"authorization": "3", "denied": "1", "token": "2", "jwks": "1"}
        values.update(overrides)
        return ["--stats-file", path, "--min-authorization", values["authorization"],
                "--min-denied", values["denied"], "--min-token", values["token"], "--min-jwks", values["jwks"]]

    def test_pass(self):
        code, out = self.run_main(self.args(self.stats_file(stats())))
        self.assertEqual(code, 0)
        self.assertIn("token_ok=2", out)

    def test_shortfall_fails(self):
        code, out = self.run_main(self.args(self.stats_file(stats(token_ok=1))))
        self.assertEqual(code, 1)
        self.assertIn("token_ok 부족", out)

    def test_missing_file_fails(self):
        code, _ = self.run_main(self.args(os.path.join(self.dir, "none")))
        self.assertEqual(code, 1)

    def test_invalid_json_fails(self):
        code, _ = self.run_main(self.args(self.stats_file("{oops", raw=True)))
        self.assertEqual(code, 1)

    def test_bad_minimum_fails(self):
        path = self.stats_file(stats())
        for value in ("", "x", "-1", "0"):
            code, _ = self.run_main(self.args(path, jwks=value))
            self.assertEqual(code, 1, value)

    def test_missing_argument_fails(self):
        code, _ = self.run_main(["--stats-file", self.stats_file(stats())])
        self.assertEqual(code, 1)

    def test_output_has_counts_only(self):
        code, out = self.run_main(self.args(self.stats_file(stats(extra="::secret-code"))))
        self.assertEqual(code, 0)
        self.assertNotIn("::secret-code", out)
        with open(self.summary, encoding="utf-8") as f:
            text = f.read()
        self.assertIn("| Token 정상 교환 | 2 |", text)
        self.assertNotIn("::secret-code", text)


if __name__ == "__main__":
    unittest.main()
