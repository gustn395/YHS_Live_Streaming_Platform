import os from 'node:os';
import path from 'node:path';
import { defineConfig, devices } from '@playwright/test';

/**
 * RF-01 FE 요청 횟수 기준선(docs/refactoring/decisions.md RF-D011 (3)). 일반 E2E(`e2e/`)·실미디어(`e2e-media/`)와 폴더·설정을 나눠
 * E2E CI에 들어가지 않는다. 실행: `npm run e2e:perf`.
 * Production Build(`npm run build` 결과)를 `vite preview`로 띄우고, 모든 시나리오가 실제 Backend에 붙는다(RF-D016). 먼저 측정 서버를
 * `./gradlew :app:perfBaseline --args="--serve=초 ..."`로 띄우고 그 출력의 포트·방송 ID를 환경변수로 넘긴다. 필요한 환경변수와 서버 실행 인자는
 * e2e-perf/requestCounting.ts 머리말이 원본이다. 환경변수가 없으면 시나리오를 건너뛴다. 보고서는 실행마다 globalSetup이 새로 만들고
 * OS 임시 폴더 yhs-e2e-perf/request-counts.md와 표준 출력에 남는다.
 */
const PORT = 4174;

export default defineConfig({
  testDir: './e2e-perf',
  testMatch: '**/*.spec.ts',
  globalSetup: './e2e-perf/globalSetup.ts',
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
