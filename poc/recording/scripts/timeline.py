"""최종 영상의 시각 무늬로 타임라인 오차를 잰다.

  python .../timeline.py <스트림 이름> <최종 MP4>

구간의 시작 시각(파일 이름, UTC)과 길이로 계산한 시각과, 화면에 찍힌 실제 시각을 모든 프레임에서 비교한다. 파일 헤더(mtxi)와의 차이도 적는다.
병합이 더한 오차는 원본과 최종 영상의 모든 패킷 위치를 짝지어 잰다(재인코딩한 영상은 패킷 수가 달라 재지 않는다).
차이에는 송출 지연(그린 시각 → MediaMTX 수신)이 들어 있으므로 구간별 중앙값과, 첫 구간과의 차이(누적 오차)를 나눠 적는다.
"""
import json
import statistics
import subprocess
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

import numpy as np

from merge import sources_of
from poclib import Timeline, audio_error_ms, read_clock, read_segment_header, tone_digit

DATA = Path(__file__).resolve().parents[1] / "data"
W, H = 448, 252


def probe(path, *entries):
    out = subprocess.run(["ffprobe", "-v", "error", *entries, "-of", "json", str(path)], capture_output=True, text=True, check=True).stdout
    return json.loads(out)


def clocks(path, limit=None):
    """(영상 위치 초, 화면 시각 ms) 목록. 프레임을 빼거나 더하지 않고 순서대로 짝짓는다. limit을 주면 앞 프레임만 읽는다."""
    packets = probe(path, "-select_streams", "v", *(["-read_intervals", f"%+#{limit}"] if limit else []), "-show_entries", "frame=pts_time")["frames"][:limit]
    process = subprocess.Popen(["ffmpeg", "-v", "error", "-i", str(path), "-map", "0:v", "-vf", f"scale={W}:{H}:flags=area,format=gray", "-fps_mode", "passthrough", *(["-frames:v", str(limit)] if limit else []),
                                "-f", "rawvideo", "-"], stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
    result = []
    for packet in packets:
        raw = process.stdout.read(W * H)
        if len(raw) < W * H:
            break
        result.append((float(packet["pts_time"]), read_clock(np.frombuffer(raw, np.uint8).reshape(H, W))))
    extra = len(process.stdout.read())
    process.wait()
    return result, len(packets), extra


def beeps(path):
    """매초 정각에 낸 신호음(0.1초)의 (시작 위치 초, 초의 끝자리) 목록. 해상도는 1ms다."""
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-map", "0:a", "-af", "aresample=async=1:first_pts=0", "-ac", "1", "-ar", "8000", "-f", "s16le", "-"], capture_output=True, check=True).stdout
    wave = np.frombuffer(raw, np.int16)
    level = np.abs(wave.astype(np.int32))
    level = level[: len(level) // 8 * 8].reshape(-1, 8).max(axis=1)
    loud = level > level.max() * 0.3
    starts, last = [], -1000
    for i in np.flatnonzero(loud):
        if i - last > 300:
            starts.append((i / 1000, tone_digit(wave[i * 8 + 80:i * 8 + 720], 8000)))
        last = i
    return starts


def positions(path, kind):
    """트랙의 모든 패킷 위치(초). 디코드하지 않아 빠르다."""
    return [float(p["pts_time"]) for p in probe(path, "-select_streams", kind, "-show_entries", "packet=pts_time")["packets"]]


def merge_shift(final, sources, offsets, kind):
    """병합이 옮긴 거리(ms). 구간마다 (패킷 수, 최소, 최대). 패킷 수가 다르면 짝지을 수 없어 None."""
    merged, expected = positions(final, kind), [positions(s, kind) for s in sources]
    if len(merged) != sum(map(len, expected)):
        return None
    result, at = [], 0
    for offset, source in zip(offsets, expected):
        moved = [(m - offset - p) * 1000 for m, p in zip(merged[at:], source)]
        result.append([len(source), round(min(moved), 1), round(max(moved), 1)])
        at += len(source)
    return result


def summary(values):
    s = sorted(values)
    pick = lambda q: round(s[min(int(len(s) * q), len(s) - 1)], 1)
    return {"n": len(s), "min": round(s[0], 1), "p50": pick(0.5), "p95": pick(0.95), "max": round(s[-1], 1)}


def main():
    stream, final = sys.argv[1], Path(sys.argv[2])
    sources = sources_of(stream)
    started = time.perf_counter()
    headers = [read_segment_header(s) for s in sources]
    header_ms = (time.perf_counter() - started) * 1000 / len(sources)
    lengths = [float(probe(s, "-show_entries", "format=duration")["format"]["duration"]) for s in sources]
    names = [datetime.strptime(s.stem, "%Y-%m-%d_%H-%M-%S-%f_Z").replace(tzinfo=timezone.utc).timestamp() for s in sources]
    line = Timeline(list(zip(names, lengths)))
    frames, total, extra = clocks(final)
    readable = [(p, ms) for p, ms in frames if ms is not None]
    # 녹화 원본 자체의 오차. 세션 시작 때 정해지는 값이라, 최종 영상의 오차에서 빼야 병합이 더한 오차가 나온다.
    recorded = [statistics.median((name * 1000 + p * 1000 - ms) for p, ms in clocks(s, 300)[0] if ms is not None) for name, s in zip(names, sources)]
    parts = []
    for i, offset in enumerate(line.offsets):
        start, end = line.span(i)
        errors = [line.time_at(p) * 1000 - ms for p, ms in readable if start <= p < end]
        parts.append({"segment": i, "offset": round(offset, 3), "length": lengths[i], "header_minus_filename_us": round((headers[i]["ntp_ns"] / 1e9 - names[i]) * 1e6, 1),
                      "error_ms": summary(errors) if errors else None,
                      "first_10s": summary(errors[:300]) if errors else None, "last_10s": summary(errors[-300:]) if errors else None})
    sounds = beeps(final)
    # 0.5초 넘게 새 프레임이 없는 구간. 유실 예외를 적용할 근거다(RC-D023 (5)).
    frozen = [(a[0], b[0]) for a, b in zip(frames, frames[1:]) if b[0] - a[0] > 0.5]
    for i, offset in enumerate(line.offsets):
        # 정각과의 차이(-500~500ms). 신호음은 정각에 냈다.
        inside = [(p, digit) for p, digit in sounds if offset + 0.5 <= p < offset + lengths[i] - 0.5]
        heard = [(p, audio_error_ms(line.time_at(p), digit)) for p, digit in inside]
        parts[i]["audio_error_ms"] = summary([e for _, e in heard]) if heard else None
        # 끝자리를 읽은 신호음의 비율. 1이 아니면 나머지는 ±0.5초로 접힌 값이라 1초 기준을 판정할 수 없다.
        parts[i]["audio_unfolded"] = [sum(digit is not None for _, digit in inside), len(inside)]
        start, end = line.span(i)
        seen = [(p, line.time_at(p) * 1000 - ms) for p, ms in readable if start <= p < end]
        far = lambda values: max((abs(e) for p, e in values if all(p < a - 2 or p > b + 2 for a, b in frozen)), default=None)
        parts[i]["max_abs_ms"] = {"video": round(max(abs(e) for _, e in seen), 1), "audio": round(max(abs(e) for _, e in heard), 1) if heard else None,
                                  "video_far_from_freeze": far(seen), "audio_far_from_freeze": far(heard)}
    base = parts[0]["error_ms"]["p50"]
    for part in parts:
        if part["error_ms"]:
            part["vs_first_ms"] = round(part["error_ms"]["p50"] - base, 1)
            part["recorded_ms"] = round(recorded[part["segment"]], 1)
            part["added_by_merge_ms"] = round(part["first_10s"]["p50"] - recorded[part["segment"]], 1)
    steps = [b[0] - a[0] for a, b in zip(frames, frames[1:])]
    report = {"final": final.name, "frames": total, "readable": len(readable), "undecoded_bytes": extra, "sum_of_segments": round(sum(lengths), 3),
              "final_duration": float(probe(final, "-show_entries", "format=duration")["format"]["duration"]), "header_read_ms": round(header_ms, 2),
              "frame_step_ms_p50": round(statistics.median(steps) * 1000, 2), "frame_step_ms_max": round(max(steps) * 1000, 1), "freezes": [[round(a, 2), round(b - a, 2)] for a, b in frozen],
              "merge_shift_ms": {kind: merge_shift(final, sources, line.offsets, kind) for kind in ("v", "a")}, "parts": parts}
    (DATA / "results" / f"timeline-{final.stem}.json").write_text(json.dumps(report, indent=1), encoding="utf-8")
    print(json.dumps({k: v for k, v in report.items() if k != "parts"}))
    for part in parts:
        print(json.dumps({k: part.get(k) for k in ("segment", "offset", "length", "error_ms", "recorded_ms", "added_by_merge_ms", "audio_error_ms", "audio_unfolded", "max_abs_ms")}))


if __name__ == "__main__":
    main()
