import { fileURLToPath } from 'node:url';
import react from '@vitejs/plugin-react';
import { loadEnv } from 'vite';
import { defineConfig } from 'vitest/config';
import { forbidTestModules } from './scripts/forbidTestModules.ts';
import { mediaProxy } from './scripts/mediaProxy.ts';
import { tossClientKey } from './scripts/tossClientKey.ts';

// .env·.env.example은 저장소 루트에 있다. FRONTEND_ 접두어 변수만 읽고 번들에는 넣지 않는다(FE-D002).
// 예외는 검사를 통과한 Toss 클라이언트 키 하나다(FE-D212).
const repoRoot = fileURLToPath(new URL('..', import.meta.url));
const DEFAULT_API_PROXY_TARGET = 'http://localhost:8080';

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, repoRoot, 'FRONTEND_');
  return {
    // forbidTestModules는 build에만 적용된다(FE-T015).
    // 테스트는 개발자의 .env 값과 관계없이 같은 결과를 내도록 키를 넣지 않는다.
    plugins: [react(), forbidTestModules(), ...(process.env.VITEST === undefined ? [tossClientKey(env.FRONTEND_TOSS_CLIENT_KEY)] : [])],
    ...(process.env.VITEST === undefined ? {} : { define: { __TOSS_CLIENT_KEY__: 'null' } }),
    server: {
      port: 5173,
      strictPort: true,
      // /manage: 관리 화면(JSP)도 Backend가 렌더링한다. 같은 출처로 써야 Backend의 302 /login이 React 화면에 닿는다(FE-D089 (3))
      proxy: {
        '/api': { target: env.FRONTEND_API_PROXY_TARGET || DEFAULT_API_PROXY_TARGET },
        '/live/': mediaProxy(env.FRONTEND_MEDIA_PROXY_TARGET),
        '^/manage(?:[/?]|$)': { target: env.FRONTEND_API_PROXY_TARGET || DEFAULT_API_PROXY_TARGET },
        // 채팅 WebSocket: 경로가 정확히 /ws/chat인 요청만 넘기고 Origin은 바꾸지 않는다(FE-D145, 실기기 Caddy와 같은 노출 범위)
        '^/ws/chat$': { target: env.FRONTEND_API_PROXY_TARGET || DEFAULT_API_PROXY_TARGET, ws: true },
      },
    },
    test: {
      environment: 'jsdom',
      setupFiles: ['./src/test/setup.ts'],
      // e2e/support의 단위 테스트(HIBP 스텁, FE-T040)도 여기서 돈다. Playwright는 *.spec.ts만 수집한다.
      include: ['src/**/*.test.{ts,tsx}', 'scripts/**/*.test.ts', 'e2e/support/**/*.test.ts'],
      restoreMocks: true,
    },
  };
});
