"""FFmpeg 병합 후보 비교. guard.py를 거쳐 실행한다.

  python .../guard.py --extra-gb <입력 크기의 3배> -- python .../merge.py <스트림 이름> [--where container|host] [--only copy,aac] [--runs 3]

같은 입력(한 스트림의 녹화 파일 전부)으로 벽시계 시간, CPU 시간, 최대 메모리(-benchmark의 maxrss), 추가 디스크 최대값, 결과 크기를 잰다.
결과: data/results/merge-<스트림>-<실행 위치>.json, 마지막 회차의 영상은 data/merged/에 남긴다.
"""
import argparse
import json
import re
import statistics
import subprocess
import threading
import time
from pathlib import Path

from guard import PROJECT, PROJECT_LABEL, SERVICE_LABEL

DATA = Path(__file__).resolve().parents[1] / "data"
IMAGE = "bluenviron/mediamtx:1.21.4-ffmpeg"
CONTAINER = "yhs-recording-poc-ffmpeg"
FAST = ["-movflags", "+faststart"]
# 해상도가 바뀌는 입력도 받도록 재인코딩만 크기를 맞춘다.
SCALE = "scale=1920:1080:force_original_aspect_ratio=decrease,pad=1920:1080:(ow-iw)/2:(oh-ih)/2,setsar=1"


def container_ffmpeg():
    """Compose가 띄우지 않으므로 guard.py가 멈출 대상으로 알아보게 같은 라벨을 붙인다."""
    return ["docker", "run", "--rm", "--name", CONTAINER, "--label", f"{PROJECT_LABEL}={PROJECT}", "--label", f"{SERVICE_LABEL}=ffmpeg",
            "--network", "none", "-v", f"{DATA.as_posix()}:/data", "--entrypoint", "ffmpeg", IMAGE]


def steps(name, inputs, work, out):
    concat = ["-f", "concat", "-safe", "0", "-i", f"{work}/list.txt"]
    if name == "copy":
        return [[*concat, "-c", "copy", *FAST, out]]
    if name == "aac":
        return [[*concat, "-c:v", "copy", "-c:a", "aac", "-b:a", "128k", *FAST, out]]
    if name == "remux":
        first = [["-i", src, "-c", "copy", f"{work}/part{i}.mp4"] for i, src in enumerate(inputs)]
        return [*first, ["-f", "concat", "-safe", "0", "-i", f"{work}/parts.txt", "-c", "copy", *FAST, out]]
    if name == "encode":
        return [[*concat, "-vf", SCALE, "-r", "30", "-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-c:a", "aac", "-b:a", "128k", *FAST, out]]
    raise ValueError(name)


def sources_of(stream):
    """영상 패킷이 있는 구간 파일만 시각 순서로. MediaMTX가 SPS를 받기 전에 남긴 빈 파일은 병합 입력이 아니다."""
    kept = []
    for path in sorted((DATA / "recordings/live" / stream).glob("*.mp4")):
        found = subprocess.run(["ffprobe", "-v", "quiet", "-select_streams", "v", "-count_packets", "-show_entries", "stream=nb_read_packets", "-of", "csv=p=0", str(path)],
                               capture_output=True, text=True).stdout.strip().strip(",")
        if found.isdigit() and int(found) > 0:
            kept.append(path)
        else:
            print(f"제외(영상 패킷 없음): {path.name}", flush=True)
    return kept


def size_of(*folders):
    total = 0
    for folder in folders:
        for f in folder.glob("*"):
            try:
                total += f.stat().st_size
            except OSError:
                pass
    return total


def run_once(name, sources, where, stream):
    base = DATA.as_posix() if where == "host" else "/data"
    work, merged = DATA / "tmp", DATA / "merged"
    for folder in (work, merged):
        folder.mkdir(exist_ok=True)
    for f in work.glob("*"):
        f.unlink()
    target = merged / f"{stream}-{name}-{where}.mp4"
    target.unlink(missing_ok=True)
    before = size_of(work, merged)
    inputs = [f"{base}/{s.relative_to(DATA).as_posix()}" for s in sources]
    (work / "list.txt").write_text("".join(f"file '{i}'\n" for i in inputs), encoding="utf-8")
    (work / "parts.txt").write_text("".join(f"file '{base}/tmp/part{i}.mp4'\n" for i in range(len(inputs))), encoding="utf-8")
    peak, done = [0], threading.Event()

    def watch():
        while not done.wait(0.1):
            peak[0] = max(peak[0], size_of(work, merged) - before)

    watcher = threading.Thread(target=watch)
    watcher.start()
    cpu = rss = 0
    log, code = "", 0
    started = time.perf_counter()
    try:
        for args in steps(name, inputs, f"{base}/tmp", f"{base}/merged/{target.name}"):
            ffmpeg = ["ffmpeg", "-hide_banner", "-nostdin", "-nostats", "-y", "-benchmark", *args]
            if where == "container":
                ffmpeg = [*container_ffmpeg(), *ffmpeg[1:]]
            result = subprocess.run(ffmpeg, capture_output=True, text=True, encoding="utf-8", errors="replace")
            log += result.stderr
            code = code or result.returncode
            for u, s in re.findall(r"utime=([\d.]+)s stime=([\d.]+)s", result.stderr):
                cpu += float(u) + float(s)
            rss = max([rss, *(int(k) for k in re.findall(r"maxrss=(\d+)Ki?B", result.stderr))])
    finally:
        done.set()
        watcher.join()
    elapsed = time.perf_counter() - started
    for f in work.glob("*"):
        f.unlink()
    warnings = [line for line in log.splitlines() if re.search(r"Non-monotonic|non monoton|error|invalid|changing", line, re.I)]
    return {"code": code, "sec": round(elapsed, 2), "cpu_sec": round(cpu, 2), "max_rss_mb": round(rss / 1024, 1),
            "peak_extra_mb": round(max(peak[0], size_of(merged) - before) / 1e6, 1),
            "size_mb": round(target.stat().st_size / 1e6, 1) if target.exists() else 0, "warnings": len(warnings), "warning_sample": warnings[:3]}


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("stream")
    parser.add_argument("--where", choices=["container", "host"], default="container")
    parser.add_argument("--only", default="copy,aac,remux,encode")
    parser.add_argument("--runs", type=int, default=3)
    args = parser.parse_args()
    sources = sources_of(args.stream)
    report = {"stream": args.stream, "where": args.where, "input_files": len(sources), "input_mb": round(sum(s.stat().st_size for s in sources) / 1e6, 1), "candidates": {}}
    for name in args.only.split(","):
        runs = [run_once(name, sources, args.where, args.stream) for _ in range(args.runs)]
        median = {k: statistics.median(r[k] for r in runs) for k in ("sec", "cpu_sec", "max_rss_mb", "peak_extra_mb", "size_mb")}
        report["candidates"][name] = {"runs": runs, "median": median}
        print(name, json.dumps(median), "codes", [r["code"] for r in runs], "warnings", runs[0]["warnings"], runs[0]["warning_sample"][:1], flush=True)
    (DATA / "results" / f"merge-{args.stream}-{args.where}.json").write_text(json.dumps(report, ensure_ascii=False, indent=1), encoding="utf-8")


if __name__ == "__main__":
    main()
