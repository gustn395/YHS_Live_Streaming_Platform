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
