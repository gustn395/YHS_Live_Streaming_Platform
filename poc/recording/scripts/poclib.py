"""RC-BE-01 녹화 POC 측정 도구의 공통 로직. 결정과 결과: docs/testing/poc-recording.md"""
import logging
import re
import struct
from bisect import bisect_right

import numpy as np

GB = 1000**3
# 실험 안전 조건(Issue #270): 데이터 합계 10GB, 저장 드라이브 여유 15GB, 시스템 드라이브 여유 8GB
MAX_DATA, MIN_FREE_DATA, MIN_FREE_SYSTEM = 10 * GB, 15 * GB, 8 * GB


def disk_problems(data: int, free_data: int, free_system: int, extra: int = 0) -> list[str]:
    """기준을 넘는 항목. extra는 시작하려는 작업이 저장 드라이브에 더 쓸 것으로 예상하는 양이다."""
    problems = []
    if data + extra >= MAX_DATA:
        problems.append("data")
    if free_data - extra < MIN_FREE_DATA:
        problems.append("free_data")
    if free_system < MIN_FREE_SYSTEM:
        problems.append("free_system")
    return problems


def read_clock(gray) -> int | None:
    """화면 맨 위의 시각 무늬(56칸 = 시각 ms 48비트 + 8비트 XOR 검사값)를 읽는다. 검사값이 다르면 None."""
    height, width = gray.shape
    row = height * 64 // 1080
    cell = width / 56
    band = gray[row // 4:row * 3 // 4]
    bits = [int(band[:, int((i + 0.3) * cell):int((i + 0.7) * cell)].mean() > 127) for i in range(56)]
    data = bytes(int("".join(map(str, bits[i:i + 8])), 2) for i in range(0, 56, 8))
    check = 0
    for value in data[:6]:
        check ^= value
    return int.from_bytes(data[:6], "big") if check == data[6] else None


def _boxes(f, end):
    while f.tell() + 8 <= end:
        start = f.tell()
        size, kind = struct.unpack(">I4s", f.read(8))
        if size < 8:
            return
        yield kind, start + size
        f.seek(start + size)


def read_segment_header(path) -> dict | None:
    """MediaMTX 구간 파일의 moov/udta/mtxi. MediaMTX 내부 형식이라 버전을 올리면 다시 확인한다(1.21.4 기준)."""
    with open(path, "rb") as f:
        end = f.seek(0, 2)
        f.seek(0)
        for wanted in (b"moov", b"udta", b"mtxi"):
            end = next((box_end for kind, box_end in _boxes(f, end) if kind == wanted), None)
            if end is None:
                return None
        body = f.read(44)
    number, dts, ntp = struct.unpack(">Qqq", body[20:44])
    return {"stream_id": body[4:20].hex(), "number": number, "dts_ns": dts, "ntp_ns": ntp}


class Timeline:
    """최종 영상 위치(초)와 실제 시각(초)의 대응. 구간은 (시작 시각, 영상 길이)이고 무송출 구간은 영상에 없다."""

    def __init__(self, segments):
        self.starts = [start for start, _ in segments]
        self.lengths = [length for _, length in segments]
        self.offsets = [round(sum(self.lengths[:i]), 6) for i in range(len(segments))]

    def span(self, i: int) -> tuple[float, float]:
        """구간의 영상 위치 [시작, 끝). 끝은 다음 구간의 시작과 같은 값이라 경계의 프레임이 두 번 세이지 않는다."""
        end = self.offsets[i + 1] if i + 1 < len(self.offsets) else self.offsets[i] + self.lengths[i]
        return self.offsets[i], end

    def time_at(self, position: float) -> float:
        i = max(bisect_right(self.offsets, position) - 1, 0)
        return self.starts[i] + position - self.offsets[i]

    def position_at(self, time: float) -> float | None:
        """무송출 구간의 시각은 다음 구간 시작 위치다. 뒤따르는 영상이 없으면 None(RC-D018)."""
        for start, length, offset in zip(self.starts, self.lengths, self.offsets):
            if time < start + length:
                return offset + max(time - start, 0)
        return None


def tone_digit(samples, rate: int) -> int | None:
    """신호음의 높이(550 + 200 x 초의 끝자리 Hz)로 초의 끝자리를 읽는다. 표에 없는 높이면 None."""
    spectrum = np.abs(np.fft.rfft(samples * np.hanning(len(samples))))
    pitch = np.argmax(spectrum) * rate / len(samples)
    digit = round((pitch - 550) / 200)
    return digit if 0 <= digit <= 9 and abs(pitch - 550 - 200 * digit) <= 30 else None


def audio_error_ms(time: float, digit: int | None) -> float:
    """정각에 낸 신호음의 계산 시각(초)과 실제 정각의 차이. 끝자리를 알면 ±5초까지, 모르면 ±0.5초로 접힌다."""
    span, target = (10, digit) if digit is not None else (1, 0)
    return ((time - target + span / 2) % span - span / 2) * 1000


def redact(text: str) -> str:
    """URL·경로의 쿼리 문자열 전체(서명 URL)와, SDK 디버그 로그가 URL 없이 찍는 서명 값을 지운다."""
    text = re.sub(r"(?<=\S)\?[^\s\"'<>)]+=[^\s\"'<>)]*", "?<redacted>", text)
    text = re.sub(r"X-Amz-[\w-]+=[^\s\"']+", "<redacted>", text)
    return re.sub(r"\b(Credential=|Signature=|Signature:\s+)[^\s,\"']+", r"\1<redacted>", text)


class RedactingFormatter(logging.Formatter):
    """메시지·인자·Traceback을 모두 만든 뒤 지운다."""

    def format(self, record):
        return redact(super().format(record))
