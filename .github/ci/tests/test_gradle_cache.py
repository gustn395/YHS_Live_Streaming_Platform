"""gradle_cache 테스트. 원본: docs/testing/ci-gradle-cache.md 1장 Q3(키)·Q4(저장 직전 검사)·Q6(기존 basic 보조 키).

키 계산은 OS·아키텍처·Gradle 버전이 다르면 복원 범위가 섞이지 않아야 하고, 저장 직전 검사는 예상하지 못한 항목이 있으면
저장만 막을 수 있게 발견 항목을 돌려줘야 한다. 심볼릭 링크·FIFO 테스트는 만들 수 없는 환경(Windows 권한)에서 건너뛴다.
"""

import contextlib
import io
import os
import tempfile
import unittest

import gradle_cache as gc

PROPS = (
    "distributionBase=GRADLE_USER_HOME\n"
    "distributionUrl=https\\://services.gradle.org/distributions/gradle-9.9.2-bin.zip\n"
)
ENV = {"RUNNER_OS": "Linux", "RUNNER_ARCH": "X64", "GRADLE_USER_HOME": "/home/runner/.gradle"}


def write(path, text):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        f.write(text)


class RepoFixture(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = self._tmp.name
        write(os.path.join(self.root, "backend/gradle/wrapper/gradle-wrapper.properties"), PROPS)
        write(os.path.join(self.root, "backend/gradle/libs.versions.toml"), "[versions]\n")
        write(os.path.join(self.root, "backend/settings.gradle.kts"), "rootProject.name = \"x\"\n")
        write(os.path.join(self.root, "backend/modules/chat/build.gradle.kts"), "plugins {}\n")

    def tearDown(self):
        self._tmp.cleanup()


class GradleVersionTest(unittest.TestCase):
    def test_reads_version_from_distribution_url(self):
        self.assertEqual(gc.gradle_version(PROPS), "9.9.2")

    def test_reads_all_distribution_and_milestone(self):
        text = "distributionUrl=https\\://services.gradle.org/distributions/gradle-10.0-milestone-1-all.zip\n"
        self.assertEqual(gc.gradle_version(text), "10.0-milestone-1")

    def test_missing_url_is_error(self):
        with self.assertRaises(ValueError):
            gc.gradle_version("distributionBase=GRADLE_USER_HOME\n")

    def test_unexpected_url_is_error(self):
        with self.assertRaises(ValueError):
            gc.gradle_version("distributionUrl=https\\://example.com/gradle.zip\n")


class BuildFilesHashTest(RepoFixture):
    def test_same_files_same_hash(self):
        self.assertEqual(gc.build_files_hash(self.root), gc.build_files_hash(self.root))

    def test_module_build_script_change_changes_hash(self):
        before = gc.build_files_hash(self.root)
        write(os.path.join(self.root, "backend/modules/chat/build.gradle.kts"), "plugins { java }\n")
        self.assertNotEqual(before, gc.build_files_hash(self.root))

    def test_version_catalog_change_changes_hash(self):
        before = gc.build_files_hash(self.root)
        write(os.path.join(self.root, "backend/gradle/libs.versions.toml"), "[versions]\nx = \"1\"\n")
        self.assertNotEqual(before, gc.build_files_hash(self.root))

    def test_wrapper_change_changes_hash(self):
        before = gc.build_files_hash(self.root)
        write(os.path.join(self.root, "backend/gradle/wrapper/gradle-wrapper.properties"), PROPS + "retries=0\n")
        self.assertNotEqual(before, gc.build_files_hash(self.root))

    def test_build_output_and_dot_gradle_are_ignored(self):
        before = gc.build_files_hash(self.root)
        write(os.path.join(self.root, "backend/build/tmp/x.gradle.kts"), "a\n")
        write(os.path.join(self.root, "backend/.gradle/y.gradle.kts"), "b\n")
        write(os.path.join(self.root, "backend/modules/chat/build/z.gradle.kts"), "c\n")
        self.assertEqual(before, gc.build_files_hash(self.root))

    def test_non_build_file_is_ignored(self):
        before = gc.build_files_hash(self.root)
        write(os.path.join(self.root, "backend/modules/chat/src/main/java/A.java"), "class A {}\n")
        self.assertEqual(before, gc.build_files_hash(self.root))

    def test_renaming_script_changes_hash(self):
        before = gc.build_files_hash(self.root)
        os.rename(os.path.join(self.root, "backend/modules/chat/build.gradle.kts"),
                  os.path.join(self.root, "backend/modules/chat/other.gradle.kts"))
        self.assertNotEqual(before, gc.build_files_hash(self.root))

    def test_missing_wrapper_is_error(self):
        os.remove(os.path.join(self.root, "backend/gradle/wrapper/gradle-wrapper.properties"))
        with self.assertRaises(ValueError):
            gc.build_files_hash(self.root)


class ComputeTest(RepoFixture):
    def test_key_contains_os_arch_version_and_hash(self):
        r = gc.compute(self.root, ENV)
        prefix = "gradle-v1-Linux-X64-g9.9.2-"
        self.assertEqual(r["key"], prefix + gc.build_files_hash(self.root))
        self.assertEqual(r["restore_keys"][0], prefix)

    def test_paths_are_exactly_caches_then_wrapper(self):
        # 기존 basic 항목과 cache version이 같으려면 경로 문자열·순서가 같아야 한다(Q6).
        self.assertEqual(gc.compute(self.root, ENV)["paths"],
                         ["/home/runner/.gradle/caches", "/home/runner/.gradle/wrapper"])

    def test_legacy_basic_key_only_on_linux_x64_and_same_gradle(self):
        self.assertEqual(gc.compute(self.root, ENV)["restore_keys"][1:], [gc.LEGACY_BASIC_KEY])
        for env in ({**ENV, "RUNNER_ARCH": "ARM64"}, {**ENV, "RUNNER_OS": "macOS"}):
            self.assertEqual(gc.compute(self.root, env)["restore_keys"][1:], [])
        write(os.path.join(self.root, "backend/gradle/wrapper/gradle-wrapper.properties"),
              PROPS.replace("9.9.2", "9.10.0"))
        self.assertEqual(gc.compute(self.root, ENV)["restore_keys"][1:], [])

    def test_different_arch_has_different_prefix(self):
        a = gc.compute(self.root, ENV)["restore_keys"][0]
        b = gc.compute(self.root, {**ENV, "RUNNER_ARCH": "ARM64"})["restore_keys"][0]
        self.assertNotEqual(a, b)

    def test_bad_environment_is_error(self):
        bad = [
            {**ENV, "RUNNER_OS": ""},
            {**ENV, "RUNNER_ARCH": "X64\nkey=evil"},
            {**ENV, "RUNNER_OS": "Linux-x"},
            {**ENV, "GRADLE_USER_HOME": ""},
            {**ENV, "GRADLE_USER_HOME": "relative/.gradle"},
            {**ENV, "GRADLE_USER_HOME": "/home/runner/.gradle/"},
            {**ENV, "GRADLE_USER_HOME": "/home/runner/../.gradle"},
            {**ENV, "GRADLE_USER_HOME": "/home/runner/.gradle\n/etc"},
        ]
        for env in bad:
            with self.subTest(env=env), self.assertRaises(ValueError):
                gc.compute(self.root, env)
        env = {"RUNNER_OS": "Linux", "RUNNER_ARCH": "X64"}
        with self.assertRaises(ValueError):
            gc.compute(self.root, env)

    def test_missing_gradle_user_home_falls_back_to_gradle_default(self):
        # setup-gradle이 값을 내보내지 않으면 Gradle 기본값 ~/.gradle을 쓴다(키 계산이 조용히 건너뛰어지지 않게).
        env = {"RUNNER_OS": "Linux", "RUNNER_ARCH": "X64", "HOME": "/home/runner"}
        self.assertEqual(gc.compute(self.root, env)["paths"],
                         ["/home/runner/.gradle/caches", "/home/runner/.gradle/wrapper"])


class WriteOutputsTest(RepoFixture):
    def test_writes_single_and_multiline_outputs(self):
        out = os.path.join(self.root, "out.txt")
        r = gc.compute(self.root, ENV)
        gc.write_outputs(out, r)
        with open(out, encoding="utf-8") as f:
            text = f.read()
        self.assertIn(f"key={r['key']}\n", text)
        lines = text.splitlines()
        for name, values in (("restore-keys", r["restore_keys"]), ("paths", r["paths"])):
            start = next(i for i, line in enumerate(lines) if line.startswith(f"{name}<<"))
            delimiter = lines[start].split("<<", 1)[1]
            end = lines.index(delimiter, start + 1)
            self.assertEqual(lines[start + 1:end], values)
            self.assertTrue(delimiter and all(delimiter not in v for v in values))


class InspectFixture(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.home = os.path.join(self._tmp.name, "gh")
        for d in ("caches/9.9.2/kotlin-dsl", "caches/modules-2/files-2.1", "caches/jars-9",
                  "caches/transforms-4", "caches/journal-1", "wrapper/dists/gradle-9.9.2-bin/abc"):
            os.makedirs(os.path.join(self.home, d))
        write(os.path.join(self.home, "caches/modules-2/files-2.1/a.jar"), "x")
        write(os.path.join(self.home, "caches/CACHEDIR.TAG"), "Signature: 8a477f597d28d172789f06886806bc55\n")
        write(os.path.join(self.home, "wrapper/dists/gradle-9.9.2-bin/abc/gradle-9.9.2-bin.zip.ok"), "")
        # 저장 대상 밖 파일은 검사하지 않는다.
        write(os.path.join(self.home, "gradle.properties"), "secret=1\n")

    def tearDown(self):
        self._tmp.cleanup()

    def symlink(self, target, link, **kw):
        try:
            os.symlink(target, link, **kw)
        except (OSError, NotImplementedError):
            self.skipTest("이 환경에서 심볼릭 링크를 만들 수 없다")


class InspectTest(InspectFixture):
    def test_expected_layout_passes(self):
        findings, summary = gc.scan(self.home)
        self.assertEqual(findings, [])
        self.assertIn("caches: 최상위 6개", summary)
        self.assertIn("wrapper: 최상위 1개", summary)

    def test_local_build_cache_is_blocked(self):
        os.makedirs(os.path.join(self.home, "caches/build-cache-1"))
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("build-cache-1" in f for f in findings))

    def test_unknown_top_level_name_is_blocked(self):
        os.makedirs(os.path.join(self.home, "caches/secrets"))
        write(os.path.join(self.home, "wrapper/notes.txt"), "x")
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("secrets" in f for f in findings))
        self.assertTrue(any("notes.txt" in f for f in findings))

    def test_top_level_regular_file_other_than_tag_is_blocked(self):
        write(os.path.join(self.home, "caches/gradle.properties"), "k=v\n")
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("gradle.properties" in f for f in findings))

    def test_missing_cache_root_is_blocked(self):
        os.rename(os.path.join(self.home, "wrapper"), os.path.join(self.home, "wrapper-x"))
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("wrapper" in f for f in findings))

    def test_nested_file_symlink_is_blocked(self):
        outside = os.path.join(self._tmp.name, "outside.txt")
        write(outside, "secret")
        self.symlink(outside, os.path.join(self.home, "caches/modules-2/files-2.1/link.jar"))
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("link.jar" in f for f in findings))

    def test_nested_directory_symlink_is_blocked_and_not_followed(self):
        outside = os.path.join(self._tmp.name, "outside")
        os.makedirs(outside)
        write(os.path.join(outside, "inner.txt"), "secret")
        self.symlink(outside, os.path.join(self.home, "caches/jars-9/dirlink"), target_is_directory=True)
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("dirlink" in f for f in findings))
        self.assertFalse(any("inner.txt" in f for f in findings))

    def test_cache_root_symlink_is_blocked(self):
        real = os.path.join(self._tmp.name, "real-wrapper")
        os.rename(os.path.join(self.home, "wrapper"), real)
        self.symlink(real, os.path.join(self.home, "wrapper"), target_is_directory=True)
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("wrapper" in f for f in findings))

    def test_gradle_user_home_symlink_is_blocked(self):
        link = os.path.join(self._tmp.name, "gh-link")
        self.symlink(self.home, link, target_is_directory=True)
        findings, _ = gc.scan(link)
        self.assertTrue(findings)

    def test_special_file_is_blocked(self):
        if not hasattr(os, "mkfifo"):
            self.skipTest("이 환경에서 FIFO를 만들 수 없다")
        os.mkfifo(os.path.join(self.home, "caches/modules-2/pipe"))
        findings, _ = gc.scan(self.home)
        self.assertTrue(any("pipe" in f for f in findings))

    def test_entry_vanishing_during_scan_is_a_finding_not_a_crash(self):
        real_lstat = gc.os.lstat

        def flaky(path, *a, **kw):
            if str(path).endswith("a.jar"):
                raise FileNotFoundError(path)
            return real_lstat(path, *a, **kw)

        gc.os.lstat = flaky
        try:
            findings, _ = gc.scan(self.home)
        finally:
            gc.os.lstat = real_lstat
        self.assertTrue(any("a.jar" in f for f in findings))

    def test_findings_do_not_include_file_contents(self):
        write(os.path.join(self.home, "caches/leak.txt"), "TOPSECRETVALUE")
        findings, summary = gc.scan(self.home)
        self.assertTrue(findings)
        self.assertFalse(any("TOPSECRETVALUE" in line for line in findings + summary))


