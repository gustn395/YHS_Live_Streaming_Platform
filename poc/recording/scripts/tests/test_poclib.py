"""POC 측정 도구의 순수 로직 테스트. 실행: python -m unittest discover -s poc/recording/scripts/tests"""
import logging
import struct
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import poclib  # noqa: E402

GB = 1000**3


def mtxi_file(ntp_ns: int, number: int, dts_ns: int) -> bytes:
    """MediaMTX 1.21.4 구간 파일의 앞부분(ftyp + moov/udta/mtxi)을 손으로 만든다."""
    box = lambda kind, body: struct.pack(">I", len(body) + 8) + kind + body
    mtxi = box(b"mtxi", b"\0\0\0\0" + bytes(range(16)) + struct.pack(">Qqq", number, dts_ns, ntp_ns))
    return box(b"ftyp", b"mp42" + b"\0" * 8) + box(b"moov", box(b"mvhd", b"\0" * 100) + box(b"udta", mtxi))


class DiskLimit(unittest.TestCase):
    def test_allows_when_every_limit_has_room(self):
        self.assertEqual([], poclib.disk_problems(data=2 * GB, free_data=30 * GB, free_system=13 * GB))

    def test_stops_when_total_data_reaches_10gb(self):
        self.assertEqual(["data"], poclib.disk_problems(data=10 * GB, free_data=30 * GB, free_system=13 * GB))

    def test_stops_when_a_drive_falls_below_its_floor(self):
        self.assertEqual(["free_data"], poclib.disk_problems(data=0, free_data=15 * GB - 1, free_system=13 * GB))
        self.assertEqual(["free_system"], poclib.disk_problems(data=0, free_data=30 * GB, free_system=8 * GB - 1))

    def test_counts_expected_extra_usage_before_the_work_starts(self):
        self.assertEqual(["data"], poclib.disk_problems(data=6 * GB, free_data=30 * GB, free_system=13 * GB, extra=4 * GB))
        self.assertEqual(["free_data"], poclib.disk_problems(data=0, free_data=18 * GB, free_system=13 * GB, extra=4 * GB))


