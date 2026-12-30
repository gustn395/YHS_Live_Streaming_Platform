import { isApiError } from '../../shared/api/apiError';
import type { EndingState } from './broadcastEnding';
import type { CameraFailure } from './cameraStudioSession';
import { isH264 } from './mediaConnection';
import { isMediaError } from './mediaFetch';
import type { MicrophoneFailure } from './microphone';
import type { ScreenFailure } from './studioSession';
import type { PublishState } from './publisher';
import { streamErrorCode, type StreamErrorCode } from './streamingApi';

/** 방송 스튜디오 화면 문구(FE-D113~FE-D123). 송출 중단과 방송 종료를 구분해 쓴다. */
export const STUDIO_TEXT = {
  notOwner: '내 방송만 송출할 수 있습니다.',
  notReady: '방송 예정이거나 재연결 대기 중인 방송만 송출할 수 있습니다.',
  liveWaiting: '이 방송은 다른 화면에서 송출 중입니다. 그 송출이 끊겨 재연결 대기 상태가 되면 이 화면에서 다시 연결할 수 있습니다.',
  manage: '내 방송 목록으로',
  mode: '방송 방식',
  modeScreen: '화면 방송',
  modeCamera: '카메라 방송',
  modeLocked: '방송 방식은 화면·카메라·마이크를 모두 끈 뒤에 바꿀 수 있습니다.',
  /** 자동 녹화·공개 안내(FE-D252). 녹화 불가 안내(recordingNotice)가 있으면 보이지 않는다. */
  recordingPolicy:
    '방송은 자동으로 녹화되며, 녹화본은 처리 완료 후 누구나 볼 수 있는 다시보기로 공개됩니다. 상황에 따라 녹화되지 않거나 일부만 녹화될 수 있습니다.',
  broadcastStatus: (label: string) => `방송 상태: ${label}`,
  ended: '방송이 종료되어 송출을 끝냈습니다.',
  preview: '화면 미리보기',
  previewEmpty: '송출할 화면을 선택하면 여기에 미리 보입니다.',
  previewMuted: '미리보기는 소리가 나지 않습니다. 시청자에게는 소리가 송출됩니다.',
  selectScreen: '화면 선택',
  changeScreen: '화면 다시 선택',
  selecting: '화면을 고르고 있습니다.',
  screenEnded: '화면 공유가 끝났습니다. 화면을 다시 선택해 주세요.',
  screenEndedPublishing: '화면 공유가 끝났습니다. 연결은 유지되고 있으니 화면을 다시 선택해 주세요.',
  noScreenAudio: '화면 소리가 없습니다. 브라우저나 선택한 화면이 지원하지 않거나 소리 공유를 켜지 않았을 수 있습니다.',
  noSound: '지금은 시청자에게 소리가 들리지 않습니다. 마이크나 화면 소리를 확인해 주세요.',
  openMicrophone: '마이크 켜기',
  microphoneDevice: '마이크 장치',
  mute: '마이크 음소거',
  unmute: '마이크 음소거 해제',
  start: '방송 시작',
  stop: '송출 중단',
  reconnect: '다시 연결',
  reconnectNeedsCapture: '다시 연결하려면 먼저 송출할 화면이나 카메라를 켜 주세요.',
  checkingDisconnect: '송출 연결이 끊겼습니다. 서버가 끊김을 확인하면 다시 연결할 수 있습니다.',
  end: '방송 종료',
  ending: '방송을 종료하고 있습니다.',
  endFailed: '방송을 종료하지 못했습니다. 방송 상태를 다시 확인합니다. 필요하면 다시 종료해 주세요.',
  endedMediaUnconfirmed: '방송은 종료되었지만 송출 연결이 정리되었는지 확인하지 못했습니다.',
  releaseCapture: '화면·마이크 끄기',
  confirmStopTitle: '송출을 중단할까요?',
  confirmLeaveTitle: '송출을 중단하고 화면을 나갈까요?',
  confirmBody: '중단하면 송출 연결이 끊기고 방송은 재연결 대기 상태가 됩니다. 재연결 마감 전에는 다시 연결할 수 있고, 마감이 지나면 방송이 자동으로 종료됩니다.',
  confirmEndTitle: '방송을 종료할까요?',
  confirmEndBody: '종료하면 방송이 끝나고 다시 연결하거나 이어서 송출할 수 없습니다.',
  confirmEnd: '종료하기',
  confirmStop: '중단하기',
  confirmLeave: '중단하고 나가기',
  keep: '계속 송출하기',
} as const;

