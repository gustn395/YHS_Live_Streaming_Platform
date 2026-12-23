import { randomBytes } from 'node:crypto';
import { expect, test, type Page, type Request } from '@playwright/test';
import { createReadyBroadcast } from '../e2e/support/broadcasts';
import { logInToApp } from '../e2e/support/session';
import { chatInput, chatLine, chatSendButton, commentLine, commentRegion, sendTypedChat, watchChatSocket, writeComment } from './support/interaction';
import { expectReceivingMedia, inbound, kickPublisher, pathSessions, recordPeerConnections } from './support/media';

/**
 * Streaming 실미디어 통합 E2E(ST-FE-07, FE-D138). 실제 Backend·MediaMTX·Caddy를 거쳐 송출 → 비로그인 시청 → 시청자 수 →
 * 비정상 단절·재연결과 시청자 자동 복구 → 방송 종료·세션 정리를 한 방송으로 잇는다. 세부 동작(중복 요청·경쟁·오류 코드)은 Vitest 몫이다.
 * 같은 방송에서 로그인 회원의 채팅·댓글이 LIVE → INTERRUPTED → LIVE → ENDED를 실제 송출 신호로 거치는 동안 정책대로 동작하는지도
 * 본다(FE-D205). 채팅 연결 자체의 단절·복구는 E2E-23, 댓글의 수정·삭제·오류는 Vitest와 E2E-21이 맡는다.
 * 송출은 카메라 방식과 Chrome 가짜 장치를 쓰고(설계 세부 1), 끊김은 Control API로 이 방송의 송출 세션만 끊는다(설계 세부 2).
 */

const WHIP_PATH = /^\/live\/([a-f0-9]{32})\/whip$/;

/** 시청 화면 상태 문구 영역(WATCH_TEXT, FE-D125~FE-D127). */
function watchStatus(page: Page) {
  return page.getByRole('region', { name: '방송 영상' }).getByRole('status');
}

/** 이 방송의 공개 시청자 수 API 값(ST-D047). */
async function apiViewerCount(page: Page, id: number): Promise<unknown> {
  const response = await page.request.get(`/api/v1/broadcasts/${id}/viewers`);
  expect(response.status()).toBe(200);
  return ((await response.json()) as { viewerCount: unknown }).viewerCount;
}

/**
 * 중간 실패 때의 정리: 아직 끝나지 않은 방송을 종료 API로 끝낸다(송출 차단은 Backend가 한다). 결과는 출력하지 않는다.
 * 응답이 없어도 뒤의 컨텍스트 정리가 이어지게 요청마다 5초로 끊는다(전체 10초 이내).
 */
async function endQuietly(studio: Page, id: number): Promise<void> {
  await studio
    .evaluate(async (broadcastId) => {
      await fetch('/api/v1/auth/csrf', { signal: AbortSignal.timeout(5_000) });
      const token = decodeURIComponent(/(?:^|; )XSRF-TOKEN=([^;]+)/.exec(document.cookie)?.[1] ?? '');
      await fetch(`/api/v1/broadcasts/${broadcastId}/stop`, {
        method: 'POST',
        headers: { 'X-XSRF-TOKEN': token },
        signal: AbortSignal.timeout(5_000),
      });
    }, id)
    .catch(() => undefined);
}

/**
 * 정리(방송 종료·컨텍스트 닫기)는 afterEach에서 한다. 테스트 제한 시간을 넘기면 Playwright가 본문을 버려 본문의 `finally`는
 * 실행되지 않고 afterEach만 실행된다.
 */
let cleanup: (() => Promise<void>) | undefined;
test.afterEach(async () => {
  const run = cleanup;
  cleanup = undefined;
  await run?.();
});

function isWhepPost(request: Request): boolean {
  return request.method() === 'POST' && /\/whep$/.test(new URL(request.url()).pathname);
}

