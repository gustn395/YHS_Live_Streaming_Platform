"""Backend·E2E CI Gradle 사용자 홈 캐시 키 계산과 저장 직전 검사 (Python 3 표준 라이브러리만 사용).

정책 원본: docs/testing/ci-gradle-cache.md 1장 Q3(키)·Q4(경로·민감정보)·Q6(기존 basic 보조 키).

사용:
  python3 -B -I .github/ci/gradle_cache.py key    # GITHUB_OUTPUT에 key·restore-keys·paths를 쓴다
  python3 -B -I .github/ci/gradle_cache.py check  # 저장 직전 검사. 발견 항목이 있으면 exit 1(저장만 막는다)

- 입력은 환경변수로만 받는다(RUNNER_OS·RUNNER_ARCH·GRADLE_USER_HOME·GITHUB_WORKSPACE·GITHUB_OUTPUT·GITHUB_STEP_SUMMARY).
- 검사는 이름·종류·개수만 출력하고 파일 내용·환경변수는 출력하지 않는다. 심볼릭 링크는 따라가지 않는다.
"""

import hashlib
import os
import posixpath
import re
import stat
import sys
import uuid

KEY_VERSION = "v1"
WRAPPER_PROPERTIES = "backend/gradle/wrapper/gradle-wrapper.properties"
VERSION_CATALOG = "backend/gradle/libs.versions.toml"
SKIP_DIRS = {"build", ".gradle", "node_modules"}

# Q6: 최초 전환 때만 쓰는 마지막 완전한 main basic 항목(Gradle 9.9.2, Linux·X64). 새 키가 main에 저장되면 지운다.
LEGACY_BASIC_KEY = "setup-java-Linux-x64-gradle-ed9237cc6edc63e0c8163e183cd5ca1f4ba1f8d99f9a19b1bcc19b2f50221607"
LEGACY_CONDITION = ("Linux", "X64", "9.9.2")  # (RUNNER_OS, RUNNER_ARCH, Gradle 버전)

_DIST_URL = re.compile(r"^distributionUrl=.*/gradle-([0-9][0-9A-Za-z.\-]*?)-(?:bin|all)\.zip\s*$", re.M)
_TOKEN = re.compile(r"[A-Za-z0-9]+")

# Q4: 저장 경로 바로 아래에 허용하는 이름. 그 밖은 저장을 막는다(build-cache-*는 별도로 명시해 막는다).
_CACHES_DIRS = re.compile(r"^(?:\d+\.\d+(?:\.\d+)?(?:-[0-9A-Za-z.]+)?"
                          r"|(?:modules|jars|transforms|journal|kotlin-dsl|file-hashes|generated-gradle-jars)-\d+)$")
_WRAPPER_DIRS = re.compile(r"^dists$")
_TOP_FILES = {"CACHEDIR.TAG"}
_BUILD_CACHE = re.compile(r"^build-cache-\d+$")
MAX_FINDINGS = 20


def gradle_version(properties_text):
    """gradle-wrapper.properties의 distributionUrl에서 Gradle 버전을 읽는다."""
    m = _DIST_URL.search(properties_text)
    if not m:
        raise ValueError("distributionUrl에서 Gradle 버전을 읽지 못했다")
    return m.group(1)


def _build_files(root):
    backend = os.path.join(root, "backend")
    found = []
    for dirpath, dirnames, filenames in os.walk(backend):
        dirnames[:] = sorted(d for d in dirnames if d not in SKIP_DIRS)
        for name in filenames:
            if name.endswith(".gradle.kts"):
                found.append(os.path.relpath(os.path.join(dirpath, name), root).replace(os.sep, "/"))
    for fixed in (VERSION_CATALOG, WRAPPER_PROPERTIES):
        if os.path.isfile(os.path.join(root, fixed)):
            found.append(fixed)
    if WRAPPER_PROPERTIES not in found:
        raise ValueError(f"{WRAPPER_PROPERTIES}가 없다")
    return sorted(set(found))


def build_files_hash(root):
    """빌드 파일(경로와 내용)의 SHA-256. 경로를 함께 넣어 이름만 바뀌어도 값이 달라진다."""
    digest = hashlib.sha256()
    for rel in _build_files(root):
        with open(os.path.join(root, rel), "rb") as f:
            content = hashlib.sha256(f.read()).hexdigest()
        digest.update(f"{rel}\0{content}\n".encode("utf-8"))
    return digest.hexdigest()


def _token(env, name):
    value = env.get(name, "")
    if not _TOKEN.fullmatch(value):
        raise ValueError(f"{name} 값이 영숫자 토큰이 아니다")
    return value


def _gradle_user_home(env):
    # setup-gradle이 값을 내보내지 않으면 Gradle 기본값(~/.gradle)을 쓴다. HOME도 없으면 아래 검사에서 실패한다.
    home = env.get("GRADLE_USER_HOME") or (env["HOME"] + "/.gradle" if env.get("HOME") else "")
    if (not home.startswith("/") or home.endswith("/") or posixpath.normpath(home) != home
            or any(ch in home for ch in "\r\n\0") or ".." in home.split("/")):
        raise ValueError("GRADLE_USER_HOME이 정규화된 절대 경로가 아니다")
    return home


def compute(root, env):
    """캐시 key·restore-keys·paths를 계산한다(Q3·Q6). 경로 문자열·순서는 기존 basic과 같게 둔다."""
    runner_os = _token(env, "RUNNER_OS")
    runner_arch = _token(env, "RUNNER_ARCH")
    home = _gradle_user_home(env)
    with open(os.path.join(root, WRAPPER_PROPERTIES), encoding="utf-8") as f:
        version = gradle_version(f.read())
    prefix = f"gradle-{KEY_VERSION}-{runner_os}-{runner_arch}-g{version}-"
    restore_keys = [prefix]
    if (runner_os, runner_arch, version) == LEGACY_CONDITION:
        restore_keys.append(LEGACY_BASIC_KEY)
    return {
        "key": prefix + build_files_hash(root),
        "restore_keys": restore_keys,
        "paths": [f"{home}/caches", f"{home}/wrapper"],
    }


