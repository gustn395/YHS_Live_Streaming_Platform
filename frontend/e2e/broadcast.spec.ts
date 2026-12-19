import { randomBytes } from 'node:crypto';
import { expect, test, type Page, type Response, type WebSocketRoute } from '@playwright/test';
import { createAccount, type TestAccount } from './support/accounts';
import { createReadyBroadcast, editLinkId, jspRow } from './support/broadcasts';
import { applyBroadcastState, insertComments, type FixtureState } from './support/dbFixture';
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

/** 댓글 목록·작성 경로(comment module 1.4). 수정·삭제는 그 아래 `/{commentId}`다. */
function commentsPath(broadcastId: number): string {
  return `/api/v1/broadcasts/${broadcastId}/comments`;
}

/** 방송 상세의 댓글 영역(FE-D176). */
function commentRegion(page: Page) {
  return page.getByRole('region', { name: '댓글', exact: true });
}

/** 본문이 정확히 content인 댓글 항목. `댓글 2`가 `댓글 21`과 섞이지 않게 본문 전체로 고른다. */
function commentItem(page: Page, content: string) {
  return commentRegion(page)
    .getByRole('listitem')
    .filter({ has: page.locator('[data-part="content"]').getByText(content, { exact: true }) });
}

/** 이 페이지가 받은 `method path` 응답을 기다린다. 동작(클릭) 전에 불러 둔다. */
function apiResponse(page: Page, method: string, path: string): Promise<Response> {
  return page.waitForResponse((r: Response) => r.request().method() === method && new URL(r.url()).pathname === path);
}

/** 댓글 작성·수정 응답(CM-D017·CM-D018 중 이 E2E가 확인하는 필드). */
interface CommentResponse {
  id: number;
  broadcastId: number;
  authorId: number;
  content: string;
  createdAt: string;
  updatedAt: string;
}

/** 화면에 보이는 댓글 본문(위에서부터). */
async function shownContents(page: Page): Promise<string[]> {
  return commentRegion(page).getByRole('listitem').locator('[data-part="content"]').allTextContents();
}

/**
 * 방송 상세 화면에서 댓글 한 건을 쓰고 실제 Backend 응답(201)을 확인한다. 등록하면 1페이지를 다시 읽어 맨 위에 보인다(FE-D183 (1)).
 * 반환값은 응답의 댓글 ID와 작성자 ID다.
 */
async function writeComment(page: Page, broadcastId: number, content: string): Promise<{ id: number; authorId: number }> {
  const comments = commentRegion(page);
  await expect(comments, '댓글 영역').toBeVisible();
  await comments.getByRole('textbox', { name: '댓글 입력' }).fill(content);
  const created = apiResponse(page, 'POST', commentsPath(broadcastId));
  await comments.getByRole('button', { name: '댓글 등록' }).click();
  const response = await created;
  expect(response.status(), '댓글 작성 응답').toBe(201);
  const body = (await response.json()) as CommentResponse;
  expect(body).toMatchObject({ broadcastId, content });
  await expect(comments.getByText('댓글을 등록했습니다.')).toBeVisible();
  await expect(comments.getByRole('listitem').first().locator('[data-part="content"]'), '새 댓글이 맨 위').toHaveText(content);
  return { id: body.id, authorId: body.authorId };
}

