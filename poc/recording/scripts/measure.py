"""녹화 통합 검증의 자원 측정(RC-T093, RC-D087). 결과와 재현 조건: docs/recording/regression-log.md

  python poc/recording/scripts/measure.py sample --pid <Backend PID> --out <CSV> [--container 이름]... [--min-free D:=20]...
      5초마다 JVM·컨테이너·PC의 값을 CSV에 적는다. Ctrl+C나 --stop-file이 생기면 끝낸다. 여유 공간이 기준보다 적으면 91로 끝난다.
  python poc/recording/scripts/measure.py summary --csv <CSV> [--gc-log <파일>] [--from <시각> --to <시각>]
      그 구간의 최소·평균·최대와 GC 이후 Heap을 보인다.
  python poc/recording/scripts/measure.py delay --limit <초> (--recordings <녹화 폴더> --ffprobe <파일> [--save <JSON>] | --files <JSON>)
                                                [--csv <CSV> --from <시각> --to <시각> --speed <송출기의 최저 속도>]
      한도에 닿은 때부터 녹화가 멈춘 때까지의 지연(RC-T054). 후처리가 원본을 지우기 전에 돌린다. 합격이 아니면 1로 끝난다.

- Windows에서 돌린다. 메모리는 Working Set이라 Linux의 RSS와 같은 값이 아니다. 페이징은 PC 전체의 값이다.
- JVM은 `-Xlog:gc*:file=<파일>:time,uptime,level,tags`로 띄운다. GC를 강제하지 않는다. 현재 Heap은 같은 JDK의 jstat으로 읽는다.
- 후처리 FFmpeg는 Backend의 자식 프로세스다. 표본 사이에 시작하고 끝난 것은 CPU에 들어가지 않는다.
- 별도 서버나 저장소를 쓰지 않는다.
"""
import argparse
import csv
import ctypes
import json
import math
import re
import shutil
import subprocess
import sys
import threading
import time
from dataclasses import dataclass
from datetime import datetime, timezone
from pathlib import Path

UNITS = {"B": 1, "KiB": 1024, "MiB": 1024**2, "GiB": 1024**3, "kB": 1000, "MB": 1000**2, "GB": 1000**3}
LOW_SPACE = 91


# ---- 해석 ----

def docker_stats(line: str) -> tuple[str, float, float] | None:
    """`docker stats --format json` 한 줄의 (이름, CPU %, 메모리 byte). CPU 100%는 코어 하나다. 값이 없으면 None."""
    row = json.loads(line)
    memory = re.match(r"([\d.]+)([A-Za-z]+) /", row["MemUsage"])
    cpu = re.match(r"([\d.]+)%", row["CPUPerc"])
    return (row["Name"], float(cpu[1]), float(memory[1]) * UNITS[memory[2]]) if memory and cpu else None


def jstat_heap(header: str, line: str) -> tuple[int, int]:
    """`jstat -gc`의 Heap (사용, 확보) byte."""
    value = {name: 0.0 if cell == "-" else float(cell) for name, cell in zip(header.split(), line.split())}
    return (int(sum(value[name] for name in ("S0U", "S1U", "EU", "OU")) * 1024),
            int(sum(value[name] for name in ("S0C", "S1C", "EC", "OC")) * 1024))


@dataclass(frozen=True)
class Pause:
    at: datetime
    before_mb: int
    after_mb: int
    total_mb: int
    millis: float
    forced: bool


PAUSE = re.compile(r"\[(\S+?)\].*GC\(\d+\) (Pause .*?) (\d+)M->(\d+)M\((\d+)M\) ([\d.]+)ms")
FORCED = ("System.gc()", "Diagnostic Command", "Heap Inspection", "Heap Dump")


def gc_pauses(lines) -> list[Pause]:
    """끝난 정지만. 동시 단계는 애플리케이션을 멈추지 않아 뺀다."""
    found = (PAUSE.search(line) for line in lines)
    return [Pause(datetime.strptime(m[1], "%Y-%m-%dT%H:%M:%S.%f%z"), int(m[3]), int(m[4]), int(m[5]), float(m[6]),
                  any(cause in m[2] for cause in FORCED)) for m in found if m]


