"""OIDC 스텁 호출 증거 확인 (Python 3 표준 라이브러리만 사용).

정책 원본: docs/frontend/decisions.md FE-D072. 기준 수치의 원본: docs/frontend/test-spec.md FE-T072.
- 기준은 로그인 성공 수가 아니라 실제 OIDC 프로토콜 호출이다(Authorization·거절·Token·JWKS). JWKS는 Backend가 캐시하므로
  최소값만 보고 상한은 두지 않는다. Health Check는 세지 않는다.
- 통계 파일은 스텁(frontend/e2e/support/oidcStub.ts)이 기동할 때 0으로 초기화하고 요청마다 원자적으로 다시 쓴다.
- 통계 누락·형식 오류, 기준 미달, 예상 밖 요청이 1건이라도 있으면 실패다. 출력은 개수만 쓴다.
- 구조는 hibp_stub_check.py와 같다(FE-D072 (3): 공통 프레임워크를 만들지 않는다).
"""

import argparse
import json
import os
import sys
from dataclasses import dataclass, field

KEYS = ("authorization_ok", "authorization_denied", "token_ok", "jwks_ok", "health", "unexpected")
# 인자 이름 → 통계 키
MINIMUM_ARGS = (("authorization", "authorization_ok"), ("denied", "authorization_denied"),
                ("token", "token_ok"), ("jwks", "jwks_ok"))
LABELS = {"authorization_ok": "Authorization 정상 처리", "authorization_denied": "사용자 거절 처리",
          "token_ok": "Token 정상 교환", "jwks_ok": "JWKS 정상 응답", "health": "Health Check",
          "unexpected": "예상 밖 요청"}


@dataclass
class Result:
    passed: bool
    counts: dict = field(default_factory=dict)
    problems: list = field(default_factory=list)


def _count(value):
    return isinstance(value, int) and not isinstance(value, bool) and value >= 0


def check(stats, minimums):
    if not all(_count(minimums.get(k)) and minimums[k] >= 1 for _, k in MINIMUM_ARGS):
        return Result(False, problems=["기준 값이 1 이상이 아님"])
    if not isinstance(stats, dict) or not all(k in stats and _count(stats[k]) for k in KEYS):
        return Result(False, problems=["통계 누락 또는 형식 오류"])
    counts = {k: stats[k] for k in KEYS}
    problems = [f"{k} 부족" for _, k in MINIMUM_ARGS if counts[k] < minimums[k]]
    if counts["unexpected"] > 0:
        problems.append("예상 밖 요청 있음")
    return Result(not problems, counts, problems)


def _positive_int(text):
    try:
        value = int(text)
    except ValueError:
        return 0
    return value if value >= 1 else 0


def main(argv=None, env=None):
    env = os.environ if env is None else env
    p = argparse.ArgumentParser(add_help=False)
    p.add_argument("--stats-file", required=True)
    for name, _ in MINIMUM_ARGS:
        p.add_argument(f"--min-{name}", required=True)
    try:
        args = p.parse_args(argv)
    except SystemExit:
        print("oidc-stub-check: 인자 오류")
        return 1
    minimums = {key: _positive_int(getattr(args, f"min_{name}")) for name, key in MINIMUM_ARGS}
    try:
        with open(args.stats_file, encoding="utf-8") as f:
            stats = json.load(f)
    except (OSError, ValueError, UnicodeDecodeError):
        stats = None
    r = check(stats, minimums)
    c = r.counts
    print(f"oidc-stub-check: passed={r.passed} "
          + " ".join(f"min_{k}={minimums[k]}" for _, k in MINIMUM_ARGS) + " "
          + " ".join(f"{k}={c.get(k, '-')}" for k in KEYS))
    for msg in r.problems:
        print(f"oidc-stub-check: 문제 {msg}")
    summary = env.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write("### OIDC 스텁 호출\n\n| 항목 | 값 |\n| --- | --- |\n")
            f.write(f"| 판정 | {'PASS' if r.passed else 'FAIL'} |\n")
            for _, k in MINIMUM_ARGS:
                f.write(f"| {LABELS[k]} 최소 | {minimums[k]} |\n")
            for k in KEYS:
                f.write(f"| {LABELS[k]} | {c.get(k, '-')} |\n")
            for msg in r.problems:
                f.write(f"| 문제 | {msg} |\n")
    return 0 if r.passed else 1


if __name__ == "__main__":
    sys.exit(main())
