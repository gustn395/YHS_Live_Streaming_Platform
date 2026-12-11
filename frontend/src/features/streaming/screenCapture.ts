import { requireMediaDevices } from './capture';

/** PC 화면(모니터·창·탭)을 고르게 한다. 소리는 브라우저와 고른 대상이 지원할 때만 들어온다(FE-D116). */
export async function captureScreen(): Promise<MediaStream> {
  // systemAudio는 아직 TypeScript 기본 타입에 없다. 모르는 브라우저는 무시한다.
  const options: DisplayMediaStreamOptions & { systemAudio: 'include' } = {
    video: true,
    // 기본으로 켜지는 음성 통화용 처리는 음악·게임 소리를 잡음으로 보고 줄인다. 마이크에는 그대로 둔다.
    audio: { echoCancellation: false, noiseSuppression: false, autoGainControl: false },
    systemAudio: 'include',
  };
  return requireMediaDevices('getDisplayMedia').getDisplayMedia(options);
}