export const CAMERA_TEXT = {
  preview: '카메라 미리보기',
  previewEmpty: '카메라를 켜면 여기에 미리 보입니다.',
  previewMuted: '미리보기는 소리가 나지 않습니다.',
  open: '카메라 켜기',
  reopen: '카메라 다시 켜기',
  switch: '전면·후면 전환',
  pending: '카메라를 준비하고 있습니다.',
  muted: '카메라가 잠시 멈췄습니다. 다시 시작되기를 기다리고 있습니다.',
  ended: '카메라가 꺼졌습니다. 카메라를 다시 켜 주세요.',
  endedPublishing: '카메라가 꺼졌습니다. 연결은 유지되고 있으니 카메라를 다시 켜 주세요.',
  noSound: '지금은 시청자에게 소리가 들리지 않습니다. 마이크를 확인해 주세요.',
  release: '카메라·마이크 끄기',
  wakeLockUnavailable: '화면이 자동으로 꺼지는 것을 막지 못했습니다. 방송 중에 화면이 꺼지지 않게 해 주세요.',
} as const;

export const CAMERA_FAILURE_TEXT: Record<CameraFailure, string> = {
  unsupported: '이 브라우저에서는 카메라를 쓸 수 없습니다. HTTPS 주소로 접속했는지 확인해 주세요.',
  denied: '카메라 권한이 거부되었습니다. 브라우저 설정에서 허용해 주세요.',
  'not-found': '카메라를 찾지 못했습니다.',
  failed: '카메라를 켜지 못했습니다. 다른 앱이 쓰고 있지 않은지 확인해 주세요.',
  'switch-failed': '카메라를 바꾸지 못해 쓰던 카메라로 되돌렸습니다.',
  'switch-lost': '카메라를 바꾸지 못했고 쓰던 카메라도 다시 켜지 못했습니다.',
};

export const SCREEN_FAILURE_TEXT: Record<ScreenFailure, string> = {
  unsupported: '이 브라우저에서는 PC 화면 방송을 할 수 없습니다. PC의 Chrome에서 HTTPS 주소로 접속해 주세요.',
  denied: '화면 선택을 취소했거나 화면 공유 권한이 거부되었습니다.',
  'not-found': '공유할 화면을 찾지 못했습니다.',
  failed: '화면을 가져오지 못했습니다. 다시 시도해 주세요.',
  'replace-failed': '화면을 바꾸지 못했습니다. 기존 송출은 유지되고 있습니다.',
};

export const MICROPHONE_FAILURE_TEXT: Record<MicrophoneFailure, string> = {
  unsupported: '이 브라우저에서는 마이크를 쓸 수 없습니다.',
  denied: '마이크 권한이 거부되었습니다. 브라우저 설정에서 허용해 주세요.',
  'not-found': '마이크를 찾지 못했습니다.',
  failed: '마이크를 켜지 못했습니다. 다른 프로그램이 쓰고 있지 않은지 확인해 주세요.',
  lost: '마이크 연결이 끊어졌습니다.',
};

