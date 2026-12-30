import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../../shared/api/apiError';
import { FakeVideo } from '../../test/fakeVideo';
import type { PlaybackUrl } from './recordingApi';
import { startReplay, type Playhead, type ReplayState, type ReplayVideo } from './replayPlayback';

// FE-T130: 재생 URL 교체(FE-D249)와 실패 복구(FE-D250). 시계는 가짜 타이머, 영상은 표준의 load 동작을 흉내 낸 FakeVideo다.
const MIN = 60_000;
const HOUR = 60 * MIN;
const START = Date.UTC(2026, 11, 30, 0, 0, 0);

const http = (status: number, retryAfterSeconds?: number) =>
  new ApiError({ kind: 'http', status, problem: null, ...(retryAfterSeconds === undefined ? {} : { retryAfterSeconds }) });

interface Request {
  signal: AbortSignal;
  resolve: (url: PlaybackUrl) => void;
  reject: (error: unknown) => void;
}

let video: FakeVideo;
let requests: Request[];
let states: ReplayState[];
let playheads: Playhead[];
let replay: ReturnType<typeof startReplay>;

const flush = () => vi.advanceTimersByTimeAsync(0);
const advance = (ms: number) => vi.advanceTimersByTimeAsync(ms);
const state = () => states.at(-1);
const last = () => requests.at(-1) as Request;

function start(recordingExpiresAt = START + 30 * 24 * HOUR) {
  replay = startReplay({
    video: video as unknown as ReplayVideo,
    issueUrl: (signal) => new Promise((resolve, reject) => requests.push({ signal, resolve, reject })),
    recordingExpiresAt,
    onState: (next) => states.push(next),
    onPlayhead: (next) => playheads.push(next),
  });
}

/** 마지막 발급 요청이 성공한다. lifetime은 지금부터 만료까지다. */
async function issue(name: string, lifetime = HOUR) {
  last().resolve({ url: `https://storage.test/${name}`, expiresAt: Date.now() + lifetime });
  await flush();
}
async function reject(error: unknown) {
  last().reject(error);
  await flush();
}
/** URL 'a'로 영상이 준비된 상태까지 간다. */
async function ready(lifetime = HOUR, duration = 600) {
  start();
  await issue('a', lifetime);
  video.loaded(duration);
}
function returnToTab() {
  vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('visible');
  document.dispatchEvent(new Event('visibilitychange'));
}

beforeEach(() => {
  vi.useFakeTimers({ now: START });
  video = new FakeVideo();
  requests = [];
  states = [];
  playheads = [];
});
afterEach(() => {
  replay.dispose();
  vi.useRealTimers();
});

describe('처음 재생', () => {
  it('URL을 발급받아 영상에 넣고 자동으로 재생하지 않는다', async () => {
    start();
    expect(state()).toEqual({ kind: 'loading' });
    await issue('a');
    expect(video.src).toBe('https://storage.test/a');
    expect(video.paused).toBe(true);
    expect(state()).toEqual({ kind: 'ready' });
  });

  it('처음 발급이 실패하면 2초 뒤 한 번만 다시 시도하고, 또 실패하면 다시 시도를 기다린다', async () => {
    start();
    await reject(http(503));
    await advance(1_999);
    expect(requests).toHaveLength(1);
    await advance(1);
    expect(requests).toHaveLength(2);
    await reject(http(503));
    expect(state()).toEqual({ kind: 'failed', retryAt: null });
    await advance(HOUR);
    expect(requests).toHaveLength(2);
  });
});