/** 댓글 목록 조회 응답(CM-D014). 화면 페이지 p는 요청 page p-1이다. */
interface CommentPage {
  items: Array<{ content: string }>;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/**
 * 페이지 넘김(FE-T113, FE-D196): 댓글이 없는 방송에 Fixture 21건(`댓글 1`~`댓글 21`, 번호가 클수록 최신)을 넣고, 실제 Backend 응답과
 * 화면이 같은 순서·건수인지 1페이지 → 다음 → 이전으로 확인한다. 같은 방송의 상태별 작성보다 먼저 부른다(FE-D196 (3)).
 */
async function checkCommentPages(page: Page, broadcastId: number, ownerId: number): Promise<void> {
  const total = 21;
  await insertComments({ broadcastId, authorId: ownerId, count: total });
  const comments = commentRegion(page);
  const nav = comments.getByRole('navigation', { name: '댓글 페이지 이동' });
  const listed = (apiPage: number) =>
    page.waitForResponse((r: Response) => {
      const url = new URL(r.url());
      return r.request().method() === 'GET' && url.pathname === commentsPath(broadcastId) && (url.searchParams.get('page') ?? '0') === String(apiPage);
    });
  const read = async (response: Promise<Response>): Promise<CommentPage> => {
    const done = await response;
    expect(done.status(), '댓글 목록 응답').toBe(200);
    return (await done.json()) as CommentPage;
  };
  const newestFirst = Array.from({ length: total }, (_, i) => `댓글 ${total - i}`);
  const expectedFirst = newestFirst.slice(0, 20);
  const expectedSecond = newestFirst.slice(20);

  const firstListed = listed(0);
  await comments.getByRole('button', { name: '댓글 새로고침' }).click();
  const first = await read(firstListed);
  expect(first).toMatchObject({ page: 0, size: 20, totalElements: total, totalPages: 2 });
  expect(first.items.map((item) => item.content), '1페이지 응답: 최신순 20건').toEqual(expectedFirst);
  await expect(nav.getByText('1 / 2 페이지')).toBeVisible();
  await expect.poll(() => shownContents(page), { message: '1페이지 화면' }).toEqual(expectedFirst);
  await expect(nav.getByRole('button', { name: '이전' })).toHaveAttribute('aria-disabled', 'true');

  const secondListed = listed(1);
  await nav.getByRole('button', { name: '다음' }).click();
  const second = await read(secondListed);
  expect(second).toMatchObject({ page: 1, size: 20, totalElements: total, totalPages: 2 });
  expect(second.items.map((item) => item.content), '2페이지 응답: 남은 1건').toEqual(expectedSecond);
  await expect(nav.getByText('2 / 2 페이지')).toBeVisible();
  await expect.poll(() => shownContents(page), { message: '2페이지 화면' }).toEqual(expectedSecond);
  await expect(nav.getByRole('button', { name: '다음' })).toHaveAttribute('aria-disabled', 'true');

  // 두 페이지를 이어 붙이면 중복·누락 없이 전체 최신순이다
  const joined = [...first.items, ...second.items].map((item) => item.content);
  expect(new Set(joined).size, '페이지 간 중복 없음').toBe(total);
  expect(joined, '페이지 간 누락 없음, 전체 최신순').toEqual(newestFirst);

  // 이전 버튼으로 1페이지에 돌아온다
  const backListed = listed(0);
  await nav.getByRole('button', { name: '이전' }).click();
  const back = await read(backListed);
  expect(back.items.map((item) => item.content), '1페이지 복귀 응답').toEqual(expectedFirst);
  await expect(nav.getByText('1 / 2 페이지')).toBeVisible();
  await expect.poll(() => shownContents(page), { message: '1페이지 복귀 화면' }).toEqual(expectedFirst);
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

  // 댓글 수정·삭제를 실제 Backend로 확인한다(FE-T113, FE-D195 (2)·(4), FE-D187 (3))
  const comments = commentRegion(page);
  await expect(comments.getByText('아직 댓글이 없습니다.')).toBeVisible();
  const first = `${token} 처음 쓴 댓글`;
  const written = await writeComment(page, id, first);
  const commentPath = `${commentsPath(id)}/${written.id}`;

  await commentItem(page, first).getByRole('button', { name: '내 댓글 수정' }).click();
  const fixed = `${token} 고친 댓글`;
  await comments.getByRole('textbox', { name: '댓글 수정 입력' }).fill(fixed);
  const updatedResponse = apiResponse(page, 'PATCH', commentPath);
  await comments.getByRole('button', { name: '수정 저장' }).click();
  const updated = await updatedResponse;
  expect(updated.status(), '댓글 수정 응답').toBe(200);
  const updatedBody = (await updated.json()) as CommentResponse;
  expect(updatedBody).toMatchObject({ id: written.id, content: fixed });
  expect(updatedBody.updatedAt, '수정 시각이 바뀜').not.toBe(updatedBody.createdAt);
  await expect(comments.getByText('댓글을 수정했습니다.')).toBeVisible();
  await expect(commentItem(page, fixed)).toHaveCount(1);
  await expect(commentItem(page, first)).toHaveCount(0);
  // 수정된 댓글에만 수정 시각을 더한다(FE-D179 (2))
  await expect(commentItem(page, fixed).locator(`time[datetime="${updatedBody.updatedAt}"]`)).toBeVisible();

  await commentItem(page, fixed).getByRole('button', { name: '내 댓글 삭제' }).click();
  const deletedResponse = apiResponse(page, 'DELETE', commentPath);
  await comments.getByRole('button', { name: '댓글 삭제' }).click();
  expect((await deletedResponse).status(), '댓글 삭제 응답').toBe(204);
  await expect(comments.getByText('댓글을 삭제했습니다.')).toBeVisible();
  await expect(comments.getByText('아직 댓글이 없습니다.')).toBeVisible();

  // 방송 삭제 뒤 차단(CM-D006, FE-D178 (2))에 쓸 댓글 하나와, 같은 로그인으로 상세를 열어 둔 두 번째 페이지(새 로그인 없음)
  const remaining = `${token} 남는 댓글`;
  await writeComment(page, id, remaining);
  const viewer = await page.context().newPage();
  // 두 번째 페이지가 삭제를 알아채는 길은 둘이다: 방송 조회(상세·시청자 수 GET)와 채팅의 `BROADCAST_DELETED` 알림(FE-D163 (3)).
  // POST 판정이 끝날 때까지 둘 다 붙잡아 둔다. 그래야 그 길로 먼저 입력창이 없어지는 경우를 POST 404 검증 성공으로 보지 않는다
  // (실제 POST 요청·응답으로만 판정, ④ 조건). 채팅 프레임은 버리지 않고 보관했다가 풀 때 전달한다
  let releaseHeld!: () => void;
  const held = new Promise<void>((resolve) => (releaseHeld = resolve));
  const broadcastPath = `/api/v1/broadcasts/${id}`;
  const isHeld = (url: URL) =>
    (url.pathname === broadcastPath || url.pathname.startsWith(`${broadcastPath}/`)) && !url.pathname.startsWith(commentsPath(id));
  // 보류는 대상 방송 토픽 구독이 확정된(RECEIPT) 뒤에 켠다. 그 전에 켜면 CONNECTED까지 붙잡혀 구독이 없고 삭제 알림도 오지 않는다
  const chat: {
    holding: boolean;
    queued: Array<{ link: WebSocketRoute; frame: string | Buffer }>;
    subscribeReceipt?: string;
    receipts: string[];
  } = { holding: false, queued: [], receipts: [] };
  const stompCommand = (frame: string) => frame.split('\n')[0] ?? '';
  const stompHeader = (frame: string, name: string) =>
    frame.split('\n\n')[0]!.split('\n').find((line) => line.startsWith(`${name}:`))?.slice(name.length + 1);
  await viewer.routeWebSocket(
    (url) => url.pathname === '/ws/chat',
    (link) => {
      const server = link.connectToServer();
      link.onMessage((frame) => {
        const text = String(frame);
        if (stompCommand(text) === 'SUBSCRIBE' && stompHeader(text, 'destination') === `/topic/chat/${id}`) {
          chat.subscribeReceipt = stompHeader(text, 'receipt');
        }
        server.send(frame);
      });
      server.onMessage((frame) => {
        if (chat.holding) {
          chat.queued.push({ link, frame });
          return;
        }
        const text = String(frame);
        if (stompCommand(text) === 'RECEIPT') chat.receipts.push(stompHeader(text, 'receipt-id') ?? '');
        link.send(frame);
      });
    },
  );
  const topicSubscribed = () => chat.subscribeReceipt !== undefined && chat.receipts.includes(chat.subscribeReceipt);
  const deletedNotices = () => chat.queued.filter(({ frame }) => String(frame).includes('BROADCAST_DELETED')).length;
  try {
    await viewer.goto(`/broadcasts/${id}`);
    await expect(commentItem(viewer, remaining)).toHaveCount(1);
    await viewer.route(isHeld, async (route) => {
      if (route.request().method() === 'GET') await held;
      await route.continue().catch(() => undefined);
    });
    await expect.poll(topicSubscribed, { message: '대상 방송 토픽 구독 RECEIPT', timeout: 10_000 }).toBe(true);
    chat.holding = true;
    const blocked = `${token} 삭제 뒤 쓴 댓글`;
    await commentRegion(viewer).getByRole('textbox', { name: '댓글 입력' }).fill(blocked);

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

    // 채팅 삭제 알림이 실제로 왔고 붙잡혀 있다(붙잡지 않았다면 이 알림이 먼저 화면을 끝낸다)
    await expect.poll(deletedNotices, { message: '보관한 채팅 삭제 알림' }).toBeGreaterThan(0);
    await expect(viewer.getByText('방송을 찾을 수 없습니다.'), '등록 전에는 삭제를 모름').toHaveCount(0);
    const rejectedResponse = apiResponse(viewer, 'POST', commentsPath(id));
    await commentRegion(viewer).getByRole('button', { name: '댓글 등록' }).click();
    const rejected = await rejectedResponse;
    expect(rejected.request().postDataJSON(), '실제로 보낸 작성 요청').toMatchObject({ content: blocked });
    expect(rejected.status(), '삭제된 방송의 댓글 작성').toBe(404);
    expect(await rejected.json()).toMatchObject({ code: 'BROADCAST_NOT_FOUND' });
    await expect(viewer.getByText('방송을 찾을 수 없습니다.'), '작성 거부로 화면 전체를 끝냄').toBeVisible();
    await expect(commentRegion(viewer)).toHaveCount(0);
  } finally {
    releaseHeld();
    chat.holding = false;
    for (const { link, frame } of chat.queued.splice(0)) {
      try {
        link.send(frame);
      } catch {
        // 이미 닫힌 연결이면 전달할 곳이 없다
      }
    }
    await viewer.close();
  }

  // 공개 목록 조회도 막고, 상세 화면은 방송 없음이다
  const listAfterDelete = await page.request.get(commentsPath(id));
  expect(listAfterDelete.status(), '삭제된 방송의 댓글 목록').toBe(404);
  expect(await listAfterDelete.json()).toMatchObject({ code: 'BROADCAST_NOT_FOUND' });
  await page.goto(`/broadcasts/${id}`);
  await expect(page.getByText('방송을 찾을 수 없습니다.')).toBeVisible();
  await expect(commentRegion(page)).toHaveCount(0);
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

    // 위의 시각 표시 수를 센 뒤에 댓글을 만든다(댓글도 <time>을 쓴다). READY는 페이지 넘김을 먼저 확인한다(FE-D196 (3))
    if (state === 'READY') await checkCommentPages(page, ids.READY, ownerId);
    // 상태별 댓글 이용: 네 상태 모두 화면에서 쓴 댓글이 저장되고, 방송 상세 표시는 그대로다(CM-D006, FE-D195 (4))
    await writeComment(page, ids[state], `${token} ${state} 상태 댓글`);
    await expect(page.getByRole('heading', { name: `${token} ${state}` })).toBeVisible();
    await expect(page.getByText(STATUS_TEXT[state], { exact: true }), `${state} 배지 유지`).toBeVisible();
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
  const token = uniqueToken();
  const title = `${token} 타인`;
  const id = await createReadyBroadcast(page, title);
  // 작성자 권한(FE-T113, FE-D195 (3)): 화면의 수정·삭제 수단만 본다. 권한 거부 응답은 Backend 통합 테스트가 맡는다
  const ownerComment = `${token} 소유자 댓글`;
  await page.goto(`/broadcasts/${id}`);
  await writeComment(page, id, ownerComment);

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

    // 다른 회원은 남의 댓글을 보지만 그 항목에는 수정·삭제가 없고, 자기가 쓴 항목에만 있다
    const otherComment = `${token} 다른 회원 댓글`;
    await other.goto(`/broadcasts/${id}`);
    await expect(commentItem(other, ownerComment)).toHaveCount(1);
    await writeComment(other, id, otherComment);
    for (const [viewer, own, others] of [
      [other, otherComment, ownerComment],
      [page, ownerComment, otherComment],
    ] as const) {
      if (viewer === page) {
        await page.reload();
        await expect(commentItem(page, otherComment)).toHaveCount(1);
      }
      for (const name of ['내 댓글 수정', '내 댓글 삭제']) {
        await expect(commentItem(viewer, own).getByRole('button', { name }), `자기 댓글: ${name}`).toHaveCount(1);
        await expect(commentItem(viewer, others).getByRole('button', { name }), `남의 댓글: ${name} 없음`).toHaveCount(0);
      }
    }
  } finally {
    await otherContext.close();
  }
});
