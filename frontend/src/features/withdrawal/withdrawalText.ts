import { COMMON_TEXT } from '../../shared/ui/commonText';

function clock(ms: number): string {
  const total = Math.max(0, Math.ceil(ms / 1000));
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, '0')}`;
}

/**
 * 회원 탈퇴 화면 문구(FE-D081~FE-D084). 원본은 test-spec FE-T075~FE-T077이다. 서버의 detail·title은 표시하지 않는다.
 * 탈퇴 결과 불명(unknown)과 인증 번호 발급 결과 불명(issueUnknown)은 다른 문구다(④ 보완 1).
 */
export const WITHDRAWAL_TEXT = {
  link: '회원 탈퇴',
  title: '회원 탈퇴',
  warnings: [
    '탈퇴하면 계정 정보가 즉시 익명화되고 되돌릴 수 없습니다.',
    '이 기기를 포함한 모든 기기에서 로그아웃됩니다.',
    '같은 이메일이나 Google 계정으로 다시 가입하면 새 회원이 됩니다.',
  ],
  agree: '위 내용을 확인했으며 회원 탈퇴에 동의합니다.',
  passwordLabel: '현재 비밀번호',
  passwordToggle: '현재 비밀번호 표시',
  otpLabel: '인증 번호',
  otpHint: '메일로 받은 4자리 숫자를 입력해 주세요.',
  issueOtp: '인증 번호 받기',
  reissueOtp: '인증 번호 다시 받기',
  reissueWait: (seconds: number) => `${seconds}초 뒤 다시 받기`,
  issuing: '보내는 중…',
  issued: '인증 번호를 보냈습니다. 메일을 확인해 주세요.',
  remaining: (ms: number) => `남은 시간 ${clock(ms)}`,
  expired: '인증 번호 유효 시간이 지났습니다. 인증 번호를 다시 받아 주세요.',
  submit: '회원 탈퇴',
  done: '회원 탈퇴가 완료되었습니다.',
  profileLoading: '회원 정보를 불러오는 중입니다.',
  profileLoadFailed: '회원 정보를 불러오지 못했습니다.',
  retryLoad: '다시 시도',
  backToMyInfo: '내 정보로 돌아가기',
  // 실패 안내
  /** 칸 오류가 있는 제출 실패의 오류 요약(FE-D028). 칸 옆 오류와 함께 보인다. */
  fieldSummary: '입력값을 확인해 주세요. 표시된 항목을 고친 뒤 다시 시도해 주세요.',
  retry: '회원 탈퇴를 하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  csrfUnavailable: COMMON_TEXT.csrfUnavailable,
  methodMismatch: '계정의 로그인 방식과 맞지 않는 확인 방식입니다. 화면을 새로 고친 뒤 다시 시도해 주세요.',
  passwordMismatch: '현재 비밀번호가 맞지 않습니다.',
  otpMismatch: '인증 번호가 일치하지 않습니다. 다시 입력해 주세요.',
  otpInvalid: '인증 번호가 만료됐거나 더 이상 사용할 수 없습니다.',
  lastAdmin: '마지막 관리자 계정은 탈퇴할 수 없습니다.',
  conflict: '다른 변경과 겹쳐 회원 탈퇴를 하지 못했습니다. 잠시 후 다시 시도해 주세요.',
  unavailable: '일시적으로 처리할 수 없습니다. 잠시 후 다시 시도해 주세요.',
  tooMany: COMMON_TEXT.tooMany,
  tooManyWithTime: COMMON_TEXT.tooManyWithTime,
  unknown: '탈퇴 처리 결과를 확인하지 못했습니다. 화면을 새로 고쳐 로그인 상태를 확인한 뒤 다시 시도해 주세요.',
  reissueNeeded: '인증 번호를 다시 받아 주세요.',
  issueRetry: '인증 번호를 보내지 못했습니다. 잠시 후 다시 시도해 주세요.',
  deliveryUnavailable: '인증 번호 메일을 보내지 못했습니다. 잠시 후 다시 받아 주세요.',
  issueUnknown: '인증 번호 발급 결과를 확인하지 못했습니다. 메일이 오지 않았다면 잠시 후 인증 번호를 다시 받아 주세요.',
} as const;
