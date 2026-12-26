"""디스크 감시 실행기. 모든 녹화·변환·복제는 이 실행기를 거친다.

  python poc/recording/scripts/guard.py --extra-gb 2 -- <명령> [인자...]

- 시작 전: 현재 사용량에 예상 추가 사용량(--extra-gb)을 더해 기준을 넘으면 시작하지 않는다.
- 실행 중: 5초마다 확인하고 넘으면 명령의 프로세스 트리와 이 POC의 컨테이너만 멈춘다.
- 데이터 합계는 data/ 전체(녹화 원본·FFmpeg 결과물·임시 파일·SeaweedFS 데이터·가상환경)다.
"""
import argparse
import os
import shutil
import subprocess
import sys
from pathlib import Path

import psutil

from poclib import GB, disk_problems

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "data"
PROJECT = "yhs-recording-poc"
REFUSED, STOPPED = 90, 91
peak = {"data": 0}


def measure_disk():
    total = 0
    for folder, _, files in os.walk(DATA):
        for name in files:
            try:
                total += os.stat(os.path.join(folder, name)).st_size
            except OSError:
                pass  # 재는 동안 지워진 임시 파일
    system = os.environ.get("SystemDrive", "C:") + "\\"
    return total, shutil.disk_usage(ROOT).free, shutil.disk_usage(system).free


def stop_containers():
    subprocess.run(["docker", "rm", "-f", f"{PROJECT}-ffmpeg"], capture_output=True)
    subprocess.run(["docker", "compose", "-p", PROJECT, "stop", "-t", "5"], capture_output=True)


def kill_tree(pid):
    try:
        parent = psutil.Process(pid)
        targets = parent.children(recursive=True) + [parent]
    except psutil.NoSuchProcess:
        return
    for process in targets:
        try:
            process.kill()
        except psutil.NoSuchProcess:
            pass
    psutil.wait_procs(targets, timeout=10)


def run(command, extra=0, measure=measure_disk, on_breach=stop_containers, interval=5.0):
    before = measure()
    problems = disk_problems(*before, extra=extra)
    if problems:
        print(f"[guard] 시작하지 않음: {problems}", file=sys.stderr)
        return REFUSED
    peak["data"] = before[0]
    process = subprocess.Popen(command)
    try:
        while True:
            try:
                return process.wait(timeout=interval)
            except subprocess.TimeoutExpired:
                now = measure()
                peak["data"] = max(peak["data"], now[0])
                problems = disk_problems(*now)
                if problems:
                    print(f"[guard] 중단: {problems}", file=sys.stderr)
                    kill_tree(process.pid)
                    on_breach()
                    return STOPPED
    finally:
        kill_tree(process.pid)
        process.wait()


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--extra-gb", type=float, required=True, help="이 명령이 더 쓸 것으로 예상하는 최대 용량")
    parser.add_argument("command", nargs=argparse.REMAINDER)
    args = parser.parse_args()
    command = args.command[1:] if args.command[:1] == ["--"] else args.command
    DATA.mkdir(exist_ok=True)
    code = run(command, extra=int(args.extra_gb * GB))
    data, free_data, free_system = measure_disk()
    print(f"[guard] 종료 {code}, 데이터 {data / GB:.2f}GB(최대 {max(peak['data'], data) / GB:.2f}GB), "
          f"저장 드라이브 여유 {free_data / GB:.1f}GB, 시스템 드라이브 여유 {free_system / GB:.1f}GB", file=sys.stderr)
    raise SystemExit(code)


if __name__ == "__main__":
    main()
