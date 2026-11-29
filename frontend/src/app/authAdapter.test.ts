import { describe, expect, it } from 'vitest';
import { createAppAuthAdapter } from './authAdapter';

// FE-T052: 운영 진입점은 실제 어댑터를 조립한다(FE-D045). 다른 어댑터를 고르는 환경변수 분기는 없다(FE-D005).
describe('createAppAuthAdapter', () => {
  it('인증 생명주기를 가진 실제 어댑터를 만든다', () => {
    const adapter = createAppAuthAdapter();
    expect(adapter.lifecycle).toBeDefined();
    expect(typeof adapter.initialize).toBe('function');
  });

  it('navigator.locks가 없어도(jsdom) 만들 수 있다(미지원 환경 규칙으로 동작)', () => {
    expect('locks' in navigator).toBe(false);
    expect(() => createAppAuthAdapter()).not.toThrow();
  });
});
