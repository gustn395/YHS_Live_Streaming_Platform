import { randomBytes } from 'node:crypto';
import { expect, test, type Browser, type BrowserContext, type Page } from '@playwright/test';
import { createReadyBroadcast } from '../e2e/support/broadcasts';
import { logInToApp } from '../e2e/support/session';
import { expectReceivingMedia, inbound, kickPublisher, recordPeerConnections, sendingVideo } from './support/media';
import { openCameraStudio, startBroadcast } from './support/studio';

/**
 * 송출 코덱 실미디어 E2E(RC-FE-01, FE-T129, FE-D246). 설치된 Chrome과 실제 MediaMTX로 확인한다.
 * 실제 송출 코덱은 브라우저 통계로 직접 읽어 화면의 안내와 따로 판정한다. `getStats`는 가짜로 만들지 않는다.
 */

/** 자동 녹화·공개 안내(FE-D252). 녹화 불가 안내가 없을 때만 보인다. */
const POLICY = '방송은 자동으로 녹화되며, 녹화본은 처리 완료 후 누구나 볼 수 있는 다시보기로 공개됩니다. 상황에 따라 녹화되지 않거나 일부만 녹화될 수 있습니다.';
const NOTICE_BEFORE = '이 브라우저는 녹화에 필요한 영상 형식(H.264)을 지원하지 않아 여기서 송출하는 영상은 녹화할 수 없습니다. 실시간 방송은 할 수 있습니다.';
const NOTICE_AFTER = '지금 송출하는 영상은 녹화할 수 없는 형식입니다. 실시간 방송은 계속됩니다.';

/** 화면에 보이는 녹화 관련 문구 전부. 긍정적인 안내가 생겨도 여기서 드러난다. */
const recordingTexts = (page: Page) => page.getByText(/녹화/);

/** H264로 송출할 수 있는 화면: 자동 녹화·공개 안내가 보이고, 시작 전과 연결 후의 녹화 불가 안내는 둘 다 없다. */
async function expectRecordable(page: Page): Promise<void> {
  await expect(page.getByText(POLICY, { exact: true })).toBeVisible();
  await expect(page.getByText(NOTICE_BEFORE, { exact: true })).toHaveCount(0);
  await expect(page.getByText(NOTICE_AFTER, { exact: true })).toHaveCount(0);
}

let contexts: BrowserContext[] = [];
let studio: Page | undefined;
/** 방송을 화면에서 끝낸다. 본문이 중간에 실패해도 LIVE 방송과 연결을 남기지 않는다. */
test.afterEach(async () => {
  const end = studio?.getByRole('button', { name: '방송 종료' });
  if (end !== undefined && (await end.isVisible().catch(() => false))) {
    await end.click({ timeout: 5_000 }).catch(() => undefined);
    await studio?.getByRole('button', { name: '종료하기' }).click({ timeout: 5_000 }).catch(() => undefined);
    await studio?.getByText('방송 상태: 방송 종료').waitFor({ timeout: 10_000 }).catch(() => undefined);
  }
  studio = undefined;
  await Promise.allSettled(contexts.map((context) => context.close()));
  contexts = [];
});

async function open(browser: Browser): Promise<BrowserContext> {
  const context = await browser.newContext();
  contexts.push(context);
  await recordPeerConnections(context);
  return context;
}

/** 카메라 방송 화면에서 카메라·마이크까지 켠다. */
async function prepare(context: BrowserContext): Promise<{ page: Page; id: number }> {
  const page = await context.newPage();
  studio = page;
  await logInToApp(page);
  const id = await createReadyBroadcast(page, `E2E-CODEC-${randomBytes(4).toString('hex')}`);
  await openCameraStudio(page, id);
  return { page, id };
}

/** 시청 화면의 video가 실제로 재생되는지: 영상 크기가 있고 재생 시각이 앞으로 간다. */
async function expectPlaying(viewer: Page): Promise<void> {
  const video = viewer.getByRole('region', { name: '방송 영상' }).locator('video');
  const read = () => video.evaluate((v: HTMLVideoElement) => ({ time: v.currentTime, shown: v.videoWidth > 0 && !v.paused }));
  const before = await read();
  await expect.poll(async () => {
    const now = await read();
    return now.shown && now.time > before.time;
  }, '시청 화면의 영상 재생').toBe(true);
}

test('C-1 지원 브라우저는 H264로 송출하고, 재연결한 새 연결도 H264다', async ({ browser }) => {
  const { page, id } = await prepare(await open(browser));
  await expectRecordable(page);
  const streamPath = await startBroadcast(page);
  const first = await sendingVideo(page, '첫 송출');
  expect(first.mimeType).toBe('video/H264');

  const viewer = await (await open(browser)).newPage();
  await viewer.goto(`/broadcasts/${id}`);
  await expectReceivingMedia(viewer, '시청');
  await expectPlaying(viewer);
  await expectRecordable(page);

  const watched = await inbound(viewer);
  await kickPublisher(streamPath);
  const reconnect = page.getByRole('button', { name: '다시 연결' });
  await expect(reconnect).toBeEnabled({ timeout: 60_000 });
  await reconnect.click();
  const second = await sendingVideo(page, '재연결한 송출', first.peer);
  expect(second.mimeType).toBe('video/H264');
  await expect.poll(async () => (await inbound(viewer))?.peer ?? -1, { message: '새 시청 연결', timeout: 60_000 }).toBeGreaterThan(watched!.peer);
  await expectReceivingMedia(viewer, '복구한 시청');
  await expectPlaying(viewer);
  await expectRecordable(page);
});

test('C-2 H264를 지원하지 않는 브라우저도 다른 코덱으로 송출·시청되고 안내가 바뀐다', async ({ browser }) => {
  const context = await open(browser);
  // 송출 지원 목록에서 H264만 숨긴다. 순서 지정·협상·통계는 브라우저의 실제 동작이다
  await context.addInitScript(() => {
    const original = RTCRtpSender.getCapabilities.bind(RTCRtpSender);
    RTCRtpSender.getCapabilities = (kind) => {
      const capabilities = original(kind);
      return capabilities && { ...capabilities, codecs: capabilities.codecs.filter(({ mimeType }) => mimeType.toLowerCase() !== 'video/h264') };
    };
  });
  const { page, id } = await prepare(context);
  await expect(recordingTexts(page)).toHaveText([NOTICE_BEFORE]);
  await startBroadcast(page);
  const sending = await sendingVideo(page, '대체 코덱 송출');
  expect(sending.mimeType).toMatch(/^video\//);
  expect(sending.mimeType).not.toBe('video/H264');

  const viewer = await (await open(browser)).newPage();
  await viewer.goto(`/broadcasts/${id}`);
  await expectReceivingMedia(viewer, '대체 코덱 시청');
  await expectPlaying(viewer);
  await expect(recordingTexts(page)).toHaveText([NOTICE_AFTER]);
});
