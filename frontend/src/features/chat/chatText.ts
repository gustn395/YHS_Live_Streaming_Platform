import { CHAT_CONTENT_MAX } from './chatSend';

/** 채팅 패널 문구(FE-D149~FE-D152, 작성·삭제 FE-D155~FE-D160, 다시 연결 FE-D164~FE-D167, 후원 메시지 FE-D231~FE-D233). */
export const CHAT_TEXT = {
  title: '실시간 채팅',
  /** 접속자 수(FE-D170·FE-D172). 값은 사람 수가 아니라 채팅 연결 수다(CH-D044). */
  connections: (count: number) => `채팅 접속 ${count}`,
  connectionsBasis: '채팅 연결 기준',
  connectionsUnknown: '채팅 접속자 수 확인 불가',
  log: '채팅 메시지',
  loading: '채팅을 불러오는 중입니다.',
  empty: '아직 채팅이 없습니다.',
  older: '이전 채팅 보기',
  olderRetry: '이전 채팅 다시 시도',
  newMessages: '새 메시지',
  retry: '다시 시도',
  reconnecting: '실시간 채팅에 다시 연결하고 있습니다.',
  stopped: '실시간 채팅에 연결하지 못했습니다. 다시 연결을 눌러 주세요.',
  /** 원인을 알 수 없는 연결 실패로 멈췄을 때 덧붙인다. IP별 연결 제한일 수 있지만 단정하지 않는다(FE-D173). */
  connectFailed: '같은 네트워크에서 열린 채팅이 많으면 연결되지 않을 수 있습니다. 사용하지 않는 채팅 탭을 닫고 다시 연결해 주세요.',
  reconnect: '채팅 다시 연결',
  latestFailed: '채팅을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  olderFailed: '이전 채팅을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  input: '채팅 입력',
  send: '보내기',
  resend: '다시 보내기',
  sending: '보내는 중',
  restore: '이전 입력 내용 복원',
  loginRequired: '채팅을 보내려면 로그인해 주세요.',
  login: '로그인',
  checkingLogin: '로그인 상태를 확인하고 있습니다.',
  connecting: '채팅에 연결하고 있습니다.',
  notLive: '방송 중일 때만 채팅을 보낼 수 있습니다.',
  readOnly: '로그인 상태를 확인하지 못해 채팅을 볼 수만 있습니다. 페이지를 새로고침해 주세요.',
  /** 회원 확인이 일시 오류로 실패했다. 다시 연결하면 재확인한다(FE-D165 (4)). */
  readOnlyUnchecked: '로그인 상태를 확인하지 못해 채팅을 볼 수만 있습니다. 채팅을 다시 연결하면 로그인 상태를 다시 확인합니다.',
  syncing: '채팅을 불러오고 있습니다. 끝나면 보낼 수 있습니다.',
  tooLong: `${CHAT_CONTENT_MAX}자까지 보낼 수 있습니다.`,
  notSent: '채팅을 보내지 못했습니다. 연결 상태를 확인해 주세요.',
  unknownResult: '전송 결과를 확인하지 못했습니다. 다시 보내도 같은 채팅이 두 번 저장되지 않습니다.',
  unmatchedError: '채팅 요청을 처리하지 못했다는 응답을 받았습니다.',
  checkingResult: '전송 결과를 확인하고 있습니다.',
  sendFailed: '채팅을 보내지 못했습니다. 잠시 후 다시 시도해 주세요.',
  delete: '삭제',
  deleteLabel: (nickname: string) => `${nickname}의 채팅 삭제`,
  deleteConfirm: '이 채팅을 삭제할까요? 되돌릴 수 없습니다.',
  deleteCancel: '취소',
  deleting: '삭제하는 중',
  donation: '후원',
  /** 후원 화면의 금액과 같은 형식(FE-D231 (3)). */
  donationAmount: (amount: number) => `${amount.toLocaleString('ko-KR')}원`,
  donationDeleteLabel: (nickname: string) => `${nickname}의 후원 메시지 삭제`,
  donationDeleteConfirm: '이 후원 메시지를 채팅에서 삭제할까요? 후원은 취소되지 않으며, 삭제한 메시지는 되돌릴 수 없습니다.',
  deleteFailed: '채팅을 삭제했는지 확인하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  deleteForbidden: '이 채팅을 삭제할 권한이 없습니다.',
  deleteNoBroadcast: '방송을 찾을 수 없어 채팅을 삭제하지 못했습니다.',
  deleteAgain: '로그인 상태를 갱신했습니다. 삭제를 다시 눌러 주세요.',
} as const;

/** 다시보기의 채팅 문구(FE-D253, FE-D256). */
export const CHAT_REPLAY_TEXT = {
  title: '다시보기 채팅',
  emptyLater: '재생하면 채팅이 나타납니다.',
  emptyRest: '이 위치 뒤에는 채팅이 없습니다.',
  emptyNone: '영상과 함께 볼 채팅이 없습니다.',
  failed: '채팅을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  gone: '방송을 찾을 수 없어 채팅을 볼 수 없습니다.',
  unsynced: '채팅을 영상에 맞출 수 없어 보여 드리지 못합니다.',
  retry: '채팅 다시 시도',
  mayBeExpired: (days: number) => `채팅은 ${days}일 동안 보관합니다. 오래된 채팅은 보이지 않을 수 있습니다.`,
} as const;

/** 개인 오류 code별 안내(CH-D022·CH-D027, FE-D157 (3)). 없는 code는 sendFailed를 쓴다. */
export const SEND_ERROR_TEXT: Readonly<Record<string, string>> = {
  COMMON_INVALID_INPUT: '보낼 수 없는 내용입니다. 내용을 확인해 주세요.',
  BROADCAST_NOT_FOUND: '방송을 찾을 수 없어 채팅을 보내지 못했습니다.',
  CHAT_BROADCAST_NOT_LIVE: '방송 중이 아니어서 채팅을 보내지 못했습니다.',
  CHAT_MESSAGE_ID_CONFLICT: '채팅을 보내지 못했습니다. 다시 보내면 새 채팅으로 보냅니다.',
  CHAT_SEND_BUSY: '채팅이 몰려 보내지 못했습니다. 잠시 후 다시 시도해 주세요.',
  COMMON_TOO_MANY_REQUESTS: '채팅을 너무 빠르게 보냈습니다. 잠시 후 다시 시도해 주세요.',
  COMMON_RATE_LIMIT_UNAVAILABLE: '지금은 채팅을 보낼 수 없습니다. 잠시 후 다시 시도해 주세요.',
};
