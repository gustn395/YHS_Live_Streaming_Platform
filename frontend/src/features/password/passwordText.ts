import { COMMON_TEXT } from '../../shared/ui/commonText';
import { PASSWORD_MAX, PASSWORD_MIN } from '../signup/signupValidation';

/**
 * 비밀번호 변경·재설정 화면 고정 문구(FE-D063~FE-D068). 서버의 detail·title은 표시하지 않는다(필드 오류 문구 제외).
 * 결정에 원문이 있는 문구(재설정 성공·변경 성공·결과 불명·최근 발급 링크)는 결정과 같게 둔다.
 */
export const PASSWORD_TEXT = {
  // 입력 칸
  email: '이메일',
  currentPassword: '현재 비밀번호',
  newPassword: '새 비밀번호',
  newPasswordConfirm: '새 비밀번호 확인',
  showCurrent: '현재 비밀번호 표시',
  showNew: '새 비밀번호 표시',
  showNewConfirm: '새 비밀번호 확인 표시',
  show: '표시',
  lengthHint: `${PASSWORD_MIN}~${PASSWORD_MAX}자, 공백도 쓸 수 있습니다`,
  /** 제출 실패 오류 요약(FE-D028). 개수를 넣지 않은 고정 문구라 입력 중에 바뀌지 않는다. */
  fieldSummary: '입력값을 확인해 주세요. 표시된 항목을 고친 뒤 다시 시도해 주세요.',
  currentRequired: '현재 비밀번호를 입력해 주세요.',
  currentLength: `현재 비밀번호는 ${PASSWORD_MIN}~${PASSWORD_MAX}자입니다.`,

  // 재설정 요청 화면
  requestTitle: '비밀번호 재설정',
  requestIntro: '가입한 이메일을 입력하면 비밀번호 재설정 링크를 보내 드립니다.',
  requestSubmit: '재설정 링크 받기',
  requestAccepted: '가입된 계정이면 입력한 이메일로 비밀번호 재설정 링크를 보냈습니다. 링크는 30분 동안 쓸 수 있습니다.',
  latestLinkOnly: '재설정 링크가 여러 개 발급된 경우 가장 최근에 발급된 링크만 사용할 수 있습니다.',
  requestUnknown: '요청 처리 결과를 확인하지 못했습니다. 몇 분 뒤에도 메일이 오지 않으면 다시 요청해 주세요.',
  requestNotSent: '요청을 보내지 못했습니다. 잠시 후 다시 시도해 주세요.',
  requestRejected: '요청을 처리하지 못했습니다. 입력한 이메일을 확인해 주세요.',

  // 재설정 확정 화면
  confirmTitle: '새 비밀번호 설정',
  confirmSubmit: '비밀번호 재설정',
  tokenMissing: '재설정 링크를 확인할 수 없습니다. 메일로 받은 링크를 다시 열어 주세요.',
  tokenMalformed: '재설정 링크가 올바르지 않습니다. 메일로 받은 링크를 다시 열거나 재설정을 다시 요청해 주세요.',
  tokenInvalid: '재설정 링크가 만료됐거나 이미 사용됐습니다. 비밀번호 재설정을 다시 요청해 주세요.',
  confirmUnknown: '처리 결과를 확인하지 못했습니다. 새 비밀번호로 로그인해 보고, 로그인할 수 없다면 비밀번호 재설정 링크를 다시 요청해 주세요.',
  resetDone: '비밀번호를 재설정했습니다. 새 비밀번호로 로그인하세요.',

  // 변경 화면
  changeTitle: '비밀번호 변경',
  changeSubmit: '비밀번호 변경',
  changeLink: '비밀번호 변경',
  changeDone: '비밀번호를 변경했습니다. 다른 기기에서는 다시 로그인해야 합니다.',
  changeUnknown: '비밀번호 변경 결과를 확인하지 못했습니다. 다시 시도하려면 처음부터 입력해 주세요. 현재 비밀번호가 맞지 않다고 나오면 방금 입력한 새 비밀번호가 이미 적용됐을 수 있습니다.',
  currentMismatch: '현재 비밀번호가 일치하지 않습니다.',
  googleAccount: 'Google 계정은 비밀번호를 쓰지 않아 비밀번호를 변경할 수 없습니다.',
  conflict: '다른 곳에서 비밀번호가 바뀌어 변경하지 못했습니다. 다시 시도해 주세요.',
  changeBlocked: '현재 비밀번호를 여러 번 잘못 입력해 잠시 비밀번호를 변경할 수 없습니다. 잠시 후 다시 시도해 주세요.',
  changeBlockedWithTime: (minutes: number) =>
    `현재 비밀번호를 여러 번 잘못 입력해 잠시 비밀번호를 변경할 수 없습니다. 약 ${minutes}분 뒤 다시 시도해 주세요.`,
  renewed: '로그인 상태를 갱신했습니다. 다시 시도해 주세요.',
  changeNotSent: '비밀번호를 변경하지 못했습니다. 다시 시도해 주세요.',
  profileLoading: '내 정보를 불러오는 중입니다.',
  profileLoadFailed: '내 정보를 불러오지 못했습니다.',
  retry: '다시 시도',
  backToMyInfo: '내 정보로 돌아가기',

  // 공통
  breached: '유출된 적이 있는 비밀번호라 쓸 수 없습니다. 다른 비밀번호를 입력해 주세요.',
  csrfRetry: '보안 확인이 만료됐습니다. 다시 시도해 주세요.',
  retryLater: '일시적인 문제로 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  notSent: '요청을 보내지 못했습니다. 다시 시도해 주세요.',
  rejected: '요청을 처리하지 못했습니다. 다시 시도해 주세요.',
  tooMany: COMMON_TEXT.tooMany,
  tooManyWithTime: COMMON_TEXT.tooManyWithTime,
  waiting: '잠시 후 다시 시도',
  submitting: '처리 중…',
  toLogin: '로그인 화면으로',
  toRequest: '재설정 다시 요청하기',
  forgotPassword: '비밀번호를 잊으셨나요?',
} as const;
