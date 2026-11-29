import { PASSWORD_MAX, PASSWORD_MIN, validatePassword } from '../signup/signupValidation';
import { PASSWORD_TEXT } from './passwordText';

/**
 * 현재 비밀번호(FE-D067 (3)): 필수, NFC 뒤 code point 10~30자. 공백을 허용하고 trim하지 않는다.
 * 아이디·서비스 이름 파생어 제한과 유출 검사는 하지 않는다. Backend 계약(@NotNull)과 로그인 화면 검증은 그대로다.
 */
export function validateCurrentPassword(value: string): string | null {
  if (value === '') return PASSWORD_TEXT.currentRequired;
  const length = [...value.normalize('NFC')].length;
  return length < PASSWORD_MIN || length > PASSWORD_MAX ? PASSWORD_TEXT.currentLength : null;
}

/**
 * 새 비밀번호(FE-D067 (2)): 가입 검증을 그대로 쓴다. 재설정은 아이디를 모르므로(null) 아이디 관련 검사만 빠지고
 * 길이·서비스 이름 규칙은 남는다. 유출 여부와 나머지는 서버가 판정한다.
 */
export function validateNewPassword(value: string, username: string | null): string | null {
  return validatePassword(value, username ?? '');
}
