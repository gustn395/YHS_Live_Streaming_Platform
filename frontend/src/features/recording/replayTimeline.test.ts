import { describe, expect, it } from 'vitest';
import { createReplayTimeline, parseTimeline } from './replayTimeline';

// FE-T132: 영상 위치와 실제 시각의 변환(FE-D254).
const T0 = Date.UTC(2026, 11, 30, 1, 0, 0);
const at = (seconds: number) => T0 + seconds * 1000;
const iso = (ms: number) => new Date(ms).toISOString();

/** 방송은 T0에 시작했다. 영상 0~20초는 T0+5초부터, 20~40초는 35초 동안 끊긴 뒤 T0+60초부터다. */
const sections = [
  { videoStartMs: 0, videoEndMs: 20_000, startedAt: at(5) },
  { videoStartMs: 20_000, videoEndMs: 40_000, startedAt: at(60) },
];
const timeline = createReplayTimeline(sections, at(0));

describe('실제 시각 → 영상 위치', () => {
  it.each([
    ['첫 송출 이전은 0초', at(1), 0],
    ['첫 구간의 시작', at(5), 0],
    ['첫 구간 안', at(12), 7_000],
    ['첫 구간의 마지막 순간', at(25) - 1, 19_999],
    ['무송출 구간의 시작은 다음 구간 시작', at(25), 20_000],
    ['무송출 구간 안은 다음 구간 시작', at(40), 20_000],
    ['다음 구간의 시작', at(60), 20_000],
    ['다음 구간 안', at(61), 21_000],
    ['영상의 마지막 순간', at(80) - 1, 39_999],
  ])('%s', (_name, instant, position) => {
    expect(timeline.positionOf(instant)).toBe(position);
  });

  it('마지막 구간이 끝난 뒤에는 놓을 위치가 없다', () => {
    expect(timeline.positionOf(at(80))).toBeNull();
    expect(timeline.endAt).toBe(at(80));
  });

  it('이어진 두 파일의 시각이 조금 겹쳐도 위치 하나로 정해지고 뒤로 가지 않는다', () => {
    const overlapped = createReplayTimeline([sections[0]!, { videoStartMs: 20_000, videoEndMs: 40_000, startedAt: at(25) - 300 }], at(0));
    expect(overlapped.positionOf(at(25) - 1)).toBe(19_999);
    expect(overlapped.positionOf(at(25))).toBe(20_300);
    expect(overlapped.instantFrom(20_000)).toBe(at(25));
  });
});

describe('영상 위치 → 조회를 시작할 실제 시각', () => {
  it.each([
    ['0초는 방송 시작부터', 0, at(0)],
    ['구간 안은 그 시각', 7_000, at(12)],
    ['구간 시작점은 끊긴 때부터', 20_000, at(25)],
    ['구간 시작 바로 뒤는 끊긴 동안을 빼고', 20_001, at(60) + 1],
    ['영상 끝', 40_000, at(80)],
  ])('%s', (_name, position, instant) => {
    expect(timeline.instantFrom(position)).toBe(instant);
  });

  it('첫 구간이 0초보다 조금 뒤에 시작해도 앞의 채팅을 포함한다', () => {
    const late = createReplayTimeline([{ videoStartMs: 23, videoEndMs: 20_000, startedAt: at(5) }], at(0));
    expect(late.positionOf(at(1))).toBe(0);
    expect(late.instantFrom(0)).toBe(at(0));
    expect(late.instantFrom(23)).toBe(at(5));
  });

  it('녹화가 방송 시작 기록보다 먼저 시작했으면 녹화 시작부터다', () => {
    expect(createReplayTimeline(sections, at(10)).instantFrom(0)).toBe(at(5));
  });
});

describe('타임라인 검사', () => {
  const raw = sections.map((section) => ({ ...section, startedAt: iso(section.startedAt) }));

  it('구간의 시각을 ms로 읽는다', () => {
    expect(parseTimeline(raw)).toEqual(sections);
  });

  it.each([
    ['없음', undefined],
    ['null', null],
    ['배열이 아님', {}],
    ['빈 배열', []],
    ['구간이 객체가 아님', [null]],
    ['위치가 숫자가 아님', [{ ...raw[0], videoEndMs: '20000' }]],
    ['위치가 음수', [{ ...raw[0], videoStartMs: -1 }]],
    ['길이가 0', [{ ...raw[0], videoEndMs: 0 }]],
    ['시각 형식 오류', [{ ...raw[0], startedAt: '어제' }]],
    ['위치가 이어지지 않음', [raw[0], { ...raw[1], videoStartMs: 21_000 }]],
    ['시각이 뒤로 감', [raw[0], { ...raw[1], startedAt: iso(at(4)) }]],
  ])('쓸 수 없으면 던지지 않고 null이다: %s', (_name, value) => {
    expect(parseTimeline(value)).toBeNull();
  });
});