test('M 실미디어 송출·시청·시청자 수·끊김·재연결·종료', async ({ browser }) => {
  const publisherContext = await browser.newContext();
  const viewerContextA = await browser.newContext();
  const viewerContextB = await browser.newContext();
  const memberContext = await browser.newContext();
  const visitorContext = await browser.newContext();
  await recordPeerConnections(viewerContextA);
  await recordPeerConnections(viewerContextB);
  await recordPeerConnections(memberContext);
  const studio = await publisherContext.newPage();
  let id = 0;
  let ended = false;
  cleanup = async () => {
    try {
      if (id > 0 && !ended) await endQuietly(studio, id);
    } finally {
      // 하나가 실패해도 나머지 컨텍스트를 닫는다
      await Promise.allSettled([visitorContext, memberContext, viewerContextB, viewerContextA, publisherContext].map((c) => c.close()));
    }
  };
  await logInToApp(studio);
  id = await createReadyBroadcast(studio, `E2E-MEDIA-${randomBytes(4).toString('hex')}`);

  let streamPath = '';
  await test.step('송출: 카메라 방식(가짜 카메라·마이크)으로 시작하면 LIVE가 된다', async () => {
    await studio.goto(`/app/broadcasts/${id}/studio`);
    await studio.getByLabel('카메라 방송').check();
    await studio.getByRole('button', { name: '카메라 켜기' }).click();
    await studio.getByRole('button', { name: '마이크 켜기' }).click();
    await expect(studio.getByRole('combobox', { name: '마이크 장치' })).toBeVisible();
    const whip = studio.waitForRequest((r) => r.method() === 'POST' && WHIP_PATH.test(new URL(r.url()).pathname));
    await studio.getByRole('button', { name: '방송 시작' }).click();
    streamPath = WHIP_PATH.exec(new URL((await whip).url()).pathname)?.[1] ?? '';
    await expect(studio.getByText('방송 상태: 방송 중')).toBeVisible();
  });

  const viewerA = await viewerContextA.newPage();
  const chatA = watchChatSocket(viewerA);
  await test.step('M-1 비로그인 시청이 실제 영상·음성을 받는다', async () => {
    await expect.poll(() => apiViewerCount(studio, id), { message: '시청 연결이 없을 때의 시청자 수' }).toBe(0);
    await viewerA.goto(`/broadcasts/${id}`);
    await expectReceivingMedia(viewerA, '시청 A');
  });

  await test.step('M-2 시청자 수가 시청 연결 수 0→1→2→1로 바뀐다', async () => {
    await expect(viewerA.getByText('시청 1', { exact: true })).toBeVisible();
    const viewerB = await viewerContextB.newPage();
    await viewerB.goto(`/broadcasts/${id}`);
    await expectReceivingMedia(viewerB, '시청 B');
    await expect(viewerA.getByText('시청 2', { exact: true })).toBeVisible();
    // 정상 이탈(페이지를 떠남)로 시청 연결을 닫는다. 컨텍스트를 바로 닫으면 브라우저가 강제 종료된 것과 같아 MediaMTX가
    // 약 30초 뒤에야 세션을 정리한다(regression-log 2026-12-14 원인 분석). 그 경우는 이 단계의 확인 대상이 아니다
    await viewerB.goto('about:blank');
    await expect(viewerA.getByText('시청 1', { exact: true })).toBeVisible();
    await viewerContextB.close();
  });

  const member = await memberContext.newPage();
  const chatMember = watchChatSocket(member);
  const openedChatSockets = () => ({ viewerA: chatA.opened(), member: chatMember.opened() });
  const activeChatSockets = () => ({ viewerA: chatA.active(), member: chatMember.active() });
  await test.step('I-1 LIVE: 로그인 회원의 채팅이 비로그인 화면에 실시간으로 한 번 나타나고, 댓글은 다시 조회하면 보인다', async () => {
    await logInToApp(member);
    await member.goto(`/broadcasts/${id}`);
    await expectReceivingMedia(member, '회원 시청');
    // 회원도 영상을 보므로 시청 연결 하나가 늘어난다. 이 뒤 단계의 시청자 수 기준은 2다
    await expect(viewerA.getByText('시청 2', { exact: true })).toBeVisible();

    await chatInput(member).fill('방송 중 채팅');
    await sendTypedChat(member, '방송 중 채팅');
    await expect(chatLine(viewerA, '방송 중 채팅')).toHaveCount(1);

    await writeComment(member, '방송 중 댓글');
    // 댓글은 실시간으로 전하지 않는다. 다른 화면은 다시 조회해야 보인다
    await commentRegion(viewerA).getByRole('button', { name: '댓글 새로고침' }).click();
    await expect(commentLine(viewerA, '방송 중 댓글')).toHaveCount(1);
  });

  await test.step('M-3 송출이 끊기면 대기·남은 시간을 보이고, 다시 연결하면 시청자가 클릭 없이 복구된다', async () => {
    const before = await inbound(viewerA);
    expect(before, '끊기 전 시청 연결').not.toBeNull();
    const socketsBefore = openedChatSockets();
    const expectSameChatSockets = () => {
      expect(openedChatSockets(), '새로 연 채팅 소켓 없음').toEqual(socketsBefore);
      expect(activeChatSockets(), '열려 있는 채팅 소켓').toEqual({ viewerA: 1, member: 1 });
    };
    // 보내기 버튼은 입력이 있고 보낼 수 있을 때만 켜진다. 끊기 전에 켜져 있던 버튼이 상태 때문에 꺼지는지 본다
    await chatInput(member).fill('중단 뒤에 보낼 채팅');
    await expect(chatSendButton(member)).toHaveAttribute('aria-disabled', 'false');
    await kickPublisher(streamPath);
    await expect(watchStatus(viewerA)).toHaveText('방송자의 연결이 끊겼습니다. 방송이 다시 시작되기를 기다리고 있습니다.', { timeout: 60_000 });
    await expect(viewerA.getByText(/^남은 시간 \d+분 \d+초$/)).toBeVisible();

    await test.step('I-2 INTERRUPTED: 채팅 전송만 막히고 연결·기록은 유지되며, 댓글은 쓰고 볼 수 있다', async () => {
      await expect(member.getByText('방송 중일 때만 채팅을 보낼 수 있습니다.')).toBeVisible();
      await expect(chatSendButton(member)).toHaveAttribute('aria-disabled', 'true');
      await expect.poll(() => [chatA.statuses().at(-1), chatMember.statuses().at(-1)], '실제 중단 신호로 받은 상태 알림').toEqual(['INTERRUPTED', 'INTERRUPTED']);
      // 버튼뿐 아니라 Enter로도 보내지지 않고 입력이 그대로 남는다. 다른 화면에 가지 않았는지는 I-3에서 본다
      await chatInput(member).press('Enter');
      await expect(chatInput(member)).toHaveValue('중단 뒤에 보낼 채팅');
      expectSameChatSockets();
      for (const page of [viewerA, member]) await expect(chatLine(page, '방송 중 채팅')).toHaveCount(1);

      await writeComment(member, '중단 중 댓글');
      // 새로 들어온 화면으로 조회한다. 시청 A의 버튼을 누르지 않아야 아래 "클릭 없이 복구" 확인이 그대로 유지된다
      const visitor = await visitorContext.newPage();
      await visitor.goto(`/broadcasts/${id}`);
      await expect(commentLine(visitor, '중단 중 댓글')).toHaveCount(1);
      await expect(chatLine(visitor, '방송 중 채팅')).toHaveCount(1);
      await visitor.goto('about:blank');
      await visitor.close();
    });

    const reconnect = studio.getByRole('button', { name: '다시 연결' });
    await expect(reconnect).toBeEnabled({ timeout: 60_000 });
    await reconnect.click();
    await expect(studio.getByText('방송 상태: 방송 중')).toBeVisible({ timeout: 60_000 });

    // 시청 화면의 버튼은 누르지 않는다. 복구는 새 PeerConnection이어야 하고, 이전 연결의 누적값과 비교하지 않는다
    await expect.poll(async () => (await inbound(viewerA))?.peer ?? -1, { message: '새 시청 연결', timeout: 60_000 }).toBeGreaterThan(before!.peer);
    await expectReceivingMedia(viewerA, '복구한 시청 A');

    await test.step('I-3 LIVE 복귀: 새로고침 없이 같은 채팅 연결로 다시 보내고, 시청자 수도 돌아온다', async () => {
      await expect.poll(() => [chatA.statuses().at(-1), chatMember.statuses().at(-1)], '복귀 상태 알림').toEqual(['LIVE', 'LIVE']);
      // 중단 중 Enter로 보내려던 채팅이 그동안 전송되지 않았고, 써 둔 입력은 남아 있어야 한다(sendTypedChat이 입력값을 확인)
      await expect(chatLine(viewerA, '중단 뒤에 보낼 채팅')).toHaveCount(0);
      await sendTypedChat(member, '중단 뒤에 보낼 채팅');
      await expect(chatLine(viewerA, '중단 뒤에 보낼 채팅')).toHaveCount(1);
      for (const page of [viewerA, member]) await expect(chatLine(page, '방송 중 채팅')).toHaveCount(1);
      expectSameChatSockets();
      await expectReceivingMedia(member, '복구한 회원 시청');
      await expect(viewerA.getByText('시청 2', { exact: true })).toBeVisible();
    });
  });

  await test.step('M-4 방송을 종료하면 ENDED를 보이고 시청 재연결이 멈추며 세션이 정리된다', async () => {
    // 종료 전에 감시를 시작해 빠지는 요청이 없게 하고, 종료 직전부터 ENDED 표시 전과 표시 뒤를 나눠 센다.
    // 이 시점 시청 A는 연결돼 있으므로 어느 구간에도 새 WHEP가 없어야 한다(자동 재시도 없음 FE-D126, ENDED 뒤 중단 FE-T101)
    const whep = { beforeEnded: 0, afterEnded: 0 };
    let memberWhep = 0;
    member.on('request', (r) => {
      if (isWhepPost(r)) memberWhep += 1;
    });
    const socketsBefore = openedChatSockets();
    let endedShown = false;
    viewerA.on('request', (r) => {
      if (isWhepPost(r)) whep[endedShown ? 'afterEnded' : 'beforeEnded'] += 1;
    });
    await studio.getByRole('button', { name: '방송 종료' }).click();
    await studio.getByRole('alertdialog').getByRole('button', { name: '종료하기' }).click();
    await expect(studio.getByText('방송 상태: 방송 종료')).toBeVisible();
    ended = true;

    await expect(watchStatus(viewerA)).toHaveText('방송이 끝났습니다.', { timeout: 30_000 });
    endedShown = true;
    await expect(watchStatus(member)).toHaveText('방송이 끝났습니다.', { timeout: 30_000 });
    await expect(viewerA.getByText('시청 연결 기준')).toHaveCount(0);
    // 상세 조회 주기(5초)보다 길게 지켜본다
    await viewerA.waitForTimeout(12_000);
    expect(whep.beforeEnded, '종료 직전부터 ENDED 표시 전 새 WHEP 요청 수').toBe(0);
    expect(whep.afterEnded, 'ENDED 표시 뒤 새 WHEP 요청 수').toBe(0);
    expect(memberWhep, '종료 직전부터 회원 화면의 새 WHEP 요청 수').toBe(0);
    expect(activeChatSockets(), 'ENDED 뒤 열려 있는 채팅 소켓').toEqual({ viewerA: 0, member: 0 });
    expect(openedChatSockets(), 'ENDED 뒤 새로 연 채팅 소켓 없음').toEqual(socketsBefore);
    await expect.poll(async () => (await pathSessions(streamPath)).length, { message: '이 방송 경로의 남은 WebRTC 세션 수' }).toBe(0);
  });

  await test.step('I-4 ENDED: 채팅은 기록만 보이고 댓글은 계속 쓰고 볼 수 있다', async () => {
    await expect(member.getByText('방송 중일 때만 채팅을 보낼 수 있습니다.')).toBeVisible();
    for (const page of [viewerA, member])
      for (const text of ['방송 중 채팅', '중단 뒤에 보낼 채팅']) await expect(chatLine(page, text)).toHaveCount(1);
    await writeComment(member, '종료 뒤 댓글');

    const visitor = await visitorContext.newPage();
    const chatVisitor = watchChatSocket(visitor);
    await visitor.goto(`/broadcasts/${id}`);
    for (const text of ['방송 중 댓글', '중단 중 댓글', '종료 뒤 댓글']) await expect(commentLine(visitor, text)).toHaveCount(1);
    for (const text of ['방송 중 채팅', '중단 뒤에 보낼 채팅']) await expect(chatLine(visitor, text)).toHaveCount(1);
    expect(chatVisitor.opened(), '끝난 방송에 새로 들어온 화면이 연 채팅 소켓 수').toBe(0);
  });
});
