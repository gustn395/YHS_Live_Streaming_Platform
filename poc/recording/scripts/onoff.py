"""녹화 ON/OFF 결과 요약: live.mjs가 남긴 onoff-*.json에서 처음 10초를 뺀 값.

집계할 수 없는 파일은 이름과 이유를 알리고 건너뛴다. 하나라도 건너뛰면 종료 코드 1이다.
"""
import json
import re
import sys
from pathlib import Path

RESULTS = Path(__file__).resolve().parents[1] / "data/results"
WARMUP_MS = 10_000


def summarize(d):
    if not d["parts"]:
        raise ValueError("끝까지 진행된 송출 구간이 없다")
    start = d["parts"][0]["from"] + WARMUP_MS
    samples = [s for s in d["samples"] if s["t"] > start]
    if len(samples) < 2:
        raise ValueError(f"처음 10초 뒤의 표본이 {len(samples)}개다(2개 이상 필요)")
    if any(s["in"] is None for s in samples):
        raise ValueError("시청 표본이 없다")
    delays = [v for s in samples for v in s["in"]["delays"]]
    rows = [(float(u["line"].split("%")[0]), re.search(r"% ([\d.]+)MiB", u["line"])) for u in d["usage"] if u["t"] > start]
    cpu, mem = [r[0] for r in rows], [float(r[1].group(1)) for r in rows if r[1]]
    if not delays or not mem:
        raise ValueError("시청 지연이나 CPU·메모리 표본이 없다")
    first, last = samples[0], samples[-1]
    sec = (last["t"] - first["t"]) / 1000
    pick = lambda values, q: sorted(values)[min(int(len(values) * q), len(values) - 1)]
    delta = lambda side, key: last[side][key] - first[side][key]
    return {"send_fps": round(delta("out", "frames") / sec, 1), "send_mbps": round(delta("out", "bytes") * 8 / sec / 1e6, 2), "view_fps": round(delta("in", "decoded") / sec, 1),
            "dropped": delta("in", "dropped"), "lost": delta("in", "lost"), "freezes": delta("in", "freezes"), "delay_p50": pick(delays, 0.5), "delay_p95": pick(delays, 0.95),
            "cpu_p50": pick(cpu, 0.5), "cpu_max": max(cpu), "mem_max_mib": max(mem)}


def main(folder=RESULTS):
    skipped = 0
    paths = sorted(folder.glob("onoff-*.json"))
    if not paths:
        print(f"집계할 파일이 없다: {folder / 'onoff-*.json'}", file=sys.stderr)
        return 1
    for path in paths:
        try:
            print(json.dumps({"run": path.stem, **summarize(json.loads(path.read_text(encoding="utf-8")))}))
        except (ValueError, KeyError, TypeError, ZeroDivisionError) as e:
            skipped += 1
            print(f"건너뜀 {path.name}: {type(e).__name__}: {e}", file=sys.stderr)
    return 1 if skipped else 0


if __name__ == "__main__":
    raise SystemExit(main())