const STREAM_ERROR_TEXT: Record<StreamErrorCode, string> = {
  BROADCAST_NOT_FOUND: '방송을 찾을 수 없습니다.',
  STREAM_NOT_STARTABLE: '지금은 송출을 시작할 수 없는 방송입니다. 방송 상태를 확인해 주세요.',
  STREAM_SESSION_IN_USE: '이 방송의 다른 송출이 진행 중입니다. 잠시 후 다시 시도해 주세요.',
  STREAM_SESSION_CONFLICT: '송출 요청이 겹쳤습니다. 다시 시도해 주세요.',
  STREAM_NOT_RECONNECTABLE: '지금은 다시 연결할 수 없는 방송입니다. 방송 상태를 확인해 주세요.',
  STREAM_RECONNECT_EXPIRED: '재연결 가능 시간이 지나 다시 연결할 수 없습니다.',
  STREAM_NOT_STOPPABLE: '지금은 종료할 수 없는 방송입니다. 방송 상태를 확인해 주세요.',
  MEDIA_SERVER_UNAVAILABLE: '송출 서버에 일시적으로 연결할 수 없습니다. 잠시 후 다시 시도해 주세요.',
};

function failureText(error: unknown): string {
  const code = streamErrorCode(error);
  if (code !== null) return STREAM_ERROR_TEXT[code];
  if (isMediaError(error)) return '송출 연결에 실패했거나 연결이 끊어졌습니다. 방송 상태를 확인해 주세요.';
  if (isApiError(error) && error.failure.kind === 'http' && error.failure.status === 403) return '송출을 시작할 권한이 없거나 요청이 거부되었습니다. 다시 시도해 주세요.';
  return '송출을 준비하지 못했습니다. 다시 시도해 주세요.';
}

/** 이 화면의 송출 연결 안내. 방송 상태는 서버 응답으로 따로 보인다(FE-D117 (2)). */
export function publishText(state: PublishState): string {
  switch (state.kind) {
    case 'idle':
      return '';
    case 'preparing':
      return '송출을 준비하고 있습니다.';
    case 'connecting':
      return '송출 서버에 연결하고 있습니다.';
    case 'connected':
      return '송출 서버에 연결되었습니다.';
    case 'disconnected':
      return '송출 연결이 불안정합니다. 복구를 기다리고 있습니다.';
    case 'failed':
      return failureText(state.error);
    case 'stopped':
      return state.cleanup === 'delete-failed' ? '송출을 중단했지만 서버 연결 정리를 확인하지 못했습니다.' : '송출을 중단했습니다.';
  }
}

/**
 * 녹화 불가 안내(FE-D245). 없으면 null이다. 실제 송출 코덱을 알면 그것만 보고, 모르면 브라우저가 H264를 지원하지 않는 것이 확인됐을 때만 알린다.
 * null은 녹화할 수 있다는 뜻이 아니다.
 */
export function recordingNotice(videoCodec: string | null, h264Supported: boolean | null): string | null {
  if (videoCodec !== null) return isH264(videoCodec) ? null : '지금 송출하는 영상은 녹화할 수 없는 형식입니다. 실시간 방송은 계속됩니다.';
  if (h264Supported !== false) return null;
  return '이 브라우저는 녹화에 필요한 영상 형식(H.264)을 지원하지 않아 여기서 송출하는 영상은 녹화할 수 없습니다. 실시간 방송은 할 수 있습니다.';
}

/** 방송 종료 요청 안내(FE-D132). 종료 확정 자체는 방송 상태(ENDED)로 보인다. */
export function endingText(state: EndingState): string {
  switch (state.kind) {
    case 'idle':
      return '';
    case 'ending':
      return STUDIO_TEXT.ending;
    case 'ended':
      return state.mediaStopped ? '' : STUDIO_TEXT.endedMediaUnconfirmed;
    case 'failed': {
      const code = streamErrorCode(state.error);
      return code === null ? STUDIO_TEXT.endFailed : `${STREAM_ERROR_TEXT[code]} ${STUDIO_TEXT.endFailed}`;
    }
  }
}
