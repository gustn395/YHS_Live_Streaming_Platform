"""녹화 ON/OFF 결과 요약: live.mjs가 남긴 onoff-*.json에서 처음 10초를 뺀 값."""
import json
import re
from pathlib import Path

RESULTS = Path(__file__).resolve().parents[1] / "data/results"
pick = lambda values, q: sorted(values)[min(int(len(values) * q), len(values) - 1)]
for path in sorted(RESULTS.glob("onoff-*.json")):
    d = json.loads(path.read_text(encoding="utf-8"))
    samples = [s for s in d["samples"] if s["t"] > d["parts"][0]["from"] + 10_000]
    first, last = samples[0], samples[-1]
    sec = (last["t"] - first["t"]) / 1000
    delays = [v for s in samples for v in s["in"]["delays"]]
    rows = [(float(u["line"].split("%")[0]), re.search(r"% ([\d.]+)MiB", u["line"])) for u in d["usage"] if u["t"] > d["parts"][0]["from"] + 10_000]
    cpu, mem = [r[0] for r in rows], [float(r[1].group(1)) for r in rows if r[1]]
    delta = lambda side, key: last[side][key] - first[side][key]
    print(json.dumps({"run": path.stem, "send_fps": round(delta("out", "frames") / sec, 1), "send_mbps": round(delta("out", "bytes") * 8 / sec / 1e6, 2), "view_fps": round(delta("in", "decoded") / sec, 1),
                      "dropped": delta("in", "dropped"), "lost": delta("in", "lost"), "freezes": delta("in", "freezes"), "delay_p50": pick(delays, 0.5), "delay_p95": pick(delays, 0.95),
                      "cpu_p50": pick(cpu, 0.5), "cpu_max": max(cpu), "mem_max_mib": max(mem)}))