def gc_summary(pauses: list[Pause], start: datetime, end: datetime) -> dict:
    """구간의 자연 발생한 GC. 강제된 GC는 수만 센다."""
    inside = [pause for pause in pauses if start <= pause.at <= end]
    natural = [pause for pause in inside if not pause.forced]
    after = [pause.after_mb for pause in natural]
    return {"count": len(natural), "pause_total_ms": round(sum(pause.millis for pause in natural), 1),
            "pause_max_ms": round(max((pause.millis for pause in natural), default=0), 1),
            "after_first_mb": after[0] if after else None, "after_last_mb": after[-1] if after else None,
            "after_max_mb": max(after, default=None), "forced": len(inside) - len(natural)}


# ---- 판정 ----

MAX_OVER = 30  # 한도에 실제로 닿은 때부터 녹화가 멈출 때까지의 합격 기준(RC-D031, RC-D044)
PART = 1       # recordPartDuration. 아직 쓰지 않은 조각만큼 파일의 끝이 실제 중지보다 이를 수 있다


@dataclass(frozen=True)
class StopDelay:
    seconds: float
    error: float
    verdict: str


def stop_delay(limit: float, media: float, written: float) -> StopDelay:
    """한도에 닿은 때부터 녹화가 멈춘 때까지(초).

    media는 영상 자체의 길이다. written은 파일 수정 시각에서 이름의 시작 시각을 뺀 값으로, 제품이 한도를 세는 방법과 같다. 둘 다 같은 파일의
    시작을 0으로 두므로 Backend 시계와 견주지 않는다. 더 긴 쪽을 쓰고 둘의 차이와 조각 하나를 오차로 본다.
    """
    seconds = max(media, written) - limit
    error = abs(media - written) + PART
    if min(media, written) < limit or abs(seconds - MAX_OVER) <= error:
        verdict = "판정 불가"
    else:
        verdict = "합격" if seconds < MAX_OVER else "불합격"
    return StopDelay(seconds, error, verdict)


@dataclass(frozen=True)
class RecordedFile:
    """start는 파일 이름의 시작 시각(epoch 초)이고, media와 written은 stop_delay와 같다."""
    start: float
    media: float
    written: float


def recorded_files(root: Path, media_length) -> dict[str, list[RecordedFile]]:
    """녹화 폴더(live/<경로 식별자>)마다 시작 순서의 파일."""
    found = {}
    for path in sorted(root.glob("live/*/*_Z.mp4")):
        start = datetime.strptime(path.name[:26], "%Y-%m-%d_%H-%M-%S-%f").replace(tzinfo=timezone.utc).timestamp()
        found.setdefault(path.parent.name, []).append(
            RecordedFile(start, media_length(path), path.stat().st_mtime - start))
    return found


def split_delay(limit: float, files: list[RecordedFile]) -> StopDelay:
    """파일이 나뉜 녹화의 지연. files는 시작 순서다.

    제품처럼 파일 길이를 더해 한도에 닿은 때를 찾는다. 닿기 전의 빈 시간은 한도에 들어가지 않고, 닿은 뒤의 빈 시간은 지연에 들어간다.
    """
    ends = []
    for lengths in ([file.media for file in files], [file.written for file in files]):
        total, before_limit = 0.0, True
        for index, (file, length) in enumerate(zip(files, lengths)):
            total += length
            if index and not before_limit:
                total += file.start - (files[index - 1].start + lengths[index - 1])
            before_limit = before_limit and total < limit
        ends.append(total)
    return stop_delay(limit, *ends)


def delay_summary(delays: list[StopDelay]) -> dict:
    seconds = sorted(delay.seconds for delay in delays)
    verdicts = [delay.verdict for delay in delays]
    return {"count": len(delays), "average": round(sum(seconds) / len(seconds), 2),
            "p95": round(seconds[math.ceil(len(seconds) * 0.95) - 1], 2), "max": round(seconds[-1], 2),
            "over": sum(value > MAX_OVER for value in seconds), "undecided": verdicts.count("판정 불가"),
            "verdict": next((v for v in ("불합격", "판정 불가") if v in verdicts), "합격")}


SUSTAINED = 0.2  # 표본의 이 비율 이상에서 이어져야 왜곡으로 본다. 한 번 튄 값은 보지 않는다


