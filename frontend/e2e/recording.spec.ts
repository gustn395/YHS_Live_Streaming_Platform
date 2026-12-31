import { randomBytes } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { fileURLToPath } from 'node:url';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { createReadyBroadcast } from './support/broadcasts';
import { applyBroadcastState, insertPublishedRecording, insertReplayChats } from './support/dbFixture';
import { logInToApp } from './support/session';

const STORAGE = 'https://replay.e2e.test';
const PLAYBACK_API = '**/api/v1/recordings/*/playback';
const VIDEO_SECONDS = 40;
const SEEK_TO = 10;
/** 영상 20초에서 40초 동안 송출이 끊겼다. */
const TIMELINE = [
  { videoStartMs: 0, videoEndMs: 20_000, startedAfterMs: 0 },
  { videoStartMs: 20_000, videoEndMs: 40_000, startedAfterMs: 60_000 },
];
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
  await context.route(PLAYBACK_API, async (route) => {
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

const chatLines = (page: Page) => page.getByRole('log', { name: '채팅 메시지' }).getByRole('listitem');
const memberIdOf = (page: Page) => page.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);

/** E2E-25 다시보기(FE-T130, FE-D251)와 그 채팅(FE-T132, FE-D257). 목록·상세·방송별 조회는 실제 Backend와 DB Fixture다. 실제 Storage 재생은 로컬에서 따로 확인한다. */
test('E2E-25 비로그인으로 목록과 종료된 방송에서 다시보기를 열어 채팅과 함께 재생하고, URL이 바뀌어도 이어서 본다', async ({ page: owner, browser }) => {
  test.setTimeout(90_000);
  const file = await readFile(fileURLToPath(new URL('./support/replay.mp4', import.meta.url)));
  const title = `E2E-RC-${randomBytes(4).toString('hex')}`;
  await logInToApp(owner);
  const ownerId = await memberIdOf(owner);
  const broadcastId = await createReadyBroadcast(owner, title);
  await applyBroadcastState({ broadcastId, ownerId, state: 'ENDED' });
  await insertPublishedRecording({ broadcastId, ownerId, durationMs: VIDEO_SECONDS * 1000, sizeBytes: file.length, timeline: TIMELINE });
  const donorContext = await browser.newContext();
  try {
    const donor = await donorContext.newPage();
    await logInToApp(donor);
    await insertReplayChats({
      broadcastId,
      messages: [
        { senderId: ownerId, afterMs: -5_000, content: '시작 전' },
        { senderId: ownerId, afterMs: 2_000, content: '탐색 앞' },
        { senderId: ownerId, afterMs: 10_300, content: '탐색 뒤' },
        { senderId: ownerId, afterMs: 45_000, content: '끊긴 동안' },
        { senderId: await memberIdOf(donor), afterMs: 62_000, content: '응원', amount: 5_000 },
      ],
    });
  } finally {
    await donorContext.close();
  }

  const viewer = await browser.newContext();
  try {
    const { issued, beforeSwap } = await stubStorage(viewer, file);
    const page = await viewer.newPage();
    let chatRequests = 0;
    page.on('request', (request) => {
      if (new URL(request.url()).pathname === `/api/v1/broadcasts/${broadcastId}/chats`) chatRequests += 1;
    });

    await test.step('첫 화면 → 목록 → 상세로 가고 자동으로 재생하지 않는다', async () => {
      await page.goto('/');
      await page.getByRole('link', { name: '다시보기' }).click();
      await expect(page.getByRole('listitem').filter({ hasText: title })).toContainText('0:40');
      await page.getByRole('link', { name: title }).click();
      await expect(page.getByRole('heading', { name: title })).toBeVisible();
      await expect.poll(async () => (await playback(page)).readyState).toBeGreaterThan(0);
      expect((await playback(page)).paused).toBe(true);
      // 방송 시작 전에 저장된 채팅은 0초에 있다
      await expect(chatLines(page)).toHaveText([/시작 전0:00$/]);
    });
    const loadedBy = chatRequests;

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

    await test.step('교체해도 채팅이 비거나 겹치지 않고, 끊긴 동안의 채팅은 다음 구간 시작에 나온다', async () => {
      await expect(chatLines(page)).toHaveText([/탐색 뒤0:10$/, /끊긴 동안0:20$/, /^후원 .+ 5,000원 응원 0:22$/], { timeout: 20_000 });
      expect((await playback(page)).currentTime).toBeGreaterThanOrEqual(22);
      await player(page).evaluate((element) => {
        const video = element as HTMLVideoElement;
        video.pause();
        video.currentTime = 1;
      });
      await expect(chatLines(page)).toHaveCount(0);
      // 모두 받아 둔 범위라 교체와 탐색 뒤에도 다시 조회하지 않았다
      expect(chatRequests).toBe(loadedBy);
    });

    await test.step('종료된 방송 상세에서 같은 다시보기로 간다', async () => {
      const address = new URL(page.url()).pathname;
      await page.goto(`/broadcasts/${broadcastId}`);
      await page.getByRole('link', { name: '다시보기 보러 가기' }).click();
      await expect(page).toHaveURL(address);
      await expect(page.getByRole('heading', { name: title })).toBeVisible();
    });

    await test.step('볼 수 없게 된 다시보기는 영상을 숨기고 안내한다', async () => {
      await page.route(PLAYBACK_API, (route) =>
        route.fulfill({ status: 404, contentType: 'application/problem+json', body: JSON.stringify({ status: 404, code: 'RECORDING_NOT_FOUND' }) }),
      );
      await page.reload();
      await expect(page.getByRole('alert')).toHaveText('볼 수 없는 다시보기입니다.');
      await expect(player(page)).toBeAttached();
      await expect(player(page)).toBeHidden();
    });

    // 이 녹화를 쓰는 검증은 모두 이 앞에 둔다. 삭제하면 되돌릴 수 없다(FE-D263 (2))
    await test.step('방송자는 방송 상세에서 상태를 확인하고 다시보기를 삭제한다', async () => {
      await owner.goto(`/broadcasts/${broadcastId}`);
      const area = owner.getByRole('region', { name: '다시보기' });
      await expect(area.getByText('공개됨', { exact: true })).toBeVisible();
      await expect(area.getByRole('link', { name: '다시보기 보러 가기' })).toBeVisible();
      await area.getByRole('button', { name: '다시보기 삭제' }).click();
      await area.getByRole('button', { name: '삭제', exact: true }).click();
      await expect(area.getByText('삭제된 다시보기입니다.')).toBeVisible();
      await expect(area.getByRole('link', { name: '다시보기 보러 가기' })).toHaveCount(0);
      // 화면이 아니라 서버의 상태인지 다시 읽어 확인한다
      await owner.reload();
      await expect(area.getByText('삭제된 다시보기입니다.')).toBeVisible();
      await expect(area.getByRole('button', { name: '다시보기 삭제' })).toHaveCount(0);
    });

    await test.step('삭제된 다시보기는 상세와 종료된 방송에서 볼 수 없다', async () => {
      const address = new URL(page.url()).pathname;
      await page.goto(`/broadcasts/${broadcastId}`);
      await expect(page.getByText('아직 볼 수 있는 다시보기가 없습니다.', { exact: false })).toBeVisible();
      await expect(page.getByRole('button', { name: '다시보기 삭제' })).toHaveCount(0);
      // 앞 단계의 재생 404 대역이 같은 안내를 띄우지 않게 풀고, 실제 상세 API가 볼 수 없음을 알리는지 본다
      await page.unroute(PLAYBACK_API);
      const detail = page.waitForResponse((response) => new URL(response.url()).pathname === `/api/v1${address}`);
      await page.goto(address);
      const missing = await detail;
      expect(missing.status()).toBe(404);
      expect(await missing.json()).toMatchObject({ code: 'RECORDING_NOT_FOUND' });
      await expect(page.getByRole('alert')).toHaveText('볼 수 없는 다시보기입니다.');
      await expect(player(page)).toHaveCount(0);
      // 불러오는 동안의 빈 화면으로 통과하지 않게 목록 응답을 받은 뒤에 본다
      const listed = page.waitForResponse((response) => new URL(response.url()).pathname === '/api/v1/recordings');
      await page.goto('/recordings');
      expect(JSON.stringify(await (await listed).json())).not.toContain(title);
      await expect(page.getByText('다시보기 목록을 불러오는 중입니다.')).toHaveCount(0);
      await expect(page.getByRole('link', { name: title })).toHaveCount(0);
    });
  } finally {
    await viewer.close();
  }
});
