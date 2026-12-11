import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { startPlayback, startPublish, type MediaConnectionState } from './mediaConnection';
import { MEDIA_REQUEST_TIMEOUT_MS } from './mediaFetch';

// FE-T099 (4)·(5): WHIP·WHEP 연결 상태와 정리(FE-D112). jsdom에는 WebRTC가 없어 가짜 PeerConnection을 쓴다.
const BASE = `${window.location.origin}/live/0123456789abcdef0123456789abcdef`;
const WHIP = `${BASE}/whip`;
const WHEP = `${BASE}/whep`;
const ID = '3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b';

class FakePeer extends EventTarget {
  static all: FakePeer[] = [];
  static gathering: RTCIceGatheringState = 'complete';
  iceGatheringState = FakePeer.gathering;
  connectionState: RTCPeerConnectionState = 'new';
  localDescription: { sdp: string } | null = null;
  senders: { replaceTrack: ReturnType<typeof vi.fn<(track: unknown) => Promise<void>>> }[] = [];
  addTransceiver = vi.fn(() => {
    const sender = { replaceTrack: vi.fn<(track: unknown) => Promise<void>>(() => Promise.resolve()) };
    this.senders.push(sender);
    return { sender };
  });
  createOffer = vi.fn(() => Promise.resolve({ type: 'offer', sdp: 'offer' }));
  setLocalDescription = vi.fn((d: { sdp: string }) => {
    this.localDescription = d;
    return Promise.resolve();
  });
  setRemoteDescription = vi.fn(() => Promise.resolve());
  close = vi.fn();
  constructor() {
    super();
    FakePeer.all.push(this);
  }
  become(state: RTCPeerConnectionState) {
    this.connectionState = state;
    this.dispatchEvent(new Event('connectionstatechange'));
  }
  gathered() {
    this.iceGatheringState = 'complete';
    this.dispatchEvent(new Event('icegatheringstatechange'));
  }
  receive(track: unknown) {
    this.dispatchEvent(Object.assign(new Event('track'), { track }));
  }
}
class FakeStream {
  tracks: unknown[] = [];
  addTrack(track: unknown) {
    this.tracks.push(track);
  }
  getTracks() {
    return this.tracks;
  }
}

const fetchMock = vi.fn<typeof fetch>();
const methods = () => fetchMock.mock.calls.map(([, init]) => init?.method);
const created = (url = WHIP) =>
  new Response('answer', { status: 201, headers: { 'Content-Type': 'application/sdp', Location: `${url}/${ID}` } });
/** POST는 post가, DELETE는 상태 코드로 응답한다. */
const respond = (post: () => Promise<Response>, deleteStatus = 200) =>
  fetchMock.mockImplementation((_, init) => (init?.method === 'DELETE' ? Promise.resolve(new Response(null, { status: deleteStatus })) : post()));
const deferred = () => {
  let resolve!: (r: Response) => void;
  const promise = new Promise<Response>((r) => (resolve = r));
  return { promise, resolve };
};
const tick = () => vi.advanceTimersByTimeAsync(0);
const peer = () => {
  const last = FakePeer.all.at(-1);
  if (!last) throw new Error('PeerConnection 없음');
  return last;
};

const camera = () => {
  const tracks = [
    { kind: 'video', stop: vi.fn() },
    { kind: 'audio', stop: vi.fn() },
  ];
  return { tracks, stream: { getTracks: () => tracks } as unknown as MediaStream };
};

function publish(url = WHIP) {
  const states: MediaConnectionState[] = [];
  const { tracks, stream } = camera();
  const connection = startPublish({ publishUrl: url, credential: 'secret', stream, onStateChange: (s) => states.push(s) });
  return { states, tracks, stream, connection };
}

async function connectedPublish() {
  const opened = publish();
  await tick();
  peer().become('connected');
  return opened;
}

