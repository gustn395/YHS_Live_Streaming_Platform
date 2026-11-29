import { describe, expect, it } from 'vitest';
import { MESSAGES, validatePassword } from '../signup/signupValidation';
import { PASSWORD_TEXT } from './passwordText';
import { validateCurrentPassword, validateNewPassword } from './passwordValidation';

// FE-T067: 현재 비밀번호(필수, NFC code point 10~30, 공백 허용·trim 없음, 파생어·유출 검사 없음)와
// 새 비밀번호(가입 검증 재사용, 재설정은 아이디 없이). 규칙 원본은 MB-D026·FE-D033, 결정은 FE-D067.

describe('validateCurrentPassword', () => {
  it('빈 값은 필수 안내', () => {
    expect(validateCurrentPassword('')).toBe(PASSWORD_TEXT.currentRequired);
  });

  it.each([
    ['9자', 'a'.repeat(9), PASSWORD_TEXT.currentLength],
    ['10자', 'a'.repeat(10), null],
    ['30자', 'a'.repeat(30), null],
    ['31자', 'a'.repeat(31), PASSWORD_TEXT.currentLength],
  ])('%s', (_name, value, expected) => {
    expect(validateCurrentPassword(value)).toBe(expected);
  });

  it('NFC 뒤 code point로 센다(NFD 한글 10글자·이모지 10개는 10자)', () => {
    const nfd = '가'.normalize('NFD').repeat(10); // UTF-16 20, NFC code point 10
    expect(validateCurrentPassword(nfd)).toBeNull();
    expect(validateCurrentPassword('😀'.repeat(10))).toBeNull(); // UTF-16 20
    expect(validateCurrentPassword('😀'.repeat(9))).toBe(PASSWORD_TEXT.currentLength);
  });

  it('공백을 그대로 센다(trim하지 않는다): 앞뒤 공백을 빼면 9자인 값도 10자로 통과', () => {
    expect(validateCurrentPassword(' abcdefgh ')).toBeNull();
    expect(validateCurrentPassword('          ')).toBeNull();
  });

  it('아이디·서비스 이름 파생어 제한을 적용하지 않는다', () => {
    expect(validateCurrentPassword('yhslivestreaming')).toBeNull();
  });
});

describe('validateNewPassword', () => {
  it('변경(아이디 있음)은 가입 검증과 같다: 아이디 파생어를 막는다', () => {
    expect(validateNewPassword('tester0101tester', 'tester01')).toBe(validatePassword('tester0101tester', 'tester01'));
    expect(validateNewPassword('tester01!!!!', 'tester01')).toBe(MESSAGES.passwordContextWord);
  });

  it('재설정(아이디 없음)은 아이디 관련 검사만 빠지고 길이·서비스 이름 규칙은 그대로다', () => {
    expect(validateNewPassword('tester01!!!!', null)).toBeNull();
    expect(validateNewPassword('', null)).toBe(MESSAGES.passwordRequired);
    expect(validateNewPassword('a'.repeat(9), null)).toBe(MESSAGES.passwordTooShort);
    expect(validateNewPassword('a'.repeat(31), null)).toBe(MESSAGES.passwordTooLong);
    expect(validateNewPassword('yhslivestreaming', null)).toBe(MESSAGES.passwordContextWord);
  });

  it('가입 비밀번호 검증 회귀: 기존 함수의 결과가 바뀌지 않는다', () => {
    expect(validatePassword('', 'u')).toBe(MESSAGES.passwordRequired);
    expect(validatePassword('a'.repeat(10), 'tester01')).toBeNull();
    expect(validatePassword('yhs', '')).toBe(MESSAGES.passwordTooShort);
    expect(validatePassword('yhslivestreaming', '')).toBe(MESSAGES.passwordContextWord);
  });
});
