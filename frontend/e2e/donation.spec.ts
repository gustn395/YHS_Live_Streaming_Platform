import { randomBytes } from 'node:crypto';
import { expect, test, type Page } from '@playwright/test';
import { createReadyBroadcast } from './support/broadcasts';
import { applyBroadcastState } from './support/dbFixture';
import { readTossStubUrl } from './support/env';
import { logInToApp } from './support/session';
import type { Received } from './support/tossStub';
import { stubTossWidget } from './support/tossWidgetStub';

async function receivedByStub(): Promise<Received> {
  return (await (await fetch(`${readTossStubUrl()}/received`)).json()) as Received;
}

/** 실시간으로 받은 후원 메시지 수(STOMP MESSAGE). 입장할 때 HTTP로 조회한 기록은 세지 않는다. 화면을 열기 전에 부른다. */
function countLiveDonations(page: Page): () => number {
  const frames: string[] = [];
  page.on('websocket', (ws) => {
    if (new URL(ws.url()).pathname === '/ws/chat') ws.on('framereceived', ({ payload }) => frames.push(String(payload)));
  });
  return () => frames.filter((frame) => frame.startsWith('MESSAGE\n') && frame.includes('"DONATION"')).length;
}

/** 채팅 Topic 구독이 끝날 때까지 기다린다. 그 전에 온 메시지는 실시간이 아니라 기록 조회로 보일 수 있다. */
async function openBroadcast(page: Page, broadcastId: number): Promise<void> {
  const subscribed = page.waitForEvent('websocket', (ws) => new URL(ws.url()).pathname === '/ws/chat').then((ws) =>
    ws.waitForEvent('framereceived', { predicate: ({ payload }) => String(payload).startsWith('RECEIPT\n') }),
  );
  await page.goto(`/broadcasts/${broadcastId}`);
  await subscribed;
  await expect(page.getByText('채팅에 연결하고 있습니다.')).toHaveCount(0);
}

/**
 * E2E-24 후원 통합(FE-T118, FE-D239). 결제위젯과 Toss 승인 API만 대역이고 주문·승인·내역·Outbox·채팅은 실제 Backend다.
 * 첫 결제의 실패는 승인을 요청하기 전 단계(결제 인증 취소·실패 Redirect)라 주문이 PENDING으로 남는다. Backend 승인 거절이 아니다.
 * 승인 거절·202 복구·중복 승인은 Vitest와 Backend 통합 테스트가 확인한다. 실제 Toss 결제는 수동 회귀다(DN-D016).
 */
