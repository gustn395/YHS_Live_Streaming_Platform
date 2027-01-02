import { randomBytes } from 'node:crypto';
import { expect, test, type BrowserContext, type Page } from '@playwright/test';
import { createReadyBroadcast } from '../e2e/support/broadcasts';
import { readRecordingStage } from '../e2e/support/dbFixture';
import { readTossStubUrl } from '../e2e/support/env';
import { waitForObjectRemoval, waitForPublished, type RecordingState } from '../e2e/support/recordingWait';
import { logInToApp } from '../e2e/support/session';
import type { Received } from '../e2e/support/tossStub';
import { stubTossWidget } from '../e2e/support/tossWidgetStub';
import { chatInput, sendTypedChat } from './support/interaction';
import { kickPublisher, recordPeerConnections, sendingVideo } from './support/media';
import { expectPlayingFrom, firstShownAt, getJson, openRecordingList, pause, playback, probeObject, readOk, replayLines, sectionAfterGap, seekPaused, sendMoreFrames, shownPosition, type Section } from './support/recording';
import { openCameraStudio, startBroadcast } from './support/studio';

/**
 * Recording 통합 E2E(RC-FE-05, FE-T133 (1), FE-D265). 실제 송출이 끊겼다가 이어지고, 녹화·병합·업로드·공개를 거쳐 다시보기와 Chat Replay로
 * 보이고, 삭제된다. 결과를 DB에 넣지 않는다. 대역은 Toss뿐이다. DB는 실패했을 때 멈춘 단계를 알리려고 읽기만 한다.
 * 녹화에는 H.264가 필요해 설치된 Chrome으로 송출한다. Storage는 로컬 SeaweedFS이며 R2와 실기기는 수동 회귀가 맡는다(FE-D266, FE-D267).
 */

/** 방송 종료부터 공개까지의 상한. 10초 주기 작업이 이어지고, 완료 Hook이 오지 않으면 마감 확인에 30초가 더 걸린다. */
const PUBLISH_LIMIT_MS = 300_000;
const REMOVAL_LIMIT_MS = 120_000;
/** 재연결 기한에서 재연결에 남겨 두는 시간. 중단 중의 후원은 그 전에 끝나야 한다. */
const RECONNECT_RESERVE_MS = 60_000;
/** 구간마다 보낼 영상. 탐색과 경계를 확인할 만큼이면 된다. */
const SECTION_FRAMES = 300;
/**
 * 채팅이 제 위치보다 늦게 보여도 되는 폭(1배속). 이어서 재생하는 동안 화면은 영상의 timeupdate에서 채팅을 갱신하고 그 간격은 길어야 250ms다(HTML 표준).
 * 여기에 이벤트 지연과 그리기·관찰(한 프레임, 약 17ms)의 몫으로 한 간격을 더한다. 실기기 동기화 기준 2초(FE-D268)와는 다른 값이다.
 */
const SHOWN_LATE_LIMIT_SECONDS = 0.25 * 2;

interface Broadcast {
  status: string;
  reconnectDeadlineAt: string | null;
  endedAt: string | null;
}
interface ChatMessage {
  messageId: number;
  messageType: string;
  content: string | null;
  createdAt: string;
}

let contexts: BrowserContext[] = [];
let studio: Page | undefined;
/** 본문이 중간에 실패해도 방송을 끝내고 연결을 닫는다. 제한 시간을 넘기면 본문의 finally는 실행되지 않는다. */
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

async function receivedByStub(): Promise<Received> {
  return (await (await fetch(`${readTossStubUrl()}/received`, { signal: AbortSignal.timeout(5_000) })).json()) as Received;
}