def distortions(rows: list[dict], speeds: list[float]) -> list[str]:
    """측정을 왜곡한 원인. 하나라도 있으면 그 회차는 판정 불가다(RC-D087 (5)). speeds는 송출기마다 실시간 대비 속도다."""
    if not rows or not speeds:
        return ["측정값 없음"]
    sustained = lambda column, bad: sum(bad(float(row[column])) for row in rows) >= len(rows) * SUSTAINED
    checks = [("송출 속도", min(speeds) < 0.98), ("가용 메모리", sustained("available", lambda v: v < 0.5e9)),
              ("페이징", sustained("pages_out", lambda v: v > 100)), ("CPU", sustained("host_cpu", lambda v: v >= 95))]
    return [name for name, bad in checks if bad]


def column_summary(rows: list[dict], columns) -> dict:
    """열마다 (최소, 평균, 최대). 재지 못한 칸은 뺀다."""
    values = {column: [float(row[column]) for row in rows if row.get(column) not in (None, "")] for column in columns}
    return {column: (min(found), sum(found) / len(found), max(found)) for column, found in values.items() if found}


def low_drives(free: dict, floors: dict) -> list[str]:
    return [drive for drive, floor in floors.items() if free[drive] < floor]


# ---- 표본 ----

class CpuTime:
    """프로세스마다 이전 표본 뒤에 쓴 CPU 시간(초). baseline은 재기 시작할 때 돌고 있던 프로세스의 누적 시간이다."""

    def __init__(self, baseline: dict[int, float]):
        self.last = baseline

    def since_last(self, total: dict[int, float]) -> dict[int, float]:
        last, self.last = self.last, total
        return {pid: seconds - last.get(pid, 0) for pid, seconds in total.items()}


class Paging:
    """초당 페이지 수. 성능 카운터의 영어 이름을 쓰므로 Windows의 언어와 관계없다."""

    COUNTERS = {"pages_in": r"\Memory\Pages Input/sec", "pages_out": r"\Memory\Pages Output/sec"}

    class Value(ctypes.Structure):
        _fields_ = [("status", ctypes.c_ulong), ("value", ctypes.c_double)]

    def __init__(self):
        self.pdh, self.query, self.handles = ctypes.WinDLL("pdh"), ctypes.c_void_p(), {}
        self.check(self.pdh.PdhOpenQueryW(None, None, ctypes.byref(self.query)))
        for name, path in self.COUNTERS.items():
            self.handles[name] = ctypes.c_void_p()
            self.check(self.pdh.PdhAddEnglishCounterW(self.query, path, None, ctypes.byref(self.handles[name])))
        self.pdh.PdhCollectQueryData(self.query)

    @staticmethod
    def check(status):
        if status:
            raise OSError(f"성능 카운터를 읽을 수 없음: {status & 0xFFFFFFFF:#x}")

    def read(self) -> dict:
        self.check(self.pdh.PdhCollectQueryData(self.query))
        values = {}
        for name, handle in self.handles.items():
            value = self.Value()
            self.check(self.pdh.PdhGetFormattedCounterValue(handle, 0x200, None, ctypes.byref(value)))  # PDH_FMT_DOUBLE
            values[name] = round(value.value, 1)
        return values


class Tail:
    """계속 출력하는 명령의 마지막 줄. 표본마다 프로세스를 새로 띄우지 않는다."""

    def __init__(self, command):
        self.first = self.last = None
        self.process = subprocess.Popen(command, stdout=subprocess.PIPE, text=True, encoding="utf-8", errors="replace")
        threading.Thread(target=self.follow, daemon=True).start()

    def follow(self):
        for line in self.process.stdout:
            if self.first is None:
                self.first = line
            else:
                self.last = line

    def close(self):
        self.process.terminate()


class Containers:
    """`docker stats`는 한 번에 2초쯤 걸려 다른 표본을 늦추지 않게 따로 돈다."""

    def __init__(self, names):
        self.names, self.values, self.running = names, {}, bool(names)
        if names:
            threading.Thread(target=self.follow, daemon=True).start()

    def follow(self):
        while self.running:
            listed = subprocess.run(["docker", "ps", "--format", "{{.Names}}"], capture_output=True, text=True).stdout.split()
            present = [name for name in self.names if name in listed]
            lines = subprocess.run(["docker", "stats", "--no-stream", "--format", "json", *present], capture_output=True,
                                   text=True).stdout.splitlines() if present else []
            found = [stats for stats in map(docker_stats, lines) if stats]
            self.values = {name: (cpu, memory) for name, cpu, memory in found}
            time.sleep(1)


