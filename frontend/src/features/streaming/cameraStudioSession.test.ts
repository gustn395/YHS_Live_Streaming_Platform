import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import {
  cameraStream,
  deferred,
  FakeAudioContext,
  type FakeMediaStream,
  type FakeTrack,
  FakeWakeLock,
  installFakeMedia,
  installFakeWakeLock,
  micStream,
} from '../../test/fakeMedia';
import { createCameraStudioSession } from './cameraStudioSession';
import { startPublish, type MediaConnectionState, type PublishOptions } from './mediaConnection';

// FE-T096: 카메라 방송(FE-D119~FE-D123). 전환·복구와 늦은 응답·정리를 주로 본다.
vi.mock('./mediaConnection', () => ({ startPublish: vi.fn() }));

const start = vi.mocked(startPublish);
const request = vi.fn<() => Promise<unknown>>();
const close = vi.fn<() => Promise<'deleted'>>();
const replaceVideoTrack = vi.fn<(track: MediaStreamTrack) => Promise<void>>();
let media: ReturnType<typeof installFakeMedia>;
let wake: ReturnType<typeof installFakeWakeLock>;
/** 다음 카메라 요청의 응답. 비면 요청한 방향의 카메라를 준다. */
let cameras: (() => Promise<FakeMediaStream>)[];
let cameraRequests: MediaTrackConstraints[];

const flush = async () => {
  for (let i = 0; i < 30; i += 1) await Promise.resolve();
};
const emit = (state: MediaConnectionState) => (start.mock.calls.at(-1)?.[0] as PublishOptions).onStateChange(state);
const sent = () => (start.mock.calls.at(-1)?.[0] as PublishOptions).stream as unknown as FakeMediaStream;
const video = (stream: FakeMediaStream) => stream.getVideoTracks()[0] as FakeTrack;
const context = () => FakeAudioContext.all.at(-1) as FakeAudioContext;
const ended = (stream: FakeMediaStream) => stream.tracks.every((t) => t.readyState === 'ended');
const fails = (name: string) => () => Promise.reject(new DOMException('', name));
const gives = (stream: FakeMediaStream) => () => Promise.resolve(stream);
const create = () => createCameraStudioSession({ client: { request } as unknown as ApiClient, broadcastId: 5 });

async function opened(stream = cameraStream()) {
  const studio = create();
  cameras.push(gives(stream));
  await studio.openCamera();
  return { studio, stream };
}
async function publishing() {
  const app = await opened();
  app.studio.start();
  await flush();
  emit({ kind: 'connected' });
  return app;
}

beforeEach(() => {
  media = installFakeMedia();
  wake = installFakeWakeLock();
  cameras = [];
  cameraRequests = [];
  media.mediaDevices.getUserMedia.mockImplementation((options) => {
    const { video: wanted } = options as MediaStreamConstraints;
    if (typeof wanted !== 'object') return Promise.resolve(micStream());
    cameraRequests.push(wanted);
    const facing = JSON.stringify(wanted.facingMode ?? '').includes('environment') ? 'environment' : 'user';
    return (cameras.shift() ?? gives(cameraStream(facing)))();
  });
  start.mockReset();
  request.mockReset();
  close.mockReset();
  replaceVideoTrack.mockReset();
  start.mockImplementation(() => ({ close, replaceVideoTrack }));
  request.mockResolvedValue({ publishUrl: 'u', publishCredential: 'c' });
  close.mockResolvedValue('deleted');
  replaceVideoTrack.mockResolvedValue(undefined);
});
afterEach(() => {
  media.uninstall();
  wake.uninstall();
  vi.unstubAllGlobals();
});