describe('선제 갱신', () => {
  it('만료 5분 전에 교체하고 위치·배속·재생 여부를 복원한다', async () => {
    await ready();
    video.playbackRate = 1.5;
    void video.play();
    video.seekTo(100);
    await advance(55 * MIN - 1);
    expect(requests).toHaveLength(1);
    await advance(1);
    expect(requests).toHaveLength(2);
    // 응답을 기다리는 동안 기존 URL로 계속 재생하고, 교체 직전의 값을 복원한다
    video.playFor(3);
    await issue('b');
    video.loaded();
    expect(video.src).toBe('https://storage.test/b');
    expect([video.currentTime, video.playbackRate, video.paused]).toEqual([103, 1.5, false]);
  });

  it('일시정지한 영상은 교체한 뒤에도 재생하지 않는다', async () => {
    await ready();
    video.seekTo(30);
    await advance(55 * MIN);
    await issue('b');
    video.loaded();
    expect([video.currentTime, video.paused]).toEqual([30, true]);
  });

  it('교체한 영상을 불러오는 동안 사용자가 바꾼 위치·배속·일시정지를 따른다', async () => {
    await ready();
    void video.play();
    video.seekTo(100);
    await advance(55 * MIN);
    await issue('b');
    video.pause();
    video.playbackRate = 2;
    video.currentTime = 200;
    video.loaded();
    expect([video.currentTime, video.playbackRate, video.paused]).toEqual([200, 2, true]);
  });

  it('실패하면 기존 URL을 유지하고 같은 URL에 최대 2번만 요청한다', async () => {
    await ready();
    await advance(55 * MIN);
    await reject(http(503));
    await advance(2_000);
    expect(requests).toHaveLength(3);
    await reject(http(503));
    returnToTab();
    await advance(4 * MIN);
    returnToTab();
    expect(requests).toHaveLength(3);
    expect(video.sources).toEqual(['https://storage.test/a']);
    expect(state()).toEqual({ kind: 'ready' });
  });

  it('선제 갱신 횟수를 다 써도 만료 뒤 탐색하면 새로 발급받고 자동 복구 1회가 남아 있다', async () => {
    await ready();
    await advance(55 * MIN);
    await reject(http(503));
    await advance(2_000);
    await reject(http(503));
    await advance(5 * MIN);
    video.seekTo(300);
    expect(requests).toHaveLength(4);
    await reject(http(503));
    expect(state()).toEqual({ kind: 'recovering' });
    await advance(2_000);
    expect(requests).toHaveLength(5);
    await issue('b');
    video.loaded();
    expect(video.currentTime).toBe(300);
  });

  // Backend는 녹화 만료를 넘지 않게 1초를 빼고 초 단위로 버려서 URL 만료가 녹화 만료보다 최대 3초 이르다
  it.each([0, 1_000, 2_999])('녹화 만료로 더 늘릴 수 없으면 교체하지 않는다: %dms 이른 만료', async (early) => {
    start(START + 40 * MIN);
    await issue('a', 40 * MIN - early);
    video.loaded();
    await advance(39 * MIN);
    returnToTab();
    expect(requests).toHaveLength(1);
  });

  it('5분보다 짧은 URL을 받아도 반복해서 발급하지 않는다', async () => {
    await ready(3 * MIN);
    returnToTab();
    await advance(3 * MIN - 1);
    returnToTab();
    expect(requests).toHaveLength(1);
  });

  it('새 URL의 만료가 더 늦지 않으면 바꾸지 않고 다시 요청하지 않는다', async () => {
    await ready();
    await advance(55 * MIN);
    await issue('b', 5 * MIN);
    returnToTab();
    expect(video.sources).toEqual(['https://storage.test/a']);
    expect(requests).toHaveLength(2);
  });

  it('새 URL의 만료가 1초만 늦으면 영상을 다시 불러오지 않는다', async () => {
    await ready();
    await advance(55 * MIN);
    await issue('b', 5 * MIN + 1_000);
    returnToTab();
    expect(video.sources).toEqual(['https://storage.test/a']);
    expect(requests).toHaveLength(2);
  });

  it('탭으로 돌아왔을 때 이미 만료됐으면 바로 교체한다', async () => {
    await ready();
    vi.setSystemTime(START + 2 * HOUR);
    returnToTab();
    expect(requests).toHaveLength(2);
  });

  it('기기 시계가 앞서 있어 받자마자 만료로 보여도 되풀이해서 발급하지 않는다', async () => {
    start();
    await issue('a', -MIN);
    video.loaded();
    void video.play();
    video.seekTo(10);
    returnToTab();
    await advance(HOUR);
    expect(requests).toHaveLength(1);
    expect(state()).toEqual({ kind: 'ready' });
  });
});

