import type { ApiClient } from '../../shared/api/apiClient';
import { createAudioMixer, type AudioMixer } from './audioMixer';
import { captureCamera, facingOf, type CameraFacing } from './camera';
import { captureFailureOf, listenTracks, stopStream, type CaptureFailure } from './capture';
import { createMicrophone, NO_MICROPHONE, type MicrophoneState } from './microphone';
import { createPublisher, isPublishing, type PublishState } from './publisher';
import { createScreenWakeLock } from './wakeLock';

/** switch-failed: 전환하지 못해 이전 카메라로 되돌렸다. switch-lost: 되돌리지도 못했다. */
export type CameraFailure = CaptureFailure | 'switch-failed' | 'switch-lost';

/** muted: OS가 잠시 멈췄고 저절로 풀릴 수 있다. ended: 끝나서 다시 켜야 한다(송출 중이면 연결은 유지). */
export type CameraStatus = 'live' | 'muted' | 'ended';

export interface CameraStudioState extends MicrophoneState {
  camera: { stream: MediaStream; facing: CameraFacing; status: CameraStatus } | null;
  /** 카메라를 열거나 바꾸는 중이다. */
  cameraPending: boolean;
  cameraFailure: CameraFailure | null;
  microphoneMuted: boolean;
  /** 송출 중인데 화면 꺼짐을 막지 못한다. */
  wakeLockUnavailable: boolean;
  publish: PublishState;
  /** 지금 연결이 실제로 보내는 영상 코덱(FE-D244). 연결이 없거나 아직 모르면 null이다. */
  videoCodec: string | null;
}

export interface CameraStudioSession {
  getState(): CameraStudioState;
  subscribe(listener: () => void): () => void;
  /** 카메라를 켠다. 끝난 카메라면 쓰던 방향으로 다시 켜고, 송출 중이면 같은 연결에 붙인다. */
  openCamera(): Promise<void>;
  /** 전면·후면을 바꾼다. 실패하면 이전 카메라로 되돌린다(FE-D120). */
  switchCamera(): Promise<void>;
  openMicrophone(deviceId?: string): Promise<void>;
  setMicrophoneMuted(muted: boolean): void;
  /** 켠 카메라로 송출을 시작한다(FE-D114). */
  start(): void;
  /** 켠 카메라와 같은 믹서 출력 트랙으로 재연결한다(FE-D130). 방송 상태·마감은 화면이 확인한다. */
  reconnect(): void;
  /** 재연결로 연결을 맺는 중이면 그 시도만 취소한다. 카메라는 유지한다(FE-D132 (5)). */
  cancelReconnect(): void;
  /** 송출을 중단하고 캡처·믹서를 모두 정리한다(FE-D117). 다시 카메라를 켤 수 있다. */
  release(): void;
}

const NOTHING = { camera: null, cameraPending: false, cameraFailure: null, microphoneMuted: false, ...NO_MICROPHONE };

function statusOf(track: MediaStreamTrack | undefined): CameraStatus {
  if (track?.readyState !== 'live') return 'ended';
  return track.muted ? 'muted' : 'live';
}