describe('카메라와 시작', () => {
  it('전면 카메라를 기본으로 켜고 송출 준비를 요청하지 않는다', async () => {
    const { studio, stream } = await opened();
    expect(cameraRequests[0]?.facingMode).toEqual({ ideal: 'user' });
    expect(studio.getState()).toMatchObject({ camera: { stream, facing: 'user', status: 'live' }, cameraPending: false });
    expect(request).not.toHaveBeenCalled();
  });

  it('카메라 영상과 믹서 출력 트랙 하나로 송출하고 화면 캡처를 쓰지 않는다', async () => {
    const { studio, stream } = await publishing();
    await studio.openMicrophone();
    expect(sent().tracks).toEqual([video(stream), context().output]);
    expect(context().sources.map((s) => s.track?.deviceId)).toEqual(['mic-1']);
    expect(media.mediaDevices.getDisplayMedia).not.toHaveBeenCalled();
  });

  it('마이크가 거부돼도 송출한다', async () => {
    const { studio } = await opened();
    media.mediaDevices.getUserMedia.mockImplementationOnce(fails('NotAllowedError'));
    await studio.openMicrophone();
    expect(studio.getState().microphoneFailure).toBe('denied');
    studio.start();
    await flush();
    expect(start).toHaveBeenCalledTimes(1);
  });

  it.each([
    ['NotAllowedError', 'denied'],
    ['NotFoundError', 'not-found'],
    ['NotReadableError', 'failed'],
  ])('%s면 %s로 알리고 다시 켤 수 있다', async (name, failure) => {
    const studio = create();
    cameras.push(fails(name));
    await studio.openCamera();
    expect(studio.getState()).toMatchObject({ camera: null, cameraPending: false, cameraFailure: failure });
    await studio.openCamera();
    expect(studio.getState()).toMatchObject({ camera: { status: 'live' }, cameraFailure: null });
  });

  it('지원하지 않는 브라우저를 구분한다', async () => {
    media.uninstall();
    const studio = create();
    await studio.openCamera();
    expect(studio.getState().cameraFailure).toBe('unsupported');
  });

  it('카메라가 없거나 여는 중이거나 끝났으면 시작하지 않는다', async () => {
    const waiting = create();
    waiting.start();
    cameras.push(() => deferred<FakeMediaStream>().promise);
    void waiting.openCamera();
    waiting.start();
    const { studio, stream } = await opened();
    video(stream).endByUser();
    studio.start();
    await flush();
    expect(request).not.toHaveBeenCalled();
  });
});

