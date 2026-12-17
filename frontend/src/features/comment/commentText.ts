/** 댓글 영역 문구(FE-D177~FE-D179). 같은 화면에 방송의 "새로고침"·"다시 시도"가 있어 버튼 이름에 대상을 넣는다. */
export const COMMENT_TEXT = {
  title: '댓글',
  refresh: '댓글 새로고침',
  retry: '댓글 다시 시도',
  loading: '댓글을 불러오는 중입니다.',
  loadError: '댓글을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
  empty: '아직 댓글이 없습니다.',
  pageOutOfRange: '그동안 목록이 바뀌어 이 페이지에 댓글이 없습니다.',
  firstPage: '첫 페이지로',
  prev: '이전',
  next: '다음',
  pagination: '댓글 페이지 이동',
  pageStatus: (page: number, totalPages: number) => `${page} / ${totalPages} 페이지`,
  edited: '수정',
} as const;
