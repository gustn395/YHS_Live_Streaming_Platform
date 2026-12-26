"""녹화 시작 집계: MediaMTX 로그와 구간 파일로 송출 세션마다 녹화기 재시작과 첫 키프레임 위치를 센다.

  python scripts/startup.py [스트림 이름 정규식]

- 첫 키프레임 위치: 구간 파일에서 첫 영상 패킷의 위치(초). 파일 시작(대개 첫 음성)부터 잰다.
- 로그 시각은 Docker가 붙인 값이라 MediaMTX 안의 처리 시각보다 조금 늦을 수 있다.
"""
import json
import re
import subprocess
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
wanted = re.compile(sys.argv[1] if len(sys.argv) > 1 else ".")
# docker compose logs는 .env를 읽어야 하므로 POC 폴더에서 실행한다.
log = subprocess.run(["docker", "compose", "logs", "-t", "--no-log-prefix", "mediamtx"], cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace").stdout
when = lambda text: datetime.fromisoformat(text[:26]).timestamp()
sessions, current = [], {}


def first_video(name):
    path = ROOT / "data/recordings" / name
    out = subprocess.run(["ffprobe", "-v", "quiet", "-select_streams", "v", "-read_intervals", "%+#1", "-show_entries", "packet=pts_time,flags", "-of", "csv=p=0", str(path)], capture_output=True, text=True).stdout.strip()
    return out.split(",")[:2] if out else None


for line in log.splitlines():
    found = re.match(r"(\S+)Z \S+ \S+ \w+ \[path live/([\w-]+)\] (.*)", line)
    if not found or not wanted.search(found.group(2)):
        continue
    at, name, text = found.groups()
    if text.startswith("stream is available"):
        current[name] = {"stream": name, "at": at[:23], "start": when(at), "errors": [], "files": [], "params_changed": 0}
        sessions.append(current[name])
    session = current.get(name)
    if not session:
        continue
    if re.search(r"\[recorder\] (SPS not received|detected drift)|\] \[recorder\] .*reset", text) or " ERR " in line:
        session["errors"].append([round(when(at) - session["start"], 3), text.replace("[recorder] ", "")])
    if "codec parameters have changed" in text and not session["files"]:
        session["params_changed"] += 1
    if "creating segment" in text:
        session["files"].append(text.split("/recordings/")[1])

recorded = [s for s in sessions if s["files"]]
for s in recorded:
    s["first_video"] = [first_video(f) for f in s["files"]]
    del s["start"]
early = [s for s in recorded if any("SPS" in e[1] for e in s["errors"])]
drift = [s for s in recorded if any("drift" in e[1] for e in s["errors"])]
print(json.dumps({"sessions": len(recorded), "sps_missing": len(early), "drift_reset": len(drift)}))
for s in early + drift:
    print(json.dumps(s, ensure_ascii=False))
normal = sorted(float(s["first_video"][0][0]) for s in recorded if s not in early and s["first_video"][0])
if normal:
    print("정상 세션의 첫 키프레임 위치(초): 최소", normal[0], "중앙값", normal[len(normal) // 2], "최대", normal[-1])
print("SPS 로그가 먼저 온 세션:", sum(1 for s in recorded if s["params_changed"]), "/", len(recorded))
(ROOT / "data/results/startup.json").write_text(json.dumps(recorded, ensure_ascii=False, indent=1), encoding="utf-8")