describe('카메라 전환', () => {
  it('쓰던 카메라를 먼저 끄고 후면을 열어 같은 연결의 영상만 바꾼다', async () => {
    const { studio, stream } = await publishing();
    const output = context().output;
    const rear = cameraStream('environment');
    let stoppedFirst = false;
    cameras.push(() => {
      stoppedFirst = ended(stream);
      return Promise.resolve(rear);
    });
    await studio.switchCamera();
    expect(stoppedFirst).toBe(true);
    expect(cameraRequests.at(-1)?.facingMode).toEqual({ exact: 'environment' });
    expect(replaceVideoTrack).toHaveBeenCalledExactlyOnceWith(video(rear));
    expect(studio.getState()).toMatchObject({ camera: { stream: rear, facing: 'environment', status: 'live' }, publish: { kind: 'connected' } });
    expect(output.readyState).toBe('live');
    expect(request).toHaveBeenCalledTimes(1);
    expect(start).toHaveBeenCalledTimes(1);
    expect(close).not.toHaveBeenCalled();
  });

  it('송출 전에는 영상 교체 없이 바꾼다', async () => {
    const { studio } = await opened();
    await studio.switchCamera();
    expect(studio.getState().camera?.facing).toBe('environment');
    expect(replaceVideoTrack).not.toHaveBeenCalled();
    await studio.switchCamera();
    expect(studio.getState().camera?.facing).toBe('user');
  });

  it('전환 중에는 또 전환하지 않고 시작도 하지 않는다', async () => {
    const { studio } = await opened();
    const rear = deferred<FakeMediaStream>();
    cameras.push(() => rear.promise);
    const switching = studio.switchCamera();
    await studio.switchCamera();
    await studio.openCamera();
    studio.start();
    expect(cameraRequests).toHaveLength(2);
    expect(request).not.toHaveBeenCalled();
    rear.resolve(cameraStream('environment'));
    await switching;
    expect(studio.getState().cameraPending).toBe(false);
  });

  it('송출 준비 중에는 전환하지 않는다', async () => {
    const { studio, stream } = await opened();
    request.mockReturnValueOnce(deferred<unknown>().promise);
    studio.start();
    await studio.switchCamera();
    expect(cameraRequests).toHaveLength(1);
    expect(ended(stream)).toBe(false);
  });

  it('새 카메라를 얻지 못하면 이전 카메라를 다시 열어 송출에 붙인다', async () => {
    const { studio } = await publishing();
    const restored = cameraStream('user');
    cameras.push(fails('NotReadableError'), gives(restored));
    await studio.switchCamera();
    expect(cameraRequests.at(-1)?.deviceId).toEqual({ exact: 'cam-user' });
    expect(replaceVideoTrack).toHaveBeenCalledExactlyOnceWith(video(restored));
    expect(studio.getState()).toMatchObject({ camera: { stream: restored, facing: 'user', status: 'live' }, cameraFailure: 'switch-failed', cameraPending: false });
  });

  it('영상 교체가 실패하면 새 카메라를 끄고 이전 카메라로 되돌린다', async () => {
    const { studio } = await publishing();
    const rear = cameraStream('environment');
    const restored = cameraStream('user');
    cameras.push(gives(rear), gives(restored));
    replaceVideoTrack.mockRejectedValueOnce(new Error('교체 실패'));
    await studio.switchCamera();
    expect(ended(rear)).toBe(true);
    expect(replaceVideoTrack).toHaveBeenLastCalledWith(video(restored));
    expect(studio.getState()).toMatchObject({ camera: { stream: restored, status: 'live' }, cameraFailure: 'switch-failed' });
  });

  it('둘 다 실패하면 연결과 소리를 유지하고, 다시 켜면 같은 연결에 붙인다', async () => {
    const { studio } = await publishing();
    await studio.openMicrophone();
    cameras.push(fails('NotReadableError'), fails('NotReadableError'));
    await studio.switchCamera();
    expect(studio.getState()).toMatchObject({ camera: { status: 'ended' }, cameraFailure: 'switch-lost', cameraPending: false, publish: { kind: 'connected' } });
    expect(close).not.toHaveBeenCalled();
    expect(context().audible()).toHaveLength(1);
    const again = cameraStream();
    cameras.push(gives(again));
    await studio.openCamera();
    expect(replaceVideoTrack).toHaveBeenLastCalledWith(video(again));
    expect(studio.getState()).toMatchObject({ camera: { stream: again, status: 'live' }, cameraFailure: null });
    expect(request).toHaveBeenCalledTimes(1);
  });

  it('되돌리는 교체까지 실패하면 얻은 카메라를 남기지 않는다', async () => {
    const { studio } = await publishing();
    const rear = cameraStream('environment');
    const restored = cameraStream('user');
    cameras.push(gives(rear), gives(restored));
    replaceVideoTrack.mockRejectedValue(new Error('교체 실패'));
    await studio.switchCamera();
    expect(ended(rear) && ended(restored)).toBe(true);
    expect(studio.getState()).toMatchObject({ camera: { status: 'ended' }, cameraFailure: 'switch-lost' });
  });

  it('전환 중 연결만 끊기면 새 카메라를 미리보기로 쓴다', async () => {
    const { studio } = await publishing();
    const rear = cameraStream('environment');
    cameras.push(gives(rear));
    replaceVideoTrack.mockImplementationOnce(() => {
      emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
      return Promise.reject(new Error('연결 없음'));
    });
    await studio.switchCamera();
    expect(studio.getState()).toMatchObject({ camera: { stream: rear, status: 'live' }, cameraFailure: null });
    expect(ended(rear)).toBe(false);
  });
});

describe('정리', () => {
  it('카메라·마이크·믹서·연결을 모두 정리하고 다시 켤 수 있다', async () => {
    const { studio, stream } = await publishing();
    const mic = micStream();
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(mic);
    await studio.openMicrophone();
    studio.release();
    expect(ended(stream) && ended(mic)).toBe(true);
    expect(context().state).toBe('closed');
    expect(close).toHaveBeenCalledTimes(1);
    expect(studio.getState()).toMatchObject({ camera: null, microphone: null, publish: { kind: 'stopped' } });
    await studio.openCamera();
    expect(studio.getState().camera?.status).toBe('live');
  });

  it('여는 중에 정리하면 늦게 얻은 카메라를 바로 끈다', async () => {
    const studio = create();
    const late = deferred<FakeMediaStream>();
    cameras.push(() => late.promise);
    const opening = studio.openCamera();
    studio.release();
    const stream = cameraStream();
    late.resolve(stream);
    await opening;
    expect(ended(stream)).toBe(true);
    expect(studio.getState()).toMatchObject({ camera: null, cameraPending: false });
  });

  it('여는 중에 정리하면 늦은 실패를 알리지 않는다', async () => {
    const studio = create();
    const late = deferred<FakeMediaStream>();
    cameras.push(() => late.promise);
    const opening = studio.openCamera();
    studio.release();
    late.reject(new DOMException('', 'NotAllowedError'));
    await opening;
    expect(studio.getState().cameraFailure).toBeNull();
  });

  it('영상 교체를 기다리는 동안 정리하면 대기 중인 카메라를 바로 끈다', async () => {
    const { studio } = await publishing();
    const rear = cameraStream('environment');
    const replaced = deferred<undefined>();
    cameras.push(gives(rear));
    replaceVideoTrack.mockReturnValueOnce(replaced.promise);
    const switching = studio.switchCamera();
    await flush();
    studio.release();
    expect(ended(rear)).toBe(true);
    replaced.resolve(undefined);
    await switching;
    expect(studio.getState().camera).toBeNull();
  });

  it('전환이 실패하는 동안 정리하면 이전 카메라를 다시 열지 않는다', async () => {
    const { studio } = await publishing();
    const rear = deferred<FakeMediaStream>();
    cameras.push(() => rear.promise);
    const switching = studio.switchCamera();
    studio.release();
    rear.reject(new DOMException('', 'NotReadableError'));
    await switching;
    expect(cameraRequests).toHaveLength(2);
    expect(studio.getState()).toMatchObject({ camera: null, cameraFailure: null });
  });
});

