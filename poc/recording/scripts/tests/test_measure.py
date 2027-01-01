"""자원 측정 도구의 순수 로직 테스트. 실행: python -m unittest discover -s poc/recording/scripts/tests"""
import contextlib
import io
import json
import os
import sys
import tempfile
import unittest
from datetime import datetime, timedelta, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import measure  # noqa: E402
from measure import RecordedFile  # noqa: E402

KST = timezone(timedelta(hours=9))


class DockerStats(unittest.TestCase):
    def test_reads_cpu_and_memory_with_binary_units(self):
        line = '{"Name":"mtx","CPUPerc":"153.20%","MemUsage":"1.5GiB / 7.65GiB"}'
        self.assertEqual(("mtx", 153.2, 1.5 * 1024**3), measure.docker_stats(line))
        self.assertEqual(312.5 * 1024**2, measure.docker_stats(
            '{"Name":"a","CPUPerc":"0.00%","MemUsage":"312.5MiB / 7.65GiB"}')[2])

    def test_a_stopped_container_has_no_values(self):
        self.assertIsNone(measure.docker_stats('{"Name":"a","CPUPerc":"--","MemUsage":"-- / --"}'))


class Jstat(unittest.TestCase):
    HEADER = "    S0C         S1C         S0U         S1U          EC           EU           OC           OU          MC         MU       YGC"

    def test_adds_the_used_and_committed_parts_of_the_heap(self):
        used, committed = measure.jstat_heap(self.HEADER, "  0.0  1024.0  0.0  512.0  2048.0  100.0  4096.0  300.0  900.0  800.0  5")
        self.assertEqual((912 * 1024, 7168 * 1024), (used, committed))

    def test_an_unused_survivor_space_is_zero(self):
        used, _ = measure.jstat_heap(self.HEADER, "  0.0  0.0  -  -  2048.0  100.0  4096.0  300.0  900.0  800.0  0")
        self.assertEqual(400 * 1024, used)


class GcLog(unittest.TestCase):
    LOG = [
        "[2026-12-31T15:00:01.000+0900][1.0s][info][gc,start    ] GC(0) Pause Young (Normal) (G1 Evacuation Pause)",
        "[2026-12-31T15:00:01.005+0900][1.0s][info][gc          ] GC(0) Pause Young (Normal) (G1 Evacuation Pause) 23M->8M(258M) 5.123ms",
        "[2026-12-31T15:00:05.000+0900][5.0s][info][gc          ] GC(1) Concurrent Mark Cycle 12.000ms",
        "[2026-12-31T15:00:09.000+0900][9.0s][info][gc          ] GC(1) Pause Remark 60M->50M(258M) 2.000ms",
        "[2026-12-31T15:01:00.000+0900][60.0s][info][gc          ] GC(2) Pause Full (System.gc()) 90M->40M(200M) 80.500ms",
    ]

    def test_reads_only_finished_pauses(self):
        pauses = measure.gc_pauses(self.LOG)
        self.assertEqual([5.123, 2.0, 80.5], [pause.millis for pause in pauses])
        self.assertEqual(datetime(2026, 12, 31, 15, 0, 1, 5000, KST), pauses[0].at)
        self.assertEqual((23, 8, 258), (pauses[0].before_mb, pauses[0].after_mb, pauses[0].total_mb))

    def test_tells_forced_collections_apart(self):
        self.assertEqual([False, False, True], [pause.forced for pause in measure.gc_pauses(self.LOG)])

    def test_summarizes_only_the_given_period_and_only_natural_collections(self):
        summary = measure.gc_summary(measure.gc_pauses(self.LOG), datetime(2026, 12, 31, 15, 0, 0, 0, KST),
                                     datetime(2026, 12, 31, 15, 2, 0, 0, KST))
        self.assertEqual({"count": 2, "pause_total_ms": 7.1, "pause_max_ms": 5.1, "after_first_mb": 8,
                          "after_last_mb": 50, "after_max_mb": 50, "forced": 1}, summary)

    def test_a_period_without_a_collection_has_no_heap_values(self):
        summary = measure.gc_summary([], datetime(2026, 12, 31, tzinfo=KST), datetime(2027, 1, 1, tzinfo=KST))
        self.assertEqual(0, summary["count"])
        self.assertIsNone(summary["after_last_mb"])


