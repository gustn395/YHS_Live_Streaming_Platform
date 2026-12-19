import os from 'node:os';
import path from 'node:path';
import { defineConfig, devices } from '@playwright/test';

/**
 * RF-01 FE 요청 횟수 기준선(docs/refactoring/decisions.md RF-D011 (3)). 일반 E2E(`e2e/`)·실미디어(`e2e-media/`)와 폴더·설정을 나눠
 * E2E CI에 들어가지 않는다. 실행: `npm run e2e:perf`.
 * Production Build(`npm run build` 결과)를 `vite preview`로 띄우고, API는 브라우저에서 가로채 고정 응답을 준다. Backend가 필요 없고
 * 같은 조건에서 화면이 보내는 요청 수만 센다. 결과는 OS 임시 폴더 yhs-e2e-perf/request-counts.md와 표준 출력에 남는다.
 */
const PORT = 4174;

export default defineConfig({
  testDir: './e2e-perf',
  testMatch: '**/*.spec.ts',
  outputDir: path.join(os.tmpdir(), 'yhs-e2e-perf', 'test-results'),
  workers: 1,
  fullyParallel: false,
  retries: 0,
  forbidOnly: true,
  timeout: 180_000,
  reporter: [['list']],
  webServer: {
    command: `npm run build && npx vite preview --host 127.0.0.1 --port ${PORT} --strictPort`,
    url: `http://127.0.0.1:${PORT}/`,
    reuseExistingServer: false,
    timeout: 300_000,
  },
  use: {
    baseURL: `http://127.0.0.1:${PORT}`,
    trace: 'off',
    screenshot: 'off',
    video: 'off',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
