import { afterEach, describe, expect, it } from 'vitest';
import { clearResetFragment, readResetToken } from './resetToken';

// FE-T063: fragment 토큰 읽기·주소 정리(FE-D064 (1)·(3)). Backend 형식 `[A-Za-z0-9_-]{43}`(RandomTokens).

const TOKEN = 'q3k5Y1mQ8e2Xr9WbVt0LcN4hJ6sAzUoPiK7gD1fE2rT';

describe('readResetToken', () => {
  it('정확한 43자 Base64url 토큰을 읽는다', () => {
    expect(readResetToken(`#token=${TOKEN}`)).toEqual({ kind: 'token', token: TOKEN });
    expect(readResetToken('#token=' + '-_'.repeat(21) + 'A')).toMatchObject({ kind: 'token' });
  });

  it.each([['빈 문자열', ''], ['# 만', '#'], ['다른 키만', '#foo=bar']])('%s이면 누락', (_name, hash) => {
    expect(readResetToken(hash)).toEqual({ kind: 'missing' });
  });

  it.each([
    ['42자', `#token=${TOKEN.slice(1)}`],
    ['44자', `#token=${TOKEN}A`],
    ['Base64 패딩·+·/', `#token=${TOKEN.slice(0, 41)}+/`],
    ['퍼센트 인코딩', `#token=${TOKEN.slice(0, 40)}%41A`],
    ['빈 값', '#token='],
    ['= 없음', '#token'],
    ['중복 토큰(모호)', `#token=${TOKEN}&token=${TOKEN}`],
    ['다른 키가 섞임', `#token=${TOKEN}&x=1`],
    ['공백', `#token=${TOKEN.slice(0, 42)} `],
  ])('%s이면 형식 오류', (_name, hash) => {
    expect(readResetToken(hash)).toEqual({ kind: 'malformed' });
  });
});

describe('clearResetFragment', () => {
  afterEach(() => window.history.replaceState(null, '', '/'));

  it('fragment만 지우고 경로·쿼리와 기존 history.state를 그대로 둔다', () => {
    const state = { usr: null, key: 'k1', idx: 3 };
    window.history.replaceState(state, '', `/password-reset?x=1#token=${TOKEN}`);
    clearResetFragment();
    expect(window.location.pathname).toBe('/password-reset');
    expect(window.location.search).toBe('?x=1');
    expect(window.location.hash).toBe('');
    expect(window.history.state).toEqual(state);
    expect(JSON.stringify(window.history.state)).not.toContain(TOKEN);
  });

  it('fragment가 없으면 기록을 건드리지 않는다(여러 번 불러도 같다)', () => {
    window.history.replaceState({ key: 'k2' }, '', '/password-reset');
    const before = window.history.length;
    clearResetFragment();
    clearResetFragment();
    expect(window.history.state).toEqual({ key: 'k2' });
    expect(window.history.length).toBe(before);
  });
});