describe('발급 요청은 하나', () => {
  it('만료 뒤 탭 복귀·재생·탐색·오류가 겹쳐도 한 번만 요청한다', async () => {
    await ready();
    vi.setSystemTime(START + HOUR);
    returnToTab();
    void video.play();
    video.seekTo(50);
    video.fail();
    await flush();
    expect(requests).toHaveLength(2);
    await issue('b');
    video.loaded();
    expect([video.currentTime, video.paused]).toEqual([50, false]);
  });

  it('선제 갱신 응답을 기다리다 만료 뒤 탐색해도 겹쳐 보내지 않고, 그 요청이 실패하면 복구로 이어진다', async () => {
    await ready();
    await advance(55 * MIN);
    vi.setSystemTime(START + HOUR);
    video.seekTo(50);
    expect(requests).toHaveLength(2);
    expect(state()).toEqual({ kind: 'recovering' });
    await reject(http(503));
    await advance(2_000);
    expect(requests).toHaveLength(3);
    // 선제 갱신의 실패는 복구 횟수를 쓰지 않았다
    await reject(http(503));
    expect(state()).toEqual({ kind: 'recovering' });
  });
});

describe('Retry-After', () => {
  it('선제 갱신이 받은 대기 시간을 만료 뒤 즉시 발급도 지킨다', async () => {
    await ready();
    await advance(55 * MIN);
    await reject(http(503, 310));
    await advance(300_000);
    video.seekTo(50);
    expect(requests).toHaveLength(2);
    expect(state()).toEqual({ kind: 'recovering' });
    await advance(9_999);
    expect(requests).toHaveLength(2);
    await advance(1);
    expect(requests).toHaveLength(3);
  });

  it('30초까지는 기다렸다가 자동으로 다시 시도한다', async () => {
    start();
    await reject(http(503, 30));
    await advance(29_999);
    expect(requests).toHaveLength(1);
    await advance(1);
    expect(requests).toHaveLength(2);
  });

  it('30초보다 길면 자동으로 다시 시도하지 않고, 그 시간 전에는 다시 시도도 보내지 않는다', async () => {
    start();
    await reject(http(503, 31));
    expect(state()).toEqual({ kind: 'failed', retryAt: START + 31_000 });
    await advance(30_999);
    replay.retry();
    expect(requests).toHaveLength(1);
    await advance(1);
    expect(requests).toHaveLength(1);
    replay.retry();
    expect(requests).toHaveLength(2);
  });
});

describe('재생 실패 복구', () => {
  /** URL이 유효한데 재생이 실패해 자동 복구 1회를 쓰고 'b'로 이어서 준비된 상태. */
  async function recovered(position: number, duration = 600) {
    await ready(HOUR, duration);
    void video.play();
    video.seekTo(position);
    video.fail();
    expect(state()).toEqual({ kind: 'recovering' });
    await advance(2_000);
    await issue('b');
    video.loaded(duration);
    expect([video.currentTime, video.paused, state()]).toEqual([position, false, { kind: 'ready' }]);
  }
  /** 다음 재생 실패에서 자동 복구를 다시 쓸 수 있는지. */
  function failsInto() {
    video.fail();
    return state()?.kind;
  }

  it('발급과 재생 시작만으로는 복구 성공이 아니라서 다시 실패하면 버튼을 기다린다', async () => {
    await recovered(100);
    video.emit('playing');
    video.playFor(4.75);
    expect(failsInto()).toBe('failed');
    await advance(HOUR);
    expect(requests).toHaveLength(2);
  });

  it('5초 이상 이어서 재생하면 자동 복구를 다시 쓸 수 있다', async () => {
    await recovered(100);
    video.playFor(5);
    expect(failsInto()).toBe('recovering');
  });

  it('실패하기 전에 재생한 시간은 복구 성공으로 세지 않는다', async () => {
    await ready();
    void video.play();
    video.playFor(10);
    video.fail();
    await advance(2_000);
    await issue('b');
    video.loaded();
    expect(failsInto()).toBe('failed');
  });

  it('만료된 URL로 받아 둔 영상이 계속 재생돼도 발급이 연속 실패하면 자동 재시도는 1회다', async () => {
    await ready(3 * MIN);
    void video.play();
    video.playFor(10);
    await advance(3 * MIN);
    returnToTab();
    await reject(http(503));
    video.playFor(6);
    await advance(2_000);
    await reject(http(503));
    expect(state()).toEqual({ kind: 'failed', retryAt: null });
    video.playFor(6);
    await advance(MIN);
    expect(requests).toHaveLength(3);
    expect(state()).toEqual({ kind: 'failed', retryAt: null });
  });

  it('탐색으로 건너뛴 구간은 재생한 것으로 세지 않는다', async () => {
    await recovered(100);
    video.playFor(3);
    video.seekTo(400);
    video.playFor(3);
    expect(failsInto()).toBe('failed');
  });

  it('남은 영상이 5초보다 짧으면 끝까지 정상 재생한 것을 복구 성공으로 본다', async () => {
    await recovered(598);
    video.playFor(2);
    expect(failsInto()).toBe('recovering');
  });

  it('끝으로 건너뛰어 끝난 것은 복구 성공이 아니다', async () => {
    await recovered(100);
    video.playFor(1);
    video.seekTo(600);
    video.emit('ended');
    expect(failsInto()).toBe('failed');
  });

  it('다시 시도가 성공해도 정상 재생 전에 또 실패하면 자동으로 되풀이하지 않는다', async () => {
    await recovered(100);
    video.fail();
    replay.retry();
    expect(state()).toEqual({ kind: 'recovering' });
    expect(requests).toHaveLength(3);
    await issue('c');
    video.loaded();
    expect(failsInto()).toBe('failed');
  });

  it('만료된 URL의 재생 실패는 기다리지 않고 새로 발급받는다', async () => {
    await ready();
    void video.play();
    vi.setSystemTime(START + HOUR);
    video.fail();
    expect(requests).toHaveLength(2);
  });

  it('404면 바로 멈추고 영상을 비운다', async () => {
    await ready();
    void video.play();
    await advance(55 * MIN);
    await reject(new ApiError({ kind: 'http', status: 404, problem: { code: 'RECORDING_NOT_FOUND', fieldErrors: [] } }));
    expect(state()).toEqual({ kind: 'gone' });
    expect([video.src, video.paused]).toEqual(['', true]);
    replay.retry();
    void video.play();
    returnToTab();
    await advance(HOUR);
    expect(requests).toHaveLength(2);
  });
});