beforeEach(() => {
  vi.useFakeTimers();
  FakePeer.all = [];
  FakePeer.gathering = 'complete';
  fetchMock.mockReset();
  respond(() => Promise.resolve(created()));
  vi.stubGlobal('fetch', fetchMock);
  vi.stubGlobal('RTCPeerConnection', FakePeer);
  vi.stubGlobal('MediaStream', FakeStream);
});
afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe('연결', () => {
  it('송출: 트랙을 보내기 전용으로 붙이고 자격증명으로 연결한다', async () => {
    const { states, tracks, stream } = await connectedPublish();
    expect(peer().addTransceiver.mock.calls).toEqual(tracks.map((t) => [t, { direction: 'sendonly', streams: [stream] }]));
    expect(new Headers(fetchMock.mock.calls[0]?.[1]?.headers).get('authorization')).toBe('Bearer secret');
    expect(peer().setRemoteDescription).toHaveBeenCalledWith({ type: 'answer', sdp: 'answer' });
    expect(states).toEqual([{ kind: 'connected' }]);
  });

  it('시청: 받기 전용으로 연결하고 받은 트랙을 stream에 넣는다', async () => {
    respond(() => Promise.resolve(created(WHEP)));
    const connection = startPlayback({ playbackUrl: WHEP, onStateChange: vi.fn() });
    await tick();
    expect(peer().addTransceiver.mock.calls).toEqual([
      ['video', { direction: 'recvonly' }],
      ['audio', { direction: 'recvonly' }],
    ]);
    expect(new Headers(fetchMock.mock.calls[0]?.[1]?.headers).has('authorization')).toBe(false);
    peer().receive('track');
    expect((connection.stream as unknown as FakeStream).tracks).toEqual(['track']);
  });

  it('후보를 다 모은 뒤 offer를 보낸다', async () => {
    FakePeer.gathering = 'gathering';
    publish();
    await tick();
    expect(fetchMock).not.toHaveBeenCalled();
    peer().gathered();
    await tick();
    expect(methods()).toEqual(['POST']);
  });

  it('후보 수집이 3초를 넘으면 모은 것까지로 보낸다', async () => {
    FakePeer.gathering = 'gathering';
    publish();
    await vi.advanceTimersByTimeAsync(2_999);
    expect(fetchMock).not.toHaveBeenCalled();
    await vi.advanceTimersByTimeAsync(1);
    expect(methods()).toEqual(['POST']);
  });

  it('일시적 끊김은 알리기만 하고 다시 연결되면 이어진다', async () => {
    const { states } = await connectedPublish();
    peer().become('disconnected');
    peer().become('connected');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states).toEqual([{ kind: 'connected' }, { kind: 'disconnected' }, { kind: 'connected' }]);
    expect(peer().close).not.toHaveBeenCalled();
    expect(methods()).toEqual(['POST']);
  });
});

describe('영상 교체(FE-D115)', () => {
  it('같은 연결의 영상 전송만 바꾸고 재협상하지 않는다', async () => {
    const { connection } = await connectedPublish();
    const track = { kind: 'video' } as MediaStreamTrack;
    await connection.replaceVideoTrack(track);
    expect(peer().senders[0]?.replaceTrack).toHaveBeenCalledWith(track);
    expect(peer().senders[1]?.replaceTrack).not.toHaveBeenCalled();
    expect(FakePeer.all).toHaveLength(1);
    expect(peer().createOffer).toHaveBeenCalledTimes(1);
    expect(methods()).toEqual(['POST']);
  });

  it('교체가 실패하면 거부하고 연결을 유지한다', async () => {
    const { connection, states } = await connectedPublish();
    peer().senders[0]?.replaceTrack.mockRejectedValueOnce(new Error('교체 실패'));
    await expect(connection.replaceVideoTrack({} as MediaStreamTrack)).rejects.toThrow('교체 실패');
    expect(peer().close).not.toHaveBeenCalled();
    expect(states).toEqual([{ kind: 'connected' }]);
  });

  it('연결을 만들지 못했으면 거부한다', async () => {
    const { connection } = publish('https://evil.example/live/x/whip');
    await tick();
    await expect(connection.replaceVideoTrack({} as MediaStreamTrack)).rejects.toThrow();
  });
});