def write_outputs(path, result):
    """GITHUB_OUTPUT 형식으로 쓴다. 여러 줄 값은 값에 없는 임의 구분자로 감싼다."""
    with open(path, "a", encoding="utf-8") as f:
        f.write(f"key={result['key']}\n")
        for name, values in (("restore-keys", result["restore_keys"]), ("paths", result["paths"])):
            delimiter = f"EOF_{uuid.uuid4().hex}"
            f.write(f"{name}<<{delimiter}\n" + "".join(v + "\n" for v in values) + f"{delimiter}\n")


def _kind(mode):
    if stat.S_ISLNK(mode):
        return "심볼릭 링크"
    if stat.S_ISDIR(mode):
        return "dir"
    if stat.S_ISREG(mode):
        return "file"
    return "특수 파일"


def _lstat_kind(path):
    try:
        return _kind(os.lstat(path).st_mode)
    except OSError:
        return "검사 중 읽을 수 없음"


def scan(gradle_user_home):
    """저장 대상(caches·wrapper)을 검사한다. (발견 항목, 요약 줄)을 돌려준다.

    링크는 따라가지 않고 발견 항목으로 둔다(경로 이탈 방지). 하드 링크는 구별하지 않는다(저장은 main의 신뢰된 빌드만, Q5).
    이름은 repr로만 남긴다(개행·워크플로 명령 주입 방지). 요약 줄에는 이름 없이 개수만 둔다.
    """
    findings, summary = [], []
    home = os.path.abspath(gradle_user_home)
    if os.path.islink(gradle_user_home) or os.path.realpath(home) != home:
        findings.append("GRADLE_USER_HOME이 심볼릭 링크이거나 실제 경로가 다르다")
        return findings, summary
    for root_name, allowed_dirs in (("caches", _CACHES_DIRS), ("wrapper", _WRAPPER_DIRS)):
        top = os.path.join(home, root_name)
        try:
            mode = os.lstat(top).st_mode
        except FileNotFoundError:
            findings.append(f"{root_name}: 없음")
            continue
        if not stat.S_ISDIR(mode):
            findings.append(f"{root_name}: 디렉터리가 아님({_kind(mode)})")
            continue
        names = sorted(os.listdir(top))
        summary.append(f"{root_name}: 최상위 {len(names)}개")
        for name in names:
            kind = _lstat_kind(os.path.join(top, name))
            if _BUILD_CACHE.match(name):
                findings.append(f"{root_name}/{name!r}: 로컬 build cache")
            elif kind == "dir" and allowed_dirs.match(name):
                continue
            elif kind == "file" and name in _TOP_FILES:
                continue
            else:
                findings.append(f"{root_name}/{name!r}: 허용 목록 밖({kind})")
        count = 0
        for dirpath, dirnames, filenames in os.walk(top, followlinks=False):
            for name in dirnames + filenames:
                path = os.path.join(dirpath, name)
                count += 1
                kind = _lstat_kind(path)
                if kind not in ("dir", "file"):
                    findings.append(f"{os.path.relpath(path, home).replace(os.sep, '/')!r}: {kind}")
            # 링크된 디렉터리는 os.walk가 들어가지 않는다(followlinks=False). 위에서 링크로 이미 기록했다.
        summary.append(f"{root_name}: 항목 {count}개")
    return findings, summary


def _summary(env, lines):
    path = env.get("GITHUB_STEP_SUMMARY")
    if path:
        with open(path, "a", encoding="utf-8") as f:
            f.write("### Gradle 캐시 저장 직전 검사\n\n" + "".join(f"- {line}\n" for line in lines) + "\n")


def main(argv, env):
    if argv == ["key"]:
        try:
            root = env.get("GITHUB_WORKSPACE") or os.getcwd()
            result = compute(root, env)
            write_outputs(env["GITHUB_OUTPUT"], result)
        except (ValueError, KeyError, OSError) as e:
            print(f"::error title=Gradle cache::키 계산 실패: {e}")
            return 1
        print(f"gradle cache key: {result['key']}")
        print("restore-keys: " + ", ".join(result["restore_keys"]))
        return 0
    if argv == ["check"]:
        home = env.get("GRADLE_USER_HOME", "")
        if not home:
            print("::warning title=Gradle cache::GRADLE_USER_HOME이 없어 검사하지 못했다 — 저장 차단")
            return 1
        findings, summary = scan(home)
        for line in summary:
            print(line)
        names = {}
        for root_name in ("caches", "wrapper"):
            try:
                names[root_name] = sorted(os.listdir(os.path.join(home, root_name)))
            except OSError:
                names[root_name] = []
            print(f"{root_name} 최상위: {names[root_name]!r}")
        if findings:
            shown = findings[:MAX_FINDINGS]
            for line in shown:
                print(f"발견: {line}")
            if len(findings) > MAX_FINDINGS:
                print(f"발견 {len(findings) - MAX_FINDINGS}건 더 있음")
            print(f"::warning title=Gradle cache::저장 직전 검사 발견 {len(findings)}건 — 캐시 저장만 차단(빌드 결과와 무관)")
            _summary(env, summary + [f"결과: 저장 차단(발견 {len(findings)}건, 항목은 Job 로그)"])
            return 1
        _summary(env, summary + ["결과: 통과"])
        return 0
    print("사용: gradle_cache.py key|check", file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:], dict(os.environ)))
