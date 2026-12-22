import { vi } from 'vitest';

/**
 * 지금 붙어 있는 리스너 수를 세는 EventTarget(RF-F46). removeEventListener와 signal 해제를 반영한다. 세는 것만 하고
 * 이벤트 전달은 EventTarget에 맡긴다. 실제 자원 해제(트랙 stop, Wake Lock release)와는 따로 본다.
 */
class ListenerCountingTarget extends EventTarget {
  private readonly attached = new Map<string, Set<EventListenerOrEventListenerObject>>();

  override addEventListener(type: string, listener: EventListenerOrEventListenerObject | null, options?: boolean | AddEventListenerOptions) {
    super.addEventListener(type, listener, options);
    const signal = typeof options === 'object' ? options.signal : undefined;
    if (listener === null || signal?.aborted === true) return;
    const listeners = this.attached.get(type) ?? new Set();
    listeners.add(listener);
    this.attached.set(type, listeners);
    signal?.addEventListener('abort', () => listeners.delete(listener), { once: true });
  }

  override removeEventListener(type: string, listener: EventListenerOrEventListenerObject | null, options?: boolean | EventListenerOptions) {
    super.removeEventListener(type, listener, options);
    if (listener !== null) this.attached.get(type)?.delete(listener);
  }

  /** type을 주면 그 이벤트의, 없으면 모든 이벤트의 리스너 수. */
  listenerCount(type?: string): number {
    if (type !== undefined) return this.attached.get(type)?.size ?? 0;
    return [...this.attached.values()].reduce((sum, listeners) => sum + listeners.size, 0);
  }
}

/** jsdom에 없는 미디어 API의 가짜. 트랙의 시작·종료와 오디오 연결 관계만 흉내 낸다. */
export class FakeTrack extends ListenerCountingTarget {
  readyState: 'live' | 'ended' = 'live';
  readonly kind: 'audio' | 'video';
  readonly deviceId: string;
  readonly facingMode: string | undefined;
  muted = false;
  constructor(kind: 'audio' | 'video', deviceId = '', facingMode?: string) {
    super();
    this.kind = kind;
    this.deviceId = deviceId;
    this.facingMode = facingMode;
  }
  /** 브라우저와 같이 직접 멈추면 ended 이벤트가 오지 않는다. */
  stop() {
    this.readyState = 'ended';
  }
  /** 사용자가 공유를 멈추거나 장치가 빠진 것. */
  endByUser() {
    this.readyState = 'ended';
    this.dispatchEvent(new Event('ended'));
  }
  /** OS가 잠시 멈추거나 되살린 것. */
  setMuted(muted: boolean) {
    this.muted = muted;
    this.dispatchEvent(new Event(muted ? 'mute' : 'unmute'));
  }
  getSettings() {
    return { deviceId: this.deviceId, facingMode: this.facingMode };
  }
}

export class FakeMediaStream {
  readonly tracks: FakeTrack[];
  constructor(tracks: FakeTrack[] = []) {
    this.tracks = [...tracks];
  }
  getTracks() {
    return this.tracks;
  }
  getVideoTracks() {
    return this.tracks.filter((t) => t.kind === 'video');
  }
  getAudioTracks() {
    return this.tracks.filter((t) => t.kind === 'audio');
  }
}

class FakeNode {
  outputs = new Set<FakeNode>();
  connect(target: FakeNode) {
    this.outputs.add(target);
  }
  disconnect() {
    this.outputs.clear();
  }
}
class FakeGain extends FakeNode {
  gain = { value: 1 };
}
class FakeSource extends FakeNode {
  readonly track: FakeTrack | undefined;
  constructor(track: FakeTrack | undefined) {
    super();
    this.track = track;
  }
}
class FakeDestination extends FakeNode {
  stream = new FakeMediaStream([new FakeTrack('audio')]);
}

export class FakeAudioContext {
  static all: FakeAudioContext[] = [];
  state = 'running';
  sources: FakeSource[] = [];
  destinationNode = new FakeDestination();
  constructor() {
    FakeAudioContext.all.push(this);
  }
  createMediaStreamDestination() {
    return this.destinationNode;
  }
  createGain() {
    return new FakeGain();
  }
  createMediaStreamSource(stream: FakeMediaStream) {
    const source = new FakeSource(stream.getAudioTracks()[0]);
    this.sources.push(source);
    return source;
  }
  resume = vi.fn(() => Promise.resolve());
  close = vi.fn(() => {
    this.state = 'closed';
    return Promise.resolve();
  });
  get output() {
    const track = this.destinationNode.stream.tracks[0];
    if (!track) throw new Error('출력 트랙 없음');
    return track;
  }
  /** 실제로 소리가 나가는 입력: 출력까지 이어져 있고 중간 음량이 0이 아닌 것. */
  audible(): FakeTrack[] {
    const reaches = (node: FakeNode): boolean =>
      node === this.destinationNode || (!(node instanceof FakeGain && node.gain.value === 0) && [...node.outputs].some(reaches));
    return this.sources.flatMap((s) => (reaches(s) && s.track ? [s.track] : []));
  }
}

export const screenStream = (audio: boolean) => new FakeMediaStream([new FakeTrack('video'), ...(audio ? [new FakeTrack('audio')] : [])]);
export const micStream = (deviceId = 'mic-1') => new FakeMediaStream([new FakeTrack('audio', deviceId)]);
export const cameraStream = (facing: 'user' | 'environment' = 'user') => new FakeMediaStream([new FakeTrack('video', `cam-${facing}`, facing)]);

/** 가짜 Wake Lock. 브라우저가 스스로 푸는 것은 releaseByBrowser로 흉내 낸다. */
export class FakeWakeLock extends ListenerCountingTarget {
  released = false;
  release = vi.fn(() => {
    this.releaseByBrowser();
    return Promise.resolve();
  });
  releaseByBrowser() {
    this.released = true;
    this.dispatchEvent(new Event('release'));
  }
}
export function installFakeWakeLock() {
  const request = vi.fn<(type?: string) => Promise<FakeWakeLock>>(() => Promise.resolve(new FakeWakeLock()));
  Object.defineProperty(navigator, 'wakeLock', { configurable: true, value: { request } });
  return { request, uninstall: () => Reflect.deleteProperty(navigator, 'wakeLock') };
}

/** 가짜 미디어 API를 설치하고 조작할 손잡이를 돌려준다. 정리는 uninstall과 vi.unstubAllGlobals로 한다. */
export function installFakeMedia() {
  FakeAudioContext.all = [];
  const mediaDevices = Object.assign(new EventTarget(), {
    getDisplayMedia: vi.fn<(options?: unknown) => Promise<FakeMediaStream>>(() => Promise.resolve(screenStream(true))),
    getUserMedia: vi.fn<(options?: unknown) => Promise<FakeMediaStream>>(() => Promise.resolve(micStream())),
    enumerateDevices: vi.fn(() =>
      Promise.resolve([
        { kind: 'audioinput', deviceId: 'mic-1', label: '마이크 1' },
        { kind: 'audioinput', deviceId: 'mic-2', label: '마이크 2' },
        { kind: 'videoinput', deviceId: 'cam-1', label: '카메라' },
      ]),
    ),
  });
  vi.stubGlobal('MediaStream', FakeMediaStream);
  vi.stubGlobal('AudioContext', FakeAudioContext);
  Object.defineProperty(navigator, 'mediaDevices', { configurable: true, value: mediaDevices });
  return { mediaDevices, uninstall: () => Reflect.deleteProperty(navigator, 'mediaDevices') };
}

export function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}
