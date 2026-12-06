import { randomBytes } from 'node:crypto';
import { expect, test, type Page, type Response } from '@playwright/test';
import { createAccount, type TestAccount } from './support/accounts';
import { applyBroadcastState, type FixtureState } from './support/dbFixture';
import { messageIds, waitForNewOtp } from './support/mailpit';
import { logIn } from './support/session';

/**
 * Broadcast 독립 E2E(BC-T035, FE-D105~FE-D107, test-spec E2E-16~19). 실제 Frontend·Backend(JSP 포함)·DB로 브라우저에서만 보이는
 * 동작(관리 화면 로그인 복귀, 인라인 스크립트의 중복 제출 방지·삭제 확인)과 상태별 응답 직렬화·화면을 확인한다.
 * LIVE·INTERRUPTED·ENDED는 SQL Fixture로 만든 상태이며 실제 Streaming 상태 전이 검증이 아니다(BC-D014, FE-D106 (4)).
 * 모두 @slow(PR 실행 제외, FE-D107). 테스트마다 새 계정·고유 제목을 써서 다른 실행의 데이터와 섞이지 않게 한다.
 */

const STATUS_TEXT = { READY: '방송 예정', LIVE: '방송 중', INTERRUPTED: '재연결 대기', ENDED: '방송 종료' } as const;
/** JSP 내 방송 목록·수정 화면 문구(BC-D041). React와 READY 문구만 다르다. */
const JSP_STATUS_TEXT = { READY: '방송 준비', LIVE: '방송 중', INTERRUPTED: '재연결 대기', ENDED: '방송 종료' } as const;
const ISO_INSTANT = /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d{1,9})?Z$/;

/** 테스트마다 고유한 제목 접두어. 공개 목록 검색어로도 쓴다. */
function uniqueToken(): string {
  return `E2E-BC-${randomBytes(4).toString('hex')}`;
}

/** 로그인한 페이지에서 회원 ID를 읽는다(브라우저가 인증 쿠키를 붙인다). Fixture 소유자 조건에 쓴다. */
async function currentMemberId(page: Page): Promise<number> {
  const body = await page.evaluate(async () => {
    const response = await fetch('/api/v1/members/me');
    return { status: response.status, data: (await response.json()) as { memberId?: unknown } };
  });
  expect(body.status).toBe(200);
  expect(typeof body.data.memberId).toBe('number');
  return body.data.memberId as number;
}

/** 준비 단계: JSP 등록 폼으로 READY 방송을 만들고 내 방송 목록의 수정 링크에서 ID를 읽는다. */
async function createReadyBroadcast(page: Page, title: string): Promise<number> {
  await page.goto('/manage/broadcasts/new');
  await page.getByLabel('제목').fill(title);
  await page.getByRole('button', { name: '등록' }).click();
  await expect(page.getByRole('status')).toHaveText('방송을 등록했습니다.');
  return editLinkId(page, title);
}

function jspRow(page: Page, title: string) {
  return page.getByRole('row').filter({ hasText: title });
}

/** JSP 내 방송 목록에서 그 제목 줄의 수정 링크로 방송 ID를 읽는다. */
async function editLinkId(page: Page, title: string): Promise<number> {
  const href = await jspRow(page, title).getByRole('link', { name: '수정' }).getAttribute('href');
  const id = Number(/^\/manage\/broadcasts\/(\d+)\/edit$/.exec(href ?? '')?.[1]);
  expect(Number.isSafeInteger(id) && id > 0, '수정 링크의 방송 ID').toBe(true);
  return id;
}

test('E2E-16 비로그인 관리 화면 접근은 로그인 뒤 원래 관리 화면으로 돌아오고 React↔JSP를 오간다 @slow', async ({ page }) => {
  const account: TestAccount = await createAccount();
  await page.goto('/manage/broadcasts');
  await expect(page).toHaveURL(/\/login\?from=%2Fmanage%2Fbroadcasts$/);

  await page.getByLabel('아이디').fill(account.username);
  await page.getByLabel('비밀번호', { exact: true }).fill(account.password);
  const before = await messageIds(account.email);
  await page.getByRole('button', { name: '로그인', exact: true }).click();
  await expect(page.getByRole('heading', { name: '인증 번호 확인' })).toBeVisible();
  await page.getByLabel('인증 번호').fill(await waitForNewOtp(account.email, before));
  await page.getByRole('button', { name: '확인', exact: true }).click();

  // FE-D089 (1): 관리 경로는 문서 이동으로 Backend JSP에 도착한다
  await expect(page).toHaveURL(/\/manage\/broadcasts$/);
  await expect(page.getByRole('heading', { name: '내 방송' })).toBeVisible();
  await expect(page.getByText('등록한 방송이 없습니다.')).toBeVisible();

  await page.getByRole('link', { name: '서비스로 돌아가기' }).click();
  await expect(page).toHaveURL(/\/app$/);
  await expect(page.getByRole('heading', { name: '내 화면' })).toBeVisible();

  await page.getByRole('link', { name: '방송 관리' }).click();
  await expect(page).toHaveURL(/\/manage\/broadcasts$/);
  await expect(page.getByRole('heading', { name: '내 방송' })).toBeVisible();
});

