// @vitest-environment node
import { describe, expect, it } from 'vitest';
import { mediaProxy } from './mediaProxy.ts';

// FE-D110 (2): 개발 서버의 /live 프록시. Caddy 내부 인증서는 loopback 대상일 때만 검증을 생략한다.
describe('mediaProxy', () => {
  it('기본 대상은 로컬 Caddy다', () => {
    expect(mediaProxy(undefined)).toEqual({ target: 'https://localhost:8443', changeOrigin: true, secure: false });
    expect(mediaProxy('')).toEqual(mediaProxy(undefined));
  });

  it.each(['https://localhost:18443', 'https://127.0.0.1:8443', 'https://[::1]:8443'])('loopback %s는 인증서 검증을 생략한다', (target) => {
    expect(mediaProxy(target)).toEqual({ target, changeOrigin: true, secure: false });
  });

  it.each(['https://192.168.0.10:8443', 'https://localhost.evil.example', 'https://127.0.0.1.evil.example'])('%s는 인증서를 검증한다', (target) => {
    expect(mediaProxy(target).secure).toBe(true);
  });
});
