const DEFAULT_MEDIA_PROXY_TARGET = 'https://localhost:8443';
const LOOPBACK_HOSTS = ['localhost', '127.0.0.1', '[::1]'];

/**
 * 개발 서버의 /live 프록시 설정(FE-D110 (2)). 대상은 WHIP·WHEP을 받는 Caddy다.
 * Caddy 내부 인증서 때문에 검증을 생략하지만, 송출 자격증명이 네트워크로 나가지 않는 loopback 대상에만 그렇게 한다.
 */
export function mediaProxy(configuredTarget: string | undefined) {
  const target = configuredTarget || DEFAULT_MEDIA_PROXY_TARGET;
  return { target, changeOrigin: true, secure: !LOOPBACK_HOSTS.includes(new URL(target).hostname) };
}