describe('실패', () => {
  it('허용하지 않는 주소면 요청도 연결도 만들지 않는다', async () => {
    const { states, connection } = publish('https://evil.example/live/0123456789abcdef0123456789abcdef/whip');
    await tick();
    expect(states).toEqual([{ kind: 'failed', failure: { kind: 'invalid-url' } }]);
    expect(FakePeer.all).toHaveLength(0);
    expect(fetchMock).not.toHaveBeenCalled();
    await expect(connection.close()).resolves.toBe('not-acquired');
  });

  it('거부되면 상태를 알리고 DELETE하지 않는다', async () => {
    respond(() => Promise.resolve(new Response(null, { status: 401 })));
    const { states, connection } = publish();
    await tick();
    expect(states).toEqual([{ kind: 'failed', failure: { kind: 'rejected', status: 401 } }]);
    expect(peer().close).toHaveBeenCalledTimes(1);
    await expect(connection.close()).resolves.toBe('not-acquired');
    expect(methods()).toEqual(['POST']);
  });

  it('응답 뒤 15초 안에 연결되지 않으면 시간 초과로 정리한다', async () => {
    const { states } = publish();
    await vi.advanceTimersByTimeAsync(14_999);
    expect(states).toEqual([]);
    await vi.advanceTimersByTimeAsync(1);
    expect(states).toEqual([{ kind: 'failed', failure: { kind: 'timeout' } }]);
    expect(methods()).toEqual(['POST', 'DELETE']);
  });

  it('answer를 적용하지 못하면 형식 오류이고 세션을 정리한다', async () => {
    const { states } = publish();
    peer().setRemoteDescription.mockRejectedValue(new Error('bad sdp'));
    await tick();
    expect(states).toEqual([{ kind: 'failed', failure: { kind: 'invalid-response' } }]);
    expect(methods()).toEqual(['POST', 'DELETE']);
  });

  it('브라우저가 WebRTC를 지원하지 않으면 연결 실패다', async () => {
    vi.stubGlobal('RTCPeerConnection', undefined);
    const { states } = publish();
    await tick();
    expect(states).toEqual([{ kind: 'failed', failure: { kind: 'connection-failed' } }]);
  });

  it('연결이 끊기면 연결만 정리하고, 캡처를 멈추거나 다시 시도하지 않는다', async () => {
    const { states, tracks } = await connectedPublish();
    peer().become('failed');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states.at(-1)).toEqual({ kind: 'failed', failure: { kind: 'connection-failed' } });
    expect(peer().close).toHaveBeenCalledTimes(1);
    expect(methods()).toEqual(['POST', 'DELETE']);
    tracks.forEach((t) => expect(t.stop).not.toHaveBeenCalled());
    expect(FakePeer.all).toHaveLength(1);
  });
});

