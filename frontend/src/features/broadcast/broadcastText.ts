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
