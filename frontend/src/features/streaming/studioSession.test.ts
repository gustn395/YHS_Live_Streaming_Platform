import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { deferred, FakeAudioContext, type FakeMediaStream, type FakeTrack, installFakeMedia, micStream, screenStream } from '../../test/fakeMedia';
import { startPublish, type MediaConnectionState, type PublishOptions } from './mediaConnection';
import { createStudioSession } from './studioSession';

// FE-T093~FE-T095: 캡처·믹싱·송출을 묶은 스튜디오(FE-D113~FE-D117). 늦은 응답과 정리를 주로 본다.
vi.mock('./mediaConnection', () => ({ startPublish: vi.fn() }));

const start = vi.mocked(startPublish);
const request = vi.fn<() => Promise<unknown>>();
const close = vi.fn<() => Promise<'deleted'>>();
const replaceVideoTrack = vi.fn<(track: MediaStreamTrack) => Promise<void>>();
let media: ReturnType<typeof installFakeMedia>;

const flush = async () => {
  for (let i = 0; i < 20; i += 1) await Promise.resolve();
};
const emit = (state: MediaConnectionState) => (start.mock.calls.at(-1)?.[0] as PublishOptions).onStateChange(state);
const sent = () => (start.mock.calls.at(-1)?.[0] as PublishOptions).stream as unknown as FakeMediaStream;
const allEnded = (stream: FakeMediaStream) => stream.tracks.every((t) => t.readyState === 'ended');
const video = (stream: FakeMediaStream) => stream.getVideoTracks()[0] as FakeTrack;
const audio = (stream: FakeMediaStream) => stream.getAudioTracks()[0] as FakeTrack;
const context = () => FakeAudioContext.all.at(-1) as FakeAudioContext;
const denied = () => Promise.reject(new DOMException('', 'NotAllowedError'));

const nextScreen = (stream: FakeMediaStream) => media.mediaDevices.getDisplayMedia.mockResolvedValueOnce(stream);
const nextMic = (stream: FakeMediaStream) => media.mediaDevices.getUserMedia.mockResolvedValueOnce(stream);
const create = () => createStudioSession({ client: { request } as unknown as ApiClient, broadcastId: 5 });

async function selected(stream = screenStream(true)) {
  const studio = create();
  nextScreen(stream);
  await studio.selectScreen();
  return { studio, stream };
}
async function publishing(stream = screenStream(true)) {
  const opened = await selected(stream);
  opened.studio.start();
  await flush();
  emit({ kind: 'connected' });
  return opened;
}

beforeEach(() => {
  media = installFakeMedia();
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
  vi.unstubAllGlobals();
});

