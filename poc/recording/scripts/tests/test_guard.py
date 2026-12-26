"""디스크 감시 실행기 테스트. 실제 자식 프로세스를 띄우고 디스크 측정값만 바꿔 넣는다."""
import sys
import tempfile
import time
import unittest
from pathlib import Path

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

    def run_guard(self, measures, code, extra=0):
        values = iter(measures)
        last = [None]

        def measure():
            last[0] = next(values, last[0])
            return last[0]

        return guard.run([sys.executable, "-c", code], extra=extra, measure=measure,
                         on_breach=lambda: self.stopped.append(True), interval=0.1)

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


if __name__ == "__main__":
    unittest.main()