test('E2E-17 JSP 등록·수정·삭제가 React 상세에 반영되고 중복 제출은 한 번만 등록한다 @slow', async ({ page }) => {
  await logIn(page, await createAccount());
  const token = uniqueToken();
  const title = `${token} 등록`;

  // 중복 제출(BC-D040): 첫 제출로 이동이 시작되면(beforeunload) 페이지 안의 별도 태스크에서 다시 제출하고, 페이지가 그 사실을 알린
  // 뒤에야 첫 등록 요청을 놓아 준다(시간 지연 없음). 같은 태스크 안의 재제출은 브라우저가 앞서 예정된 이동을 대체해 가드 없이도
  // 요청이 1회가 되고, 요청을 붙잡은 동안 Node에서 새 evaluate를 보내면 이동이 끝날 때까지 돌아오지 않아 교착된다.
  let createRequests = 0;
  page.on('request', (r) => {
    if (r.method() === 'POST' && new URL(r.url()).pathname === '/manage/broadcasts') createRequests += 1;
  });
  let resubmitted!: () => void;
  const resubmittedSignal = new Promise<void>((resolve) => (resubmitted = resolve));
  await page.exposeBinding('__e2eResubmitted', () => resubmitted());
  await page.route('**/manage/broadcasts', async (route) => {
    if (route.request().method() === 'POST') await resubmittedSignal;
    // 가드가 없으면 두 번째 제출이 첫 요청을 취소해 continue가 실패한다. 그래서 continue 실패는 무시하고, 판정은 위에서 센 요청 수로 한다
    await route.continue().catch(() => undefined);
  });
  await page.goto('/manage/broadcasts/new');
  await page.getByLabel('제목').fill(title);
  try {
    await page.locator('form[data-submit-once]').evaluate((form: HTMLFormElement) => {
      window.addEventListener(
        'beforeunload',
        () =>
          setTimeout(() => {
            form.requestSubmit();
            (window as unknown as { __e2eResubmitted: () => void }).__e2eResubmitted();
          }),
        { once: true },
      );
      form.requestSubmit();
    });
    await expect(page).toHaveURL(/\/manage\/broadcasts\?result=created$/);
  } finally {
    resubmitted();
    await page.unroute('**/manage/broadcasts');
  }
  await expect(page.getByRole('status')).toHaveText('방송을 등록했습니다.');
  expect(createRequests, '등록 POST 요청 수').toBe(1);
  await expect(jspRow(page, title)).toHaveCount(1);
  await expect(jspRow(page, title).getByRole('cell').nth(1)).toHaveText(JSP_STATUS_TEXT.READY);
  const id = await editLinkId(page, title);

  // React 상세는 READY를 보이지만 공개 목록에는 READY가 없다(BC-D031)
  await page.goto(`/broadcasts/${id}`);
  await expect(page.getByRole('heading', { name: title })).toBeVisible();
  await expect(page.getByText(STATUS_TEXT.READY, { exact: true })).toBeVisible();
  await page.goto(`/broadcasts?keyword=${encodeURIComponent(token)}`);
  await expect(page.getByText('검색 결과가 없습니다.')).toBeVisible();

  // 수정이 React 상세에 반영된다
  const edited = `${token} 수정함`;
  await page.goto(`/manage/broadcasts/${id}/edit`);
  await page.getByLabel('제목').fill(edited);
  await page.getByRole('button', { name: '저장' }).click();
  await expect(page.getByRole('status')).toHaveText('방송을 수정했습니다.');
  await page.goto(`/broadcasts/${id}`);
  await expect(page.getByRole('heading', { name: edited })).toBeVisible();

  // 삭제 확인을 취소하면 제출하지 않고 버튼도 다시 쓸 수 있다(BC-D043 (1))
  await page.goto(`/manage/broadcasts/${id}/edit`);
  const deleteButton = page.getByRole('button', { name: '삭제' });
  page.once('dialog', (dialog) => void dialog.dismiss());
  await deleteButton.click();
  await expect(page).toHaveURL(new RegExp(`/manage/broadcasts/${id}/edit$`));
  await expect(deleteButton).toBeEnabled();

  page.once('dialog', (dialog) => void dialog.accept());
  await deleteButton.click();
  await expect(page).toHaveURL(/\/manage\/broadcasts\?result=deleted$/);
  await expect(page.getByRole('status')).toHaveText('방송을 삭제했습니다.');
  await expect(jspRow(page, edited)).toHaveCount(0);

  await page.goto(`/broadcasts/${id}`);
  await expect(page.getByText('방송을 찾을 수 없습니다.')).toBeVisible();
});