describe('화면 선택과 시작', () => {
  it('화면을 고르면 미리보기만 준비하고 송출 준비를 요청하지 않는다', async () => {
    const { studio, stream } = await selected();
    expect(studio.getState().screen).toEqual({ stream, ended: false, hasAudio: true });
    expect(request).not.toHaveBeenCalled();
  });

  it('화면 소리에는 음성 통화용 처리를 끈다(음악·게임 소리가 깎인다)', async () => {
    await selected();
    expect(media.mediaDevices.getDisplayMedia).toHaveBeenCalledWith(
      expect.objectContaining({ audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false } }),
    );
  });

  it('고른 영상과 믹서 출력 트랙 하나로 송출한다', async () => {
    const { stream } = await publishing();
    expect(sent().tracks).toEqual([video(stream), context().output]);
    expect(context().audible()).toEqual([audio(stream)]);
  });

  it('소리 입력이 없어도 송출한다', async () => {
    const { stream, studio } = await publishing(screenStream(false));
    expect(studio.getState().screen?.hasAudio).toBe(false);
    expect(sent().tracks).toEqual([video(stream), context().output]);
  });

  it('화면이 없거나 공유가 끝났으면 시작하지 않는다', async () => {
    create().start();
    const { studio, stream } = await selected();
    video(stream).endByUser();
    studio.start();
    await flush();
    expect(request).not.toHaveBeenCalled();
  });

  it('선택을 취소하거나 거부하면 알리고 다시 고를 수 있다', async () => {
    const studio = create();
    media.mediaDevices.getDisplayMedia.mockImplementationOnce(denied);
    await studio.selectScreen();
    expect(studio.getState()).toMatchObject({ screen: null, selecting: false, screenFailure: 'denied' });
    await studio.selectScreen();
    expect(studio.getState()).toMatchObject({ screenFailure: null, screen: { ended: false } });
  });

  it('지원하지 않는 브라우저를 구분한다', async () => {
    media.uninstall();
    const studio = create();
    await studio.selectScreen();
    await studio.openMicrophone();
    expect(studio.getState()).toMatchObject({ screenFailure: 'unsupported', microphoneFailure: 'unsupported' });
  });

  it('고르는 중에는 선택 창을 또 열지 않는다', async () => {
    const studio = create();
    media.mediaDevices.getDisplayMedia.mockReturnValueOnce(deferred<FakeMediaStream>().promise);
    void studio.selectScreen();
    await studio.selectScreen();
    expect(media.mediaDevices.getDisplayMedia).toHaveBeenCalledTimes(1);
  });

  it('고르는 중에 정리되면 늦게 얻은 화면을 멈추고 반영하지 않는다', async () => {
    const studio = create();
    const pending = deferred<FakeMediaStream>();
    media.mediaDevices.getDisplayMedia.mockReturnValueOnce(pending.promise);
    const selecting = studio.selectScreen();
    studio.release();
    const late = screenStream(true);
    pending.resolve(late);
    await selecting;
    expect(allEnded(late)).toBe(true);
    expect(studio.getState()).toMatchObject({ screen: null, selecting: false });
    expect(FakeAudioContext.all.every((c) => c.state === 'closed')).toBe(true);
  });

  it('정리된 옛 선택이 끝나도 새 선택의 진행 표시를 지우지 않는다', async () => {
    const studio = create();
    const old = deferred<FakeMediaStream>();
    media.mediaDevices.getDisplayMedia.mockReturnValueOnce(old.promise).mockReturnValueOnce(deferred<FakeMediaStream>().promise);
    const first = studio.selectScreen();
    studio.release();
    void studio.selectScreen();
    old.reject(new DOMException('', 'NotAllowedError'));
    await first;
    expect(studio.getState()).toMatchObject({ selecting: true, screenFailure: null });
  });
});