def sample(args) -> int:
    import psutil

    backend = psutil.Process(args.pid)
    floors = {drive: float(gigabytes) * 1e9 for drive, gigabytes in (item.split("=") for item in args.min_free)}
    drives = sorted({*floors, Path(args.out).resolve().drive})
    paging, containers = Paging(), Containers(args.container)
    jstat = Tail([args.jstat, "-gc", str(args.pid), f"{int(args.interval * 1000)}"])
    columns = ["time", "backend_cpu", "backend_working_set", "backend_private", "heap_used", "heap_committed",
               "ffmpeg_count", "ffmpeg_cpu", "ffmpeg_working_set", *(f"{name}_{kind}" for name in args.container
                                                                 for kind in ("cpu", "memory")),
               "host_cpu", "available", "pages_in", "pages_out", *(f"{drive}free" for drive in drives), "disk_read",
               "disk_write"]
    cpu_of = lambda process: sum(process.cpu_times()[:2])

    def helpers():
        """Backend가 띄운 FFmpeg와 ffprobe의 PID마다 (메모리, 누적 CPU 시간)."""
        found = {}
        for child in backend.children(recursive=True):
            try:
                if child.name().lower().startswith(("ffmpeg", "ffprobe")):
                    found[child.pid] = child.memory_info().rss, cpu_of(child)
            except psutil.NoSuchProcess:
                pass
        return found

    before = time.monotonic()
    spent = CpuTime({backend.pid: cpu_of(backend), **{pid: cpu for pid, (_, cpu) in helpers().items()}})
    disk, exit_code = psutil.disk_io_counters(), 0
    psutil.cpu_percent()
    with open(args.out, "w", newline="", encoding="utf-8") as out:
        writer = csv.DictWriter(out, columns, restval="")
        writer.writeheader()
        try:
            while not (args.stop_file and Path(args.stop_file).exists()):
                time.sleep(max(0, before + args.interval - time.monotonic()))
                now = time.monotonic()
                elapsed, before = now - before, now
                row = {"time": datetime.now().astimezone().isoformat(timespec="milliseconds")}
                try:
                    row["backend_working_set"], row["backend_private"] = backend.memory_info().rss, backend.memory_info().private
                    backend_cpu, running = cpu_of(backend), helpers()
                except psutil.NoSuchProcess:
                    print("[measure] Backend가 끝났다")
                    break
                used = spent.since_last({backend.pid: backend_cpu, **{pid: cpu for pid, (_, cpu) in running.items()}})
                row["backend_cpu"] = round(used.pop(backend.pid) / elapsed * 100, 1)
                row["ffmpeg_count"] = len(running)
                row["ffmpeg_working_set"] = sum(memory for memory, _ in running.values())
                row["ffmpeg_cpu"] = round(sum(used.values()) / elapsed * 100, 1)
                if jstat.last:
                    row["heap_used"], row["heap_committed"] = jstat_heap(jstat.first, jstat.last)
                for name, (cpu, memory) in containers.values.items():
                    row[f"{name}_cpu"], row[f"{name}_memory"] = cpu, int(memory)
                row["host_cpu"], row["available"] = psutil.cpu_percent(), psutil.virtual_memory().available
                row.update(paging.read())
                free = {drive: shutil.disk_usage(drive + "\\").free for drive in drives}
                row.update({f"{drive}free": value for drive, value in free.items()})
                io = psutil.disk_io_counters()
                row["disk_read"] = round((io.read_bytes - disk.read_bytes) / elapsed)
                row["disk_write"] = round((io.write_bytes - disk.write_bytes) / elapsed)
                disk = io
                writer.writerow(row)
                out.flush()
                low = low_drives(free, floors)
                if low:
                    print(f"[measure] 여유 공간이 기준보다 적어 끝낸다: {low}", file=sys.stderr)
                    exit_code = LOW_SPACE
                    break
        except KeyboardInterrupt:
            pass
        finally:
            containers.running = False
            jstat.close()
    return exit_code


