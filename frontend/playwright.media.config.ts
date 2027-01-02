import os from 'node:os';
import path from 'node:path';
import { defineConfig, devices } from '@playwright/test';

/** 송출 코덱과 녹화는 H.264 인코더가 없는 번들 Chromium이 아니라 설치된 Chrome으로 확인한다(FE-D246 (1), FE-D265). */
const NEEDS_CHROME = ['**/publishCodec.spec.ts', '**/recording.spec.ts'];

/**
 * Streaming과 Recording의 실미디어 E2E(FE-D138, FE-D265). 일반 E2E(playwright.config.ts, `e2e/`)와 폴더·설정을 나눠 일반 수집과 E2E CI에 들어가지 않는다.
 * 실행: `npm run e2e:media`. 일반 E2E 서버 묶음에 MediaMTX·Caddy와 Control API 값이 더 필요하다(docs/frontend/streaming/test-spec.md 3장).
 * 녹화 시나리오는 Storage·녹화 폴더·Toss 스텁도 필요하다(docs/frontend/recording/test-spec.md 3장).
 * 송출 자격증명·세션 주소·쿠키가 남지 않도록 trace·스크린샷·영상을 만들지 않고 list 출력만 쓴다.
 */
export default defineConfig({
  testDir: './e2e-media',
  testMatch: '**/*.spec.ts',
  outputDir: path.join(os.tmpdir(), 'yhs-e2e-media', 'test-results'),
  // 일반 E2E와 같은 기동 점검(Frontend·Backend·Mailpit·가짜 OIDC 공급자)을 쓴다
  globalSetup: './e2e/globalSetup.ts',
  workers: 1,
  fullyParallel: false,
  retries: 0,
  forbidOnly: true,
  // 송출·시청·끊김·재연결·종료를 한 흐름으로 확인한다(끊김 감지와 시청자 수 갱신에 수십 초가 걸린다)
  timeout: 300_000,
  expect: { timeout: 30_000 },
  reporter: [['list']],
  use: {
    baseURL: process.env.E2E_BASE_URL,
    trace: 'off',
    screenshot: 'off',
    video: 'off',
    permissions: ['camera', 'microphone'],
    launchOptions: {
      args: [
        // 실제 장치 대신 Chrome 가짜 카메라(움직이는 영상)·마이크(주기적인 소리)를 쓰고 권한 창을 띄우지 않는다
        '--use-fake-device-for-media-stream',
        '--use-fake-ui-for-media-stream',
        // 시청 화면의 소리 재생을 막지 않는다(자동재생 제한 대응은 Vitest와 ST-FE-04 실측이 확인했다)
        '--autoplay-policy=no-user-gesture-required',
      ],
    },
  },
  projects: [
    { name: 'chromium', testIgnore: NEEDS_CHROME, use: { ...devices['Desktop Chrome'] } },
    { name: 'chrome', testMatch: NEEDS_CHROME, use: { ...devices['Desktop Chrome'], channel: 'chrome' } },
  ],
});