class MainTest(InspectFixture):
    def run_main(self, argv, env):
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = gc.main(argv, env)
        return code, out.getvalue() + err.getvalue()

    def test_check_passes_with_exit_zero(self):
        code, _ = self.run_main(["check"], {"GRADLE_USER_HOME": self.home})
        self.assertEqual(code, 0)

    def test_check_failure_exits_nonzero_with_warning_and_summary(self):
        os.makedirs(os.path.join(self.home, "caches/build-cache-1"))
        summary = os.path.join(self._tmp.name, "summary.md")
        code, text = self.run_main(["check"], {"GRADLE_USER_HOME": self.home, "GITHUB_STEP_SUMMARY": summary})
        self.assertEqual(code, 1)
        self.assertIn("::warning", text)
        with open(summary, encoding="utf-8") as f:
            self.assertIn("저장 차단", f.read())

    def test_check_output_quotes_names_and_summary_has_no_names(self):
        try:
            os.makedirs(os.path.join(self.home, "caches", "x\n::warning::injected"))
        except OSError:
            self.skipTest("이 환경에서 이름에 개행을 넣을 수 없다")
        summary = os.path.join(self._tmp.name, "summary.md")
        code, text = self.run_main(["check"], {"GRADLE_USER_HOME": self.home, "GITHUB_STEP_SUMMARY": summary})
        self.assertEqual(code, 1)
        self.assertNotIn("\n::warning::injected", text.replace("\\n", ""))
        self.assertFalse(any(line.startswith("::warning::injected") for line in text.splitlines()))
        with open(summary, encoding="utf-8") as f:
            body = f.read()
        self.assertNotIn("injected", body)
        self.assertNotIn("modules-2", body)

    def test_check_without_home_fails(self):
        code, _ = self.run_main(["check"], {})
        self.assertEqual(code, 1)

    def test_unknown_command_fails(self):
        code, _ = self.run_main(["nope"], {})
        self.assertEqual(code, 2)


if __name__ == "__main__":
    unittest.main()
