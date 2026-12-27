// 자동 송출·시청 측정. 설치된 Chrome으로 POC 페이지를 열고 계획한 구간대로 송출한다.
//   node poc/recording/scripts/live.mjs '<JSON>'
//   { "name": "h264", "stream": "rec-h264", "codec": "video/H264", "view": true,
//     "plan": [{ "sec": 30 }, { "gap": 10 }, { "sec": 30, "width": 1280, "height": 720 }],
//     "usage": true (MediaMTX 컨테이너의 CPU·메모리도 기록),
//     "api": [{ "at": 10, "method": "POST", "path": "/v3/config/paths/add/live/rec-h264", "body": { "record": false } }] }
// 결과: data/results/<name>.json (구간별 시작·종료 시각, 1초 간격 통계, Control API 응답)
import { createRequire } from 'node:module';
import { spawn } from 'node:child_process';
import { readFileSync, mkdirSync, writeFileSync } from 'node:fs';
import { fileURLToPath } from 'node:url';

const root = new URL('../', import.meta.url);
const require = createRequire(new URL('../../frontend/package.json', root));
const { chromium } = require('playwright');

const env = Object.fromEntries(
  readFileSync(new URL('.env', root), 'utf8').split(/\r?\n/).filter((l) => /^POC_(LAN_IP|HTTPS_PORT)=/.test(l)).map((l) => l.split('=')),
);
const origin = `https://${env.POC_LAN_IP}:${env.POC_HTTPS_PORT}`;
const options = JSON.parse(process.argv[2]);
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

const browser = await chromium.launch({ channel: 'chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
const result = { options, chrome: browser.version(), startedAt: Date.now(), parts: [], samples: [], api: [], errors: [] };

// docker stats의 CPU는 코어 하나를 100%로 본 값이다.
const usage = options.usage ? spawn('docker', ['stats', '--format', '{{.CPUPerc}} {{.MemUsage}} {{.BlockIO}}', 'yhs-recording-poc-mediamtx-1']) : null;
result.usage = [];
usage?.stdout.on('data', (d) => {
  const line = String(d).replace(/\x1b\[[0-9;]*[A-Za-z]/g, '').trim().split('\n').at(-1);
  if (line) result.usage.push({ t: Date.now(), line });
});

async function open(page) {
  // 송출과 시청을 다른 창으로 나눠 화면 갱신이 서로 멈추지 않게 한다.
  const context = await browser.newContext({ ignoreHTTPSErrors: true, viewport: { width: 1920, height: 1080 } });
  const p = await context.newPage();
  p.on('pageerror', (e) => result.errors.push(String(e)));
  await p.goto(`${origin}/auto/${page}.html`);
  await p.waitForFunction(() => window.poc);
  return p;
}

for (const { at, method, path, body } of options.api ?? []) {
  setTimeout(async () => {
    try {
      const res = await fetch(`http://127.0.0.1:9998${path}`, { method, body: body && JSON.stringify(body), signal: AbortSignal.timeout(5000) });
      result.api.push({ at: Date.now(), method, path, body, status: res.status, response: (await res.text()).slice(0, 300) });
    } catch (e) {
      result.api.push({ at: Date.now(), method, path, error: String(e) });
    }
  }, at * 1000);
}

try {
  const publisher = await open('publish');
  let viewer;
  for (const part of options.plan) {
    if (part.gap) {
      await sleep(part.gap * 1000);
      continue;
    }
    const { stream, codec } = options;
    await publisher.evaluate((o) => window.poc.start(o), { stream, codec, width: part.width ?? 1920, height: part.height ?? 1080, hint: part.hint ?? options.hint });
    const from = Date.now();
    if (options.view) {
      await sleep(1500);
      viewer ??= await open('play');
      await viewer.evaluate((o) => window.poc.start(o), { stream });
    }
    while (Date.now() < from + part.sec * 1000) {
      await sleep(1000);
      result.samples.push({ t: Date.now(), out: await publisher.evaluate(() => window.poc.stats()),
        in: options.view ? await viewer.evaluate(() => window.poc.stats()) : null });
    }
    if (options.view) await viewer.evaluate(() => window.poc.stop());
    await publisher.evaluate(() => window.poc.stop());
    result.parts.push({ from, to: Date.now() });
  }
} catch (e) {
  result.errors.push(String(e));
} finally {
  usage?.kill();
  await browser.close();
  mkdirSync(new URL('data/results/', root), { recursive: true });
  writeFileSync(fileURLToPath(new URL(`data/results/${options.name}.json`, root)), JSON.stringify(result));
}
const last = result.samples.at(-1);
console.log(JSON.stringify({ name: options.name, chrome: result.chrome, parts: result.parts.length, samples: result.samples.length,
  out: last?.out, in: last?.in && { ...last.in, delays: last.in.delays.length }, api: result.api, errors: result.errors }));
process.exit(result.errors.length ? 1 : 0);
