import { COMMON_TEXT } from '../../shared/ui/commonText';
import type { DeleteFailure } from './deleteOutcome';
import type { RecordingStatus } from './recordingApi';

/** 다시보기 화면 문구(FE-D247~FE-D250). */
export const RECORDING_TEXT = {
  title: '다시보기',
  refresh: '새로고침',
  retry: '다시 시도',
  loading: '다시보기 목록을 불러오는 중입니다.',
  loadError: '다시보기 목록을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  empty: '볼 수 있는 다시보기가 없습니다.',
  /** 목록은 페이지를 읽은 뒤 항목을 빼므로 뒤 페이지에는 있을 수 있다(RC-D080 (4)). */
  emptyPage: '이 페이지에는 볼 수 있는 다시보기가 없습니다.',
  firstPage: '첫 페이지로',
  prev: '이전',
  next: '다음',
  pagination: '페이지 이동',
  pageStatus: (page: number, totalPages: number) => `${page} / ${totalPages} 페이지`,
  startedAt: '방송 시작',
  duration: '길이',
  partial: '일부만 녹화됨',
  backToList: '목록으로',
  detailLoading: '다시보기를 불러오는 중입니다.',
  detailError: '다시보기를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  /** 없음·비공개·만료를 구분하지 않는다(RC-D008 (7)). */
  notFound: '볼 수 없는 다시보기입니다.',
} as const;

export const REPLAY_TEXT = {
  video: '다시보기 영상',
  rate: '재생 속도',
  rateValue: (rate: number) => `${rate}배`,
  loading: '영상을 준비하고 있습니다.',
  recovering: '영상을 다시 연결하고 있습니다.',
  failed: '영상을 불러오지 못했습니다.',
  waiting: '잠시 후 다시 시도할 수 있습니다.',
} as const;

/** 종료된 방송 상세의 다시보기 진입점. */
export const REPLAY_LINK_TEXT = {
  heading: '다시보기',
  link: '다시보기 보러 가기',
  loading: '다시보기가 있는지 확인하고 있습니다.',
  empty: '아직 볼 수 있는 다시보기가 없습니다. 녹화를 처리하고 있거나 녹화되지 않은 방송일 수 있습니다.',
  error: '다시보기를 확인하지 못했습니다.',
  check: '다시 확인',
} as const;

const STORAGE_REASON = '서버의 저장 공간 사정으로 녹화가 제한되었습니다.';

/** 방송자의 녹화 관리(FE-D259~FE-D261). */
export const OWNER_TEXT = {
  loading: '녹화 상태를 확인하고 있습니다.',
  error: '녹화 상태를 확인하지 못했습니다.',
  none: '이 방송의 녹화가 없습니다.',
  linkMissing: '공개된 다시보기를 아직 찾지 못했습니다. 잠시 후 다시 확인해 주세요.',
  expiresAt: '만료',
  status: {
    RECORDING: '녹화 파일을 모으고 있습니다.',
    PROCESSING: '녹화를 처리하고 있습니다. 처리와 검증이 정상적으로 완료되면 자동으로 공개됩니다.',
    PUBLISHED: '공개됨',
    EXPIRED: '보관 기간이 끝나 더 이상 볼 수 없습니다.',
    WITHHELD: '공개가 보류되었습니다.',
    UNAVAILABLE: '볼 수 있는 녹화가 없습니다.',
    FAILED: '녹화를 처리하지 못했습니다.',
    DELETED: '삭제된 다시보기입니다.',
  } satisfies Record<RecordingStatus['status'], string>,
  stopReason: {
    DURATION_LIMIT: '방송 시간이 녹화 한도를 넘어 녹화가 도중에 멈췄습니다.',
    SIZE_LIMIT: '영상 크기가 녹화 한도를 넘어 녹화가 도중에 멈췄습니다.',
    UNSUPPORTED_CODEC: '녹화할 수 없는 영상 형식으로 송출되어 녹화가 제한되었습니다.',
    DISK_LOW: STORAGE_REASON,
    DISK_UNKNOWN: STORAGE_REASON,
    STORAGE_LIMIT: STORAGE_REASON,
  } satisfies Record<NonNullable<RecordingStatus['stopReason']>, string>,
  holdReason: {
    LOST: '영상이나 음성의 일부가 빠졌거나 파일이 손상되었습니다.',
    UNDETERMINED: '영상에 빈 시간이 있지만 원인을 확인할 수 없습니다.',
    UNSUPPORTED_TRACKS: '하나로 합칠 수 없는 영상·음성 구성입니다.',
    BOUNDARY_UNKNOWN: '공개해도 되는 녹화 범위를 확인할 수 없습니다.',
  } satisfies Record<NonNullable<RecordingStatus['holdReason']>, string>,
  delete: '다시보기 삭제',
  deleting: '다시보기를 삭제하고 있습니다.',
  confirmLabel: '다시보기 삭제 확인',
  confirm:
    '다시보기를 삭제할까요? 삭제하면 되돌릴 수 없습니다. 방송, 채팅, 댓글은 그대로 남습니다. 삭제 전에 발급된 재생 주소로는 최대 1시간 동안 영상을 더 볼 수 있습니다.',
  yes: '삭제',
  no: '취소',
  /** 삭제 결과를 모르는데 상태는 확인했다. 서버가 아직 처리하고 있을 수 있어 실패라고 하지 않는다. */
  unsettled: '삭제가 끝났는지 확인하지 못했습니다. 서버에서 아직 처리하고 있을 수 있으니 잠시 후 상태를 다시 확인해 주세요.',
  /** 삭제 결과도 상태도 모른다. */
  unverified: '삭제 결과를 확인할 수 없습니다. 상태를 다시 확인해 주세요.',
  /** 이 요청으로는 삭제되지 않았음이 확실한 실패. 앞선 요청의 결과는 말하지 않는다. */
  refused: {
    notAllowed: '끝난 방송의 다시보기만 삭제할 수 있습니다.',
    forbidden: '이 다시보기를 삭제할 권한이 없습니다.',
    unauthenticated: '로그인 상태를 확인하지 못해 삭제하지 않았습니다.',
    notDeleted: '삭제 요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.',
    renewed: '로그인 상태를 갱신했습니다. 다시 시도해 주세요.',
    cookieBlocked: COMMON_TEXT.csrfUnavailable,
  } satisfies Record<Exclude<DeleteFailure, 'unknown' | 'canceled'>, string>,
} as const;