/** LIVE일 때 주문을 만들고 첫 결제를 취소해 결제되지 않은 채로 둔다. 중단 중에는 새 주문을 만들 수 없다. */
async function leaveUnpaidOrder(page: Page, broadcastId: number, amount: number, message: string): Promise<string> {
  await page.goto(`/app/broadcasts/${broadcastId}/donation`);
  await page.getByLabel('후원 금액(원)').fill(String(amount));
  await page.getByLabel('응원 메시지(선택)').fill(message);
  const created = page.waitForResponse((r) => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/v1/donations/orders');
  await page.getByRole('button', { name: '다음' }).click();
  const { orderId } = (await (await created).json()) as { orderId: string };
  await page.getByRole('button', { name: '결제하기', exact: true }).click();
  await expect(page.getByRole('heading', { name: '결제가 완료되지 않았습니다' })).toBeVisible();
  return orderId;
}

test('R 송출이 끊겼다 이어진 방송이 녹화·공개되어 채팅과 함께 재생되고, 삭제하면 볼 수 없고 객체도 지워진다', async ({ browser }) => {
  test.setTimeout(900_000);
  const before = await receivedByStub();
  const tag = randomBytes(4).toString('hex');
  const title = `E2E-REC-${tag}`;
  const open = async () => {
    const context = await browser.newContext();
    contexts.push(context);
    return context;
  };
  const publisherContext = await open();
  await recordPeerConnections(publisherContext);
  const owner = await publisherContext.newPage();
  studio = owner;
  const donorContext = await open();
  const { blocked } = await stubTossWidget(donorContext);
  const donor = await donorContext.newPage();
  await logInToApp(owner);
  await logInToApp(donor);
  const id = await createReadyBroadcast(owner, title);
  const stage = (signal: AbortSignal) => readRecordingStage(id, undefined, signal);
  const broadcast = () => readOk<Broadcast>(donor, `/api/v1/broadcasts/${id}`);
  const chats = async () => (await readOk<{ items: ChatMessage[] }>(donor, `/api/v1/broadcasts/${id}/chats?size=100`)).items.sort((a, b) => a.messageId - b.messageId);

  let streamPath = '';
  let firstPeer = -1;
  const orders: { page: Page; orderId: string; amount: number; message: string }[] = [];
  await test.step('송출: H.264로 시작하고 채팅을 보내고, 후원 두 건을 결제하지 않은 채로 둔다', async () => {
    await openCameraStudio(owner, id);
    streamPath = await startBroadcast(owner);
    const sending = await sendingVideo(owner, '첫 송출');
    expect(sending.mimeType).toBe('video/H264');
    firstPeer = sending.peer;

    await donor.goto(`/broadcasts/${id}`);
    await chatInput(donor).fill(`끊기기 전 ${tag}`);
    await sendTypedChat(donor, `끊기기 전 ${tag}`);
    for (const [amount, name] of [[1_100, '첫째'], [2_200, '둘째']] as const) {
      const page = await donorContext.newPage();
      const message = `${name} 응원 ${tag}`;
      orders.push({ page, orderId: await leaveUnpaidOrder(page, id, amount, message), amount, message });
    }
    await sendMoreFrames(owner, SECTION_FRAMES);
    for (const { orderId } of orders) {
      expect(await readOk(donor, `/api/v1/donations/orders/${orderId}`), '끊기 전의 주문').toMatchObject({ orderId, status: 'PENDING' });
    }
    expect((await broadcast()).status).toBe('LIVE');
  });

  await test.step('중단: 재연결 기한 안에 두 후원이 승인되고 채팅으로 저장된다', async () => {
    await kickPublisher(streamPath);
    let interrupted = await broadcast();
    await expect.poll(async () => (interrupted = await broadcast()).status, { message: '중단 상태', timeout: 60_000 }).toBe('INTERRUPTED');
    const limit = Date.parse(interrupted.reconnectDeadlineAt ?? '') - RECONNECT_RESERVE_MS;
    const left = () => {
      const ms = limit - Date.now();
      if (!(ms > 0)) throw new Error('재연결할 시간을 남기고 후원을 끝내지 못했습니다');
      return ms;
    };
    for (const { page, orderId, amount } of orders) {
      await page.getByRole('button', { name: '이어서 결제하기' }).click({ timeout: left() });
      const confirmed = page.waitForResponse((r) => new URL(r.url()).pathname === `/api/v1/donations/orders/${orderId}/confirm`, { timeout: left() });
      await page.getByRole('button', { name: '결제하기', exact: true }).click({ timeout: left() });
      expect(await (await confirmed).json()).toMatchObject({ orderId, amount, status: 'COMPLETED' });
      await expect(page.getByText('후원이 완료됐습니다.')).toBeVisible({ timeout: left() });
    }
    await expect
      .poll(async () => (await chats()).filter((m) => m.messageType === 'DONATION').map((m) => m.content).sort(), { message: '저장된 후원 채팅', timeout: left() })
      .toEqual(orders.map((order) => order.message).sort());
    expect((await broadcast()).status, '저장할 때까지 이어진 중단').toBe('INTERRUPTED');
    // Backend의 승인 요청이 실제 Toss가 아니라 스텁으로 갔다
    expect(await receivedByStub()).toEqual({ approved: [...before.approved, ...orders.map(({ orderId, amount }) => ({ orderId, amount }))], unexpected: before.unexpected });
    expect(blocked, '실제 Toss로 가려던 요청').toEqual([]);
  });

  let endedAt = 0;
  await test.step('재연결: H.264로 다시 송출하고 채팅을 보낸 뒤 방송을 끝낸다', async () => {
    const reconnect = owner.getByRole('button', { name: '다시 연결' });
    await expect(reconnect).toBeEnabled();
    await reconnect.click();
    await expect(owner.getByText('방송 상태: 방송 중')).toBeVisible();
    expect((await sendingVideo(owner, '다시 송출', firstPeer)).mimeType).toBe('video/H264');
    await sendMoreFrames(owner, SECTION_FRAMES);
    await chatInput(donor).fill(`이어진 뒤 ${tag}`);
    await sendTypedChat(donor, `이어진 뒤 ${tag}`);
    // 마지막 채팅 뒤에도 영상이 있어야 그 위치까지 재생할 수 있다
    await sendMoreFrames(owner, SECTION_FRAMES / 2);
    await owner.getByRole('button', { name: '방송 종료' }).click();
    await owner.getByRole('button', { name: '종료하기' }).click();
    await expect(owner.getByText('방송 상태: 방송 종료')).toBeVisible();
    endedAt = Date.parse((await broadcast()).endedAt ?? '');
  });

  await test.step('공개: 사람의 조작 없이 녹화가 병합·업로드되어 공개된다', async () => {
    const read = async (): Promise<RecordingState | null> => {
      const { status, body } = await getJson(owner, `/api/v1/broadcasts/${id}/recording/status`);
      if (status === 404 && (body as { code?: string } | null)?.code === 'RECORDING_NOT_FOUND') return null;
      expect(status, '녹화 상태 응답').toBe(200);
      return body as RecordingState;
    };
    const history = await waitForPublished(read, stage, PUBLISH_LIMIT_MS);
    console.log(`녹화 상태 ${history.join(' → ')}, 방송 종료부터 공개 확인까지 ${Math.round((Date.now() - endedAt) / 1000)}초`);
    await owner.goto(`/broadcasts/${id}`);
    await expect(owner.getByRole('region', { name: '다시보기' }).getByText('공개됨', { exact: true })).toBeVisible();
  });

  const viewer = await (await open()).newPage();
  const stored = await chats();
  let recordingId = 0;
  let signed = { url: '', expiresAt: 0 };
  let listedQuery = '';
  await test.step('다시보기: 비로그인으로 목록에서 열어 두 구간을 재생하고, 채팅이 영상 위치에 맞게 나온다', async () => {
    const listed = await openRecordingList(viewer);
    listedQuery = listed.query;
    const issued = viewer.waitForResponse((r) => /^\/api\/v1\/recordings\/\d+\/playback$/.test(new URL(r.url()).pathname));
    await viewer.getByRole('link', { name: title }).click();
    await expect(viewer.getByRole('heading', { name: title })).toBeVisible();
    const { url, expiresAt } = (await (await issued).json()) as { url: string; expiresAt: string };
    signed = { url, expiresAt: Date.parse(expiresAt) };
    recordingId = Number(/\/recordings\/(\d+)$/.exec(new URL(viewer.url()).pathname)?.[1]);
    expect(listed.ids, '삭제 전 목록').toContain(recordingId);
    await expect.poll(async () => (await playback(viewer)).readyState).toBeGreaterThan(0);

    const { timeline, durationMs } = await readOk<{ timeline: Section[]; durationMs: number }>(viewer, `/api/v1/recordings/${recordingId}`);
    console.log(`영상 ${(durationMs / 1000).toFixed(1)}초, 구간 ${timeline.length}개`);
    expect(timeline.length, '이어 붙인 구간 수').toBeGreaterThanOrEqual(2);
    expect(timeline.at(-1)?.videoEndMs).toBe(durationMs);
    expect(stored.map((m) => m.content)).toEqual([`끊기기 전 ${tag}`, ...orders.map((order) => order.message), `이어진 뒤 ${tag}`]);
    const donations = stored.filter((m) => m.messageType === 'DONATION');
    const resumed = sectionAfterGap(timeline, donations.map((m) => Date.parse(m.createdAt)));
    expect(resumed, '후원 두 건이 들어가는 무송출 구간').not.toBeNull();
    const boundary = resumed!.videoStartMs / 1000;
    const lines = (messages: readonly ChatMessage[]) => messages.map((m) => ({ id: m.messageId, position: shownPosition(timeline, Date.parse(m.createdAt)) }));
    for (const { position } of lines(donations)) expect(position, '무송출 구간의 채팅이 놓이는 곳').toBe(shownPosition(timeline, Date.parse(resumed!.startedAt)));

    await expectPlayingFrom(viewer, 0);
    await viewer.getByLabel('재생 속도').selectOption('2');
    await expect.poll(() => replayLines(viewer), { message: '처음부터 재생한 채팅', timeout: 180_000 }).toEqual(lines(stored));
    expect((await playback(viewer)).currentTime, '두 번째 구간까지 재생한 위치').toBeGreaterThan(boundary);
    await viewer.getByLabel('재생 속도').selectOption('1');

    // 경계 앞으로 옮기면 후원이 아직 없고, 경계를 지나면 두 건이 순서대로 한 번씩 나온다
    await seekPaused(viewer, boundary - 3);
    await expect.poll(() => replayLines(viewer), '경계 앞의 채팅').toEqual([]);
    const shownAt = await firstShownAt(viewer, donations.map((m) => m.messageId), 20_000);
    console.log(`경계 뒤 후원이 처음 보일 때까지 ${shownAt.map((at) => `${Math.round((at - boundary) * 1000)}ms`).join(', ')}`);
    for (const at of shownAt) {
      // 화면은 영상 위치를 1ms로 반올림해 채팅과 비교한다
      expect(at, '후원이 처음 보인 영상 위치').toBeGreaterThanOrEqual(boundary - 0.001);
      expect(at, '후원이 처음 보인 영상 위치').toBeLessThanOrEqual(boundary + SHOWN_LATE_LIMIT_SECONDS);
    }
    await expect.poll(() => replayLines(viewer), '경계를 지난 뒤의 채팅').toEqual(lines(donations));
    await expectPlayingFrom(viewer, boundary + 1);
    await pause(viewer);
  });

  await test.step('삭제: 공개 조회와 새 URL 발급이 바로 막힌다', async () => {
    // 같은 URL과 요청이 지금은 된다. 이 확인이 있어야 아래의 404가 객체가 지워진 결과가 된다
    expect([200, 206], '삭제 전 객체 접근').toContain(await probeObject(signed.url));
    const area = owner.getByRole('region', { name: '다시보기' });
    await area.getByRole('button', { name: '다시보기 삭제' }).click();
    await area.getByRole('button', { name: '삭제', exact: true }).click();
    await expect(area.getByText('삭제된 다시보기입니다.')).toBeVisible();
    for (const path of [`/api/v1/recordings/${recordingId}`, `/api/v1/recordings/${recordingId}/playback`]) {
      const { status, body } = await getJson(viewer, path);
      expect({ status, code: (body as { code?: string } | null)?.code }, path).toEqual({ status: 404, code: 'RECORDING_NOT_FOUND' });
    }
    await viewer.reload();
    await expect(viewer.getByRole('alert')).toHaveText('볼 수 없는 다시보기입니다.');
    const listed = await openRecordingList(viewer);
    expect(listed.query, '삭제 전과 같은 조회 조건').toBe(listedQuery);
    expect(listed.ids, '삭제 뒤 목록').not.toContain(recordingId);
  });

  await test.step('물리 정리: 서명이 유효한 동안 같은 요청이 404가 된다', async () => {
    const history = await waitForObjectRemoval(() => probeObject(signed.url), signed.expiresAt, REMOVAL_LIMIT_MS, stage);
    console.log(`삭제 뒤 객체 응답 ${history.map((status) => status ?? '응답 없음').join(' → ')}`);
  });
});