describe('송출 중 화면 공유 종료와 재선택', () => {
  it('공유가 끝나도 연결과 마이크를 유지한다', async () => {
    const { studio, stream } = await publishing();
    const mic = micStream();
    nextMic(mic);
    await studio.openMicrophone();
    video(stream).endByUser();
    audio(stream).endByUser();
    expect(studio.getState()).toMatchObject({ screen: { ended: true, hasAudio: false }, publish: { kind: 'connected' } });
    expect(close).not.toHaveBeenCalled();
    expect(context().audible()).toEqual([audio(mic)]);
  });

  it('다시 고르면 같은 연결의 영상과 화면 소리를 바꾸고 옛 트랙을 정리한다', async () => {
    const { studio, stream } = await publishing();
    const output = context().output;
    const next = screenStream(true);
    nextScreen(next);
    await studio.selectScreen();
    expect(replaceVideoTrack).toHaveBeenCalledWith(video(next));
    expect(start).toHaveBeenCalledTimes(1);
    expect(context().audible()).toEqual([audio(next)]);
    expect(output.readyState).toBe('live');
    expect(allEnded(stream)).toBe(true);
    expect(studio.getState().screen).toEqual({ stream: next, ended: false, hasAudio: true });
    studio.release();
    expect(allEnded(next)).toBe(true);
  });

  it('새 화면에 소리가 없으면 옛 화면 소리를 뺀다', async () => {
    const { studio } = await publishing();
    nextScreen(screenStream(false));
    await studio.selectScreen();
    expect(context().audible()).toEqual([]);
    expect(studio.getState().screen?.hasAudio).toBe(false);
  });

  it('옛 화면의 늦은 종료 이벤트는 새 화면에 영향을 주지 않는다', async () => {
    const { studio, stream } = await publishing();
    const next = screenStream(true);
    nextScreen(next);
    await studio.selectScreen();
    video(stream).endByUser();
    audio(stream).endByUser();
    expect(studio.getState().screen).toMatchObject({ ended: false, hasAudio: true });
    expect(context().audible()).toEqual([audio(next)]);
  });

  it('선택을 취소하면 지금 화면과 연결을 그대로 둔다', async () => {
    const { studio, stream } = await publishing();
    media.mediaDevices.getDisplayMedia.mockImplementationOnce(denied);
    await studio.selectScreen();
    expect(studio.getState()).toMatchObject({ screen: { stream, ended: false }, screenFailure: 'denied', publish: { kind: 'connected' } });
    expect(allEnded(stream)).toBe(false);
    expect(close).not.toHaveBeenCalled();
  });

  it('교체가 실패하면 새 트랙만 정리하고 옛 화면·소리·연결을 유지한다', async () => {
    const { studio, stream } = await publishing();
    const next = screenStream(true);
    nextScreen(next);
    replaceVideoTrack.mockRejectedValueOnce(new Error('교체 실패'));
    await studio.selectScreen();
    expect(studio.getState()).toMatchObject({ screen: { stream }, screenFailure: 'replace-failed', publish: { kind: 'connected' } });
    expect(allEnded(next)).toBe(true);
    expect(context().audible()).toEqual([audio(stream)]);
    expect(close).not.toHaveBeenCalled();
  });

  it('교체하는 동안 연결이 끊기면 송출이 유지된다고 하지 않고 새 화면을 미리보기로 쓴다', async () => {
    const { studio, stream } = await publishing();
    const replacing = deferred<void>();
    replaceVideoTrack.mockReturnValueOnce(replacing.promise);
    const next = screenStream(true);
    nextScreen(next);
    const selecting = studio.selectScreen();
    await flush();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    replacing.reject(new Error('연결 닫힘'));
    await selecting;
    expect(studio.getState()).toMatchObject({ screen: { stream: next }, screenFailure: null, selecting: false, publish: { kind: 'failed' } });
    expect(allEnded(stream)).toBe(true);
    expect(allEnded(next)).toBe(false);
  });

  it('재선택 도중 중단하면 늦게 얻은 트랙을 붙이지 않고 정리한다', async () => {
    const { studio } = await publishing();
    const pending = deferred<FakeMediaStream>();
    media.mediaDevices.getDisplayMedia.mockReturnValueOnce(pending.promise);
    const selecting = studio.selectScreen();
    studio.release();
    const late = screenStream(true);
    pending.resolve(late);
    await selecting;
    expect(replaceVideoTrack).not.toHaveBeenCalled();
    expect(allEnded(late)).toBe(true);
  });

  it('교체를 기다리는 동안 중단해도 새 트랙을 정리한다', async () => {
    const { studio } = await publishing();
    const replacing = deferred<void>();
    replaceVideoTrack.mockReturnValueOnce(replacing.promise);
    const late = screenStream(true);
    nextScreen(late);
    const selecting = studio.selectScreen();
    await flush();
    studio.release();
    // 닫힌 연결의 교체는 끝나지 않을 수 있으므로 기다리지 않고 멈춘다.
    expect(allEnded(late)).toBe(true);
    expect(studio.getState()).toMatchObject({ screen: null, selecting: false });
    const next = screenStream(true);
    nextScreen(next);
    await studio.selectScreen();
    replacing.resolve();
    await selecting;
    expect(studio.getState()).toMatchObject({ screen: { stream: next }, selecting: false });
    expect(allEnded(next)).toBe(false);
  });

  it('정리된 옛 교체가 늦게 끝나도 새 송출의 교체 대기 화면을 정리한다', async () => {
    const { studio } = await publishing();
    const old = deferred<void>();
    replaceVideoTrack.mockReturnValueOnce(old.promise).mockReturnValueOnce(deferred<void>().promise);
    const first = studio.selectScreen();
    await flush();
    studio.release();
    await studio.selectScreen();
    studio.start();
    await flush();
    emit({ kind: 'connected' });
    const waiting = screenStream(true);
    nextScreen(waiting);
    void studio.selectScreen();
    await flush();
    old.resolve();
    await first;
    expect(allEnded(waiting)).toBe(false);
    studio.release();
    expect(allEnded(waiting)).toBe(true);
  });

  it('선택 창이 열린 동안 연결이 끊기면 고른 화면을 송출에 붙이지 않고 미리보기로 쓴다', async () => {
    const { studio, stream } = await publishing();
    const pending = deferred<FakeMediaStream>();
    media.mediaDevices.getDisplayMedia.mockReturnValueOnce(pending.promise);
    const selecting = studio.selectScreen();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    const next = screenStream(true);
    pending.resolve(next);
    await selecting;
    expect(replaceVideoTrack).not.toHaveBeenCalled();
    expect(studio.getState()).toMatchObject({ screen: { stream: next, ended: false }, publish: { kind: 'failed' } });
    expect(allEnded(stream)).toBe(true);
    studio.release();
    expect(allEnded(next)).toBe(true);
  });

  it('교체하는 동안 새 화면의 공유가 끝나면 끝난 것으로 표시한다', async () => {
    const { studio } = await publishing();
    const replacing = deferred<void>();
    replaceVideoTrack.mockReturnValueOnce(replacing.promise);
    const next = screenStream(true);
    nextScreen(next);
    const selecting = studio.selectScreen();
    await flush();
    next.tracks.forEach((t) => t.endByUser());
    replacing.resolve();
    await selecting;
    expect(studio.getState().screen).toEqual({ stream: next, ended: true, hasAudio: false });
  });

  it('송출 준비 중에는 화면을 바꾸지 않는다', async () => {
    const { studio } = await selected();
    request.mockReturnValueOnce(new Promise<never>(() => undefined));
    studio.start();
    await studio.selectScreen();
    expect(media.mediaDevices.getDisplayMedia).toHaveBeenCalledTimes(1);
  });
});

