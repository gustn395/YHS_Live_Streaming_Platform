// 서명 URL을 브라우저 <video>로 재생한다. 표준 입력: { origin, short(곧 만료), long, fail? }
// 확인: 재생, 앞뒤 탐색, 만료 뒤 탐색 실패, 새 URL로 같은 위치 복구. 출력에는 URL 쿼리를 남기지 않는다.
import { createRequire } from 'node:module';
import { readFileSync } from 'node:fs';

const root = new URL('../', import.meta.url);
const { chromium } = createRequire(new URL('../../frontend/package.json', root))('playwright');
const job = JSON.parse(readFileSync(0, 'utf8'));
const redact = (text) => String(text).replace(/\?[^\s"'<>)]+/g, '?<redacted>');

let browser;
try {
  browser = await chromium.launch({ channel: 'chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
  const page = await (await browser.newContext({ ignoreHTTPSErrors: true })).newPage();
  const requests = [];
  page.on('response', (r) => { if (r.url().includes('X-Amz-')) requests.push([r.status(), r.request().headers().range ?? null]); });
  if (job.fail) await page.goto(job.short.replace(/:\d+\//, ':9/'), { timeout: 5000 });
  await page.goto(`${job.origin}/auto/video.html`);
  const result = await page.evaluate((o) => window.poc.check(o), { short: job.short, long: job.long, waitMs: 15000 });
  const statuses = {};
  for (const [status, range] of requests) statuses[`${status}${range ? ' range' : ''}`] = (statuses[`${status}${range ? ' range' : ''}`] ?? 0) + 1;
  console.log(JSON.stringify({ ...result, responses: statuses }));
} catch (e) {
  console.error(redact(e?.stack ?? e));
  process.exitCode = 1;
} finally {
  await browser?.close();
}
