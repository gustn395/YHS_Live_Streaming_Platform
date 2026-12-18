import { COMMENT_CONTENT_MAX } from './commentContent';

/** 댓글 영역 문구(FE-D177~FE-D179, 쓰기 FE-D182~FE-D186). 같은 화면에 방송의 "새로고침"·"다시 시도"가 있어 버튼 이름에 대상을 넣는다. */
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

  loginRequired: '댓글을 쓰려면 로그인이 필요합니다.',
  /** 작성이 회원 불일치로 거부돼 재인증 필요가 됐다. 저장되지 않은 것이 확정이다(FE-D190 (3)). */
  memberMismatch: '로그인한 회원이 바뀌어 댓글을 등록하지 않았습니다. 다시 로그인해 주세요.',
  login: '로그인하고 댓글 쓰기',
  checkingLogin: '댓글을 쓸 수 있는지 확인하고 있습니다.',
  readOnly: '로그인 상태를 확인하지 못해 댓글을 볼 수만 있습니다. 페이지를 새로고침해 주세요.',
  createInput: '댓글 입력',
  create: '댓글 등록',
  creating: '등록하는 중',
  editInput: '댓글 수정 입력',
  edit: '수정',
  editLabel: '내 댓글 수정',
  save: '수정 저장',
  saving: '저장하는 중',
  cancelEdit: '수정 취소',
  delete: '삭제',
  deleteLabel: '내 댓글 삭제',
  deleting: '삭제하는 중',
  deleteConfirm: '이 댓글을 삭제할까요? 되돌릴 수 없습니다.',
  deleteYes: '댓글 삭제',
  deleteNo: '삭제 취소',
  createAction: '등록',
  editAction: '저장',
  /** 환경별 단축키 안내(FE-D182 (3)). 휴대폰·태블릿에는 보이지 않는다. */
  shortcut: {
    enter: (action: string) => `Enter로 ${action}, Shift+Enter로 줄바꿈`,
    'cmd-enter': (action: string) => `Cmd+Enter로 ${action}, Enter로 줄바꿈`,
    button: () => '',
  },
  tooLong: `${COMMENT_CONTENT_MAX}자까지 쓸 수 있습니다.`,
  invalidCharacter: '사용할 수 없는 문자가 들어 있습니다.',
  /** 수정 중인 댓글이 지금 페이지에 없다. 삭제됐다는 뜻이 아니다(FE-D186 (4)). */
  editElsewhere: '수정 중인 댓글이 이 페이지에 없습니다. 쓰던 내용은 그대로 저장할 수 있습니다.',
  discardConfirm: '수정하던 내용이 있습니다. 버리고 계속할까요?',
  discardOnCreate: '댓글을 등록하면 첫 페이지로 이동해 수정하던 내용이 사라집니다. 계속할까요?',
  discardYes: '버리고 계속',
  discardNo: '계속 수정',

  created: '댓글을 등록했습니다.',
  updated: '댓글을 수정했습니다.',
  deleted: '댓글을 삭제했습니다.',
  /** 쓰기는 성공하고 목록 조회만 실패했다. 다시 쓰도록 유도하지 않는다(FE-D183 (2)). */
  savedButStale: '이미 반영됐으니 같은 작업을 다시 하지 마세요. 목록만 불러오지 못했습니다.',

  createUnknown:
    '댓글이 등록됐는지 확인하지 못했습니다. 최신 목록에서 이미 등록됐는지 확인한 뒤 다시 등록해 주세요. 목록에 보이지 않아도 등록됐을 수 있습니다.',
  editUnknown: '수정이 저장됐는지 확인하지 못했습니다. 최신 목록에서 내용을 확인한 뒤 필요하면 다시 저장해 주세요.',
  deleteUnknown: '댓글이 삭제됐는지 확인하지 못했습니다. 최신 목록에서 확인한 뒤 필요하면 다시 삭제해 주세요.',
  editConflict: '다른 변경과 겹쳐 저장하지 못했습니다. 최신 목록에서 내용을 확인한 뒤 다시 저장해 주세요.',
  deleteConflict: '다른 변경과 겹쳐 삭제하지 못했습니다. 최신 목록을 확인한 뒤 다시 삭제해 주세요.',
  commentGone: '이미 삭제된 댓글입니다.',
  notSaved: '요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  renewed: '로그인 상태를 갱신했습니다. 다시 시도해 주세요.',
  invalid: '저장할 수 없는 내용입니다. 내용을 확인해 주세요.',
  forbidden: '이 작업을 할 권한이 없습니다.',
} as const;