describe('마이크', () => {
  it('켜면 믹서에 붙이고 장치 목록을 보인다', async () => {
    const { studio } = await selected(screenStream(false));
    const mic = micStream('mic-1');
    nextMic(mic);
    await studio.openMicrophone();
    await flush();
    expect(context().audible()).toEqual([audio(mic)]);
    expect(studio.getState()).toMatchObject({
      microphone: { deviceId: 'mic-1' },
      microphones: [
        { deviceId: 'mic-1', label: '마이크 1' },
        { deviceId: 'mic-2', label: '마이크 2' },
      ],
    });
  });

  it('송출 중에 장치를 바꿔도 출력 트랙과 연결이 같고 옛 마이크를 정리한다', async () => {
    const { studio } = await publishing(screenStream(false));
    const [first, second] = [micStream('mic-1'), micStream('mic-2')];
    nextMic(first);
    await studio.openMicrophone();
    nextMic(second);
    await studio.openMicrophone('mic-2');
    expect(media.mediaDevices.getUserMedia).toHaveBeenLastCalledWith({ audio: { deviceId: { exact: 'mic-2' } } });
    expect(context().audible()).toEqual([audio(second)]);
    expect(sent().tracks[1]).toBe(context().output);
    expect(FakeAudioContext.all).toHaveLength(1);
    expect(allEnded(first)).toBe(true);
    expect(start).toHaveBeenCalledTimes(1);
  });

  it('연속으로 바꾸면 마지막 선택만 남기고 늦게 온 옛 응답은 정리한다', async () => {
    const { studio } = await selected(screenStream(false));
    const old = deferred<FakeMediaStream>();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(old.promise);
    const first = studio.openMicrophone('mic-1');
    const latest = micStream('mic-2');
    nextMic(latest);
    await studio.openMicrophone('mic-2');
    const late = micStream('mic-1');
    old.resolve(late);
    await first;
    expect(allEnded(late)).toBe(true);
    expect(allEnded(latest)).toBe(false);
    expect(context().audible()).toEqual([audio(latest)]);
    expect(studio.getState()).toMatchObject({ microphone: { deviceId: 'mic-2' }, microphonePending: false });
  });

  it('늦게 온 옛 실패는 새 선택의 결과를 덮어쓰지 않는다', async () => {
    const { studio } = await selected(screenStream(false));
    const old = deferred<FakeMediaStream>();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(old.promise);
    const first = studio.openMicrophone('mic-1');
    nextMic(micStream('mic-2'));
    await studio.openMicrophone('mic-2');
    old.reject(new DOMException('', 'NotFoundError'));
    await first;
    expect(studio.getState().microphoneFailure).toBeNull();
  });

  it('거부되거나 변경이 실패하면 알리고 쓰던 마이크를 유지한다', async () => {
    const { studio } = await selected(screenStream(false));
    const mic = micStream('mic-1');
    nextMic(mic);
    await studio.openMicrophone();
    media.mediaDevices.getUserMedia.mockImplementationOnce(denied);
    await studio.openMicrophone('mic-2');
    expect(studio.getState()).toMatchObject({ microphone: { deviceId: 'mic-1' }, microphoneFailure: 'denied' });
    expect(context().audible()).toEqual([audio(mic)]);
  });

  it('요청 중에 정리되면 늦게 얻은 마이크를 멈추고 AudioContext를 만들지 않는다', async () => {
    const studio = create();
    const pending = deferred<FakeMediaStream>();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(pending.promise);
    const opening = studio.openMicrophone();
    studio.release();
    const late = micStream();
    pending.resolve(late);
    await opening;
    expect(allEnded(late)).toBe(true);
    expect(studio.getState()).toMatchObject({ microphone: null, microphonePending: false });
    expect(FakeAudioContext.all).toHaveLength(0);
  });

  it('장치가 빠지면 알리고 믹서에서 뺀다', async () => {
    const { studio } = await selected(screenStream(false));
    const mic = micStream();
    nextMic(mic);
    await studio.openMicrophone();
    audio(mic).endByUser();
    expect(studio.getState()).toMatchObject({ microphone: null, microphoneFailure: 'lost' });
    expect(context().audible()).toEqual([]);
  });

  it('바꾸는 동안 쓰던 장치가 빠져도 새 마이크를 얻으면 오류를 지운다', async () => {
    const { studio } = await selected(screenStream(false));
    const old = micStream('mic-1');
    nextMic(old);
    await studio.openMicrophone();
    const pending = deferred<FakeMediaStream>();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(pending.promise);
    const changing = studio.openMicrophone('mic-2');
    audio(old).endByUser();
    expect(studio.getState()).toMatchObject({ microphone: null, microphoneFailure: 'lost' });
    const next = micStream('mic-2');
    pending.resolve(next);
    await changing;
    expect(studio.getState()).toMatchObject({ microphone: { deviceId: 'mic-2' }, microphoneFailure: null, microphonePending: false });
    expect(context().audible()).toEqual([audio(next)]);
  });

  it('바꾼 뒤에 온 옛 마이크의 종료 이벤트는 새 마이크에 영향을 주지 않는다', async () => {
    const { studio } = await selected(screenStream(false));
    const [old, next] = [micStream('mic-1'), micStream('mic-2')];
    nextMic(old);
    await studio.openMicrophone();
    nextMic(next);
    await studio.openMicrophone('mic-2');
    audio(old).endByUser();
    expect(studio.getState()).toMatchObject({ microphone: { deviceId: 'mic-2' }, microphoneFailure: null });
    expect(context().audible()).toEqual([audio(next)]);
  });

  it('음소거는 마이크 송출만 막는다', async () => {
    const { studio, stream } = await selected();
    const mic = micStream();
    nextMic(mic);
    await studio.openMicrophone();
    studio.setMicrophoneMuted(true);
    expect(context().audible()).toEqual([audio(stream)]);
    expect(studio.getState().microphoneMuted).toBe(true);
    expect(audio(mic).readyState).toBe('live');
  });

  it('마이크를 켜기 전에 음소거해도 지켜진다', async () => {
    const studio = create();
    studio.setMicrophoneMuted(true);
    nextMic(micStream());
    await studio.openMicrophone();
    expect(context().audible()).toEqual([]);
  });
});

