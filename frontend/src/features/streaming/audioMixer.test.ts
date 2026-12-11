import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { FakeAudioContext, FakeTrack, installFakeMedia } from '../../test/fakeMedia';
import { createAudioMixer } from './audioMixer';

// FE-T095: 화면 오디오와 마이크를 출력 트랙 하나로 합친다(FE-D116).
let media: ReturnType<typeof installFakeMedia>;
const audio = () => new FakeTrack('audio');
const real = (t: FakeTrack) => t as unknown as MediaStreamTrack;
const context = () => {
  const last = FakeAudioContext.all.at(-1);
  if (!last) throw new Error('AudioContext 없음');
  return last;
};

beforeEach(() => {
  media = installFakeMedia();
});
afterEach(() => {
  media.uninstall();
  vi.unstubAllGlobals();
});

describe('audioMixer', () => {
  it('입력이 없어도 출력 트랙이 있고, 화면 소리와 마이크를 함께 내보낸다', () => {
    const mixer = createAudioMixer();
    expect(mixer.outputTrack).toBe(context().output);
    const [screen, mic] = [audio(), audio()];
    mixer.setScreenAudio(real(screen));
    mixer.setMicrophone(real(mic));
    expect(context().audible()).toEqual([screen, mic]);
  });

  it('입력을 바꿔도 출력 트랙은 같고 옛 입력은 빠진다', () => {
    const mixer = createAudioMixer();
    const before = mixer.outputTrack;
    const [oldMic, newMic] = [audio(), audio()];
    mixer.setMicrophone(real(oldMic));
    mixer.setMicrophone(real(newMic));
    expect(context().audible()).toEqual([newMic]);
    expect(mixer.outputTrack).toBe(before);
    expect(FakeAudioContext.all).toHaveLength(1);
  });

  it('화면 소리를 없애도 마이크는 이어진다', () => {
    const mixer = createAudioMixer();
    const mic = audio();
    mixer.setScreenAudio(real(audio()));
    mixer.setMicrophone(real(mic));
    mixer.setScreenAudio(null);
    expect(context().audible()).toEqual([mic]);
  });

  it('음소거는 마이크만 막고, 음소거 중에 마이크를 바꿔도 유지된다', () => {
    const mixer = createAudioMixer();
    const [screen, mic] = [audio(), audio()];
    mixer.setScreenAudio(real(screen));
    mixer.setMicrophoneMuted(true);
    mixer.setMicrophone(real(audio()));
    mixer.setMicrophone(real(mic));
    expect(context().audible()).toEqual([screen]);
    mixer.setMicrophoneMuted(false);
    expect(context().audible()).toEqual([screen, mic]);
  });

  it('닫으면 노드를 끊고 출력 트랙과 AudioContext를 정리한다. 입력 트랙은 멈추지 않는다', () => {
    const mixer = createAudioMixer();
    const [screen, mic] = [audio(), audio()];
    mixer.setScreenAudio(real(screen));
    mixer.setMicrophone(real(mic));
    mixer.close();
    expect(context().audible()).toEqual([]);
    expect(context().output.readyState).toBe('ended');
    expect(context().state).toBe('closed');
    expect([screen.readyState, mic.readyState]).toEqual(['live', 'live']);
  });
});