describe('종료와 정리', () => {
  it('로컬 연결을 바로 닫고 서버 세션을 DELETE하며 캡처는 멈추지 않는다', async () => {
    const { states, tracks, connection } = await connectedPublish();
    const cleanup = connection.close();
    expect(peer().close).toHaveBeenCalledTimes(1);
    expect(states.at(-1)).toEqual({ kind: 'closed' });
    await expect(cleanup).resolves.toBe('deleted');
    expect(fetchMock.mock.calls[1]?.[0]).toBe(`${WHIP}/${ID}`);
    tracks.forEach((t) => expect(t.stop).not.toHaveBeenCalled());
  });

  it('DELETE가 실패하면 로컬은 종료하고 서버 정리 실패를 알린다. 다시 보내지 않는다', async () => {
    respond(() => Promise.resolve(created()), 502);
    const { states, connection } = await connectedPublish();
    await expect(connection.close()).resolves.toBe('delete-failed');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states.at(-1)).toEqual({ kind: 'closed' });
    expect(methods()).toEqual(['POST', 'DELETE']);
  });

  it('여러 번 닫아도 한 번만 정리하고 같은 결과를 준다', async () => {
    const { states, connection } = await connectedPublish();
    const results = [connection.close(), connection.close()];
    await expect(Promise.all(results)).resolves.toEqual(['deleted', 'deleted']);
    await expect(connection.close()).resolves.toBe('deleted');
    expect(methods()).toEqual(['POST', 'DELETE']);
    expect(peer().close).toHaveBeenCalledTimes(1);
    expect(states.filter((s) => s.kind === 'closed')).toHaveLength(1);
  });

  it('실패한 뒤 닫아도 다시 정리하지 않고, 실패 때의 서버 정리 결과를 준다', async () => {
    respond(() => Promise.resolve(created()), 502);
    const { states, connection } = await connectedPublish();
    peer().become('failed');
    await expect(connection.close()).resolves.toBe('delete-failed');
    expect(methods()).toEqual(['POST', 'DELETE']);
    expect(states.map((s) => s.kind)).toEqual(['connected', 'failed']);
  });

  it('상태 알림 안에서 닫아도 한 번만 정리한다', async () => {
    const { stream } = camera();
    const kinds: string[] = [];
    const connection = startPublish({
      publishUrl: WHIP,
      credential: 'secret',
      stream,
      onStateChange: (s) => {
        kinds.push(s.kind);
        void connection.close();
      },
    });
    await tick();
    peer().become('connected');
    await tick();
    expect(kinds).toEqual(['connected', 'closed']);
    expect(methods()).toEqual(['POST', 'DELETE']);
  });

  it('후보 수집 중에 닫으면 요청을 보내지 않는다', async () => {
    FakePeer.gathering = 'gathering';
    const { connection } = publish();
    await tick();
    await expect(connection.close()).resolves.toBe('not-acquired');
    peer().gathered();
    await vi.advanceTimersByTimeAsync(60_000);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('만들자마자 닫아도 요청을 보내지 않는다', async () => {
    const { connection } = publish();
    await expect(connection.close()).resolves.toBe('not-acquired');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('취소 뒤 늦게 온 응답의 세션도 DELETE하고 연결을 되살리지 않는다', async () => {
    const late = deferred();
    respond(() => late.promise);
    const { states, connection } = publish();
    await tick();
    const cleanup = connection.close();
    expect(peer().close).toHaveBeenCalledTimes(1);
    // 요청을 끊으면 Location을 받지 못해 서버 세션을 지울 수 없다
    expect(fetchMock.mock.calls[0]?.[1]?.signal?.aborted).toBe(false);
    late.resolve(created());
    await expect(cleanup).resolves.toBe('deleted');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(methods()).toEqual(['POST', 'DELETE']);
    expect(peer().setRemoteDescription).not.toHaveBeenCalled();
    expect(states).toEqual([{ kind: 'closed' }]);
  });

  it('취소 뒤 응답이 없으면 시간 제한에서 세션 미확보로 끝난다', async () => {
    fetchMock.mockImplementation((_, init) => new Promise((_resolve, reject) => {
      init?.signal?.addEventListener('abort', () => reject(new DOMException('aborted', 'AbortError')));
    }));
    const { states, connection } = publish();
    await tick();
    const cleanup = connection.close();
    await vi.advanceTimersByTimeAsync(MEDIA_REQUEST_TIMEOUT_MS);
    await expect(cleanup).resolves.toBe('not-acquired');
    expect(methods()).toEqual(['POST']);
    expect(states).toEqual([{ kind: 'closed' }]);
  });

  it('취소 뒤 늦은 거부는 세션 미확보로 끝난다', async () => {
    const late = deferred();
    respond(() => late.promise);
    const { states, connection } = publish();
    await tick();
    const cleanup = connection.close();
    late.resolve(new Response(null, { status: 401 }));
    await expect(cleanup).resolves.toBe('not-acquired');
    expect(states).toEqual([{ kind: 'closed' }]);
  });

  it('닫은 뒤의 연결 상태·트랙·시간 제한은 무시한다', async () => {
    respond(() => Promise.resolve(created(WHEP)));
    const states: MediaConnectionState[] = [];
    const connection = startPlayback({ playbackUrl: WHEP, onStateChange: (s) => states.push(s) });
    await tick();
    await connection.close();
    peer().become('connected');
    peer().become('failed');
    peer().receive('late');
    await vi.advanceTimersByTimeAsync(60_000);
    expect(states).toEqual([{ kind: 'closed' }]);
    expect((connection.stream as unknown as FakeStream).tracks).toEqual([]);
    expect(methods()).toEqual(['POST', 'DELETE']);
  });
});