describe('정리', () => {
  it('연결·캡처·AudioContext를 모두 정리하고 다시 고를 수 있다', async () => {
    const { studio, stream } = await publishing();
    const mic = micStream();
    nextMic(mic);
    await studio.openMicrophone();
    const used = context();
    studio.release();
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream) && allEnded(mic)).toBe(true);
    expect(used.state).toBe('closed');
    expect(studio.getState()).toMatchObject({ screen: null, microphone: null, microphoneMuted: false, publish: { kind: 'stopped' } });
    await studio.selectScreen();
    expect(studio.getState().screen).not.toBeNull();
    expect(FakeAudioContext.all).toHaveLength(2);
  });

  it('연결이 실패해도 캡처는 유지한다', async () => {
    const { studio, stream } = await publishing();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    expect(allEnded(stream)).toBe(false);
    expect(studio.getState()).toMatchObject({ screen: { stream }, publish: { kind: 'failed' } });
  });

  it('상태가 바뀌면 구독자에게 알리고, 구독을 끊으면 알리지 않는다', async () => {
    const studio = create();
    const listener = vi.fn();
    const unsubscribe = studio.subscribe(listener);
    await studio.selectScreen();
    expect(listener).toHaveBeenCalled();
    listener.mockClear();
    unsubscribe();
    studio.release();
    expect(listener).not.toHaveBeenCalled();
  });
});