def read_rows(args) -> list[dict]:
    start = datetime.fromisoformat(args.start) if args.start else None
    end = datetime.fromisoformat(args.end) if args.end else None
    with open(args.csv, encoding="utf-8") as source:
        return [row for row in csv.DictReader(source)
                if (not start or datetime.fromisoformat(row["time"]) >= start)
                and (not end or datetime.fromisoformat(row["time"]) <= end)]


def summary(args) -> int:
    rows = read_rows(args)
    if not rows:
        print("구간에 표본이 없다")
        return 1
    print(f"표본 {len(rows)}개, {rows[0]['time']} ~ {rows[-1]['time']}")
    for column, values in column_summary(rows, [name for name in rows[0] if name != "time"]).items():
        in_bytes = not column.endswith(("_cpu", "_count")) and not column.startswith("pages")
        unit, scale = ("MB", 1e6) if in_bytes else ("", 1)
        print(f"{column:32} 최소 {values[0] / scale:10.1f}  평균 {values[1] / scale:10.1f}  최대 {values[2] / scale:10.1f} {unit}")
    if args.gc_log:
        with open(args.gc_log, encoding="utf-8") as log:
            pauses = gc_pauses(log)
        print("GC", gc_summary(pauses, datetime.fromisoformat(rows[0]["time"]), datetime.fromisoformat(rows[-1]["time"])))
    return 0


def delay(args) -> int:
    def media_length(path):
        return float(subprocess.run([args.ffprobe, "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0",
                                     str(path)], capture_output=True, text=True, check=True).stdout)

    if args.files:
        saved = json.loads(Path(args.files).read_text(encoding="utf-8"))
        recordings = {name: [RecordedFile(*values) for values in files] for name, files in saved.items()}
    else:
        recordings = recorded_files(Path(args.recordings), media_length)
        if args.save:
            Path(args.save).write_text(json.dumps({name: [[file.start, file.media, file.written] for file in files]
                                                   for name, files in recordings.items()}), encoding="utf-8")
    if not recordings:
        print("녹화 파일이 없다")
        return 1
    delays = {name: split_delay(args.limit, files) for name, files in recordings.items()}
    for name, one in delays.items():
        print(f"{name}  파일 {len(recordings[name])}개  지연 {one.seconds:.2f}초  오차 {one.error:.2f}초  {one.verdict}")
    result = delay_summary(list(delays.values()))
    print(result)
    distorted = distortions(read_rows(args), [args.speed]) if args.csv else None
    print("왜곡:", "확인하지 않음(--csv와 --speed 필요)" if distorted is None else distorted or "없음")
    return 0 if result["verdict"] == "합격" and not distorted else 1


def main(arguments=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    commands = parser.add_subparsers(dest="command", required=True)
    one = commands.add_parser("sample")
    one.add_argument("--pid", type=int, required=True)
    one.add_argument("--out", required=True)
    one.add_argument("--container", action="append", default=[])
    one.add_argument("--min-free", action="append", default=[])
    one.add_argument("--interval", type=float, default=5)
    one.add_argument("--jstat", default="jstat")
    one.add_argument("--stop-file")
    two = commands.add_parser("summary")
    two.add_argument("--csv", required=True)
    two.add_argument("--gc-log")
    two.add_argument("--from", dest="start")
    two.add_argument("--to", dest="end")
    three = commands.add_parser("delay")
    three.add_argument("--limit", type=float, required=True)
    source = three.add_mutually_exclusive_group(required=True)
    source.add_argument("--recordings")
    source.add_argument("--files")
    three.add_argument("--ffprobe", default="ffprobe")
    three.add_argument("--save")
    three.add_argument("--csv")
    three.add_argument("--from", dest="start")
    three.add_argument("--to", dest="end")
    three.add_argument("--speed", type=float)
    args = parser.parse_args(arguments)
    if args.command == "delay" and (args.csv is None) != (args.speed is None):
        three.error("왜곡을 확인하려면 --csv와 --speed를 함께 줘야 한다")
    return {"sample": sample, "summary": summary, "delay": delay}[args.command](args)


if __name__ == "__main__":
    sys.exit(main())
