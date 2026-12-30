import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { createReadyBroadcast } from './support/broadcasts';
import { applyBroadcastState, insertPublishedRecording } from './support/dbFixture';
import { logInToApp } from './support/session';

const STORAGE = 'https://replay.e2e.test';
const VIDEO_SECONDS = 40;
const SEEK_TO = 10;
/** 위치 비교의 허용 오차(초). 브라우저가 currentTime을 갱신하는 간격과 탐색의 반올림을 덮는다. */
const POSITION_TOLERANCE = 0.5;

/**
 * 재생 URL 응답과 Storage만 대역이다. 첫 URL은 6초 뒤에 선제 갱신할 때가 되고(만료 5분 전), 그다음은 1시간이다.
 * 영상은 FFmpeg로 만든 H.264+AAC 시험 영상(replay.mp4)이고 Range 요청에 206으로 답한다.
 * 두 번째 URL은 탐색한 위치(10초)를 지나 재생되는 것을 확인한 뒤에 돌려준다. 느린 환경에서 재생 전에 교체되지 않게 한다. beforeSwap은 돌려주기 직전의 재생 상태다.
 */
async function stubStorage(context: BrowserContext, file: Buffer): Promise<{ issued: () => number; beforeSwap: () => Playback }> {
  let issued = 0;
  let before: Playback | null = null;
  await context.route('**/api/v1/recordings/*/playback', async (route) => {
    issued += 1;
    if (issued === 2) {
      const page = route.request().frame().page();
      await expect.poll(async () => (await playback(page)).currentTime, { timeout: 20_000 }).toBeGreaterThan(SEEK_TO + 0.5);
      before = await playback(page);
    }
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
  return {
    issued: () => issued,
    beforeSwap: () => {
      if (before === null) throw new Error('두 번째 URL을 발급하지 않았다');
      return before;
    },
  };
}

interface Playback {
  currentTime: number;
  source: string;
  paused: boolean;
  playbackRate: number;
  readyState: number;
  /** 재생 상태를 읽은 순간의 페이지 시계(ms). */
  at: number;
}

const player = (page: Page) => page.getByLabel('다시보기 영상');
const playback = (page: Page): Promise<Playback> =>
  player(page).evaluate((element) => {
    const { currentTime, currentSrc, paused, playbackRate, readyState } = element as HTMLVideoElement;
    return { currentTime, source: currentSrc === '' ? '' : new URL(currentSrc).pathname, paused, playbackRate, readyState, at: performance.now() };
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
    const { issued, beforeSwap } = await stubStorage(viewer, file);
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
      await player(page).evaluate(async (element, seconds) => {
        const video = element as HTMLVideoElement;
        video.currentTime = seconds;
        await video.play();
      }, SEEK_TO);
      // 교체한 영상이 재생할 수 있게 된 바로 그때의 상태를 쓴다. 나중에 다시 읽으면 그동안의 재생이 되감김을 가린다
      let after = await playback(page);
      await expect
        .poll(
          async () => {
            after = await playback(page);
            return after.source === '/2.mp4' && after.readyState > 2;
          },
          { timeout: 20_000, intervals: [50] },
        )
        .toBe(true);
      expect(after).toMatchObject({ paused: false, playbackRate: 1.5 });
      // 되감기지 않았고, 그동안 같은 배속으로 쉬지 않고 재생했을 때보다 더 나아가지도 않았다. 불러오느라 멈춘 시간은 위치를 늦출 뿐이라 느린 환경에서도 성립한다
      const before = beforeSwap();
      expect(after.currentTime).toBeGreaterThanOrEqual(before.currentTime - POSITION_TOLERANCE);
      expect(after.currentTime).toBeLessThanOrEqual(before.currentTime + ((after.at - before.at) / 1000) * before.playbackRate + POSITION_TOLERANCE);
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

    await test.step('볼 수 없게 된 다시보기는 영상을 숨기고 안내한다', async () => {
      await page.route('**/api/v1/recordings/*/playback', (route) =>
        route.fulfill({ status: 404, contentType: 'application/problem+json', body: JSON.stringify({ status: 404, code: 'RECORDING_NOT_FOUND' }) }),
      );
      await page.reload();
      await expect(page.getByRole('alert')).toHaveText('볼 수 없는 다시보기입니다.');
      await expect(player(page)).toBeAttached();
      await expect(player(page)).toBeHidden();
    });
  } finally {
    await viewer.close();
  }
});