describe('카메라 중단(FE-D122)', () => {
  it('잠시 멈추면 알리고 풀리면 되돌린다', async () => {
    const { studio, stream } = await publishing();
    video(stream).setMuted(true);
    expect(studio.getState().camera?.status).toBe('muted');
    video(stream).setMuted(false);
    expect(studio.getState().camera?.status).toBe('live');
    expect(cameraRequests).toHaveLength(1);
  });

  it('끝나면 연결을 유지하고 스스로 다시 열지 않는다', async () => {
    const { studio, stream } = await publishing();
    video(stream).endByUser();
    await flush();
    expect(studio.getState()).toMatchObject({ camera: { status: 'ended' }, publish: { kind: 'connected' } });
    expect(close).not.toHaveBeenCalled();
    expect(cameraRequests).toHaveLength(1);
  });

  it('되돌린 카메라가 끝나면 되돌렸다는 안내를 지운다', async () => {
    const { studio } = await publishing();
    const restored = cameraStream('user');
    cameras.push(fails('NotReadableError'), gives(restored));
    await studio.switchCamera();
    expect(studio.getState().cameraFailure).toBe('switch-failed');
    video(restored).endByUser();
    expect(studio.getState()).toMatchObject({ camera: { status: 'ended' }, cameraFailure: null });
  });

  it('끝난 카메라를 다시 켜면 쓰던 방향으로 열어 같은 연결에 붙인다', async () => {
    const { studio } = await publishing();
    const rear = cameraStream('environment');
    cameras.push(gives(rear));
    await studio.switchCamera();
    video(rear).endByUser();
    await studio.openCamera();
    expect(cameraRequests.at(-1)?.facingMode).toEqual({ ideal: 'environment' });
    expect(replaceVideoTrack).toHaveBeenCalledTimes(2);
    expect(studio.getState().camera).toMatchObject({ facing: 'environment', status: 'live' });
  });

  it('끝난 카메라를 다시 켜지 못하면 끝난 상태로 남는다', async () => {
    const { studio, stream } = await publishing();
    video(stream).endByUser();
    cameras.push(fails('NotAllowedError'));
    await studio.openCamera();
    expect(studio.getState()).toMatchObject({ camera: { status: 'ended' }, cameraFailure: 'denied', publish: { kind: 'connected' } });
  });

  it('전환하려고 끈 카메라의 이벤트는 중단으로 보지 않는다', async () => {
    const { studio, stream } = await publishing();
    const rear = deferred<FakeMediaStream>();
    cameras.push(() => rear.promise);
    const switching = studio.switchCamera();
    video(stream).setMuted(true);
    video(stream).endByUser();
    expect(studio.getState().camera?.status).toBe('live');
    rear.resolve(cameraStream('environment'));
    await switching;
    video(stream).endByUser();
    expect(studio.getState().camera?.status).toBe('live');
  });

  it('교체를 기다리는 동안 새 카메라가 끝났으면 끝난 것으로 알린다', async () => {
    const { studio } = await publishing();
    const rear = cameraStream('environment');
    cameras.push(gives(rear));
    replaceVideoTrack.mockImplementationOnce(() => {
      video(rear).endByUser();
      return Promise.resolve();
    });
    await studio.switchCamera();
    expect(studio.getState().camera?.status).toBe('ended');
  });
});

