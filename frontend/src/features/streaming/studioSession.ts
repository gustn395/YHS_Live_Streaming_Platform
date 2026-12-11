import type { ApiClient } from '../../shared/api/apiClient';
import { createAudioMixer, type AudioMixer } from './audioMixer';
import { captureFailureOf, stopStream, type CaptureFailure } from './capture';
import { createMicrophone, NO_MICROPHONE, type MicrophoneState } from './microphone';
import { createPublisher, isPublishing, type PublishState } from './publisher';
import { captureScreen } from './screenCapture';

export type ScreenFailure = CaptureFailure | 'replace-failed';

export interface StudioSessionState extends MicrophoneState {
  /** ended: 공유가 끝났다(송출 중이면 연결은 유지). hasAudio: 화면 소리가 지금 들어온다. */
  screen: { stream: MediaStream; ended: boolean; hasAudio: boolean } | null;
  /** 화면 선택 창이 열려 있거나 교체 중이다. */
  selecting: boolean;
  screenFailure: ScreenFailure | null;
  microphoneMuted: boolean;
  publish: PublishState;
}

export interface StudioSession {
  getState(): StudioSessionState;
  subscribe(listener: () => void): () => void;
  /** 화면을 고른다. 송출 중이면 같은 연결의 영상과 화면 소리를 바꾼다(FE-D115). */
  selectScreen(): Promise<void>;
  openMicrophone(deviceId?: string): Promise<void>;
  setMicrophoneMuted(muted: boolean): void;
  /** 고른 화면으로 송출을 시작한다(FE-D114). */
  start(): void;
  /** 송출을 중단하고 캡처·믹서를 모두 정리한다(FE-D117). 다시 화면을 고를 수 있다. */
  release(): void;
}

const NOTHING = { screen: null, selecting: false, screenFailure: null, microphoneMuted: false, ...NO_MICROPHONE };
const isLive = (track: MediaStreamTrack | undefined) => track?.readyState === 'live';

/** PC 스튜디오: 화면 캡처·마이크·믹서·송출을 묶는다. 방송 상태는 다루지 않는다(FE-D117 (2)). */
export function createStudioSession({ client, broadcastId }: { client: ApiClient; broadcastId: number }): StudioSession {
  let state: StudioSessionState = { ...NOTHING, publish: { kind: 'idle' } };
  const listeners = new Set<() => void>();
  let mixer: AudioMixer | null = null;
  /** 송출 교체를 기다리는 새 화면. 교체가 끝나지 않아도 정리할 수 있게 둔다. */
  let replacing: MediaStream | null = null;
  /** 정리할 때마다 올린다. 정리 전에 시작한 화면 선택의 늦은 결과를 버린다. */
  let generation = 0;

  const update = (change: Partial<StudioSessionState>) => {
    state = { ...state, ...change };
    listeners.forEach((listener) => listener());
  };
  const ensureMixer = () => {
    if (mixer === null) {
      mixer = createAudioMixer();
      mixer.setMicrophoneMuted(state.microphoneMuted);
    }
    return mixer;
  };

  const publisher = createPublisher({ client, broadcastId, onChange: (publish) => update({ publish }) });
  const microphone = createMicrophone((track) => ensureMixer().setMicrophone(track), update);

  /** 공유가 끝난 트랙만 반영하고 연결과 다른 소리는 그대로 둔다. 이미 바꾼 화면이면 무시한다. */
  const syncEnded = (stream: MediaStream) => {
    const { screen } = state;
    if (screen?.stream !== stream) return;
    const ended = !isLive(stream.getVideoTracks()[0]);
    const hasAudio = isLive(stream.getAudioTracks()[0]);
    if (screen.hasAudio && !hasAudio) mixer?.setScreenAudio(null);
    update({ screen: { stream, ended, hasAudio } });
  };

  const applyScreen = (stream: MediaStream) => {
    const audio = stream.getAudioTracks()[0] ?? null;
    ensureMixer().setScreenAudio(audio);
    stopStream(state.screen?.stream ?? null);
    update({ screen: { stream, ended: false, hasAudio: audio !== null }, selecting: false });
    stream.getTracks().forEach((track) => track.addEventListener('ended', () => syncEnded(stream)));
    // 교체를 기다리는 동안 이미 끝났을 수 있다.
    syncEnded(stream);
  };

  return {
    getState: () => state,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    async selectScreen() {
      if (state.selecting || state.publish.kind === 'preparing') return;
      const mine = generation;
      update({ selecting: true, screenFailure: null });
      let stream: MediaStream | null = null;
      let failure: ScreenFailure | null = null;
      try {
        stream = await captureScreen();
        const [video] = stream.getVideoTracks();
        if (video === undefined) throw new Error('화면 트랙 없음');
        if (mine === generation && isPublishing(state.publish)) {
          replacing = stream;
          await publisher.replaceVideoTrack(video).catch(() => {
            // 그사이 연결이 끊겼으면 바꿀 송출이 없다. 새 화면은 미리보기로 쓴다.
            if (isPublishing(state.publish)) failure = 'replace-failed';
          });
          if (replacing === stream) replacing = null;
        }
        if (mine === generation && failure === null) {
          applyScreen(stream);
          return;
        }
      } catch (error) {
        failure = captureFailureOf(error);
      }
      stopStream(stream);
      if (mine === generation) update({ selecting: false, screenFailure: failure });
    },
    openMicrophone: (deviceId) => microphone.open(deviceId),
    setMicrophoneMuted(muted) {
      mixer?.setMicrophoneMuted(muted);
      update({ microphoneMuted: muted });
    },
    start() {
      const { screen, selecting } = state;
      const video = screen?.stream.getVideoTracks()[0];
      if (video === undefined || screen?.ended !== false || selecting) return;
      const { outputTrack, resume } = ensureMixer();
      resume();
      void publisher.start(new MediaStream([video, outputTrack]));
    },
    release() {
      generation += 1;
      publisher.stop();
      stopStream(replacing);
      replacing = null;
      stopStream(state.screen?.stream ?? null);
      microphone.release();
      mixer?.close();
      mixer = null;
      update(NOTHING);
    },
  };
}