/** 카메라 방송: 카메라·마이크·송출을 묶는다. 방송 상태는 다루지 않는다(FE-D117 (2)). */
export function createCameraStudioSession({ client, broadcastId }: { client: ApiClient; broadcastId: number }): CameraStudioSession {
  let state: CameraStudioState = { ...NOTHING, wakeLockUnavailable: false, publish: { kind: 'idle' }, videoCodec: null };
  const listeners = new Set<() => void>();
  let mixer: AudioMixer | null = null;
  /** 중단을 지켜보는 카메라. 직접 끄기 전에 비워 OS가 멈춘 것과 구분한다(FE-D122 (3)). */
  let watched: MediaStream | null = null;
  /** watched 카메라 트랙의 리스너를 뗀다. 그 카메라를 놓을 때(전환·다시 켬·정리) 부른다(RF-F46). */
  let unwatchCamera = () => {};
  /** 송출 교체를 기다리는 새 카메라. 교체가 끝나지 않아도 정리할 수 있게 둔다. */
  let replacing: MediaStream | null = null;
  /** 정리할 때마다 올린다. 정리 전에 연 카메라의 늦은 결과를 버린다. */
  let generation = 0;

  const update = (change: Partial<CameraStudioState>) => {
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

  const wakeLock = createScreenWakeLock((wakeLockUnavailable) => update({ wakeLockUnavailable }));
  const publisher = createPublisher({
    client,
    broadcastId,
    onChange: (publish) => {
      update({ publish });
      if (isPublishing(publish)) wakeLock.start();
      else wakeLock.stop();
    },
    onVideoCodec: (videoCodec) => update({ videoCodec }),
  });
  const microphone = createMicrophone((track) => ensureMixer().setMicrophone(track), update);

  const syncStatus = (stream: MediaStream) => {
    if (watched !== stream || state.camera === null) return;
    const status = statusOf(stream.getVideoTracks()[0]);
    if (status === state.camera.status) return;
    // 카메라가 끝났으면 그 카메라로 되돌렸다는 지난 안내는 맞지 않는다.
    update({ camera: { ...state.camera, status }, cameraFailure: status === 'ended' ? null : state.cameraFailure });
  };

  /** 카메라를 열어 쓰기 시작한다. 실패하면 얻은 것을 끄고 던진다. 그사이 정리됐으면 끄고 조용히 끝낸다. */
  const adopt = async (which: MediaTrackConstraints, facing: CameraFacing) => {
    const mine = generation;
    const stream = await captureCamera(which);
    try {
      const [track] = stream.getVideoTracks();
      if (track === undefined) throw new Error('카메라 트랙 없음');
      if (mine === generation && isPublishing(state.publish)) {
        replacing = stream;
        try {
          await publisher.replaceVideoTrack(track);
        } catch (error) {
          // 그사이 연결이 끊겼으면 바꿀 송출이 없다. 새 카메라는 미리보기로 쓴다.
          if (isPublishing(state.publish)) throw error;
        } finally {
          if (replacing === stream) replacing = null;
        }
      }
      if (mine !== generation) {
        stopStream(stream);
        return;
      }
      unwatchCamera();
      watched = stream;
      update({ camera: { stream, facing: facingOf(track, facing), status: statusOf(track) } });
      unwatchCamera = listenTracks([track], ['mute', 'unmute', 'ended'], () => syncStatus(stream));
    } catch (error) {
      stopStream(stream);
      throw error;
    }
  };

  const isBusy = () => state.cameraPending || state.publish.kind === 'preparing';

  /** 켠 카메라와 믹서 출력 트랙으로 송출 연결을 연다. */
  const send = (open: (stream: MediaStream) => Promise<void>) => {
    const { camera, cameraPending } = state;
    const video = camera?.stream.getVideoTracks()[0];
    if (video === undefined || camera?.status === 'ended' || cameraPending) return;
    const { outputTrack, resume } = ensureMixer();
    resume();
    void open(new MediaStream([video, outputTrack]));
  };

  return {
    getState: () => state,
    subscribe(listener) {
      listeners.add(listener);
      return () => listeners.delete(listener);
    },
    async openCamera() {
      const { camera } = state;
      if (isBusy() || (camera !== null && camera.status !== 'ended')) return;
      const mine = generation;
      const facing = camera?.facing ?? 'user';
      let cameraFailure: CameraFailure | null = null;
      update({ cameraPending: true, cameraFailure });
      try {
        await adopt({ facingMode: { ideal: facing } }, facing);
      } catch (error) {
        cameraFailure = captureFailureOf(error);
      }
      if (mine === generation) update({ cameraPending: false, cameraFailure });
    },
    async switchCamera() {
      const { camera } = state;
      if (isBusy() || camera === null || camera.status === 'ended') return;
      const mine = generation;
      const facing = camera.facing === 'user' ? 'environment' : 'user';
      const { deviceId } = camera.stream.getVideoTracks()[0]?.getSettings() ?? {};
      let cameraFailure: CameraFailure | null = null;
      update({ cameraPending: true, cameraFailure });
      // 카메라 두 대를 동시에 열지 못하는 기기가 많아 먼저 끈다(FE-D120).
      watched = null;
      unwatchCamera();
      stopStream(camera.stream);
      try {
        await adopt({ facingMode: { exact: facing } }, facing);
      } catch {
        // 실패하는 동안 정리됐으면 다시 열지 않는다.
        if (mine !== generation) return;
        cameraFailure = 'switch-failed';
        try {
          await adopt(deviceId ? { deviceId: { exact: deviceId } } : { facingMode: { ideal: camera.facing } }, camera.facing);
        } catch {
          if (mine !== generation) return;
          cameraFailure = 'switch-lost';
          update({ camera: { ...camera, status: 'ended' } });
        }
      }
      if (mine === generation) update({ cameraPending: false, cameraFailure });
    },
    openMicrophone: (deviceId) => microphone.open(deviceId),
    setMicrophoneMuted(muted) {
      mixer?.setMicrophoneMuted(muted);
      update({ microphoneMuted: muted });
    },
    start: () => send(publisher.start),
    reconnect: () => send(publisher.reconnect),
    cancelReconnect: () => publisher.cancelReconnect(),
    release() {
      generation += 1;
      watched = null;
      unwatchCamera();
      unwatchCamera = () => {};
      publisher.stop();
      wakeLock.stop();
      stopStream(replacing);
      replacing = null;
      stopStream(state.camera?.stream ?? null);
      microphone.release();
      mixer?.close();
      mixer = null;
      update(NOTHING);
    },
  };
}