class StopDelay(unittest.TestCase):
    """RC-T054: 한도에 닿은 때부터 녹화가 멈춘 때까지."""

    def test_measures_the_delay_on_both_scales_and_uses_the_longer_one(self):
        delay = measure.stop_delay(limit=60, media=67.2, written=67.5)
        self.assertAlmostEqual(7.5, delay.seconds)
        self.assertAlmostEqual(1.3, delay.error)  # 두 값의 차이 0.3초 + 아직 쓰지 않은 조각 1초

    def test_a_limit_far_from_the_error_is_decided(self):
        self.assertEqual("합격", measure.stop_delay(limit=60, media=88.0, written=88.0).verdict)
        self.assertEqual("불합격", measure.stop_delay(limit=60, media=92.0, written=92.0).verdict)

    def test_an_error_that_crosses_thirty_seconds_is_not_decided(self):
        self.assertEqual("판정 불가", measure.stop_delay(limit=60, media=89.5, written=89.5).verdict)
        self.assertEqual("판정 불가", measure.stop_delay(limit=60, media=90.5, written=90.5).verdict)
        self.assertEqual("판정 불가", measure.stop_delay(limit=60, media=80.0, written=88.0).verdict)

    def test_a_recording_that_never_reached_the_limit_is_not_decided(self):
        self.assertEqual("판정 불가", measure.stop_delay(limit=60, media=50.0, written=50.2).verdict)

    def test_adds_up_the_files_of_a_split_recording_as_the_product_does(self):
        delay = measure.split_delay(60, [RecordedFile(0, 40.0, 40.2), RecordedFile(45, 27.0, 27.1)])
        self.assertAlmostEqual(7.3, delay.seconds)
        self.assertAlmostEqual(1.3, delay.error)
        self.assertEqual("합격", delay.verdict)

    def test_the_break_between_files_counts_once_the_limit_was_reached(self):
        delay = measure.split_delay(60, [RecordedFile(0, 61.0, 61.0), RecordedFile(90, 5.0, 5.0)])
        self.assertAlmostEqual(35.0, delay.seconds)
        self.assertEqual("불합격", delay.verdict)

    def test_one_file_is_the_same_as_before(self):
        self.assertEqual(measure.stop_delay(60, 67.2, 67.5), measure.split_delay(60, [RecordedFile(0, 67.2, 67.5)]))

    def test_summarizes_all_broadcasts(self):
        summary = measure.delay_summary([measure.stop_delay(60, 60 + n, 60 + n) for n in range(1, 21)])
        self.assertEqual({"count": 20, "average": 10.5, "p95": 19.0, "max": 20.0, "over": 0, "undecided": 0,
                          "verdict": "합격"}, summary)

    def test_one_undecided_broadcast_leaves_the_round_undecided_but_a_failure_wins(self):
        fine, unsure, late = (measure.stop_delay(60, 60 + n, 60 + n) for n in (5, 30, 40))
        self.assertEqual("판정 불가", measure.delay_summary([fine, unsure])["verdict"])
        self.assertEqual("불합격", measure.delay_summary([fine, unsure, late])["verdict"])


class Distortion(unittest.TestCase):
    """송출기나 PC가 느려서 생긴 지연을 제품의 지연으로 보지 않는다."""

    def rows(self, **changes):
        return [{"available": 3e9, "pages_out": 0.0, "host_cpu": 40.0, **changes} for _ in range(10)]

    def test_a_calm_machine_with_real_time_senders_is_valid(self):
        self.assertEqual([], measure.distortions(self.rows(), [1.0, 0.99]))

    def test_names_every_reason(self):
        self.assertEqual(["송출 속도"], measure.distortions(self.rows(), [1.0, 0.95]))
        self.assertEqual(["가용 메모리"], measure.distortions(self.rows(available=0.4e9), [1.0]))
        self.assertEqual(["페이징"], measure.distortions(self.rows(pages_out=500.0), [1.0]))
        self.assertEqual(["CPU"], measure.distortions(self.rows(host_cpu=97.0), [1.0]))

    def test_a_single_spike_is_not_a_distortion(self):
        rows = self.rows()
        rows[3]["pages_out"] = 5000.0
        rows[4]["host_cpu"] = 100.0
        self.assertEqual([], measure.distortions(rows, [1.0]))

    def test_reads_the_text_of_a_csv_file(self):
        rows = self.rows(available="400000000", pages_out="0.0", host_cpu="40.0")
        self.assertEqual(["가용 메모리"], measure.distortions(rows, [1.0]))

    def test_nothing_measured_is_not_valid(self):
        self.assertEqual(["측정값 없음"], measure.distortions([], [1.0]))
        self.assertEqual(["측정값 없음"], measure.distortions(self.rows(), []))


