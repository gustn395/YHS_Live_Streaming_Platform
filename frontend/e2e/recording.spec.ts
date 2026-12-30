import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { createReadyBroadcast } from './support/broadcasts';
import { applyBroadcastState, insertPublishedRecording } from './support/dbFixture';
import { logInToApp } from './support/session';

const STORAGE = 'https://replay.e2e.test';
const VIDEO_SECONDS = 40;

/**
 * 재생 URL 응답과 Storage만 대역이다. 첫 URL은 6초 뒤에 선제 갱신할 때가 되고(만료 5분 전), 그다음은 1시간이다.
 * 영상은 FFmpeg로 만든 H.264+AAC 시험 영상(replay.mp4)이고 Range 요청에 206으로 답한다.
 */
async function stubStorage(context: BrowserContext, file: Buffer): Promise<{ issued: () => number }> {
  let issued = 0;
  await context.route('**/api/v1/recordings/*/playback', (route) => {
    issued += 1;
    const lifetime = issued === 1 ? 5 * 60_000 + 6_000 : 3_600_000;
    return route.fulfill({ json: { url: `${STORAGE}/${issued}.mp4?sig=e2e`, expiresAt: new Date(Date.now() + lifetime).toISOString() } });
  });
  await context.route(`${STORAGE}/**`, (route) => {
    const range = /^bytes=(\d+)-(\d*)$/.exec(route.request().headers()['range'] ?? '');
    const start = Number(range?.[1] ?? 0);
    const end = range?.[2] ? Math.min(Number(range[2]), file.length - 1) : file.length - 1;
    return route.fulfill({
      status: range === null ? 200 : 206,
      headers: { 'Content-Type': 'video/mp4', 'Accept-Ranges': 'bytes', ...(range === null ? {} : { 'Content-Range': `bytes ${start}-${end}/${file.length}` }) },
      body: file.subarray(start, end + 1),
    });
  });
  return { issued: () => issued };
}

const player = (page: Page) => page.getByLabel('다시보기 영상');
const playback = (page: Page) =>
  player(page).evaluate((element) => {
    const { currentTime, currentSrc, paused, playbackRate, readyState } = element as HTMLVideoElement;
    return { currentTime, source: new URL(currentSrc).pathname, paused, playbackRate, readyState };
  });

/** E2E-25 다시보기(FE-T130, FE-D251). 목록·상세·방송별 조회는 실제 Backend와 DB Fixture다. 실제 Storage 재생은 로컬에서 따로 확인한다. */
test('E2E-25 비로그인으로 목록과 종료된 방송에서 다시보기를 열어 재생하고, URL이 바뀌어도 이어서 본다', async ({ page: owner, browser }) => {
  test.setTimeout(60_000);
  const file = await readFile(fileURLToPath(new URL('./support/replay.mp4', import.meta.url)));
  const title = `E2E-RC-${randomBytes(4).toString('hex')}`;
  await logInToApp(owner);
  const ownerId = await owner.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);
  const broadcastId = await createReadyBroadcast(owner, title);
  await applyBroadcastState({ broadcastId, ownerId, state: 'ENDED' });
  await insertPublishedRecording({ broadcastId, ownerId, durationMs: VIDEO_SECONDS * 1000, sizeBytes: file.length });

  const viewer = await browser.newContext();
  try {
    const { issued } = await stubStorage(viewer, file);
    const page = await viewer.newPage();

    await test.step('첫 화면 → 목록 → 상세로 가고 자동으로 재생하지 않는다', async () => {
      await page.goto('/');
      await page.getByRole('link', { name: '다시보기' }).click();
      await expect(page.getByRole('listitem').filter({ hasText: title })).toContainText('0:40');
      await page.getByRole('link', { name: title }).click();
      await expect(page.getByRole('heading', { name: title })).toBeVisible();
      await expect.poll(async () => (await playback(page)).readyState).toBeGreaterThan(0);
      expect((await playback(page)).paused).toBe(true);
    });

    await test.step('탐색하고 1.5배로 재생하다가 URL이 바뀌어도 위치·배속·재생이 이어진다', async () => {
      await page.getByLabel('재생 속도').selectOption('1.5');
      await player(page).evaluate(async (element) => {
        const video = element as HTMLVideoElement;
        video.currentTime = 10;
        await video.play();
      });
      await expect.poll(async () => (await playback(page)).source, { timeout: 15_000 }).toBe('/2.mp4');
      await expect.poll(async () => (await playback(page)).readyState).toBeGreaterThan(2);
      const after = await playback(page);
      expect(after).toMatchObject({ paused: false, playbackRate: 1.5 });
      expect(after.currentTime).toBeGreaterThan(10);
      await expect.poll(async () => (await playback(page)).currentTime).toBeGreaterThan(after.currentTime + 1);
      expect(issued()).toBe(2);
    });

    await test.step('종료된 방송 상세에서 같은 다시보기로 간다', async () => {
      const address = new URL(page.url()).pathname;
      await page.goto(`/broadcasts/${broadcastId}`);
      await page.getByRole('link', { name: '다시보기 보러 가기' }).click();
      await expect(page).toHaveURL(address);
      await expect(page.getByRole('heading', { name: title })).toBeVisible();
    });
  } finally {
    await viewer.close();
  }
});
