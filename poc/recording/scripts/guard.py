"""디스크 감시 실행기. 모든 녹화·변환·복제는 이 실행기를 거친다.

  python poc/recording/scripts/guard.py --extra-gb 2 --serve              컨테이너를 켜고 Ctrl+C까지 감시한 뒤 끈다
  python poc/recording/scripts/guard.py --extra-gb 2 -- <명령> [인자...]   명령이 도는 동안 감시한다

- 녹화기는 --serve로만 켠다. 자동·실기기 측정은 그동안 다른 창에서 한다. 그래서 녹화할 수 있는 시간 전체가 감시된다.
- 같은 프로젝트를 동시에 두 번 켜는 것은 지원하지 않는다. 이미 실행 중이면 --serve는 시작하지 않고, 실행 중인 컨테이너도 건드리지 않는다.
- 감시기가 비정상 종료하면 정리 코드가 돌지 않는다. 그때는 신호(data/guard/heartbeat)가 끊겨 컨테이너의 guarded.sh가 녹화기를 멈춘다.

- 시작 전: 현재 사용량에 예상 추가 사용량(--extra-gb)을 더해 기준을 넘으면 시작하지 않는다.
- 실행 중: 5초마다 확인하고 넘으면 명령의 프로세스 트리와 이 POC의 컨테이너만 멈춘다.
- 종료 코드: 90 시작하지 않음, 91 한도에 닿아 중지했고 남은 컨테이너가 없음을 확인, 92 컨테이너가 멈췄는지 확인하지 못함(직접 확인한다).
- 데이터 합계는 data/ 전체(녹화 원본·FFmpeg 결과물·임시 파일·SeaweedFS 데이터·가상환경)다.
"""
import argparse
import os
import shutil
import subprocess
import sys
import time
import traceback
from pathlib import Path

import psutil

from poclib import GB, disk_problems

ROOT = Path(__file__).resolve().parents[1]
DATA = ROOT / "data"
PROJECT = "yhs-recording-poc"
PROJECT_LABEL, SERVICE_LABEL = "com.docker.compose.project", "com.docker.compose.service"
SERVICES = {"mediamtx", "caddy", "seaweedfs", "ffmpeg"}  # compose.yml의 서비스와 merge.py가 같은 라벨로 띄우는 ffmpeg
HEARTBEAT = DATA / "guard/heartbeat"
REFUSED, STOPPED, STOP_FAILED = 90, 91, 92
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


def docker(*args):
    return subprocess.run(["docker", *args], capture_output=True, text=True, timeout=60)


def project_containers(docker=docker):
    """실행 중인 이 POC의 컨테이너 [ID, 서비스]. Compose 프로젝트 라벨이 정확히 같은 것만 센다. 조회하지 못하면 OSError."""
    listed = docker("ps", "--filter", f"label={PROJECT_LABEL}={PROJECT}", "--format", f'{{{{.ID}}}} {{{{.Label "{SERVICE_LABEL}"}}}}')
    if listed.returncode:
        raise OSError(listed.stderr.strip() or "docker ps 실패")
    return [line.split() for line in listed.stdout.splitlines() if line.strip()]


def stop_containers(docker=docker):
    """이 POC의 컨테이너를 멈추고, 남은 것이 없음을 확인했을 때만 True.

    아는 서비스만 멈춘다. 같은 프로젝트의 모르는 서비스는 멈추지 않고 확인 실패로 알린다."""
    try:
        found = project_containers(docker)
        owned = [row[0] for row in found if row[1:] and row[1] in SERVICES]
        if owned:
            docker("stop", "-t", "5", *owned)
        return not found or not project_containers(docker)
    except (OSError, subprocess.TimeoutExpired) as e:
        print(f"[guard] 컨테이너를 확인하지 못함: {type(e).__name__}: {e}", file=sys.stderr)
        return False


def write_beat():
    HEARTBEAT.parent.mkdir(parents=True, exist_ok=True)
    HEARTBEAT.write_text(str(time.time_ns()), encoding="ascii")


