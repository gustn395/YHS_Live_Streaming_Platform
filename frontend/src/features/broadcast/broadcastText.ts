import type { PublicBroadcastStatus } from './broadcastApi';
import { MAX_KEYWORD_LENGTH } from './keywordRule';

/** 방송 목록 화면 문구(FE-D095·FE-D096). */
export const BROADCAST_TEXT = {
  title: '방송 목록',
  searchLabel: '방송 제목 검색',
  search: '검색',
  refresh: '새로고침',
  retry: '다시 시도',
  loading: '방송 목록을 불러오는 중입니다.',
  loadError: '방송 목록을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  invalidKeyword: `검색어는 1~${MAX_KEYWORD_LENGTH}자이고 제어 문자나 보이지 않는 서식 문자를 쓸 수 없습니다.`,
  emptyAll: '진행 중인 방송이 없습니다.',
  emptySearch: '검색 결과가 없습니다.',
  pageOutOfRange: '그동안 목록이 바뀌어 이 페이지에 방송이 없습니다.',
  firstPage: '첫 페이지로',
  prev: '이전',
  next: '다음',
  pagination: '페이지 이동',
  pageStatus: (page: number, totalPages: number) => `${page} / ${totalPages} 페이지`,
  startedAt: '시작',
  status: { LIVE: '방송 중', INTERRUPTED: '재연결 대기' } satisfies Record<PublicBroadcastStatus, string>,
} as const;

/** 방송 상세 화면 문구(FE-D101~FE-D104). 배지 글자는 목록과 같은 상태에 같은 글자를 쓴다. */
export const BROADCAST_DETAIL_TEXT = {
  loading: '방송 정보를 불러오는 중입니다.',
  loadError: '방송 정보를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  staleWarning: '방송 정보를 새로 고치지 못했습니다. 보이는 정보가 최신이 아닐 수 있습니다.',
  notFound: '방송을 찾을 수 없습니다.',
  backToList: '목록으로',
  refresh: '새로고침',
  retry: '다시 시도',
  expired: '재연결 마감 시간이 지났습니다. 방송 상태를 확인하고 있습니다.',
  /** 갱신 실패로 자동 조회가 멈춘 상태의 0초 안내(FE-D103 (3)). 확인 중이라고 말하지 않는다. */
  expiredStale: '재연결 마감 시간이 지났습니다. 새로고침으로 최신 상태를 확인해 주세요.',
  /** polling 응답으로 상태가 바뀌었을 때 상주 status 영역 안내(FE-D028, WCAG 4.1.3). 첫 조회·같은 상태는 안내하지 않는다. */
  statusChanged: (label: string) => `방송 상태가 바뀌었습니다: ${label}`,
  deadline: '재연결 마감',
  remaining: (seconds: number) => `남은 시간 ${Math.floor(seconds / 60)}분 ${seconds % 60}초`,
  createdAt: '등록',
  startedAt: '시작',
  interruptedAt: '중단',
  endedAt: '종료',
  status: { READY: '방송 예정', ...BROADCAST_TEXT.status, ENDED: '방송 종료' },
} as const;