// FE-T100 (2): 재연결(FE-D130)과 종료 중 재연결 취소(FE-D132 (5)).
describe('재연결', () => {
  const paths = () => request.mock.calls.map((call) => (call as unknown[])[0] as { path: string }).map((o) => o.path);

  it('연결이 실패한 뒤 쓰던 화면과 같은 믹서 출력 트랙으로 재연결 API와 새 연결을 맺는다', async () => {
    const { studio, stream } = await publishing();
    const firstSent = sent();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    studio.reconnect();
    await flush();
    expect(paths()).toEqual(['/v1/broadcasts/5/start', '/v1/broadcasts/5/reconnect']);
    expect(start).toHaveBeenCalledTimes(2);
    expect(sent().getVideoTracks()[0]).toBe(video(stream));
    expect(sent().getAudioTracks()[0]).toBe(firstSent.getAudioTracks()[0]);
    expect(allEnded(stream)).toBe(false);
  });

  it('화면이 없거나 공유가 끝났으면 재연결하지 않는다', async () => {
    const studio = create();
    studio.reconnect();
    const { studio: ended, stream } = await selected();
    video(stream).endByUser();
    ended.reconnect();
    await flush();
    expect(request).not.toHaveBeenCalled();
  });

  it('재연결 중에 취소하면 그 시도만 멈추고 캡처는 유지한다', async () => {
    const { studio, stream } = await selected();
    studio.reconnect();
    await flush();
    studio.cancelReconnect();
    expect(close).toHaveBeenCalledTimes(1);
    expect(studio.getState().publish).toEqual({ kind: 'idle' });
    expect(allEnded(stream)).toBe(false);
  });
});

