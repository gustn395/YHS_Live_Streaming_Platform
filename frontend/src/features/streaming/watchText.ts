/** 시청 화면 문구(FE-D125~FE-D127). 방송 상태 배지(FE-D101 (4))와 같은 글자를 되풀이하지 않는다. */
export const WATCH_TEXT = {
  label: '방송 영상',
  ready: '방송이 시작되면 여기에서 볼 수 있습니다.',
  connecting: '방송 영상에 연결하는 중입니다.',
  unstable: '연결이 불안정합니다. 잠시 기다려 주세요.',
  interrupted: '방송자의 연결이 끊겼습니다. 방송이 다시 시작되기를 기다리고 있습니다.',
  manual: '방송이 다시 시작됐습니다. 보려면 다시 연결을 눌러 주세요.',
  checking: '방송 상태를 확인하고 있습니다.',
  failed: '방송 영상에 연결하지 못했습니다. 다시 연결을 눌러 주세요.',
  reconnect: '다시 연결',
  ended: '방송이 끝났습니다.',
  muted: '브라우저가 소리 자동 재생을 막아 소리 없이 재생하고 있습니다.',
  unmute: '소리 켜기',
  blocked: '영상을 자동으로 재생하지 못했습니다. 재생을 눌러 주세요.',
  play: '재생',
} as const;

/** 시청자 수 문구(FE-D136). 값은 사람 수가 아니라 시청 연결 수다(ST-D045). */
export const VIEWER_TEXT = {
  count: (count: number) => `시청 ${count}`,
  basis: '시청 연결 기준',
  unknown: '시청자 수 확인 불가',
} as const;