describe('화면 꺼짐 방지(FE-D123)', () => {
  const held = async (end: (studio: ReturnType<typeof create>) => void) => {
    const lock = new FakeWakeLock();
    wake.request.mockResolvedValueOnce(lock);
    const { studio } = await opened();
    expect(wake.request).not.toHaveBeenCalled();
    studio.start();
    await flush();
    emit({ kind: 'connected' });
    expect(wake.request).toHaveBeenCalledTimes(1);
    expect(lock.release).not.toHaveBeenCalled();
    end(studio);
    expect(lock.release).toHaveBeenCalledTimes(1);
  };

  it('송출하는 동안에만 쓰고 중단하면 푼다', () => held((studio) => studio.release()));
  it('연결이 실패하면 푼다', () => held(() => emit({ kind: 'failed', failure: { kind: 'connection-failed' } })));

  it('얻지 못해도 송출을 유지하고 알린다', async () => {
    wake.request.mockRejectedValueOnce(new Error('거부'));
    const { studio } = await publishing();
    await flush();
    expect(studio.getState()).toMatchObject({ wakeLockUnavailable: true, publish: { kind: 'connected' } });
    studio.release();
    expect(studio.getState().wakeLockUnavailable).toBe(false);
  });
});

// FE-T100 (2): 카메라 방송의 재연결(FE-D130)과 종료 중 재연결 취소(FE-D132 (5)).
describe('재연결', () => {
  const paths = () => request.mock.calls.map((call) => ((call as unknown[])[0] as { path: string }).path);

  it('연결이 실패한 뒤 쓰던 카메라와 같은 믹서 출력 트랙으로 재연결한다', async () => {
    const { studio, stream } = await publishing();
    const firstSent = sent();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    studio.reconnect();
    await flush();
    expect(paths()).toEqual(['/v1/broadcasts/5/start', '/v1/broadcasts/5/reconnect']);
    expect(sent().getVideoTracks()[0]).toBe(video(stream));
    expect(sent().getAudioTracks()[0]).toBe(firstSent.getAudioTracks()[0]);
    expect(ended(stream)).toBe(false);
  });

  it('끊긴 채 남은 연결을 재연결로 바꾸는 동안 화면 꺼짐 방지를 풀지 않는다', async () => {
    const lock = new FakeWakeLock();
    wake.request.mockResolvedValueOnce(lock);
    const { studio, stream } = await publishing();
    emit({ kind: 'disconnected' });
    studio.reconnect();
    await flush();
    expect(close).toHaveBeenCalledTimes(1);
    expect(paths()).toEqual(['/v1/broadcasts/5/start', '/v1/broadcasts/5/reconnect']);
    emit({ kind: 'connected' });
    expect(lock.release).not.toHaveBeenCalled();
    expect(sent().getVideoTracks()[0]).toBe(video(stream));
    expect(ended(stream)).toBe(false);
  });

  it('카메라가 없으면 재연결하지 않는다', async () => {
    create().reconnect();
    await flush();
    expect(request).not.toHaveBeenCalled();
  });

  it('재연결 중에 취소하면 그 시도만 멈추고 카메라는 유지한다', async () => {
    const { studio, stream } = await opened();
    studio.reconnect();
    await flush();
    studio.cancelReconnect();
    expect(close).toHaveBeenCalledTimes(1);
    expect(studio.getState().publish).toEqual({ kind: 'idle' });
    expect(ended(stream)).toBe(false);
  });
});

