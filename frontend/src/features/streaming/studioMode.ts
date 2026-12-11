export type StudioMode = 'screen' | 'camera';

/** 방송 방식의 기본값만 정한다. 판별이 틀릴 수 있어 사용을 막는 데 쓰지 않는다(FE-D119 (2)). */
export function defaultStudioMode(): StudioMode {
  const devices = navigator.mediaDevices as MediaDevices | undefined;
  const isMobile = /Android|iPhone|iPad|iPod/i.test(navigator.userAgent);
  return isMobile || typeof devices?.getDisplayMedia !== 'function' ? 'camera' : 'screen';
}