class ClockPattern(unittest.TestCase):
    """화면 맨 위 한 줄: 56칸 = 시각(ms) 48비트 + 검사값 8비트. 흰색이 1."""

    @staticmethod
    def frame(ms: int, width: int, height: int) -> np.ndarray:
        bits = f"{ms:048b}"
        check = 0
        for i in range(0, 48, 8):
            check ^= int(bits[i:i + 8], 2)
        bits += f"{check:08b}"
        frame = np.full((height, width), 90, np.uint8)
        row = height * 64 // 1080
        for i, bit in enumerate(bits):
            frame[:row, round(i * width / 56):round((i + 1) * width / 56)] = 230 if bit == "1" else 20
        return frame

    def test_reads_the_wall_clock_at_each_resolution(self):
        for size in [(1920, 1080), (1280, 720), (960, 540)]:
            self.assertEqual(1798283190123, poclib.read_clock(self.frame(1798283190123, *size)), size)

    def test_rejects_a_frame_whose_check_value_does_not_match(self):
        frame = self.frame(1798283190123, 1920, 1080)
        frame[:64, 47 * 1920 // 56:48 * 1920 // 56] = 20  # 마지막 시각 비트(1)를 0으로 바꾼다
        self.assertIsNone(poclib.read_clock(frame))


class SegmentHeader(unittest.TestCase):
    def test_reads_start_time_and_number(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "a.mp4"
            path.write_bytes(mtxi_file(1798283190123456789, 3, 2_500_000_000))
            header = poclib.read_segment_header(path)
        self.assertEqual((1798283190123456789, 3, 2_500_000_000), (header["ntp_ns"], header["number"], header["dts_ns"]))

    def test_returns_none_when_the_box_is_missing(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "a.mp4"
            path.write_bytes(struct.pack(">I", 16) + b"ftypmp42\0\0\0\0")
            self.assertIsNone(poclib.read_segment_header(path))


class Timeline(unittest.TestCase):
    # 구간 1: 시각 1000~1010초, 구간 2: 1030~1035초(20초 무송출)
    def setUp(self):
        self.line = poclib.Timeline([(1000.0, 10.0), (1030.0, 5.0)])

    def test_maps_a_position_to_the_real_time_of_its_segment(self):
        self.assertEqual(1004.0, self.line.time_at(4.0))
        self.assertEqual(1032.0, self.line.time_at(12.0))

    def test_a_boundary_position_belongs_to_the_next_segment(self):
        self.assertEqual(1030.0, self.line.time_at(10.0))

    def test_time_inside_a_gap_moves_to_the_start_of_the_next_segment(self):
        self.assertEqual(10.0, self.line.position_at(1020.0))

    def test_time_without_following_video_has_no_position(self):
        self.assertIsNone(self.line.position_at(1035.5))


class Redaction(unittest.TestCase):
    URL = "http://127.0.0.1:8343/poc/a.mp4?X-Amz-Credential=AKIDEXAMPLE%2F20261226&X-Amz-Signature=deadbeef"

    def test_removes_the_whole_query_string(self):
        self.assertEqual("GET http://127.0.0.1:8343/poc/a.mp4?<redacted> 403", poclib.redact(f"GET {self.URL} 403"))

    def test_removes_a_query_that_appears_without_its_host(self):
        text = poclib.redact("url: /poc/a.mp4?X-Amz-Signature=deadbeef (Caused by timeout)")
        self.assertNotIn("deadbeef", text)
        self.assertIn("Caused by timeout", text)

    def test_removes_signing_values_that_sdk_debug_logs_print_without_a_url(self):
        canonical = "CanonicalRequest:\nGET\n/poc/a.mp4\nX-Amz-Credential=AKIDEXAMPLE%2F20261226&X-Amz-Signature=deadbeef\nhost:x"
        header = "'Authorization': b'AWS4-HMAC-SHA256 Credential=AKIDEXAMPLE/20261226/auto/s3/aws4_request, SignedHeaders=host, Signature=deadbeef'"
        bare = "botocore.auth Signature:\ndeadbeef"
        for text in (canonical, header, bare):
            self.assertNotRegex(poclib.redact(text), "AKIDEXAMPLE|deadbeef")

    def test_removes_the_query_from_log_arguments_and_tracebacks(self):
        with self.assertLogs("poc-test") as logs:
            logger = logging.getLogger("poc-test")
            logger.handlers[0].setFormatter(poclib.RedactingFormatter("%(message)s"))
            try:
                raise RuntimeError(self.URL)
            except RuntimeError:
                logger.exception("fail %s", self.URL)
        self.assertNotIn("X-Amz", logs.output[0])
        self.assertIn("RuntimeError", logs.output[0])


class SegmentBoundary(unittest.TestCase):
    def test_first_frame_of_a_segment_is_not_counted_in_the_previous_one(self):
        # 12.06 + 12.268은 부동소수점으로 24.328000000000003이라, 24.328초의 첫 프레임이 앞 구간으로 넘어갔다.
        line = poclib.Timeline([(1000.0, 12.06), (1015.0, 12.268), (1030.0, 12.14)])
        self.assertEqual(line.time_at(24.328), 1030.0)

    def test_every_position_is_counted_in_exactly_one_segment(self):
        line = poclib.Timeline([(1000.0, 12.06), (1015.0, 12.268), (1030.0, 12.14)])
        for position in (0.0, 12.06, 24.327, 24.328, 24.4):
            inside = [i for i in range(3) if line.span(i)[0] <= position < line.span(i)[1]]
            self.assertEqual(1, len(inside), position)
            self.assertEqual(line.starts[inside[0]] + position - line.offsets[inside[0]], line.time_at(position))

    def test_the_last_segment_ends_at_its_own_length(self):
        line = poclib.Timeline([(1000.0, 10.0), (1030.0, 5.0)])
        self.assertEqual((10.0, 15.0), line.span(1))


class ToneClock(unittest.TestCase):
    """신호음의 높이로 몇 초의 신호음인지 구분한다. 1초 넘는 음성 오차가 접혀 작게 보이지 않아야 한다."""

    def tone(self, hz):
        return (np.sin(2 * np.pi * hz * np.arange(800) / 8000) * 10000).astype(np.int16)

    def test_reads_the_last_digit_of_the_second_from_the_pitch(self):
        for digit in range(10):
            self.assertEqual(poclib.tone_digit(self.tone(550 + 200 * digit), 8000), digit)

    def test_does_not_guess_a_digit_for_the_old_fixed_1khz_tone(self):
        self.assertIsNone(poclib.tone_digit(self.tone(1000), 8000))

    def test_reports_an_audio_error_over_one_second_without_folding_it(self):
        self.assertAlmostEqual(poclib.audio_error_ms(1_700_000_004.2, 3), 1200, places=1)
        self.assertAlmostEqual(poclib.audio_error_ms(1_700_000_000.9, 2), -1100, places=1)

    def test_falls_back_to_half_second_range_without_a_digit(self):
        self.assertAlmostEqual(poclib.audio_error_ms(1_700_000_004.2, None), 200, places=1)


if __name__ == "__main__":
    unittest.main()
