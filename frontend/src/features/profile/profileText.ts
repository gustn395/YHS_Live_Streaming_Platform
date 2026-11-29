/** 내 정보 화면·닉네임 수정 고정 문구(FE-D058). 서버의 detail·title은 표시하지 않는다(필드 오류 문구 제외). */
export const PROFILE_TEXT = {
  title: '내 정보',
  nickname: '닉네임',
  email: '이메일',
  loginMethod: '로그인 방식',
  username: '아이디',
  accountType: { LOCAL: '아이디 로그인', GOOGLE: 'Google 계정' },
  loading: '내 정보를 불러오는 중입니다.',
  loadFailed: '내 정보를 불러오지 못했습니다.',
  retry: '다시 시도',
  edit: '수정',
  save: '저장',
  cancel: '취소',
  saved: '닉네임을 변경했습니다.',
  /** network·timeout·2xx 형식 오류: 서버 반영 여부를 모른다(FE-D058 (4)). */
  unknown: '닉네임 변경 여부를 확인하지 못했습니다. 다시 저장하거나 새로고침해 확인해 주세요.',
  /** 5xx: 반영되지 않았다고 단정하지 않는다. */
  serverError: '일시적인 오류로 저장 결과를 확인하지 못했습니다. 잠시 후 새로고침해 확인하거나 다시 저장해 주세요.',
  renewed: '로그인 상태를 갱신했습니다. 다시 저장해 주세요.',
  csrfRetry: '보안 확인이 만료됐습니다. 다시 저장해 주세요.',
  rejected: '닉네임을 저장하지 못했습니다. 다시 시도해 주세요.',
} as const;