class DelayCommand(unittest.TestCase):
    """저장한 파일 시각만으로 RC-T054의 수치를 다시 계산한다."""

    def run_command(self, *arguments):
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            code = measure.main(["delay", "--limit", "60", *arguments])
        return code, out.getvalue()

    def test_reads_the_files_of_each_recording_in_order(self):
        with tempfile.TemporaryDirectory() as root:
            folder = Path(root, "live", "a" * 32)
            folder.mkdir(parents=True)
            for name, written in (("2026-12-31_00-00-45-000000_Z.mp4", 27.1), ("2026-12-31_00-00-00-500000_Z.mp4", 40.2)):
                path = folder / name
                path.touch()
                start = datetime.strptime(name[:26], "%Y-%m-%d_%H-%M-%S-%f").replace(tzinfo=timezone.utc).timestamp()
                os.utime(path, (start + written, start + written))
            found = measure.recorded_files(Path(root), lambda path: 10.0)
        files = found["a" * 32]
        self.assertEqual([44.5, 0.0], [files[1].start - files[0].start, files[0].start % 0.5])
        self.assertEqual([(10.0, 40.2), (10.0, 27.1)], [(file.media, round(file.written, 3)) for file in files])

    def test_prints_the_summary_and_fails_unless_the_round_passed(self):
        with tempfile.TemporaryDirectory() as root:
            saved = Path(root, "files.json")
            saved.write_text(json.dumps({"1": [[0, 67.2, 67.5]], "2": [[0, 70.0, 70.0]]}), encoding="utf-8")
            code, text = self.run_command("--files", str(saved))
            self.assertEqual(0, code)
            self.assertIn("'max': 10.0", text)
            self.assertIn("왜곡: 확인하지 않음", text)
            saved.write_text(json.dumps({"1": [[0, 95.0, 95.0]]}), encoding="utf-8")
            self.assertEqual(1, self.run_command("--files", str(saved))[0])

    def test_checks_the_distortion_only_with_both_the_samples_and_the_speed(self):
        with tempfile.TemporaryDirectory() as root:
            files, samples = Path(root, "files.json"), Path(root, "samples.csv")
            files.write_text(json.dumps({"1": [[0, 67.2, 67.5]]}), encoding="utf-8")
            samples.write_text("time,available,pages_out,host_cpu\n2026-12-31T15:00:00+09:00,3e9,0,40\n", encoding="utf-8")
            base, with_csv, with_speed = ("--files", str(files)), ("--csv", str(samples)), ("--speed", "1.0")

            code, text = self.run_command(*base)
            self.assertEqual((0, True), (code, "왜곡: 확인하지 않음" in text))
            code, text = self.run_command(*base, *with_csv, *with_speed)
            self.assertEqual((0, True), (code, "왜곡: 없음" in text))
            for only_one in (with_csv, with_speed):
                with self.subTest(only_one[0]), contextlib.redirect_stderr(io.StringIO()) as error:
                    with self.assertRaises(SystemExit) as stopped:
                        self.run_command(*base, *only_one)
                    self.assertEqual(2, stopped.exception.code)
                    self.assertIn("--csv와 --speed", error.getvalue())


class CpuTime(unittest.TestCase):
    """누적 CPU 시간에서 표본 사이에 쓴 만큼만 센다."""

    def test_leaves_out_what_a_process_spent_before_the_measurement(self):
        spent = measure.CpuTime({1: 50.0, 2: 30.0})  # 재기 전부터 돌던 Backend와 FFmpeg
        self.assertEqual({1: 1.0, 2: 2.0}, spent.since_last({1: 51.0, 2: 32.0}))
        self.assertEqual({1: 0.5}, spent.since_last({1: 51.5}))

    def test_counts_everything_of_a_process_started_between_samples(self):
        spent = measure.CpuTime({1: 50.0})
        self.assertEqual({1: 0.0, 3: 1.5}, spent.since_last({1: 50.0, 3: 1.5}))


class Summary(unittest.TestCase):
    def test_gives_average_and_extremes_and_skips_missing_values(self):
        rows = [{"heap_used": "100"}, {"heap_used": ""}, {"heap_used": "300"}]
        self.assertEqual({"heap_used": (100.0, 200.0, 300.0)}, measure.column_summary(rows, ["heap_used", "none"]))


class FreeSpace(unittest.TestCase):
    def test_names_the_drives_below_their_floor(self):
        self.assertEqual(["D:"], measure.low_drives({"C:": 9e9, "D:": 19.9e9}, {"C:": 8e9, "D:": 20e9}))


if __name__ == "__main__":
    unittest.main()
