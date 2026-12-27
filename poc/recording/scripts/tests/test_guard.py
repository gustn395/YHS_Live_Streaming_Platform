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
from unittest import mock

import psutil

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import guard  # noqa: E402
import merge  # noqa: E402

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
    """실행 중인 컨테이너를 가진 docker 대역. ID → 라벨. --filter label=키=값은 실제 Docker처럼 정확히 일치할 때만 고른다."""

    def __init__(self, containers, stop_works=True, ps_codes=()):
        self.containers, self.stop_works, self.ps_codes = dict(containers), stop_works, list(ps_codes)

    def __call__(self, *args):
        if args[0] == "stop":
            for container in args[3:]:
                if self.stop_works:
                    del self.containers[container]
            return subprocess.CompletedProcess(args, 0 if self.stop_works else 1, "", "")
        assert args[args.index("--format") + 1] == '{{.ID}} {{.Label "com.docker.compose.service"}}', args
        code = self.ps_codes.pop(0) if self.ps_codes else 0
        wanted = [args[i + 1].removeprefix("label=").split("=", 1) for i, a in enumerate(args) if a == "--filter"]
        found = [(c, labels) for c, labels in self.containers.items() if all(labels.get(k) == v for k, v in wanted)]
        lines = [f"{c} {labels.get('com.docker.compose.service', '')}" for c, labels in found]
        return subprocess.CompletedProcess(args, code, "" if code else "\n".join(lines), "")


def labels(project, service):
    return {"com.docker.compose.project": project, "com.docker.compose.service": service}


OWNED = {name: labels("yhs-recording-poc", name) for name in ("mediamtx", "caddy", "seaweedfs", "ffmpeg")}
# 이름이 아니라 라벨이 기준이다. 접두사가 같은 다른 프로젝트와 라벨이 없는 컨테이너는 이 POC의 것이 아니다.
OTHERS = {"yhs-recording-poc-2-mediamtx-1": labels("yhs-recording-poc-2", "mediamtx"), "yhs-recording-poc-manual": {}}


class StopContainers(unittest.TestCase):
    def test_stops_every_owned_container_and_nothing_else(self):
        docker = FakeDocker({**OWNED, **OTHERS})
        self.assertTrue(guard.stop_containers(docker))
        self.assertEqual(OTHERS, docker.containers)

    def test_succeeds_when_only_other_projects_are_running(self):
        docker = FakeDocker(OTHERS)
        self.assertTrue(guard.stop_containers(docker))
        self.assertEqual(OTHERS, docker.containers)

    def test_does_not_touch_or_confirm_an_unknown_service_of_the_project(self):
        unknown = {"x1": labels("yhs-recording-poc", "other"), "x2": {"com.docker.compose.project": "yhs-recording-poc"}}
        for name, value in unknown.items():
            with self.subTest(name), contextlib.redirect_stderr(io.StringIO()):
                docker = FakeDocker({**OWNED, name: value})
                self.assertFalse(guard.stop_containers(docker))
                self.assertEqual({name: value}, docker.containers)

    def test_fails_when_a_container_is_still_running(self):
        self.assertFalse(guard.stop_containers(FakeDocker(OWNED, stop_works=False)))

    def test_fails_when_docker_cannot_be_queried(self):
        for codes in ((1,), (0, 1)):  # 중지 전 조회, 중지 뒤 확인
            with self.subTest(codes), contextlib.redirect_stderr(io.StringIO()):
                docker = FakeDocker({**OWNED, **OTHERS}, ps_codes=codes)
                self.assertFalse(guard.stop_containers(docker))
                self.assertLessEqual(OTHERS.keys(), docker.containers.keys())

    def test_fails_when_docker_is_missing_or_hangs(self):
        for error in (FileNotFoundError("docker"), subprocess.TimeoutExpired("docker", 60)):
            def docker(*args, error=error):
                raise error
            self.assertFalse(guard.stop_containers(docker))

    def test_the_merge_container_carries_the_ownership_labels(self):
        command = merge.container_ffmpeg()
        given = dict(command[i + 1].split("=", 1) for i, a in enumerate(command) if a == "--label")
        self.assertEqual(OWNED["ffmpeg"], given)