test('E2E-18 Fixture 4가지 상태의 공개 목록·상세 응답과 화면, JSP 목록·삭제 제한을 확인한다 @slow', async ({ page }) => {
  await logIn(page, await createAccount());
  const ownerId = await currentMemberId(page);
  const token = uniqueToken();
  const states = ['READY', 'LIVE', 'ENDED', 'INTERRUPTED'] as const;
  const ids = {} as Record<(typeof states)[number], number>;
  for (const state of states) ids[state] = await createReadyBroadcast(page, `${token} ${state}`);
  for (const state of ['LIVE', 'ENDED'] as const satisfies readonly FixtureState[]) {
    await applyBroadcastState({ broadcastId: ids[state], ownerId, state });
  }
  // INTERRUPTED는 마감(중단 + 180초)이 지나지 않게 검증 직전에 만든다
  await applyBroadcastState({ broadcastId: ids.INTERRUPTED, ownerId, state: 'INTERRUPTED' });

  // 공개 목록: LIVE·INTERRUPTED만, 실제 응답 필드 직렬화(R4 이월)
  const listResponse = page.waitForResponse(
    (r: Response) => new URL(r.url()).pathname === '/api/v1/broadcasts' && r.request().method() === 'GET',
  );
  await page.goto(`/broadcasts?keyword=${encodeURIComponent(token)}`);
  const list = (await (await listResponse).json()) as { items: Array<Record<string, unknown>> };
  expect(list.items.map((item) => item.id)).toEqual([ids.LIVE, ids.INTERRUPTED]);
  const [live, interrupted] = list.items;
  expect(live).toMatchObject({ ownerId, status: 'LIVE', interruptedAt: null, reconnectDeadlineAt: null, endedAt: null });
  expect(interrupted).toMatchObject({ ownerId, status: 'INTERRUPTED', endedAt: null });
  for (const item of list.items) {
    expect(typeof item.ownerNickname).toBe('string');
    expect(item.startedAt).toMatch(ISO_INSTANT);
    expect(item.createdAt).toMatch(ISO_INSTANT);
  }
  expect(interrupted?.interruptedAt).toMatch(ISO_INSTANT);
  expect(interrupted?.reconnectDeadlineAt).toMatch(ISO_INSTANT);
  expect(
    Date.parse(String(interrupted?.reconnectDeadlineAt)) - Date.parse(String(interrupted?.interruptedAt)),
    '재연결 마감 = 중단 + 180초(BC-D010)',
  ).toBe(180_000);
  await expect(page.getByRole('link', { name: `${token} LIVE` })).toBeVisible();
  await expect(page.getByRole('link', { name: `${token} INTERRUPTED` })).toBeVisible();
  await expect(page.getByRole('link', { name: `${token} READY` })).toHaveCount(0);
  await expect(page.getByRole('link', { name: `${token} ENDED` })).toHaveCount(0);

  // React 상세: 4가지 배지와 상태별 시각(BC-D022 상태별 필수 시각만 표시)을 라벨과 함께, INTERRUPTED 남은 시간(M-05 이월)
  const shownTimes = {
    READY: { createdAt: '등록' },
    LIVE: { startedAt: '시작' },
    ENDED: { startedAt: '시작', endedAt: '종료' },
    INTERRUPTED: { startedAt: '시작', interruptedAt: '중단', reconnectDeadlineAt: '재연결 마감' },
  } as const;
  let interruptedDeadline = '';
  for (const state of states) {
    const detailResponse = page.waitForResponse((r: Response) => new URL(r.url()).pathname === `/api/v1/broadcasts/${ids[state]}`);
    await page.goto(`/broadcasts/${ids[state]}`);
    const detail = (await (await detailResponse).json()) as Record<string, unknown>;
    expect(detail).toMatchObject({ id: ids[state], ownerId, status: state });
    await expect(page.getByRole('heading', { name: `${token} ${state}` })).toBeVisible();
    await expect(page.getByText(STATUS_TEXT[state], { exact: true })).toBeVisible();
    const fields = Object.entries(shownTimes[state]);
    for (const [field, label] of fields) {
      expect(detail[field], `${state} ${field}`).toMatch(ISO_INSTANT);
      // 그 라벨 줄 안의 <time>이 응답의 그 필드 값이다(시작·종료가 뒤바뀌어도 잡는다)
      const time = page.locator(`time[datetime="${String(detail[field])}"]`);
      await expect(time).toBeVisible();
      await expect(page.locator('p').filter({ has: time }), `${state} ${field} 라벨`).toHaveText(new RegExp(`^${label} `));
    }
    await expect(page.locator('time'), `${state} 시각 표시 수`).toHaveCount(fields.length);
    if (state === 'INTERRUPTED') interruptedDeadline = String(detail.reconnectDeadlineAt);
  }
  // 마지막 상세가 INTERRUPTED다: 남은 시간은 마감과 브라우저 시각의 차이(초 올림, FE-D103 (1))로 마감 전에는 양수다.
  // 화면 값은 읽기 전 마지막 갱신 시점의 값이라 읽기 직전·직후 브라우저 시각으로 범위를 잡고 갱신 지연 1초를 허용한다.
  // 마감 뒤 0초 안내는 FE-T090(Vitest)이 확인하므로 여기서는 180초를 기다리지 않는다.
  const remaining = page.getByText(/^남은 시간 \d+분 \d+초$/);
  await expect(remaining).toBeVisible();
  const browserNowBeforeRead = await page.evaluate(() => Date.now());
  const [, minutes, seconds] = /(\d+)분 (\d+)초/.exec((await remaining.textContent()) ?? '') ?? [];
  const browserNowAfterRead = await page.evaluate(() => Date.now());
  const shownSeconds = Number(minutes) * 60 + Number(seconds);
  const deadlineMs = Date.parse(interruptedDeadline);
  expect(shownSeconds, '남은 시간(초) 하한').toBeGreaterThanOrEqual(
    Math.max(1, Math.ceil((deadlineMs - browserNowAfterRead) / 1000)),
  );
  expect(shownSeconds, '남은 시간(초) 상한').toBeLessThanOrEqual(Math.ceil((deadlineMs - browserNowBeforeRead) / 1000) + 1);
  await expect(page.getByText(/^종료 /)).toHaveCount(0);

  // JSP 내 방송 목록 문구와 LIVE·INTERRUPTED 삭제 제한(BC-D041 (2), BC-D043 (2))
  await page.goto('/manage/broadcasts');
  for (const state of states) {
    await expect(jspRow(page, `${token} ${state}`).getByRole('cell').nth(1)).toHaveText(JSP_STATUS_TEXT[state]);
  }
  for (const state of ['LIVE', 'INTERRUPTED'] as const) {
    await page.goto(`/manage/broadcasts/${ids[state]}/edit`);
    await expect(page.getByText('방송 중이거나 재연결 대기 중인 방송은 삭제할 수 없습니다.')).toBeVisible();
    await expect(page.getByRole('button', { name: '삭제' })).toHaveCount(0);
  }
  for (const state of ['READY', 'ENDED'] as const) {
    await page.goto(`/manage/broadcasts/${ids[state]}/edit`);
    await expect(page.getByRole('button', { name: '삭제' })).toBeVisible();
  }
});