// RF-F46·RF-F47(RF-D026 (3)): 리스너 해제와 정리 뒤 재사용 계약. 리스너 제거(listenerCount)와 실제 자원 해제(readyState·release)를 따로 본다.
describe('리스너 해제와 재사용', () => {
  async function withMicrophone() {
    const app = await publishing();
    const mic = micStream('mic-1');
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(mic);
    await app.studio.openMicrophone();
    await flush();
    return { ...app, mic };
  }
  const micTrack = (stream: FakeMediaStream) => stream.getAudioTracks()[0] as FakeTrack;

  it('정리하면 카메라·마이크 트랙과 Wake Lock의 리스너를 떼고 자원도 푼다', async () => {
    const lock = new FakeWakeLock();
    wake.request.mockResolvedValueOnce(lock);
    const { studio, stream, mic } = await withMicrophone();
    expect(video(stream).listenerCount()).toBe(3);
    expect(micTrack(mic).listenerCount('ended')).toBe(1);
    expect(lock.listenerCount('release')).toBe(1);
    studio.release();
    expect(video(stream).listenerCount()).toBe(0);
    expect(micTrack(mic).listenerCount()).toBe(0);
    expect(lock.listenerCount()).toBe(0);
    expect(ended(stream) && ended(mic)).toBe(true);
    expect(lock.release).toHaveBeenCalledTimes(1);
  });

  it('카메라를 바꾸면 옛 카메라 리스너만 떼고 새 카메라와 마이크의 리스너는 남긴다', async () => {
    const { studio, stream: old, mic } = await withMicrophone();
    const rear = cameraStream('environment');
    cameras.push(gives(rear));
    await studio.switchCamera();
    expect(video(old).listenerCount()).toBe(0);
    expect(ended(old)).toBe(true);
    expect(video(rear).listenerCount()).toBe(3);
    expect(micTrack(mic).listenerCount('ended')).toBe(1);
    video(rear).setMuted(true);
    expect(studio.getState().camera).toMatchObject({ stream: rear, status: 'muted' });
  });

  it('끝난 카메라를 다시 켜면 끝난 카메라의 리스너를 뗀다', async () => {
    const { studio, stream: old } = await publishing();
    video(old).endByUser();
    const again = cameraStream();
    cameras.push(gives(again));
    await studio.openCamera();
    expect(video(old).listenerCount()).toBe(0);
    expect(video(again).listenerCount()).toBe(3);
  });

  it('만들기만 한 세션은 카메라·마이크·AudioContext·Wake Lock·송출 요청을 얻지 않는다(StrictMode에서 버려지는 객체)', () => {
    const studio = create();
    expect(media.mediaDevices.getUserMedia).not.toHaveBeenCalled();
    expect(FakeAudioContext.all).toHaveLength(0);
    expect(wake.request).not.toHaveBeenCalled();
    expect(request).not.toHaveBeenCalled();
    expect(start).not.toHaveBeenCalled();
    studio.release();
    expect(FakeAudioContext.all).toHaveLength(0);
    expect(wake.request).not.toHaveBeenCalled();
  });

  it('정리를 여러 번 불러도 자원을 한 번만 풀고 상태가 같다', async () => {
    const lock = new FakeWakeLock();
    wake.request.mockResolvedValueOnce(lock);
    const { studio } = await withMicrophone();
    const used = context();
    studio.release();
    const after = studio.getState();
    studio.release();
    expect(used.close).toHaveBeenCalledTimes(1);
    expect(close).toHaveBeenCalledTimes(1);
    expect(lock.release).toHaveBeenCalledTimes(1);
    expect(studio.getState()).toEqual(after);
  });

  it('정리 뒤 늦게 얻은 Wake Lock은 리스너 없이 바로 푼다', async () => {
    const late = deferred<FakeWakeLock>();
    wake.request.mockReturnValueOnce(late.promise);
    const { studio } = await publishing();
    studio.release();
    const lock = new FakeWakeLock();
    late.resolve(lock);
    await flush();
    expect(lock.listenerCount()).toBe(0);
    expect(lock.release).toHaveBeenCalledTimes(1);
    expect(studio.getState().wakeLockUnavailable).toBe(false);
  });

  it('정리 뒤 다시 쓴 세션에 옛 카메라·마이크·Wake Lock 이벤트가 영향을 주지 않는다', async () => {
    const oldLock = new FakeWakeLock();
    wake.request.mockResolvedValueOnce(oldLock);
    const { studio, stream: oldCamera, mic: oldMic } = await withMicrophone();
    studio.release();

    const newCamera = cameraStream();
    cameras.push(gives(newCamera));
    await studio.openCamera();
    const newMic = micStream('mic-2');
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(newMic);
    await studio.openMicrophone('mic-2');
    studio.start();
    await flush();
    emit({ kind: 'connected' });
    await flush();

    video(oldCamera).setMuted(true);
    video(oldCamera).endByUser();
    micTrack(oldMic).endByUser();
    oldLock.releaseByBrowser();

    expect(studio.getState()).toMatchObject({
      camera: { stream: newCamera, status: 'live' },
      microphone: { deviceId: 'mic-2' },
      microphoneFailure: null,
      wakeLockUnavailable: false,
      publish: { kind: 'connected' },
    });
  });
});

