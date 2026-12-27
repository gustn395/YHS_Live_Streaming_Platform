"""디스크 감시 실행기 테스트. 실제 자식 프로세스를 띄우고 디스크 측정값만 바꿔 넣는다."""
import contextlib
import io
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

import psutil

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import guard  # noqa: E402

GB = 1000**3
OK = (1 * GB, 30 * GB, 13 * GB)


class Guard(unittest.TestCase):
    def setUp(self):
        self.stopped = []
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.marker = Path(self.tmp.name) / "marker"

    def run_guard(self, measures, code, extra=0, stop_result=True, **options):
        values = iter(measures)
        last = [None]

        def measure():
            last[0] = next(values, last[0])
            return last[0]

        return guard.run([sys.executable, "-c", code], extra=extra, measure=measure,
                         on_breach=lambda: self.stopped.append(True) or stop_result, interval=0.1, **options)

    def test_returns_the_exit_code_of_the_command(self):
        self.assertEqual(3, self.run_guard([OK], "raise SystemExit(3)"))
        self.assertEqual([], self.stopped)

    def test_does_not_start_when_expected_usage_would_break_the_limit(self):
        code = f"open({str(self.marker)!r}, 'w').close()"
        self.assertEqual(guard.REFUSED, self.run_guard([(6 * GB, 30 * GB, 13 * GB)], code, extra=5 * GB))
        self.assertFalse(self.marker.exists())

    def test_kills_the_command_and_its_children_when_the_limit_breaks_during_the_run(self):
        child = f"import time; time.sleep(2); open({str(self.marker)!r}, 'w').close()"
        code = f"import subprocess, sys; subprocess.run([sys.executable, '-c', {child!r}])"
        started = time.monotonic()
        self.assertEqual(guard.STOPPED, self.run_guard([OK, OK, OK, (10 * GB, 20 * GB, 13 * GB)], code))
        self.assertLess(time.monotonic() - started, 1.8)
        time.sleep(2.2)
        self.assertFalse(self.marker.exists(), "손자 프로세스가 살아남았다")
        self.assertEqual([True], self.stopped)

    def test_reports_a_breach_whose_containers_did_not_stop_as_a_different_failure(self):
        code = "import time; time.sleep(5)"
        self.assertEqual(guard.STOP_FAILED, self.run_guard([OK, OK, (10 * GB, 20 * GB, 13 * GB)], code, stop_result=False))

    def test_beats_only_while_the_disk_is_within_the_limits(self):
        beats = []
        self.run_guard([OK, OK, OK, (10 * GB, 20 * GB, 13 * GB)], "import time; time.sleep(5)", beat=lambda: beats.append(1))
        self.assertEqual(3, len(beats), "시작할 때 1번, 정상 측정 2번. 한도를 넘은 측정에는 신호를 보내지 않는다")


class FakeDocker:
    """docker 명령 대역. ps에 차례로 돌려줄 컨테이너 목록과 stop의 종료 코드를 정한다."""

    def __init__(self, listings, stop_code=0, ps_code=0):
        self.listings, self.stop_code, self.ps_code, self.calls = list(listings), stop_code, ps_code, []

    def __call__(self, *args):
        self.calls.append(args)
        if args[0] == "ps":
            return subprocess.CompletedProcess(args, self.ps_code, "\n".join(self.listings.pop(0) if self.listings else []), "")
        return subprocess.CompletedProcess(args, self.stop_code, "", "")


class StopContainers(unittest.TestCase):
    def test_succeeds_only_after_checking_that_nothing_is_left(self):
        docker = FakeDocker([["a1", "b2"], []])
        self.assertTrue(guard.stop_containers(docker))
        self.assertEqual(("stop", "-t", "5", "a1", "b2"), docker.calls[1])

    def test_fails_when_a_container_is_still_running(self):
        self.assertFalse(guard.stop_containers(FakeDocker([["a1"], ["a1"]], stop_code=1)))

    def test_fails_when_docker_cannot_be_queried(self):
        self.assertFalse(guard.stop_containers(FakeDocker([], ps_code=1)))

    def test_fails_when_docker_is_missing_or_hangs(self):
        for error in (FileNotFoundError("docker"), subprocess.TimeoutExpired("docker", 60)):
            def docker(*args, error=error):
                raise error
            self.assertFalse(guard.stop_containers(docker))