test('E2E-24 결제에 실패한 주문을 이어서 결제하면 후원 내역·합계와 두 브라우저의 채팅에 한 번씩 나타난다', async ({ page: owner, browser }) => {
  // 회원 두 명의 로그인과 Outbox 전달(2초 간격)이 있어 기본 30초보다 길게 둔다
  test.setTimeout(60_000);
  const amount = 12_300;
  const amountText = '12,300원';
  const message = `응원합니다 ${randomBytes(4).toString('hex')}`;
  const before = await receivedByStub();

  await logInToApp(owner);
  const ownerId = await owner.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);
  const broadcastId = await createReadyBroadcast(owner, `E2E-DN-${randomBytes(4).toString('hex')}`);
  await applyBroadcastState({ broadcastId, ownerId, state: 'LIVE' });

  const donorContext = await browser.newContext();
  try {
    const { blocked } = await stubTossWidget(donorContext);
    const donor = await donorContext.newPage();
    await logInToApp(donor);
    const liveDonations = [countLiveDonations(owner), countLiveDonations(donor)];
    await openBroadcast(owner, broadcastId);
    await openBroadcast(donor, broadcastId);

    const history = (page: Page) => page.getByRole('region', { name: '후원 내역' });
    const donated = (page: Page) => history(page).getByRole('listitem').filter({ hasText: message });
    const chat = (page: Page) => page.getByRole('log').getByRole('listitem').filter({ hasText: message });
    for (const page of [owner, donor]) await expect(history(page).getByText('합계 0원 · 0건')).toBeVisible();

    const opened = donorContext.waitForEvent('page');
    await donor.getByRole('link', { name: '후원하기' }).click();
    const payment = await opened;
    let confirmRequests = 0;
    payment.on('request', (request) => {
      if (request.method() === 'POST' && new URL(request.url()).pathname.endsWith('/confirm')) confirmRequests += 1;
    });

    const orderId = await test.step('금액과 메시지로 주문을 만든다', async () => {
      await payment.getByLabel('후원 금액(원)').fill(String(amount));
      await payment.getByLabel('응원 메시지(선택)').fill(message);
      const created = payment.waitForResponse((r) => r.request().method() === 'POST' && new URL(r.url()).pathname === '/api/v1/donations/orders');
      await payment.getByRole('button', { name: '다음' }).click();
      const response = await created;
      expect(response.status()).toBe(201);
      return ((await response.json()) as { orderId: string }).orderId;
    });

    await test.step('결제 인증에 실패하면 승인을 요청하지 않고 주문은 PENDING으로 남는다', async () => {
      await payment.getByRole('button', { name: '결제하기', exact: true }).click();
      await expect(payment.getByRole('heading', { name: '결제가 완료되지 않았습니다' })).toBeVisible();
      expect(new URL(payment.url()).pathname).toBe(`/app/donations/${orderId}/fail`);
      const status = await payment.evaluate(async (id) => ((await (await fetch(`/api/v1/donations/orders/${id}`)).json()) as { status: string }).status, orderId);
      expect(status).toBe('PENDING');
      expect(confirmRequests).toBe(0);
      expect(await receivedByStub()).toEqual(before);
    });

    await test.step('같은 주문을 이어서 결제하면 처음 입력한 금액으로 승인된다', async () => {
      await payment.getByRole('button', { name: '이어서 결제하기' }).click();
      const confirmed = payment.waitForResponse((r) => new URL(r.url()).pathname === `/api/v1/donations/orders/${orderId}/confirm`);
      await payment.getByRole('button', { name: '결제하기', exact: true }).click();
      expect(await (await confirmed).json()).toMatchObject({ orderId, amount, status: 'COMPLETED' });
      await expect(payment.getByText('후원이 완료됐습니다.')).toBeVisible();
      // 화면과 두 대역이 같은 잘못된 값을 주고받아도 걸리게, 주문 생성 응답과 입력값을 스텁이 실제로 받은 값과 대조한다(FE-D238 (3))
      expect(await receivedByStub()).toEqual({ approved: [...before.approved, { orderId, amount }], unexpected: before.unexpected });
    });

    const total = `합계 ${amountText} · 1건`;
    await test.step('후원자의 내역·합계는 자동으로, 방송자는 새로고침한 뒤 갱신된다', async () => {
      await expect(history(donor).getByText(total)).toBeVisible();
      await expect(donated(donor)).toHaveCount(1);
      await expect(donated(donor)).toContainText(amountText);
      // 완료 신호는 같은 브라우저 안에서만 간다(FE-D227)
      await expect(history(owner).getByText('합계 0원 · 0건')).toBeVisible();
      await history(owner).getByRole('button', { name: '후원 내역 새로고침' }).click();
      await expect(history(owner).getByText(total)).toBeVisible();
      await expect(donated(owner)).toHaveCount(1);
      await expect(donated(owner)).toContainText(amountText);
    });

    await test.step('두 브라우저의 채팅에 후원 메시지가 실시간으로 한 번 나타난다', async () => {
      for (const page of [owner, donor]) {
        await expect(chat(page)).toHaveCount(1);
        await expect(chat(page).locator('[data-part="amount"]')).toHaveText(amountText);
      }
      expect(liveDonations.map((count) => count())).toEqual([1, 1]);
    });

    await test.step('완료 화면을 새로고침해도 다시 승인하거나 후원·채팅을 더 만들지 않는다', async () => {
      await payment.reload();
      await expect(payment.getByText('후원이 완료됐습니다.')).toBeVisible();
      expect(confirmRequests).toBe(1);
      expect(await receivedByStub()).toEqual({ approved: [...before.approved, { orderId, amount }], unexpected: before.unexpected });
      // 저장된 기록을 새로 조회해 확인한다
      for (const page of [owner, donor]) {
        await openBroadcast(page, broadcastId);
        await expect(history(page).getByText(total)).toBeVisible();
        await expect(donated(page)).toHaveCount(1);
        await expect(chat(page)).toHaveCount(1);
      }
      expect(liveDonations.map((count) => count())).toEqual([1, 1]);
    });

    expect(blocked, '실제 Toss로 가려던 요청').toEqual([]);
  } finally {
    await donorContext.close();
  }
});
