/** 모든 기기 로그아웃 문구(FE-D075~FE-D077). 원본은 test-spec FE-T073·FE-T074다. 서버 상세는 표시하지 않는다(FE-D031 (8)). */
export const LOGOUT_ALL_TEXT = {
  open: '모든 기기에서 로그아웃',
  warning: '이 기기를 포함한 모든 기기에서 로그아웃됩니다.',
  confirm: '모두 로그아웃',
  cancel: '취소',
  retry: '모든 기기에서 로그아웃하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  unknown: '처리 결과를 확인하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  signedOutAll: '모든 기기에서 로그아웃했습니다.',
} as const;