test('E2E-19 다른 회원의 방송 수정과 없는 관리 경로는 HTML 오류 화면이다 @slow', async ({ browser, page }) => {
  await logIn(page, await createAccount());
  const title = `${uniqueToken()} 타인`;
  const id = await createReadyBroadcast(page, title);

  // 다른 회원은 독립 BrowserContext(쿠키 분리)로 로그인한다
  const otherContext = await browser.newContext();
  try {
    const other = await otherContext.newPage();
    await logIn(other, await createAccount());

    const forbidden = await other.goto(`/manage/broadcasts/${id}/edit`);
    expect(forbidden?.status()).toBe(403);
    await expect(other.getByRole('heading', { name: '접근할 수 없습니다' })).toBeVisible();
    await expect(other.getByText(title)).toHaveCount(0);
    await expect(other.getByRole('link', { name: '관리 화면으로 돌아가기' })).toBeVisible();

    const notFound = await other.goto('/manage/broadcasts/no-such-page');
    expect(notFound?.status()).toBe(404);
    await expect(other.getByRole('heading', { name: '페이지를 찾을 수 없습니다' })).toBeVisible();
    await expect(other.getByRole('link', { name: '관리 화면으로 돌아가기' })).toBeVisible();
  } finally {
    await otherContext.close();
  }
});