describe('이전 영상의 이벤트와 늦은 응답', () => {
  it('교체 직후 도착한 이전 URL의 오류를 새 URL의 실패로 보지 않는다', async () => {
    await ready();
    void video.play();
    await advance(55 * MIN);
    await issue('b');
    // 이전 주소에서 이미 예약됐던 오류 이벤트. src를 바꾸면 video.error는 비워져 있다
    video.emit('error');
    await advance(10_000);
    expect(requests).toHaveLength(2);
    expect(state()).toEqual({ kind: 'ready' });
    // 새 주소의 실제 오류는 자동 복구 1회를 그대로 쓴다
    video.fail();
    expect(state()).toEqual({ kind: 'recovering' });
  });

  it('재생 실패 때 브라우저가 스스로 멈춘 것을 사용자의 일시정지로 보지 않는다', async () => {
    await ready();
    void video.play();
    video.fail();
    expect(video.paused).toBe(true);
    await advance(2_000);
    await issue('b');
    expect(video.paused).toBe(false);
  });

  it('일시정지가 오류보다 먼저 알려져도 재생을 이어간다', async () => {
    await ready();
    void video.play();
    video.error = { code: 2 };
    video.pause();
    video.emit('error');
    await advance(2_000);
    await issue('b');
    expect(video.paused).toBe(false);
  });

  it.each([
    ['스스로 멈추는 브라우저', true],
    ['멈추지 않는 브라우저', false],
  ])('재생 실패 뒤 사용자가 일시정지하면 복구해도 재생하지 않는다: %s', async (_name, autoPause) => {
    await ready();
    void video.play();
    video.fail({ autoPause });
    await advance(1_000);
    if (video.paused) void video.play();
    video.pause();
    await advance(1_000);
    await issue('b');
    expect(video.paused).toBe(true);
  });

  it('재생 실패 직후라도 다시 재생을 누른 뒤의 일시정지는 사용자의 조작으로 따른다', async () => {
    await ready();
    void video.play();
    video.fail();
    await advance(100);
    void video.play();
    await advance(100);
    video.pause();
    await advance(1_800);
    await issue('b');
    expect(video.paused).toBe(true);
  });

  it('재생 실패 직전에 사용자가 일시정지했으면 복구해도 재생하지 않는다', async () => {
    await ready();
    void video.play();
    video.pause();
    video.fail();
    await advance(2_000);
    await issue('b');
    expect(video.paused).toBe(true);
  });

  it('멈춰 둔 영상은 실패에서 복구해도 재생하지 않는다', async () => {
    await ready();
    video.fail();
    await advance(2_000);
    await issue('b');
    expect(video.paused).toBe(true);
  });

  it('교체 때 브라우저가 낸 일시정지·배속·탐색 이벤트를 사용자 조작으로 보지 않는다', async () => {
    await ready();
    video.playbackRate = 1.5;
    void video.play();
    video.seekTo(100);
    await advance(55 * MIN);
    await issue('b');
    for (const type of ['pause', 'ratechange', 'seeking', 'timeupdate', 'emptied', 'abort']) video.emit(type);
    video.loaded();
    expect([video.currentTime, video.playbackRate, video.paused]).toEqual([100, 1.5, false]);
    expect(requests).toHaveLength(2);
  });

  it('교체 직후 도착한 이전 영상의 진행·종료 이벤트로 복구 성공을 판정하지 않는다', async () => {
    await ready();
    void video.play();
    video.seekTo(100);
    video.playFor(4);
    video.fail();
    await advance(2_000);
    await issue('b');
    for (const time of [104, 110]) {
      video.currentTime = time;
      video.emit('timeupdate');
    }
    video.emit('ended');
    video.fail();
    expect(state()?.kind).toBe('failed');
  });

  it('화면을 떠나면 요청을 취소하고 늦은 응답·예약·이벤트가 아무것도 바꾸지 않는다', async () => {
    await ready();
    await advance(55 * MIN);
    const pending = last();
    replay.dispose();
    expect(pending.signal.aborted).toBe(true);
    const [sources, seen] = [video.sources.length, states.length];
    pending.resolve({ url: 'https://storage.test/late', expiresAt: Date.now() + HOUR });
    await flush();
    video.fail();
    void video.play();
    returnToTab();
    await advance(2 * HOUR);
    expect([video.sources.length, states.length, requests.length]).toEqual([sources, seen, 2]);
    expect(video.src).toBe('');
  });

  it('대기 시간을 계산하는 사이에 그 시각이 지나도 보낸 발급의 응답을 받는다', async () => {
    start();
    // 실패 처리에서 읽는 시각 3번은 START, 예약하려고 다시 읽을 때는 이미 1초 뒤다
    const now = vi.spyOn(Date, 'now').mockReturnValue(START + 1_000);
    for (let read = 0; read < 3; read += 1) now.mockReturnValueOnce(START);
    await reject(http(503, 1));
    now.mockRestore();
    expect(requests).toHaveLength(2);
    await issue('a');
    expect(state()).toEqual({ kind: 'ready' });
  });

  it('예약된 재시도도 화면을 떠나면 보내지 않는다', async () => {
    start();
    await reject(http(503));
    replay.dispose();
    await advance(HOUR);
    expect(requests).toHaveLength(1);
  });
});

