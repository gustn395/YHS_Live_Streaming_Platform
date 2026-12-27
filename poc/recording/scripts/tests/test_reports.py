"""집계 도구(onoff.py, startup.py)의 실패 경로 테스트. Docker와 ffprobe만 대역으로 바꾼다."""
import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import onoff  # noqa: E402
import startup  # noqa: E402


def onoff_result():
    counters = lambda i: {"frames": i * 30, "bytes": i * 300_000, "decoded": i * 30, "dropped": 0, "lost": 0, "freezes": 0, "delays": [50, 60]}
    return {"parts": [{"from": 0, "to": 20_000}], "samples": [{"t": i * 1000, "out": counters(i), "in": counters(i)} for i in range(1, 21)],
            "usage": [{"t": i * 1000, "line": "5.5% 32.5MiB / 7.7GiB 0B / 0B"} for i in range(1, 21)]}


class OnOff(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)

    def run_with(self, files):
        for name, data in files.items():
            (self.folder / f"onoff-{name}.json").write_text(data if isinstance(data, str) else json.dumps(data), encoding="utf-8")
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = onoff.main(self.folder)
        return code, [json.loads(line) for line in out.getvalue().splitlines()], err.getvalue()

    def test_summarizes_a_complete_run(self):
        code, rows, _ = self.run_with({"rec-1": onoff_result()})
        self.assertEqual((0, 30.0, 60, 5.5, 32.5), (code, rows[0]["send_fps"], rows[0]["delay_p50"], rows[0]["cpu_p50"], rows[0]["mem_max_mib"]))

    def test_fails_when_there_is_nothing_to_summarize(self):
        code, rows, err = self.run_with({})
        self.assertEqual((1, []), (code, rows))
        self.assertIn("onoff-*.json", err)

    def test_names_a_run_it_cannot_summarize_and_continues(self):
        broken = {"a-noparts": {**onoff_result(), "parts": []}, "b-short": {**onoff_result(), "samples": onoff_result()["samples"][:5]},
                  "c-nousage": {**onoff_result(), "usage": []}, "d-notjson": "{", "e-noview": {**onoff_result(), "samples": [{**s, "in": None} for s in onoff_result()["samples"]]}}
        code, rows, err = self.run_with({**broken, "z-good": onoff_result()})
        self.assertEqual(["onoff-z-good"], [r["run"] for r in rows])
        self.assertEqual(1, code)
        for name in broken:
            self.assertIn(f"onoff-{name}.json", err)


LOG = """2026-12-26T11:00:00.000000000Z 2026/12/26 11:00:00 INF [path live/rec-a] stream is available and online, 2 tracks
2026-12-26T11:00:00.100000000Z 2026/12/26 11:00:00 DEB [path live/rec-a] [recorder] creating segment /recordings/live/rec-a/1.mp4
"""


class Startup(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.out = Path(tmp.name) / "startup.json"
        self.out.write_text("이전 결과", encoding="utf-8")

    def run_with(self, log_code=0, log=LOG, probe_code=0):
        def run(command, **_):
            if command[0] == "docker":
                return subprocess.CompletedProcess(command, log_code, log, "no such service")
            return subprocess.CompletedProcess(command, probe_code, "0.120000,K__\n", "moov atom not found")

        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return startup.main([], run=run, out=self.out)

    def test_saves_the_result_when_every_step_succeeds(self):
        self.assertEqual(0, self.run_with())
        self.assertEqual([["0.120000", "K__"]], json.loads(self.out.read_text(encoding="utf-8"))[0]["first_video"])

    def test_keeps_the_previous_result_when_a_step_fails(self):
        for failure in ({"log_code": 1, "log": ""}, {"probe_code": 1}, {"log": ""}):
            self.assertEqual(1, self.run_with(**failure), failure)
            self.assertEqual("이전 결과", self.out.read_text(encoding="utf-8"), failure)


if __name__ == "__main__":
    unittest.main()