// RF-F46·RF-F47(RF-D026 (3)): 리스너 해제와 정리 뒤 재사용 계약. 리스너 제거(listenerCount)와 실제 자원 해제(readyState·close)를 따로 본다.
describe('리스너 해제와 재사용', () => {
  const listening = (stream: FakeMediaStream) => stream.tracks.map((t) => t.listenerCount());

  async function withMicrophone(screen = screenStream(true)) {
    const opened = await publishing(screen);
    const mic = micStream('mic-1');
    nextMic(mic);
    await opened.studio.openMicrophone();
    await flush();
    return { ...opened, mic };
  }

  it('정리하면 화면·마이크 트랙의 리스너를 떼고 트랙도 멈춘다', async () => {
    const { studio, stream, mic } = await withMicrophone();
    expect(listening(stream).every((n) => n > 0)).toBe(true);
    expect(audio(mic).listenerCount('ended')).toBe(1);
    studio.release();
    expect(listening(stream)).toEqual([0, 0]);
    expect(audio(mic).listenerCount()).toBe(0);
    expect(allEnded(stream) && allEnded(mic)).toBe(true);
  });

  it('화면을 바꾸면 옛 화면 리스너만 떼고 새 화면과 마이크의 리스너는 남긴다', async () => {
    const { studio, stream: old, mic } = await withMicrophone();
    const next = screenStream(true);
    nextScreen(next);
    await studio.selectScreen();
    expect(listening(old)).toEqual([0, 0]);
    expect(allEnded(old)).toBe(true);
    expect(listening(next).every((n) => n > 0)).toBe(true);
    expect(audio(mic).listenerCount('ended')).toBe(1);
    // 남은 리스너는 여전히 동작한다
    video(next).endByUser();
    expect(studio.getState().screen).toMatchObject({ stream: next, ended: true });
  });

  it('마이크를 바꾸면 옛 마이크 리스너만 떼고 화면 리스너는 남긴다', async () => {
    const { studio, stream, mic: old } = await withMicrophone();
    const next = micStream('mic-2');
    nextMic(next);
    await studio.openMicrophone('mic-2');
    await flush();
    expect(audio(old).listenerCount()).toBe(0);
    expect(allEnded(old)).toBe(true);
    expect(audio(next).listenerCount('ended')).toBe(1);
    expect(listening(stream).every((n) => n > 0)).toBe(true);
    audio(next).endByUser();
    expect(studio.getState()).toMatchObject({ microphone: null, microphoneFailure: 'lost' });
  });

  it('만들기만 한 세션은 캡처·AudioContext·송출 요청을 얻지 않는다(StrictMode에서 버려지는 객체)', () => {
    const studio = create();
    expect(media.mediaDevices.getDisplayMedia).not.toHaveBeenCalled();
    expect(media.mediaDevices.getUserMedia).not.toHaveBeenCalled();
    expect(FakeAudioContext.all).toHaveLength(0);
    expect(request).not.toHaveBeenCalled();
    expect(start).not.toHaveBeenCalled();
    studio.release();
    expect(FakeAudioContext.all).toHaveLength(0);
  });

  it('정리를 여러 번 불러도 자원을 한 번만 닫고 상태가 같다', async () => {
    const { studio } = await withMicrophone();
    const used = context();
    studio.release();
    const after = studio.getState();
    studio.release();
    expect(used.close).toHaveBeenCalledTimes(1);
    expect(close).toHaveBeenCalledTimes(1);
    expect(studio.getState()).toEqual(after);
  });

  it('정리 뒤 다시 쓴 세션에 옛 트랙 이벤트와 늦은 응답이 영향을 주지 않는다', async () => {
    const { studio, stream: oldScreen, mic: oldMic } = await withMicrophone();
    const lateMic = deferred<FakeMediaStream>();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(lateMic.promise);
    void studio.openMicrophone('mic-2');
    studio.release();

    const newScreen = screenStream(true);
    nextScreen(newScreen);
    await studio.selectScreen();
    const newMic = micStream('mic-3');
    nextMic(newMic);
    await studio.openMicrophone('mic-3');
    await flush();

    video(oldScreen).endByUser();
    audio(oldMic).endByUser();
    const late = micStream('mic-2');
    lateMic.resolve(late);
    await flush();

    expect(allEnded(late)).toBe(true);
    expect(audio(late).listenerCount()).toBe(0);
    expect(studio.getState()).toMatchObject({
      screen: { stream: newScreen, ended: false },
      microphone: { deviceId: 'mic-3' },
      microphoneFailure: null,
    });
    expect(context().audible()).toEqual([audio(newScreen), audio(newMic)]);
  });
});