// FE-T132: 채팅이 따라갈 재생 위치(FE-D254 (6)). 교체에 따른 내부 탐색은 알리지 않는다.
describe('재생 위치 알림', () => {
  const seeks = () => playheads.filter(({ seek }) => seek).map(({ seconds }) => seconds);
  /** 100초에서 재생하다 만료 5분 전이 되어 교체 응답을 받은 상태. 새 영상의 메타데이터는 아직이다. */
  async function swapping() {
    await ready();
    void video.play();
    video.seekTo(100);
    await advance(55 * MIN);
    playheads = [];
    await issue('b');
  }

  it('재생하는 위치와 배속을 알리고 사용자의 탐색은 따로 표시한다', async () => {
    await ready();
    void video.play();
    video.playFor(1);
    expect(playheads.at(-1)).toEqual({ seconds: 1, rate: 1, seek: false });
    expect(seeks()).toEqual([]);
    video.seekTo(50);
    expect(seeks()).toEqual([50]);
    video.playbackRate = 2;
    video.emit('ratechange');
    expect(playheads.at(-1)).toEqual({ seconds: 50, rate: 2, seek: false });
  });

  it('끝까지 재생하면 남은 위치를 모두 지난 것으로 알린다', async () => {
    await ready(HOUR, 3);
    void video.play();
    video.playFor(5);
    expect(playheads.at(-1)).toEqual({ seconds: Number.POSITIVE_INFINITY, rate: 1, seek: false });
  });

  it('URL 교체로 위치를 되돌리는 동안에는 탐색도 0초도 알리지 않고 이어서 알린다', async () => {
    await swapping();
    video.emit('timeupdate');
    video.loaded();
    expect(playheads.filter(({ seek, seconds }) => seek || seconds < 100)).toEqual([]);
    video.playFor(1);
    expect(playheads.at(-1)).toEqual({ seconds: 101, rate: 1, seek: false });
  });

  it('탐색 이벤트보다 먼저 온 시각 변경은 재생으로 알리지 않는다', async () => {
    await ready();
    void video.play();
    playheads = [];
    video.currentTime = 300;
    video.emit('timeupdate');
    expect(playheads).toEqual([]);
    video.emit('seeking');
    expect(playheads).toEqual([{ seconds: 300, rate: 1, seek: true }]);
  });

  it('교체 중에 옮긴 위치는 탐색으로 확인하기 전에 재생으로 알리지 않는다', async () => {
    await swapping();
    video.currentTime = 300;
    video.emit('timeupdate');
    expect(playheads).toEqual([]);
    video.loaded();
    expect(playheads[0]).toEqual({ seconds: 300, rate: 1, seek: true });
  });

  it('되돌린 위치가 조금 달라져도 내부 탐색으로 본다', async () => {
    await swapping();
    video.currentTime = 100.04;
    video.loaded();
    expect(seeks()).toEqual([]);
  });

  it('메타데이터를 읽기 전에 사용자가 옮기면 그 위치의 탐색으로 알린다', async () => {
    await swapping();
    video.currentTime = 30;
    video.loaded();
    expect(seeks()).toEqual([30]);
  });

  it('내부 탐색이 끝난 뒤의 탐색은 같은 위치여도 사용자의 탐색이다', async () => {
    await swapping();
    video.loaded();
    video.seekTo(100);
    expect(seeks()).toEqual([100]);
  });

  it('0초에서 교체하면 내부 탐색이 없으므로 다음 탐색은 0초여도 사용자의 탐색이다', async () => {
    await ready();
    await advance(55 * MIN);
    await issue('b');
    video.loaded();
    playheads = [];
    video.seekTo(0);
    expect(seeks()).toEqual([0]);
  });

  it('교체한 영상이 실패해도 표시가 남지 않아 다음 교체와 사용자의 탐색을 구분한다', async () => {
    await swapping();
    video.fail();
    await advance(2_000);
    await issue('c');
    video.loaded();
    expect(seeks()).toEqual([]);
    video.seekTo(100);
    expect(seeks()).toEqual([100]);
  });

  it('교체한 영상이 실패하기 전에 사용자가 옮긴 위치를 잃지 않는다', async () => {
    await swapping();
    video.currentTime = 30;
    video.fail();
    expect(seeks()).toEqual([30]);
    await advance(2_000);
    await issue('c');
    video.loaded();
    expect(seeks()).toEqual([30]);
    expect(video.currentTime).toBe(30);
  });

  it('실패해 다음 교체를 기다리는 동안 탐색 이벤트 없이 옮긴 위치도 탐색으로 알린다', async () => {
    await swapping();
    video.fail();
    video.currentTime = 30;
    video.emit('ratechange');
    expect(playheads.filter(({ seconds }) => seconds === 30)).toEqual([]);
    await advance(2_000);
    await issue('c');
    video.loaded();
    expect(seeks()).toEqual([30]);
  });

  it('탐색 이벤트가 오기 전에 주소가 바뀌어도 그 탐색을 알린다', async () => {
    await ready();
    void video.play();
    video.seekTo(100);
    await advance(55 * MIN);
    playheads = [];
    video.currentTime = 30;
    await issue('b');
    video.loaded();
    expect(seeks()).toEqual([30]);
  });

  it('재생하다가 교체하면 마지막으로 알린 위치보다 나아갔어도 탐색이 아니다', async () => {
    await ready();
    void video.play();
    video.seekTo(100);
    await advance(55 * MIN);
    playheads = [];
    video.advanceSilently(1);
    await issue('b');
    // 메타데이터 전에 실패해 한 번 더 교체해도 같다
    video.fail();
    await advance(2_000);
    await issue('c');
    video.loaded();
    expect(seeks()).toEqual([]);
  });

  it('교체 중에 화면을 떠나면 더 알리지 않는다', async () => {
    await swapping();
    replay.dispose();
    playheads = [];
    video.loaded();
    video.seekTo(5);
    expect(playheads).toEqual([]);
  });
});