class Serve(unittest.TestCase):
    """녹화할 수 있는 시간 전체를 감시하는 모드. 컨테이너 시작·중지만 대역으로 바꾼다."""

    def serve(self, measures, up_code=0, stop_result=True):
        values, last, self.events = iter(measures), [None], []

        def measure():
            last[0] = next(values, last[0])
            return last[0]

        def start():
            self.events.append("up")
            return up_code

        return guard.serve(0, start=start, stop=lambda: self.events.append("stop") or stop_result, measure=measure,
                           beat=lambda: self.events.append("beat"), interval=0.05)

    def test_does_not_start_the_containers_when_the_disk_is_already_over_the_limit(self):
        self.assertEqual(guard.REFUSED, self.serve([(10 * GB, 30 * GB, 13 * GB)]))
        self.assertEqual([], self.events)

    def test_stops_the_containers_when_the_limit_breaks(self):
        self.assertEqual(guard.STOPPED, self.serve([OK, OK, OK, (10 * GB, 30 * GB, 13 * GB)]))
        self.assertEqual("up", self.events[0])
        self.assertEqual("stop", self.events[-1])

    def test_stops_what_started_when_the_containers_fail_to_come_up(self):
        self.assertEqual(1, self.serve([OK], up_code=1))
        self.assertEqual(["up", "stop"], self.events)

    def test_does_not_report_success_when_the_containers_did_not_stop(self):
        self.assertEqual(guard.STOP_FAILED, self.serve([OK], up_code=1, stop_result=False))

    def test_reports_an_unconfirmed_stop_even_when_the_guard_itself_fails(self):
        def broken_beat():
            raise PermissionError("heartbeat")

        for stopped, expected in ((True, 1), (False, guard.STOP_FAILED)):
            with self.subTest(stopped=stopped), contextlib.redirect_stderr(io.StringIO()) as err:
                self.assertEqual(expected, guard.serve(0, start=lambda: 0, stop=lambda: stopped, measure=lambda: OK, beat=broken_beat, interval=0.05))
                self.assertIn("PermissionError", err.getvalue())

    def test_leaves_no_process_behind_when_the_guard_is_killed(self):
        code = f"import sys; sys.path.insert(0, {str(Path(guard.__file__).parent)!r}); import guard; guard.serve(0, start=lambda: 0, stop=lambda: True, measure=lambda: {OK}, beat=lambda: None)"
        process = subprocess.Popen([sys.executable, "-c", code], stderr=subprocess.DEVNULL)
        children, deadline = [], time.time() + 15
        # venv의 python.exe는 실제 Python을 자식으로 띄우므로 감시기 자신도 자식에 들어 있다.
        while time.time() < deadline and not any("stdin" in " ".join(c.cmdline()) or "sleep" in " ".join(c.cmdline()) for c in children):
            time.sleep(0.2)
            children = psutil.Process(process.pid).children(recursive=True)
        waiting = [c for c in children if "import guard" not in " ".join(c.cmdline())]
        self.assertTrue(waiting)
        for c in [p for p in children if p not in waiting]:
            c.kill()
        process.kill()
        _, alive = psutil.wait_procs(waiting, timeout=5)
        for c in alive:
            c.kill()
        self.assertEqual([], alive)

    def test_reports_stopped_when_the_limit_breaks_while_the_containers_come_up(self):
        self.assertEqual(guard.STOPPED, self.serve([OK, (10 * GB, 30 * GB, 13 * GB)]))
        self.assertEqual(["up", "stop"], self.events)


@unittest.skipUnless(shutil.which("sh"), "sh가 없다")
class DeadManSwitch(unittest.TestCase):
    """감시기가 죽으면 녹화기가 스스로 멈춘다. MediaMTX 대신 계속 도는 명령을 넣는다."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.beat = Path(self.tmp.name) / "heartbeat"
        self.started, self.ended = Path(self.tmp.name) / "started", Path(self.tmp.name) / "ended"
        script = Path(guard.__file__).resolve().parents[1] / "guarded.sh"
        fake = f"trap 'echo x > {self.ended.as_posix()}; exit 0' TERM; echo x > {self.started.as_posix()}; while :; do sleep 0.1; done"
        self.command = [shutil.which("sh"), script.as_posix(), self.beat.as_posix(), "3", "sh", "-c", fake]

    def test_does_not_start_recording_on_a_stale_signal(self):
        self.beat.write_text("old")
        self.assertNotEqual(0, subprocess.run(self.command, capture_output=True, timeout=30).returncode)
        self.assertFalse(self.started.exists())

    def test_stops_recording_cleanly_after_the_signal_ends(self):
        self.beat.write_text("0")
        process = subprocess.Popen(self.command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(process.kill)
        for i in range(1, 7):  # 신호가 오는 동안(한계 3초보다 길게)에는 계속 돈다
            time.sleep(1)
            self.beat.write_text(str(i))
        self.assertTrue(self.started.exists())
        self.assertIsNone(process.poll())
        self.assertNotEqual(0, process.wait(timeout=20))
        self.assertTrue(self.ended.exists(), "종료 신호 없이 죽으면 녹화 파일이 마감되지 않는다")

    def test_kills_a_recorder_that_ignores_the_stop_signal(self):
        alive = Path(self.tmp.name) / "alive"
        self.command[-1] = f"trap '' TERM; i=0; while [ $i -lt 300 ]; do i=$((i+1)); echo $i > {alive.as_posix()}; sleep 0.1; done"
        self.beat.write_text("0")
        process = subprocess.Popen(self.command, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(process.kill)
        time.sleep(1.5)
        self.beat.write_text("1")
        self.assertNotEqual(0, process.wait(timeout=25))
        last = alive.read_text()
        time.sleep(1)
        self.assertEqual(last, alive.read_text(), "녹화기가 계속 돈다")


if __name__ == "__main__":
    unittest.main()
