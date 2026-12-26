// 로컬 MP4를 Range 지원 HTTP로 열어 설치된 Chrome의 <video>로 탐색·재생한다.
//   node scripts/inspect.mjs data/merged/a.mp4 [위치(초)...]   위치를 비우면 고르게 8곳
import { createRequire } from 'node:module';
import { createServer } from 'node:http';
import { createReadStream, readFileSync, statSync, writeFileSync } from 'node:fs';
import { basename } from 'node:path';

const root = new URL('../', import.meta.url);
const { chromium } = createRequire(new URL('../../frontend/package.json', root))('playwright');
const [file, ...points] = process.argv.slice(2);
const size = statSync(file).size;
const server = createServer((req, res) => {
  if (req.url === '/') return res.setHeader('Content-Type', 'text/html').end(readFileSync(new URL('web/video.html', root)));
  if (req.url !== '/v.mp4') return res.writeHead(404).end();
  const range = /bytes=(\d+)-(\d*)/.exec(req.headers.range ?? '');
  const start = range ? Number(range[1]) : 0;
  const end = range?.[2] ? Number(range[2]) : size - 1;
  res.writeHead(range ? 206 : 200, { 'Content-Type': 'video/mp4', 'Accept-Ranges': 'bytes', 'Content-Length': end - start + 1, ...(range && { 'Content-Range': `bytes ${start}-${end}/${size}` }) });
  const body = createReadStream(file, { start, end });
  res.on('close', () => body.destroy());
  return body.pipe(res);
});
await new Promise((r) => server.listen(0, '127.0.0.1', r));
const browser = await chromium.launch({ channel: 'chrome', args: ['--autoplay-policy=no-user-gesture-required'] });
try {
  const page = await browser.newPage();
  const url = `http://127.0.0.1:${server.address().port}/`;
  await page.goto(url);
  const duration = await page.evaluate(async (u) => { document.getElementById('v').src = u; await new Promise((r) => { const v = document.getElementById('v'); v.onloadedmetadata = r; v.onerror = r; }); return document.getElementById('v').duration; }, `${url}v.mp4`);
  const at = points.length ? points.map(Number) : [...Array(8)].map((_, i) => (duration * (i + 0.5)) / 8);
  const result = await page.evaluate((o) => window.poc.inspect(o), { url: `${url}v.mp4`, points: at });
  writeFileSync(new URL(`data/results/inspect-${basename(file)}.json`, root), JSON.stringify(result));
  console.log(basename(file), 'load', result.load, 'duration', result.duration);
  for (const s of result.seeks) console.log(JSON.stringify(s));
} finally {
  await browser.close();
  server.close();
}
