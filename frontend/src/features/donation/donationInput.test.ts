import { describe, expect, it } from 'vitest';
import { checkDonationAmount, checkDonationMessage } from './donationInput';

// FE-T115 (1): 서버(DN-D004, DN-D021)와 같은 입력 규칙. 최종 판정은 서버다.
describe('checkDonationAmount', () => {
  it.each([
    ['1000', 1000],
    ['1000000', 1_000_000],
    [' 5000 ', 5000],
    ['5,000', 5000],
    ['1,000,000', 1_000_000],
  ])('%j는 %d원이다', (raw, amount) => {
    expect(checkDonationAmount(raw)).toEqual({ amount, problem: null });
  });

  it.each([
    ['', 'blank'],
    ['  ', 'blank'],
    ['999', 'range'],
    ['0', 'range'],
    ['1000001', 'range'],
    ['99999999999999999999', 'range'],
    ['1000.5', 'notInteger'],
    ['-1000', 'notInteger'],
    ['1e4', 'notInteger'],
    ['5,00', 'notInteger'],
    ['1000원', 'notInteger'],
    ['１０００', 'notInteger'],
  ])('%j는 보내지 않는다(%s)', (raw, problem) => {
    expect(checkDonationAmount(raw)).toEqual({ amount: null, problem });
  });
});

describe('checkDonationMessage (DN-D021)', () => {
  it('앞뒤 공백을 지우고 코드 포인트로 길이를 센다', () => {
    expect(checkDonationMessage('  응원해요 😀 ')).toEqual({ message: '응원해요 😀', length: 6, problem: null });
  });

  it.each([[''], ['   '], ['\u3000\u2003'], ['\u200b\u2060'], [' \u200b '.repeat(200)]])('보이는 글자가 없는 %j는 메시지 없음이다', (raw) => {
    expect(checkDonationMessage(raw)).toMatchObject({ message: null, problem: null });
  });

  it('300 코드 포인트까지 받고 301은 거부한다', () => {
    expect(checkDonationMessage('😀'.repeat(300)).problem).toBeNull();
    expect(checkDonationMessage('😀'.repeat(301)).problem).toBe('tooLong');
  });

  it.each([['가\n나'], ['\n가'], ['가\t'], ['\u0000'], ['\u0085'], ['가\ud800'], ['\udc00나']])('제어 문자나 짝이 없는 surrogate가 든 %j는 거부한다', (raw) => {
    expect(checkDonationMessage(raw).problem).toBe('invalidCharacter');
  });

  it('Java strip()이 지우지 않는 NBSP는 남긴다. U+2028은 양끝에서만 지운다', () => {
    expect(checkDonationMessage('\u00a0가').message).toBe('\u00a0가');
    expect(checkDonationMessage('\u2028가\u2028나\u2028').message).toBe('가\u2028나');
  });
});