class StopPaths(unittest.TestCase):
    """정상 종료, 한도 초과, 기동 실패가 모두 같은 소유권 기준과 종료 코드를 쓴다."""

    OVER = (10 * GB, 30 * GB, 13 * GB)

    def paths(self, stop):
        def interrupted():
            raise KeyboardInterrupt

        def disk(*values):
            left = list(values)
            return lambda: left.pop(0) if len(left) > 1 else left[0]

        options = {"running": lambda: [], "stop": stop, "beat": lambda: None, "interval": 0.05}
        yield "정상 종료", 0, lambda: guard.serve(0, start=lambda: 0, measure=disk(OK), **{**options, "beat": interrupted})
        yield "켜는 중 Ctrl+C", 0, lambda: guard.serve(0, start=interrupted, measure=disk(OK), **options)
        yield "한도 초과", guard.STOPPED, lambda: guard.serve(0, start=lambda: 0, measure=disk(OK, OK, OK, self.OVER), **options)
        yield "기동 실패", 1, lambda: guard.serve(0, start=lambda: 1, measure=disk(OK), **options)
        yield "감싼 명령의 한도 초과", guard.STOPPED, lambda: guard.run([sys.executable, "-c", "import time; time.sleep(5)"], measure=disk(OK, self.OVER), on_breach=stop, interval=0.05)

    def test_stops_only_owned_containers(self):
        docker = FakeDocker({})
        for name, code, act in self.paths(lambda: guard.stop_containers(docker)):
            with self.subTest(name), contextlib.redirect_stderr(io.StringIO()):
                docker.containers = {**OWNED, **OTHERS}
                self.assertEqual(code, act())
                self.assertEqual(OTHERS, docker.containers)

    def test_returns_92_and_stops_nothing_when_ownership_cannot_be_checked(self):
        docker = FakeDocker({})
        for name, _, act in self.paths(lambda: guard.stop_containers(docker)):
            with self.subTest(name), contextlib.redirect_stderr(io.StringIO()):
                docker.containers, docker.ps_codes = {**OWNED, **OTHERS}, [1]
                self.assertEqual(guard.STOP_FAILED, act())
                self.assertEqual({**OWNED, **OTHERS}, docker.containers)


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

        return guard.serve(0, running=lambda: [], start=start, stop=lambda: self.events.append("stop") or stop_result, measure=measure,
                           beat=lambda: self.events.append("beat"), interval=0.05)

    def test_does_not_start_the_containers_when_the_disk_is_already_over_the_limit(self):
        self.assertEqual(guard.REFUSED, self.serve([(10 * GB, 30 * GB, 13 * GB)]))
        self.assertEqual([], self.events)

    def test_refuses_to_start_while_the_same_project_is_running_and_leaves_it_alone(self):
        for name, containers, ps_codes in (("전체 실행 중", OWNED, []), ("일부만 남음", {"caddy": OWNED["caddy"]}, []), ("조회 실패", OWNED, [1])):
            with self.subTest(name), contextlib.redirect_stderr(io.StringIO()) as err:
                docker, events = FakeDocker(containers, ps_codes=ps_codes), []
                code = guard.serve(0, running=lambda: guard.project_containers(docker), start=lambda: events.append("up") or 0,
                                   stop=lambda: guard.stop_containers(docker), measure=lambda: OK, beat=lambda: events.append("beat"), interval=0.05)
                self.assertEqual((guard.REFUSED, [], containers), (code, events, docker.containers))
                self.assertIn("시작하지 않음", err.getvalue())
                if not ps_codes:  # 병합 FFmpeg는 docker compose stop으로 멈추지 않으므로 ID로 안내한다
                    self.assertIn("docker stop " + " ".join(containers), err.getvalue())

    def test_starts_the_project_whose_label_it_looks_for(self):
        """COMPOSE_PROJECT_NAME이 compose.yml의 name보다 우선하므로 명령에서 고정한다."""
        with mock.patch.object(guard.subprocess, "run", return_value=mock.Mock(returncode=0)) as run:
            self.assertEqual(0, guard.start_containers())
        self.assertEqual(["docker", "compose", "-p", "yhs-recording-poc", "up", "-d"], run.call_args.args[0])

    def test_starts_while_only_other_projects_are_running(self):
        docker, events = FakeDocker(OTHERS), []
        with contextlib.redirect_stderr(io.StringIO()):
            guard.serve(0, running=lambda: guard.project_containers(docker), start=lambda: events.append("up") or 1, stop=lambda: guard.stop_containers(docker), measure=lambda: OK)
        self.assertEqual((["up"], OTHERS), (events, docker.containers))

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
                self.assertEqual(expected, guard.serve(0, running=lambda: [], start=lambda: 0, stop=lambda: stopped, measure=lambda: OK, beat=broken_beat, interval=0.05))
                self.assertIn("PermissionError", err.getvalue())

    def test_leaves_no_process_behind_when_the_guard_is_killed(self):
        code = f"import sys; sys.path.insert(0, {str(Path(guard.__file__).parent)!r}); import guard; guard.serve(0, running=lambda: [], start=lambda: 0, stop=lambda: True, measure=lambda: {OK}, beat=lambda: None)"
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
        self.tmp = tempfile.TemporaryDirectory(prefix="guard with space ")
        self.addCleanup(self.tmp.cleanup)
        self.beat = Path(self.tmp.name) / "heartbeat"
        self.started, self.ended = Path(self.tmp.name) / "started", Path(self.tmp.name) / "ended"
        script = Path(guard.__file__).resolve().parents[1] / "guarded.sh"
        fake = "trap 'echo x > \"$2\"; exit 0' TERM; echo x > \"$1\"; while :; do sleep 0.1; done"
        self.command = [shutil.which("sh"), script.as_posix(), self.beat.as_posix(), "3", "sh", "-c", fake, "sh", self.started.as_posix(), self.ended.as_posix()]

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
        self.command[-4:] = ["trap '' TERM; i=0; while [ $i -lt 300 ]; do i=$((i+1)); echo $i > \"$1\"; sleep 0.1; done", "sh", alive.as_posix()]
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
