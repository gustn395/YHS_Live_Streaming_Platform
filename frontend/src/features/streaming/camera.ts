import { requireMediaDevices } from './capture';

export type CameraFacing = 'user' | 'environment';

/** 해상도·프레임은 희망값이다. 맞추지 못하는 카메라도 열린다. */
const PREFERRED: MediaTrackConstraints = { width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 30 } };

/** 카메라를 연다. 소리는 받지 않는다(마이크는 따로 연다). 실패하면 브라우저 오류를 그대로 던진다. */
export function captureCamera(which: MediaTrackConstraints): Promise<MediaStream> {
  return requireMediaDevices('getUserMedia').getUserMedia({ audio: false, video: { ...PREFERRED, ...which } });
}

/** 실제로 열린 카메라의 방향. 방향이 없는 카메라(PC 웹캠)면 요청한 방향으로 본다. */
export function facingOf(track: MediaStreamTrack, requested: CameraFacing): CameraFacing {
  const { facingMode } = track.getSettings();
  return facingMode === 'user' || facingMode === 'environment' ? facingMode : requested;
}