def start_containers():
    # COMPOSE_PROJECT_NAME이 있으면 compose.yml의 name보다 우선해 라벨이 달라지므로 이름을 고정한다.
    return subprocess.run(["docker", "compose", "-p", PROJECT, "up", "-d"], cwd=ROOT).returncode


def confirm(stopped, code):
    if stopped:
        return code
    print(f"[guard] 컨테이너가 멈췄는지 확인하지 못했다. 직접 확인한다: docker ps --filter label={PROJECT_LABEL}={PROJECT}", file=sys.stderr)
    return STOP_FAILED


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


def run(command, extra=0, measure=measure_disk, on_breach=stop_containers, interval=5.0, beat=lambda: None, stdin=None):
    before = measure()
    problems = disk_problems(*before, extra=extra)
    if problems:
        print(f"[guard] 시작하지 않음: {problems}", file=sys.stderr)
        return REFUSED
    peak["data"] = before[0]
    beat()
    process = subprocess.Popen(command, stdin=stdin)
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
                    return confirm(on_breach(), STOPPED)
                beat()
    finally:
        kill_tree(process.pid)
        process.wait()


def serve(extra, running=project_containers, start=start_containers, stop=stop_containers, measure=measure_disk, beat=write_beat, interval=5.0):
    """컨테이너를 켜고 Ctrl+C까지 감시한다. 어떻게 끝나든 컨테이너를 끄고 확인한다."""
    problems = disk_problems(*measure(), extra=extra)
    if problems:
        print(f"[guard] 시작하지 않음: {problems}", file=sys.stderr)
        return REFUSED
    try:
        found = running()
    except (OSError, subprocess.TimeoutExpired) as e:
        print(f"[guard] 시작하지 않음: 실행 중인 컨테이너를 확인하지 못함: {type(e).__name__}: {e}", file=sys.stderr)
        return REFUSED
    if found:  # 이어받으면 끝날 때 다른 실행의 컨테이너까지 멈춘다.
        print(f"[guard] 시작하지 않음: {PROJECT} 컨테이너 {len(found)}개가 이미 실행 중이다. 쓰는 중이 아니면 멈추고 다시 실행한다: docker stop {' '.join(row[0] for row in found)}", file=sys.stderr)
        return REFUSED
    try:
        code = start()
        if code == 0:
            print("[guard] 감시 시작. 측정은 다른 창에서 하고, 끝나면 여기서 Ctrl+C를 누른다.", file=sys.stderr)
            # 할 일이 없는 명령을 감싸 같은 감시 반복을 쓴다. 감시기가 죽으면 stdin이 닫혀 이 명령도 끝난다.
            code = run([sys.executable, "-c", "import sys; sys.stdin.read()"], extra, measure, lambda: True, interval, beat, subprocess.PIPE)
            if code == REFUSED:  # 켜는 사이에 한도를 넘었다. 이미 켰으므로 중지로 알린다.
                code = STOPPED
    except KeyboardInterrupt:
        code = 0
    except Exception:
        traceback.print_exc()
        code = 1
    return confirm(stop(), code)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serve", action="store_true", help="컨테이너를 켜고 Ctrl+C까지 감시한다")
    parser.add_argument("--extra-gb", type=float, required=True, help="이 명령이 더 쓸 것으로 예상하는 최대 용량")
    parser.add_argument("command", nargs=argparse.REMAINDER)
    args = parser.parse_args()
    command = args.command[1:] if args.command[:1] == ["--"] else args.command
    if args.serve == bool(command):
        parser.error("--serve와 감쌀 명령 중 하나만 준다")
    DATA.mkdir(exist_ok=True)
    extra = int(args.extra_gb * GB)
    code = serve(extra) if args.serve else run(command, extra=extra)
    data, free_data, free_system = measure_disk()
    print(f"[guard] 종료 {code}, 데이터 {data / GB:.2f}GB(최대 {max(peak['data'], data) / GB:.2f}GB), "
          f"저장 드라이브 여유 {free_data / GB:.1f}GB, 시스템 드라이브 여유 {free_system / GB:.1f}GB", file=sys.stderr)
    raise SystemExit(code)


if __name__ == "__main__":
    main()
