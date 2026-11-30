"""Google OIDC 엔드포인트 설정 사전 검사 (Python 3 표준 라이브러리만 사용).

정책 원본: docs/frontend/decisions.md FE-D071 (5). 기대값 표의 원본: docs/frontend/test-spec.md FE-T072.
- Backend는 Google 엔드포인트 설정이 비면 실제 Google 기본값을 쓴다. 그러면 브라우저 이동뿐 아니라 Backend의 서버 간
  token·JWKS 요청도 실제 Google로 나간다. 이 검사는 Backend를 띄우기 전에 설정이 OIDC 스텁을 가리키는지 확인한다.
- 기대값은 OIDC_STUB_PORT와 MEMBER_OAUTH_PUBLIC_BASE_URL 두 기준에서만 만들고, 각 변수를 문자열 완전 일치로 비교한다.
  접두사·대소문자·공백·끝 `/` 보정은 하지 않는다.
- OS 환경변수보다 우선하는 `SPRING_APPLICATION_JSON`(JSON 형식이어야 하고 oauth 키 금지)과 JVM 옵션 환경변수(`-Dmember.oauth…` 금지)도 본다.
  명령줄 인자·로컬 설정 파일로 덮어쓰는 경우는 볼 수 없다(test-spec 3장 남는 위험).
- 출력에는 변수 이름만 쓰고 값은 쓰지 않는다. CI와 로컬(test-spec 3장)이 같은 스크립트를 쓴다.

사용: python -I .github/ci/oidc_env_check.py  (현재 환경변수를 검사한다)
"""

import json
import os
import sys

STUB_HOST = "127.0.0.1"
CALLBACK_PATH = "/api/v1/auth/oauth2/code/google"
PORT = "OIDC_STUB_PORT"
PUBLIC_BASE = "MEMBER_OAUTH_PUBLIC_BASE_URL"
# 변수 → 스텁 출처 뒤에 붙는 경로
STUB_VARIABLES = (
    ("MEMBER_OAUTH_GOOGLE_AUTHORIZATIONURI", "/authorize"),
    ("MEMBER_OAUTH_GOOGLE_TOKENURI", "/token"),
    ("MEMBER_OAUTH_GOOGLE_JWKSETURI", "/jwks"),
    ("MEMBER_OAUTH_GOOGLE_ISSUERURI", ""),
    ("E2E_OIDC_STUB_URL", ""),
)
REDIRECT = "OIDC_STUB_REDIRECT_URI"
# OS 환경변수보다 우선하는 Spring 설정 출처. 여기서 member.oauth를 덮어쓰면 위 비교가 통과해도 Backend는 다른 값을 쓴다
SPRING_JSON = "SPRING_APPLICATION_JSON"
JVM_OPTIONS = ("JAVA_TOOL_OPTIONS", "JDK_JAVA_OPTIONS", "JAVA_OPTS", "_JAVA_OPTIONS")


def _port(value):
    # 스텁(oidcStub.ts readOidcStubConfig)과 같은 범위
    if not isinstance(value, str) or not value.isascii() or not value.isdigit() or value != value.strip():
        return None
    number = int(value)
    return number if 1024 <= number <= 65535 and str(number) == value else None


def _mentions_oauth(node):
    """JSON 값 안에 이름에 oauth가 들어간 키가 있는지(중첩 `member.oauth`와 평탄한 `member.oauth.…` 모두)."""
    if isinstance(node, dict):
        return any("oauth" in str(k).lower() or _mentions_oauth(v) for k, v in node.items())
    if isinstance(node, list):
        return any(_mentions_oauth(v) for v in node)
    return False


def _spring_json_ok(value):
    if value is None:
        return True
    try:
        parsed = json.loads(value)
    except ValueError:
        return False
    return isinstance(parsed, dict) and not _mentions_oauth(parsed)


def _public_base(value):
    return value if isinstance(value, str) and value and not value.endswith("/") and value == value.strip() else None


def check(env):
    """기대값과 다른 변수 이름 목록(정해진 순서). 비어 있으면 통과."""
    problems = []
    port = _port(env.get(PORT))
    if port is None:
        problems.append(PORT)
    base = _public_base(env.get(PUBLIC_BASE))
    if base is None:
        problems.append(PUBLIC_BASE)
    if port is not None:
        stub = f"http://{STUB_HOST}:{port}"
        problems += [name for name, path in STUB_VARIABLES if env.get(name) != stub + path]
    if base is not None and env.get(REDIRECT) != base + CALLBACK_PATH:
        problems.append(REDIRECT)
    if not _spring_json_ok(env.get(SPRING_JSON)):
        problems.append(SPRING_JSON)
    problems += [name for name in JVM_OPTIONS if "member.oauth" in (env.get(name) or "").lower()]
    return problems


def main(env=None):
    env = os.environ if env is None else env
    problems = check(env)
    print(f"oidc-env-check: passed={not problems}")
    for name in problems:
        print(f"oidc-env-check: 기대값과 다름 {name}")
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())
