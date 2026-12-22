import { captureFailureOf, listenTracks, requireMediaDevices, stopStream, type CaptureFailure } from './capture';

export interface MicrophoneDevice {
  deviceId: string;
  label: string;
}

/** lost: 쓰던 장치가 빠졌다. */
export type MicrophoneFailure = CaptureFailure | 'lost';

export interface MicrophoneState {
  microphone: { deviceId: string } | null;
  microphonePending: boolean;
  microphoneFailure: MicrophoneFailure | null;
  microphones: MicrophoneDevice[];
}

export const NO_MICROPHONE: MicrophoneState = { microphone: null, microphonePending: false, microphoneFailure: null, microphones: [] };

export interface Microphone {
  /** 마이크를 켜거나 다른 장치로 바꾼다. 실패하면 쓰던 마이크를 유지한다. */
  open(deviceId?: string): Promise<void>;
  release(): void;
}

async function listMicrophones(): Promise<MicrophoneDevice[]> {
  const devices = await navigator.mediaDevices.enumerateDevices();
  return devices.filter((d) => d.kind === 'audioinput' && d.deviceId !== '').map(({ deviceId, label }) => ({ deviceId, label }));
}

/** 마이크 하나의 획득·변경·정리. attach는 쓸 트랙이 바뀔 때마다 부른다(없으면 null). */
export function createMicrophone(attach: (track: MediaStreamTrack | null) => void, onChange: (change: Partial<MicrophoneState>) => void): Microphone {
  let current: MediaStream | null = null;
  /** 지금 마이크 트랙의 리스너를 뗀다. 그 마이크를 놓을 때(교체·정리·빠짐) 부른다(RF-F46). */
  let unwatch = () => {};
  /** 마지막 요청만 반영한다. 정리해도 올려서 늦게 온 응답을 버린다. */
  let latest = 0;

  return {
    async open(deviceId) {
      const mine = ++latest;
      onChange({ microphonePending: true, microphoneFailure: null });
      let stream: MediaStream | null = null;
      try {
        const audio = deviceId === undefined ? true : { deviceId: { exact: deviceId } };
        stream = await requireMediaDevices('getUserMedia').getUserMedia({ audio });
        if (mine !== latest) {
          stopStream(stream);
          return;
        }
        const [track] = stream.getAudioTracks();
        if (track === undefined) throw new Error('마이크 트랙 없음');
        attach(track);
        const opened = stream;
        unwatch();
        stopStream(current);
        current = opened;
        unwatch = listenTracks([track], ['ended'], () => {
          if (current !== opened) return;
          unwatch();
          current = null;
          attach(null);
          onChange({ microphone: null, microphoneFailure: 'lost' });
        });
        onChange({ microphone: { deviceId: track.getSettings().deviceId ?? '' }, microphonePending: false, microphoneFailure: null });
      } catch (error) {
        stopStream(stream);
        if (mine === latest) onChange({ microphonePending: false, microphoneFailure: captureFailureOf(error) });
        return;
      }
      // 장치 이름은 권한을 받은 뒤에만 나온다. 목록을 못 얻어도 마이크는 쓸 수 있다.
      const microphones = await listMicrophones().catch(() => null);
      if (microphones !== null && mine === latest) onChange({ microphones });
    },
    release() {
      latest += 1;
      unwatch();
      unwatch = () => {};
      stopStream(current);
      current = null;
      onChange(NO_MICROPHONE);
    },
  };
}
