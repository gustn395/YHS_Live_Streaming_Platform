import { randomBytes } from 'node:crypto';
import http from 'node:http';
import { devices, expect, test, type Page, type WebSocket, type WebSocketRoute } from '@playwright/test';
import { createReadyBroadcast } from './support/broadcasts';
import { advanceBroadcastState, applyBroadcastState, insertChatHistory, insertDonationMessage } from './support/dbFixture';
import { buildChatClientBundle, type ChatClientBundle } from './support/chatClientBundle';
import { readE2eEnv } from './support/env';
import { ACCESS_COOKIE, REFRESH_COOKIE, logInToApp } from './support/session';

/**
 * E2E-20 채팅 연결 기반(FE-T104, FE-D146). 연결·구독·정리 프레임을 직접 다루려고 앱 화면 대신 채팅 클라이언트를 테스트 번들로 주입해 실제 브라우저 →
 * Frontend 서버 프록시(`/ws/chat`, FE-D145) → Backend 인증·인가(CH-D015~D017)를 확인한다.
 *
 * 판정 근거(Backend 계약 안):
 * - HTTP Upgrade: 브라우저 WebSocket이 열려 클라이언트가 CONNECT 프레임을 보냈다(열리지 않으면 프레임을 보낼 수 없다).
 * - STOMP CONNECT: CONNECTED 프레임을 받았다.
 * - SUBSCRIBE: 그 구독의 receipt에 대한 RECEIPT를 받았다(CH-D041, FE-D167 (1)). 없는 방송의 거부를 대조로 둔다.
 * - 정리: DISCONNECT의 receipt에 대한 RECEIPT를 받고 소켓이 닫혔다.
 * 한계: Topic 메시지 도착은 E2E-21이 확인한다. 로그인 연결 여부는 서버 내부 판정이라 화면에서 볼 수 없고,
 * 인증 쿠키가 있는 페이지에서 연결했다는 것만 확인한다.
 */

interface Frames {
  socket: () => WebSocket | undefined;
  sent: string[];
  received: string[];
}

/** 명령 이름. heartbeat(줄바꿈만 있는 프레임)는 빈 문자열이다. */
function command(frame: string): string {
  return frame.split('\n')[0] ?? '';
}
const commands = (frames: string[]) => frames.map(command).filter((name) => name !== '');

function header(frame: string, name: string): string | undefined {
  const line = frame.split('\n\n')[0]!.split('\n').find((l) => l.startsWith(`${name}:`));
  return line?.slice(name.length + 1);
}

/** 그 페이지의 `/ws/chat` WebSocket 프레임을 기록한다. */
function recordChatFrames(page: Page): Frames {
  const frames: Frames = { socket: () => undefined, sent: [], received: [] };
  let socket: WebSocket | undefined;
  frames.socket = () => socket;
  page.on('websocket', (ws) => {
    if (new URL(ws.url()).pathname !== '/ws/chat') return;
    socket = ws;
    ws.on('framesent', ({ payload }) => frames.sent.push(String(payload)));
    ws.on('framereceived', ({ payload }) => frames.received.push(String(payload)));
  });
  return frames;
}

/**
 * Frontend 서버에 WebSocket Upgrade 요청을 보내 답이 오는지 본다. Vite 프록시는 키와 맞지 않는 경로를 Backend로 넘기지 않고 답하지 않는다.
 * 답(101 또는 HTTP 상태)이 오면 그 요청이 어딘가에서 처리된 것이다.
 */
function upgradeAnswer(path: string, waitMs: number): Promise<string> {
  const base = new URL(readE2eEnv().baseUrl);
  return new Promise((resolve) => {
    const req = http.request({
      host: base.hostname,
      port: base.port,
      path,
      headers: {
        Connection: 'Upgrade',
        Upgrade: 'websocket',
        'Sec-WebSocket-Version': '13',
        'Sec-WebSocket-Key': randomBytes(16).toString('base64'),
        Origin: base.origin,
      },
    });
    const finish = (answer: string) => {
      clearTimeout(timer);
      req.destroy();
      resolve(answer);
    };
    const timer = setTimeout(() => finish('no-answer'), waitMs);
    req.on('upgrade', (res, socket) => {
      socket.destroy();
      finish(`upgrade ${res.statusCode}`);
    });
    req.on('response', (res) => {
      res.resume();
      finish(`http ${res.statusCode}`);
    });
    req.on('error', (error: NodeJS.ErrnoException) => finish(`error ${error.code ?? ''}`));
    req.end();
  });
}

let bundle: ChatClientBundle | undefined;

test.describe('E2E-20 채팅 연결 기반', () => {
  test.beforeAll(async () => {
    bundle = await buildChatClientBundle();
  });
  test.afterAll(async () => {
    await bundle?.dispose();
  });

  async function injectClient(page: Page) {
    if (bundle === undefined) throw new Error('테스트 번들이 없다');
    await page.addScriptTag({ path: bundle.file });
    await expect.poll(() => page.evaluate(() => window.chatE2e !== undefined)).toBe(true);
  }

  async function openAndConnect(page: Page, broadcastId: number) {
    const handle = await page.evaluate((id) => window.chatE2e!.open(id), broadcastId);
    await expect.poll(() => page.evaluate((h) => window.chatE2e!.states(h).at(-1), handle)).toEqual({ status: 'connected' });
    return handle;
  }

  /** Upgrade·CONNECT·SUBSCRIBE를 따로 판정하고 정리(UNSUBSCRIBE → DISCONNECT → RECEIPT)까지 확인한다. */
  async function expectConnectSubscribeAndClose(page: Page, frames: Frames, broadcastId: number) {
    const handle = await openAndConnect(page, broadcastId);

    // HTTP Upgrade: 소켓이 열려 CONNECT를 보냈다. CSRF 토큰 헤더가 실렸다(값은 출력하지 않는다)
    const connect = frames.sent.find((f) => command(f) === 'CONNECT');
    expect(connect, 'Upgrade 뒤 CONNECT 송신').toBeDefined();
    expect(header(connect!, 'X-XSRF-TOKEN')?.length ?? 0, 'CONNECT의 CSRF 토큰').toBeGreaterThan(0);
    // STOMP CONNECT 성공
    expect(frames.received.map(command), 'CONNECTED 수신').toContain('CONNECTED');
    const subscribe = frames.sent.find((f) => command(f) === 'SUBSCRIBE');
    expect(subscribe && header(subscribe, 'destination')).toBe(`/topic/chat/${broadcastId}`);

    const receipts = () => frames.received.filter((f) => command(f) === 'RECEIPT').map((f) => header(f, 'receipt-id'));
    const requested = (name: string) => header(frames.sent.find((f) => command(f) === name)!, 'receipt');
    expect(requested('SUBSCRIBE'), '구독 확인 요청').toBeDefined();
    expect(receipts(), 'SUBSCRIBE에 대한 RECEIPT').toEqual([requested('SUBSCRIBE')]);

    await page.evaluate((h) => window.chatE2e!.close(h), handle);
    await expect.poll(receipts, 'DISCONNECT에 대한 RECEIPT').toHaveLength(2);
    expect(commands(frames.sent)).toEqual(['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT']);
    expect(receipts()[1]).toBe(requested('DISCONNECT'));
    expect(frames.received.map(command), 'SUBSCRIBE 거부 없음').not.toContain('ERROR');
    await expect.poll(() => frames.socket()?.isClosed()).toBe(true);
  }

  test('E2E-20 비로그인·로그인 연결이 /ws/chat으로 연결·구독·정리되고, 없는 방송 구독은 거부된다', async ({ page, browser }) => {
    // 준비: 소유자가 로그인해 READY 방송을 만든다(구독은 상태와 무관, CH-D017 (1))
    await logInToApp(page);
    const broadcastId = await createReadyBroadcast(page, `E2E-CH-${randomBytes(4).toString('hex')}`);

    await test.step('로그인 연결', async () => {
      await page.goto('/app');
      const cookies = await page.context().cookies();
      expect(cookies.some((c) => c.name === ACCESS_COOKIE), '인증 쿠키가 있는 페이지').toBe(true);
      const frames = recordChatFrames(page);
      await injectClient(page);
      await expectConnectSubscribeAndClose(page, frames, broadcastId);
    });

    const anonymous = await browser.newContext();
    try {
      const guest = await anonymous.newPage();
      await guest.goto('/');
      expect((await anonymous.cookies()).some((c) => c.name === ACCESS_COOKIE), '비로그인 페이지').toBe(false);
      await injectClient(guest);

      await test.step('비로그인 연결', async () => {
        const frames = recordChatFrames(guest);
        await expectConnectSubscribeAndClose(guest, frames, broadcastId);
      });

      await test.step('없는 방송 구독은 ERROR(AUTH_ACCESS_DENIED)와 연결 종료', async () => {
        const frames = recordChatFrames(guest);
        const handle = await guest.evaluate(() => window.chatE2e!.open(987654321));
        await expect
          .poll(() => guest.evaluate((h) => window.chatE2e!.states(h).at(-1), handle))
          .toEqual({ status: 'ended', cause: 'server-error', code: 'AUTH_ACCESS_DENIED' });
        const error = frames.received.find((f) => command(f) === 'ERROR');
        expect(error && header(error, 'message')).toBe('AUTH_ACCESS_DENIED');
        await expect.poll(() => frames.socket()?.isClosed()).toBe(true);
      });

      // Vite 프록시는 키와 맞지 않는 경로의 Upgrade에 응답하지 않고 그대로 둔다(Backend로 넘기지 않음). 그래서 오류를 기다리지 않고
      // 정해진 시간 안에 open이 오지 않으면 연결되지 않은 것으로 본다(CH-FE-01 S4).
      await test.step('/ws/chat 밖의 /ws 경로는 WebSocket으로 연결되지 않는다(FE-D145)', async () => {
        const results = await guest.evaluate(
          ({ paths, waitMs }) =>
            Promise.all(
              paths.map(
                (p) =>
                  new Promise<string>((resolve) => {
                    const ws = new WebSocket(new URL(p, location.href).toString().replace(/^http/, 'ws'));
                    const timer = setTimeout(() => {
                      ws.close();
                      resolve('not-open');
                    }, waitMs);
                    ws.onopen = () => {
                      clearTimeout(timer);
                      ws.close();
                      resolve('open');
                    };
                    ws.onerror = () => {
                      clearTimeout(timer);
                      resolve('not-open');
                    };
                  }),
              ),
            ),
          { paths: ['/ws/chat/extra', '/ws/other'], waitMs: 3_000 },
        );
        expect(results).toEqual(['not-open', 'not-open']);
        // 브라우저에서는 "Backend가 거절"과 "넘기지 않음"이 같아 보인다. 프록시가 넘기면 Backend가 HTTP로 답한다(접두어 매칭 변형에서 401 확인).
        for (const path of ['/ws/chat/extra', '/ws/other']) {
          expect(await upgradeAnswer(path, 3_000), `${path}는 Backend로 넘기지 않는다`).toBe('no-answer');
        }
      });
    } finally {
      await anonymous.close();
    }
  });
});

/**
 * E2E-21 채팅 패널(FE-T105, FE-D153). 실제 화면(제품 번들)으로 이전 기록·실시간 도착·안전한 출력·스크롤 위치를 확인한다.
 * LIVE 방송과 이전 기록은 SQL Fixture로 준비하고, 실시간 메시지는 로그인한 페이지에서 실제 쿠키·CSRF·인가를 거친 STOMP SEND로 보낸다.
 * 전송 화면은 CH-FE-03이므로 SEND는 이 테스트에 필요한 만큼만 둔다.
 */

/** 로그인한 페이지에서 메시지 한 건을 보낸다. SEND 뒤 DISCONNECT의 RECEIPT를 받아 ERROR(인증·인가 거부) 없이 처리됐음을 확인한다. */
async function sendChat(page: Page, broadcastId: number, content: string): Promise<void> {
  const received = await page.evaluate(
    ({ id, text }) =>
      new Promise<string[]>((resolve, reject) => {
        const csrf = /(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1];
        if (csrf === undefined) {
          reject(new Error('XSRF-TOKEN 쿠키가 없다'));
          return;
        }
        const commands: string[] = [];
        const frame = (lines: string[], body = '') => `${lines.join('\n')}\n\n${body}\0`;
        const ws = new WebSocket(`${location.origin.replace(/^http/, 'ws')}/ws/chat`, ['v12.stomp']);
        const finish = () => {
          clearTimeout(timer);
          ws.close();
          resolve(commands);
        };
        const timer = setTimeout(finish, 5_000);
        ws.onerror = finish;
        ws.onclose = finish;
        ws.onopen = () => ws.send(frame(['CONNECT', 'accept-version:1.2', 'heart-beat:0,0', `X-XSRF-TOKEN:${decodeURIComponent(csrf)}`]));
        ws.onmessage = ({ data }) => {
          const command = String(data).split('\n')[0] ?? '';
          commands.push(command);
          if (command === 'CONNECTED') {
            const body = JSON.stringify({ clientMessageId: crypto.randomUUID(), content: text });
            ws.send(frame(['SEND', `destination:/app/chat/${id}/send`, 'content-type:application/json'], body));
            ws.send(frame(['DISCONNECT', 'receipt:bye']));
          } else if (command === 'RECEIPT' || command === 'ERROR') {
            finish();
          }
        };
      }),
    { id: broadcastId, text: content },
  );
  expect(received, 'SEND가 거부되지 않음').toEqual(['CONNECTED', 'RECEIPT']);
}

/** 전송 제한 소진의 시도 결과. `at`은 SEND를 보낸 브라우저 시각(ms)이다. */
interface LimitAttempt {
  text: string;
  outcome: 'saved' | 'rejected' | 'no-answer';
  code?: string;
  at: number;
}

/**
 * 로그인한 페이지에서 같은 회원의 STOMP 연결 하나로 회원 단위 전송 제한(CH-D025)의 긴 창을 소진한다(FE-D194 (1)~(3)).
 * - 개인 오류 큐, Topic 순서로 구독하고 Topic 구독의 RECEIPT를 받은 뒤 보낸다(개인 오류 큐 구독에는 RECEIPT가 없다, stomp-protocol 2.2절). 결과는 RECEIPT가 아니라 Topic의 자기 메시지(저장됨) 또는 개인 오류로 판정한다.
 * - 한 건씩 결과를 확인한 뒤 다음을 보낸다. 짧은 창(1초 2회)에 닿지 않게 2건마다 1.1초를 쉰다.
 * - 처음 거부를 받거나 `maxAttempts`에 닿으면 멈추고, 성공·실패와 관계없이 DISCONNECT 뒤 소켓을 닫는다.
 */
async function exhaustSendLimit(page: Page, broadcastId: number, prefix: string, maxAttempts: number): Promise<LimitAttempt[]> {
  return page.evaluate(
    ({ id, prefix: label, max }) =>
      new Promise<LimitAttempt[]>((resolve, reject) => {
        const csrf = /(?:^|; )XSRF-TOKEN=([^;]*)/.exec(document.cookie)?.[1];
        if (csrf === undefined) {
          reject(new Error('XSRF-TOKEN 쿠키가 없다'));
          return;
        }
        const attempts: LimitAttempt[] = [];
        const frame = (lines: string[], body = '') => `${lines.join('\n')}\n\n${body}\0`;
        const ws = new WebSocket(`${location.origin.replace(/^http/, 'ws')}/ws/chat`, ['v12.stomp']);
        let pending: { text: string; clientMessageId: string; timer: number } | undefined;
        let done = false;
        const overall = window.setTimeout(() => finish(new Error('전송 제한 소진이 30초 안에 끝나지 않았다')), 30_000);
        function finish(error?: Error) {
          if (done) return;
          done = true;
          window.clearTimeout(overall);
          if (pending !== undefined) window.clearTimeout(pending.timer);
          try {
            if (ws.readyState === WebSocket.OPEN) ws.send(frame(['DISCONNECT']));
          } finally {
            ws.close();
          }
          if (error === undefined) resolve(attempts);
          else reject(new Error(`${error.message} (시도 ${JSON.stringify(attempts)})`));
        }
        const settle = (outcome: LimitAttempt['outcome'], code?: string) => {
          if (pending === undefined) return;
          window.clearTimeout(pending.timer);
          attempts[attempts.length - 1] = { ...attempts[attempts.length - 1]!, outcome, ...(code === undefined ? {} : { code }) };
          pending = undefined;
          if (outcome !== 'saved' || attempts.length >= max) {
            finish();
            return;
          }
          // 2건마다 1.1초: 어느 1초 구간에도 이전 기록이 2건을 넘지 않는다
          window.setTimeout(sendNext, attempts.length % 2 === 0 ? 1_100 : 0);
        };
        function sendNext() {
          if (done) return;
          const text = `${label} ${attempts.length + 1}`;
          const clientMessageId = crypto.randomUUID();
          attempts.push({ text, outcome: 'no-answer', at: Date.now() });
          pending = { text, clientMessageId, timer: window.setTimeout(() => settle('no-answer'), 5_000) };
          ws.send(frame(['SEND', `destination:/app/chat/${id}/send`, 'content-type:application/json'], JSON.stringify({ clientMessageId, content: text })));
        }
        ws.onerror = () => finish(new Error('소진용 WebSocket 오류'));
        ws.onclose = () => finish(done ? undefined : new Error('소진용 WebSocket이 먼저 닫혔다'));
        ws.onopen = () => ws.send(frame(['CONNECT', 'accept-version:1.2', 'heart-beat:0,0', `X-XSRF-TOKEN:${decodeURIComponent(csrf)}`]));
        ws.onmessage = ({ data }) => {
          const raw = String(data);
          const [head = '', body = ''] = raw.replace(/\0$/, '').split('\n\n');
          const [command = '', ...headers] = head.split('\n');
          const value = (name: string) => headers.find((h) => h.startsWith(`${name}:`))?.slice(name.length + 1);
          if (command === 'CONNECTED') {
            ws.send(frame(['SUBSCRIBE', 'id:errors', 'destination:/user/queue/errors']));
            ws.send(frame(['SUBSCRIBE', 'id:topic', `destination:/topic/chat/${id}`, 'receipt:topic']));
          } else if (command === 'RECEIPT' && value('receipt-id') === 'topic' && attempts.length === 0) {
            sendNext();
          } else if (command === 'ERROR') {
            finish(new Error(`소진용 연결 ERROR ${value('message') ?? ''}`));
          } else if (command === 'MESSAGE' && pending !== undefined) {
            const parsed = JSON.parse(body) as { type?: string; data?: { content?: string }; code?: string; clientMessageId?: string };
            if (value('subscription') === 'topic' && parsed.type === 'CHAT_MESSAGE' && parsed.data?.content === pending.text) settle('saved');
            else if (value('subscription') === 'errors' && parsed.clientMessageId === pending.clientMessageId) settle('rejected', parsed.code);
          }
        };
      }),
    { id: broadcastId, prefix, max: maxAttempts },
  );
}

/** 그 방송의 최신 기록 본문(최대 100건). */
async function historyContents(page: Page, broadcastId: number): Promise<string[]> {
  return page.evaluate(async (id) => {
    const response = await fetch(`/api/v1/broadcasts/${id}/chats?size=100`);
    if (!response.ok) throw new Error(`기록 조회 실패 ${response.status}`);
    return ((await response.json()) as { items: { content: string }[] }).items.map((item) => item.content);
  }, broadcastId);
}

/** 댓글 작성 요청(`POST /api/v1/broadcasts/{id}/comments`). */
const COMMENT_POST_PATH = /\/api\/v1\/broadcasts\/\d+\/comments$/;

/** 로그인한 페이지의 방송 상세에서 댓글 한 건을 쓴다(FE-T112). 요청에 로그인 회원의 ID가 실리고 Backend가 저장하는지도 본다(FE-T114). */
async function writeComment(page: Page, memberId: number, content: string): Promise<void> {
  const comments = page.getByRole('region', { name: '댓글', exact: true });
  const input = comments.getByRole('textbox', { name: '댓글 입력' });
  await input.fill(content);
  const response = page.waitForResponse((r) => r.request().method() === 'POST' && COMMENT_POST_PATH.test(r.url()));
  await comments.getByRole('button', { name: '댓글 등록' }).click();
  const saved = await response;
  expect(saved.request().postDataJSON()).toEqual({ content, expectedMemberId: memberId });
  expect(saved.status()).toBe(201);
  expect(await saved.json()).toMatchObject({ authorId: memberId, content });
  await expect(comments.getByText('댓글을 등록했습니다.')).toBeVisible();
  await expect(input).toHaveValue('');
  await expect(comments.getByRole('listitem'), '등록하면 목록을 다시 조회한다').toHaveCount(1);
}

test('E2E-21 비로그인 시청자가 이전 기록을 불러오고 실시간 채팅을 안전하게 본다', async ({ page, browser }) => {
  await logInToApp(page);
  const ownerId = await page.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);
  const broadcastId = await createReadyBroadcast(page, `E2E-CH-${randomBytes(4).toString('hex')}`);
  await applyBroadcastState({ broadcastId, ownerId, state: 'LIVE' });
  await insertChatHistory({ broadcastId, senderId: ownerId, count: 35 });
  // 화면 연결이 만든 CSRF 쿠키를 보내기에 쓴다
  await page.goto(`/broadcasts/${broadcastId}`);
  await expect(page.getByRole('log').getByText('기록 35', { exact: true })).toBeVisible();

  const anonymous = await browser.newContext();
  try {
    const guest = await anonymous.newPage();
    const frames = recordChatFrames(guest);
    const dialogs: string[] = [];
    guest.on('dialog', (dialog) => {
      dialogs.push(dialog.message());
      void dialog.dismiss();
    });
    await guest.goto(`/broadcasts/${broadcastId}`);
    expect((await anonymous.cookies()).some((c) => c.name === ACCESS_COOKIE), '비로그인 페이지').toBe(false);

    const log = guest.getByRole('log');
    const lines = log.getByRole('listitem');
    const fromBottom = () => log.evaluate((el) => el.scrollHeight - el.scrollTop - el.clientHeight);
    /** 그 글자가 있는 줄이 상자 위 끝에서 떨어진 거리(px). */
    const offsetOf = (text: string) =>
      lines.filter({ has: guest.getByText(text, { exact: true }) }).evaluate((li) => li.getBoundingClientRect().top - li.closest('[role="log"]')!.getBoundingClientRect().top);

    await test.step('최신 30건이 오래된 순서로 보이고 맨 아래에 있다', async () => {
      await expect(lines).toHaveCount(30);
      await expect(lines.first()).toContainText('기록 6');
      await expect(lines.last()).toContainText('기록 35');
      await expect.poll(fromBottom).toBeLessThanOrEqual(1);
      await expect.poll(() => frames.sent.map(command)).toContain('SUBSCRIBE');
    });

    await test.step('맨 아래에서는 실시간 메시지를 따라가고, HTML 본문은 글자로 보인다', async () => {
      const html = '<img src=x onerror="alert(1)"><script>alert(2)</script>';
      await sendChat(page, broadcastId, html);
      await expect(log.getByText(html, { exact: true })).toBeVisible();
      await expect(lines).toHaveCount(31);
      expect(frames.received.map(command), '제품 화면이 Topic 메시지를 받음').toContain('MESSAGE');
      await expect(log.locator('img, script')).toHaveCount(0);
      await expect.poll(fromBottom).toBeLessThanOrEqual(1);
    });

    await test.step('이전 기록을 불러와도 보던 위치를 유지한다', async () => {
      // 맨 아래에서 누르면 맨 위로 이동하므로(FE-D149 (4)) 첫 줄의 위치는 맨 위일 때의 값이다
      await expect.poll(fromBottom).toBeLessThanOrEqual(1);
      const before = (await offsetOf('기록 6')) + (await log.evaluate((el) => el.scrollTop));
      const boxBefore = await log.boundingBox();
      await guest.getByRole('button', { name: '이전 채팅 보기' }).click();
      await expect(lines).toHaveCount(36);
      await expect(lines.first()).toContainText('기록 1');
      expect(Math.abs((await offsetOf('기록 6')) - before), '기록 6의 위치 변화').toBeLessThanOrEqual(1);
      await expect(guest.getByRole('button', { name: '이전 채팅 보기' })).toHaveCount(0);
      expect((await log.boundingBox())?.y, '버튼이 사라져도 목록 상자가 움직이지 않음').toBe(boxBefore?.y);
    });

    await test.step('위를 볼 때는 화면을 움직이지 않고 새 메시지 버튼을 보인다', async () => {
      const before = await log.evaluate((el) => el.scrollTop);
      await sendChat(page, broadcastId, '위를 볼 때 온 채팅');
      const jump = guest.getByRole('button', { name: '새 메시지' });
      await expect(jump).toBeVisible();
      expect(await log.evaluate((el) => el.scrollTop)).toBe(before);
      await jump.click();
      await expect.poll(fromBottom).toBeLessThanOrEqual(1);
      await expect(log.getByText('위를 볼 때 온 채팅', { exact: true })).toHaveCount(1);
      await expect(jump).toHaveCount(0);
    });

    // 댓글·채팅 공존 확인(FE-T111, FE-D180). 페이지 이동·오류는 Vitest(CommentSection.test.tsx)가 본다
    await test.step('댓글을 채팅과 함께 보고, HTML은 글자로, 줄바꿈은 그대로 보이며 좁은 화면에서도 가로로 넘치지 않는다', async () => {
      const content = `<img src=x onerror="alert(3)">\n둘째 줄 \u202E${'W'.repeat(300)}`;
      const comments = guest.getByRole('region', { name: '댓글', exact: true });
      const empty = comments.getByText('아직 댓글이 없습니다.');
      await expect(empty).toBeVisible(); // 첫 조회가 끝난 뒤에 쓴다. 늦은 첫 조회가 새 댓글을 읽지 않게 한다
      await writeComment(page, ownerId, content);
      await expect(empty).toBeVisible(); // 새로고침해야 보인다(FE-D178)
      await comments.getByRole('button', { name: '댓글 새로고침' }).click();
      const body = comments.getByRole('listitem').locator('[data-part="content"]');
      await expect(body).toHaveCount(1);
      expect(await body.evaluate((el: HTMLElement) => el.innerText), '줄바꿈 유지').toBe(content);
      await expect(comments.locator('img, script')).toHaveCount(0);
      for (const el of [body, comments.getByRole('listitem').locator('bdi')]) {
        await expect(el, '방향 문자의 영향을 요소 안에 가둔다').toHaveCSS('unicode-bidi', 'isolate');
      }
      await expect(lines, '댓글을 새로 읽어도 채팅은 그대로다').toHaveCount(37);

      await guest.setViewportSize({ width: 320, height: 800 });
      const overflow = (el: Element) => el.scrollWidth - el.clientWidth;
      expect(await body.evaluate(overflow), '본문 가로 넘침').toBeLessThanOrEqual(0);
      expect(await guest.locator('html').evaluate(overflow), '화면 가로 넘침').toBeLessThanOrEqual(0);
      await expect(log).toBeVisible();
    });

    // 작성의 회원 불일치(FE-T114, FE-D190, comment CM-D024). 다른 탭의 로그인으로 공용 인증 쿠키만 바뀌고 이 탭은 아직 모르는 상태를
    // 실제 쿠키로 만든다. 탭 사이 동기화 코드는 쓰지 않고, Backend 응답도 바꾸지 않는다
    await test.step('다른 회원으로 쿠키가 바뀐 뒤 쓴 댓글은 409로 거부되고 저장되지 않으며, 화면은 재인증 필요로 바뀌고 다시 보내지 않는다', async () => {
      const other = await browser.newContext();
      try {
        await logInToApp(await other.newPage());
        const authCookies = (await other.cookies()).filter((c) => c.name === ACCESS_COOKIE || c.name === REFRESH_COOKIE);
        expect(authCookies.map((c) => c.name).sort(), '다른 회원의 인증 쿠키').toEqual([ACCESS_COOKIE, REFRESH_COOKIE].sort());
        await page.context().addCookies(authCookies);
      } finally {
        await other.close();
      }

      const comments = page.getByRole('region', { name: '댓글', exact: true });
      const posts: string[] = [];
      const isCommentPost = (method: string, url: string) => method === 'POST' && COMMENT_POST_PATH.test(url);
      page.on('request', (r) => {
        if (isCommentPost(r.method(), r.url())) posts.push(r.url());
      });
      const rejectedContent = '회원이 바뀐 뒤 쓴 댓글';
      await comments.getByRole('textbox', { name: '댓글 입력' }).fill(rejectedContent);
      const response = page.waitForResponse((r) => isCommentPost(r.request().method(), r.url()));
      await comments.getByRole('button', { name: '댓글 등록' }).click();
      const rejected = await response;
      expect(rejected.request().postDataJSON(), '화면이 보여 준 회원의 ID를 보냄').toEqual({ content: rejectedContent, expectedMemberId: ownerId });
      expect(rejected.status()).toBe(409);
      expect(await rejected.json()).toMatchObject({ code: 'MEMBER_EXPECTED_MEMBER_MISMATCH' });

      await expect(comments.getByRole('alert')).toHaveText('로그인한 회원이 바뀌어 댓글을 등록하지 않았습니다. 다시 로그인해 주세요.');
      await expect(comments.getByRole('link', { name: '로그인하고 댓글 쓰기' }), '재인증 필요로 바뀜').toBeVisible();
      await expect(comments.getByRole('textbox', { name: '댓글 입력' }), '작성창을 닫음').toHaveCount(0);

      // 다시 보내기가 있었다면 409 처리 뒤 바로 나간다. 그 뒤에 시작한 목록 조회의 응답까지 받은 다음 센다(고정 대기 없음)
      const listed = page.waitForResponse((r) => r.request().method() === 'GET' && /\/api\/v1\/broadcasts\/\d+\/comments(\?|$)/.test(r.url()));
      await comments.getByRole('button', { name: '댓글 새로고침' }).click();
      expect((await listed).status()).toBe(200);
      await expect(comments.getByRole('alert'), '같은 방송의 목록을 다시 읽어도 안내 유지').toBeVisible();
      expect(posts, '목록을 다시 읽을 때까지 다시 보내지 않음').toHaveLength(1);

      const guestComments = guest.getByRole('region', { name: '댓글', exact: true });
      // 화면은 새로고침 전에도 1건이라, 판정은 거부 뒤에 시작한 목록 조회의 실제 응답으로 한다
      const guestListed = guest.waitForResponse((r) => r.request().method() === 'GET' && /\/api\/v1\/broadcasts\/\d+\/comments(\?|$)/.test(r.url()));
      await guestComments.getByRole('button', { name: '댓글 새로고침' }).click();
      const stored = (await (await guestListed).json()) as { items: { content: string }[]; totalElements: number };
      expect(stored.totalElements, '거부된 댓글은 저장되지 않음').toBe(1);
      expect(stored.items.map((c) => c.content)).not.toContain(rejectedContent);
      await expect(guestComments.getByText(rejectedContent)).toHaveCount(0);
      expect(posts, '비로그인 화면의 조회가 끝날 때까지 다시 보내지 않음').toHaveLength(1);
    });
    expect(dialogs, '본문의 스크립트가 실행되지 않음').toEqual([]);
  } finally {
    await anonymous.close();
  }
});

/**
 * E2E-22 채팅 작성·삭제(FE-T106, FE-D161). 두 회원이 서로 다른 브라우저에서 제품 화면만으로 보내고 받고 지운다.
 * 오류 code·순서 역전·복원은 Vitest(ChatComposer.test.tsx)가 확인한다.
 * CH-FE-05 확장(FE-T109): 비로그인 모바일 화면(FE-D192 (2))과 회원 단위 전송 제한(FE-D194)을 같은 방송에서 이어서 본다. 로그인은 2회 그대로다.
 * CH-FE-06 확장(FE-T110, FE-D234): 화면을 열기 전에 넣은 시청자의 후원 메시지 2건을 세 화면이 기록으로 보고, 소유자만 지울 수 있다. 모두 지운 뒤의 빈 기록 확인은 그대로다.
 * 한계: 모바일은 Chromium 에뮬레이션이고, 전송 제한은 테스트용 STOMP 연결로 소진한다(사용자 행동과 다름). 후원 메시지는 SQL Fixture라 실시간 전파는 확인하지 않는다.
 */
test('E2E-22 로그인 회원이 채팅을 보내고, 작성자와 방송 소유자가 지우면 두 화면에서 사라진다', async ({ page: owner, browser }) => {
  // 전송 제한 창(10초)을 비우는 대기와 소진(약 6초)이 있어 기본 30초보다 길게 둔다
  test.setTimeout(60_000);
  await logInToApp(owner);
  const ownerId = await owner.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);
  const broadcastId = await createReadyBroadcast(owner, `E2E-CH-${randomBytes(4).toString('hex')}`);
  await applyBroadcastState({ broadcastId, ownerId, state: 'LIVE' });

  const viewerContext = await browser.newContext();
  // 모바일 화면(FE-D192 (2)): 비로그인 시청자라 로그인 수는 늘지 않는다. 실제 모바일 엔진이 아닌 Chromium 에뮬레이션이다
  const mobileContext = await browser.newContext({ ...devices['Pixel 7'] });
  try {
    const viewer = await viewerContext.newPage();
    await logInToApp(viewer);
    const donorId = await viewer.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);
    // 공백 없는 영문 300자는 줄바꿈 규칙이 없으면 한 줄로 늘어난다
    const donationText = 'd'.repeat(300);
    await insertDonationMessage({ broadcastId, donorId, amount: 1_000_000, content: donationText });
    await insertDonationMessage({ broadcastId, donorId, amount: 5_000, content: null });
    const mobile = await mobileContext.newPage();
    const ownerFrames = recordChatFrames(owner);
    const viewerFrames = recordChatFrames(viewer);
    const mobileFrames = recordChatFrames(mobile);
    const line = (page: Page, text: string) => page.getByRole('log').getByRole('listitem').filter({ has: page.getByText(text, { exact: true }) });

    for (const [page, frames] of [
      [owner, ownerFrames],
      [viewer, viewerFrames],
    ] as const) {
      await page.goto(`/broadcasts/${broadcastId}`);
      // 로그인 연결: 개인 오류 큐와 Topic을 모두 구독했다
      await expect
        .poll(() => frames.sent.filter((f) => command(f) === 'SUBSCRIBE').map((f) => header(f, 'destination')))
        .toEqual(['/user/queue/errors', `/topic/chat/${broadcastId}`]);
      await expect(page.getByText('채팅에 연결하고 있습니다.')).toHaveCount(0);
    }
    await mobile.goto(`/broadcasts/${broadcastId}`);
    await expect
      .poll(() => mobileFrames.sent.filter((f) => command(f) === 'SUBSCRIBE').map((f) => header(f, 'destination')))
      .toEqual([`/topic/chat/${broadcastId}`]);

    /** 시청자(로그인 회원)가 마지막으로 보낸 메시지가 돌아온 시각. 전송 제한 창 계산에 쓴다. */
    let viewerLastSentAt = 0;
    const write = async (text: string) => {
      const input = viewer.getByRole('textbox', { name: '채팅 입력' });
      await input.fill(`  ${text} `);
      await input.press('Enter');
      // 내 메시지가 돌아와 성공으로 추정되면 입력창이 빈다
      await expect(input).toHaveValue('');
      await expect(line(viewer, text)).toHaveCount(1);
      viewerLastSentAt = Date.now();
      await expect(line(owner, text)).toHaveCount(1);
      await expect(line(mobile, text)).toHaveCount(1);
    };
    /** 방송 소유자가 제품 화면으로 보낸다(시청자의 전송 횟수와 무관). */
    const ownerWrite = async (text: string) => {
      const input = owner.getByRole('textbox', { name: '채팅 입력' });
      await input.fill(text);
      await input.press('Enter');
      await expect(input).toHaveValue('');
      await expect(line(owner, text)).toHaveCount(1);
    };

    await test.step('제품 화면에서 보내면 다른 브라우저에 실시간으로 한 번 나타난다', async () => {
      await write('작성자가 지울 채팅');
      await write('소유자가 지울 채팅');
      expect(viewerFrames.sent.map(command).filter((c) => c === 'SEND')).toHaveLength(2);
    });

    const remove = async (page: Page, text: string) => {
      await line(page, text).getByRole('button', { name: /의 채팅 삭제$/ }).click();
      await line(page, text).getByRole('button', { name: '삭제', exact: true }).click();
      for (const each of [viewer, owner, mobile]) await expect(line(each, text)).toHaveCount(0);
    };

    await test.step('작성자가 자기 메시지를 지운다', () => remove(viewer, '작성자가 지울 채팅'));
    await test.step('방송 소유자가 다른 회원의 메시지를 지운다', () => remove(owner, '소유자가 지울 채팅'));

    const donationLine = (page: Page, amount: string) => page.getByRole('log').getByRole('listitem').filter({ has: page.getByText(amount, { exact: true }) });

    await test.step('후원 메시지가 세 화면에 금액과 함께 보이고, 모바일에서 가로로 넘치지 않는다 (FE-D231)', async () => {
      for (const page of [viewer, owner, mobile]) {
        await expect(donationLine(page, '1,000,000원')).toHaveCount(1);
        await expect(donationLine(page, '1,000,000원')).toContainText(/^후원 .+ 1,000,000원 d{300} /);
        await expect(donationLine(page, '5,000원')).toHaveCount(1);
        await expect(donationLine(page, '5,000원').locator('[data-part="content"]')).toHaveCount(0);
      }
      const overflow = await mobile.getByRole('region', { name: '실시간 채팅' }).evaluate((el) => {
        const log = el.querySelector('[role="log"]')!;
        return { panel: el.scrollWidth - el.clientWidth, log: log.scrollWidth - log.clientWidth, pastViewport: el.getBoundingClientRect().right > window.innerWidth };
      });
      expect(overflow, '패널·목록이 가로로 넘치지 않고 패널이 화면 밖으로 나가지 않음').toEqual({ panel: 0, log: 0, pastViewport: false });
    });

    await test.step('후원자와 비로그인 화면에는 후원 메시지의 삭제 버튼이 없고, 소유자가 전용 문구를 확인해 지우면 세 화면에서 사라진다 (FE-D232·FE-D233)', async () => {
      const deleteButton = (page: Page) => page.getByRole('button', { name: /의 후원 메시지 삭제$/ });
      await expect(deleteButton(owner)).toHaveCount(2);
      for (const page of [viewer, mobile]) await expect(deleteButton(page)).toHaveCount(0);
      for (const amount of ['1,000,000원', '5,000원']) {
        await donationLine(owner, amount).getByRole('button', { name: /의 후원 메시지 삭제$/ }).click();
        await expect(donationLine(owner, amount)).toContainText('이 후원 메시지를 채팅에서 삭제할까요? 후원은 취소되지 않으며, 삭제한 메시지는 되돌릴 수 없습니다.');
        await donationLine(owner, amount).getByRole('button', { name: '삭제', exact: true }).click();
        for (const page of [viewer, owner, mobile]) await expect(donationLine(page, amount)).toHaveCount(0);
      }
    });

    await test.step('새로고침해도 지운 메시지는 보이지 않고, 연결은 거부되지 않았다', async () => {
      expect([...ownerFrames.received, ...viewerFrames.received].map(command)).not.toContain('ERROR');
      await viewer.reload();
      await expect(viewer.getByText('아직 채팅이 없습니다.')).toBeVisible();
    });

    const mobileLog = mobile.getByRole('log');

    await test.step('모바일 화면에서 긴 채팅이 채팅 패널 밖으로 가로로 넘치지 않는다 (FE-D192 (2))', async () => {
      // 공백 없는 영문 300자는 줄바꿈 규칙이 없으면 한 줄로 늘어난다
      const longText = 'm'.repeat(300);
      await ownerWrite(longText);
      await expect(line(mobile, longText)).toHaveCount(1);
      const panel = mobile.getByRole('region', { name: '실시간 채팅' });
      const size = await panel.evaluate((el) => {
        const log = el.querySelector('[role="log"]')!;
        return {
          panelOverflow: el.scrollWidth - el.clientWidth,
          logOverflow: log.scrollWidth - log.clientWidth,
          beyondViewport: el.getBoundingClientRect().right - window.innerWidth,
        };
      });
      expect({ panel: size.panelOverflow, log: size.logOverflow }, '패널·목록 가로 넘침 없음').toEqual({ panel: 0, log: 0 });
      expect(size.beyondViewport, '패널이 화면 오른쪽 밖으로 나가지 않음').toBeLessThanOrEqual(0);
    });

    await test.step('같은 회원의 전송 제한을 다 쓰면 제품 화면 전송이 거부되고 저장되지 않으며 연결은 유지된다 (FE-D194)', async () => {
      // 긴 창(10초)에 이번 소진 전송만 남도록 시청자의 직전 전송 뒤 10초가 지나기를 기다린다
      const idle = viewerLastSentAt + 10_500 - Date.now();
      if (idle > 0) await viewer.waitForTimeout(idle);
      // 소진용 연결도 같은 페이지의 /ws/chat이라 기록기의 마지막 소켓이 바뀐다. 제품 화면의 소켓을 미리 잡아 둔다.
      // 앞 단계의 새로고침 뒤 기록은 REST로 먼저 보일 수 있으므로, 새 소켓이 열린 뒤에 잡는다
      await expect.poll(() => viewerFrames.socket()?.isClosed(), { message: '새로고침 뒤 제품 화면 소켓 열림' }).toBe(false);
      const productSocket = viewerFrames.socket();
      const connectsBefore = viewerFrames.sent.filter((f) => command(f) === 'CONNECT').length;
      const prefix = `도배-${randomBytes(3).toString('hex')}`;
      const attempts = await exhaustSendLimit(viewer, broadcastId, prefix, 11);
      // CH-D026 (2): 유효한 본문·LIVE·서로 다른 clientMessageId라 통과한 요청은 모두 저장되고 모두 차감된다. 저장 10건 뒤 거부여야 긴 창 소진이다
      expect(
        attempts.map((a) => (a.code === undefined ? a.outcome : `${a.outcome}:${a.code}`)),
        `판정 불가: 긴 창 10건 차감과 다르다 ${JSON.stringify(attempts)}`,
      ).toEqual([...Array<string>(10).fill('saved'), 'rejected:COMMON_TOO_MANY_REQUESTS']);

      // 첫 소진 전송이 긴 창에서 빠지기 전(9초 안)에 제품 화면의 거부를 받아야 판정할 수 있다
      const deadline = attempts[0]!.at + 9_000;
      const input = viewer.getByRole('textbox', { name: '채팅 입력' });
      await input.fill('제한에 걸릴 채팅');
      await input.press('Enter');
      const remaining = deadline - Date.now();
      expect(remaining, '판정 불가(창 경계): 화면 전송 전에 9초가 지났다').toBeGreaterThan(0);
      await expect(viewer.getByText('채팅을 너무 빠르게 보냈습니다. 잠시 후 다시 시도해 주세요.')).toBeVisible({ timeout: remaining });
      expect(Date.now(), '판정 불가(창 경계): 제한 오류 수신이 9초를 넘었다').toBeLessThanOrEqual(deadline);

      const saved = await historyContents(viewer, broadcastId);
      for (const attempt of attempts.slice(0, 10)) expect(saved, '차감된 소진 전송은 저장됐다').toContain(attempt.text);
      expect(saved, '거부된 소진 전송은 저장되지 않았다').not.toContain(attempts[10]!.text);
      expect(saved, '거부된 화면 전송은 저장되지 않았다').not.toContain('제한에 걸릴 채팅');
      await expect(line(owner, '제한에 걸릴 채팅')).toHaveCount(0);

      // 개인 오류는 연결을 끊지 않는다(stomp-protocol 4장): 같은 소켓으로 다음 실시간 메시지를 받는다
      expect(productSocket?.isClosed(), '제품 화면 연결 유지').toBe(false);
      expect(viewerFrames.sent.filter((f) => command(f) === 'CONNECT'), '소진용 연결 외에 새 연결 없음').toHaveLength(connectsBefore + 1);
      expect(viewerFrames.received.map(command)).not.toContain('ERROR');
      await ownerWrite('제한 뒤 채팅');
      await expect(line(viewer, '제한 뒤 채팅')).toHaveCount(1);
      await expect(line(mobile, '제한 뒤 채팅')).toHaveCount(1);
    });

    await test.step('모바일 화면에서 맨 아래는 따라가고, 위를 볼 때는 새 메시지 버튼으로 내려간다 (FE-D192 (2), FE-D153)', async () => {
      const fromBottom = () => mobileLog.evaluate((el) => el.scrollHeight - el.scrollTop - el.clientHeight);
      await expect.poll(() => mobileLog.evaluate((el) => el.scrollHeight > el.clientHeight), { message: '목록이 넘쳐 스크롤된다' }).toBe(true);
      await expect.poll(fromBottom, '맨 아래에서 새 메시지를 따라간다').toBeLessThanOrEqual(1);
      await mobileLog.evaluate((el) => {
        el.scrollTop = 0;
        el.dispatchEvent(new Event('scroll'));
      });
      await ownerWrite('위를 볼 때 온 채팅');
      const jump = mobile.getByRole('button', { name: '새 메시지' });
      await expect(jump).toBeVisible();
      expect(await mobileLog.evaluate((el) => el.scrollTop), '위를 볼 때는 화면이 움직이지 않는다').toBe(0);
      await jump.tap();
      await expect.poll(fromBottom).toBeLessThanOrEqual(1);
      await expect(line(mobile, '위를 볼 때 온 채팅')).toHaveCount(1);
      await expect(jump).toHaveCount(0);
    });
  } finally {
    await mobileContext.close();
    await viewerContext.close();
  }
});

/**
 * E2E-23 재연결과 누락 복구(FE-T107, FE-D169). 시청자의 `/ws/chat`만 브라우저와 서버 사이에서 끊고, 그동안의 새 메시지·삭제가 다시 연결된 뒤
 * 중복 없이 반영되는지 제품 화면으로 확인한다. 실제 접속자 수 표시(FE-T108)와 heartbeat 협상 값(FE-D175)도 함께 본다. 실패 횟수·시간 제한·늦은 응답은 Vitest가 확인한다.
 * 한계: 정상 종료 프레임 없이 멈춘 연결(heartbeat 감지)은 만들지 않는다. 방향별 실측은 regression-log에 있다(FE-D175 (2)).
 * CH-FE-05 확장(FE-T109, FE-D193): 끝에서 방송을 SQL Fixture(advanceBroadcastState, 도메인 전이와 같은 열 규칙)로 INTERRUPTED → ENDED로 바꾸고 화면이 상태 polling으로 반영하는지 본다.
 * 한계: SQL 변경은 Broadcast 이벤트를 발행하지 않아 실제 상태 알림 수신은 확인하지 않는다. 타이머 취소·늦은 콜백 무효화는 Vitest(useChatConnection·chatRecovery 등)가 근거다.
 */
test('E2E-23 연결이 끊긴 동안의 새 메시지와 삭제를 다시 연결한 뒤 중복 없이 반영한다', async ({ page: owner, browser }) => {
  // 접속자 수가 다음 주기에 맞춰질 수 있고, 상태 polling(5초)을 두 번 기다리므로 기본 30초보다 길게 둔다
  test.setTimeout(90_000);
  await logInToApp(owner);
  const ownerId = await owner.evaluate(async () => ((await (await fetch('/api/v1/members/me')).json()) as { memberId: number }).memberId);
  const broadcastId = await createReadyBroadcast(owner, `E2E-CH-${randomBytes(4).toString('hex')}`);
  await applyBroadcastState({ broadcastId, ownerId, state: 'LIVE' });
  await insertChatHistory({ broadcastId, senderId: ownerId, count: 5 });
  const ownerFrames = recordChatFrames(owner);
  await owner.goto(`/broadcasts/${broadcastId}`);
  await expect(owner.getByRole('log').getByText('기록 5', { exact: true })).toBeVisible();
  // 이 페이지에서 sendChat이 따로 소켓을 열므로 기록기의 마지막 소켓이 바뀐다. 제품 화면의 소켓을 구독 직후 잡아 둔다
  await expect.poll(() => ownerFrames.sent.filter((f) => command(f) === 'SUBSCRIBE').length).toBeGreaterThan(0);
  const ownerProductSocket = ownerFrames.socket();

  const anonymous = await browser.newContext();
  try {
    const guest = await anonymous.newPage();
    const network: { down: boolean; refused: number; links: WebSocketRoute[]; subscribed: number; disconnects: number } = {
      down: false,
      refused: 0,
      links: [],
      subscribed: 0,
      disconnects: 0,
    };
    /** 연결마다 주고받은 heartbeat 제안 [보낼 수 있는 간격, 받고 싶은 간격](STOMP 1.2). */
    const heartbeats: { client: string[]; server: string[] } = { client: [], server: [] };
    await guest.routeWebSocket(
      (url) => url.pathname === '/ws/chat',
      (ws) => {
        if (network.down) {
          network.refused += 1;
          void ws.close();
          return;
        }
        const server = ws.connectToServer();
        ws.onMessage((message) => {
          if (command(String(message)) === 'CONNECT') heartbeats.client.push(header(String(message), 'heart-beat') ?? '');
          if (command(String(message)) === 'DISCONNECT') network.disconnects += 1;
          server.send(message);
        });
        server.onMessage((message) => {
          if (command(String(message)) === 'CONNECTED') heartbeats.server.push(header(String(message), 'heart-beat') ?? '');
          if (command(String(message)) === 'RECEIPT') network.subscribed += 1;
          ws.send(message);
        });
        network.links.push(ws);
      },
    );
    const recoveries: string[] = [];
    guest.on('request', (request) => {
      const url = new URL(request.url());
      if (url.pathname === `/api/v1/broadcasts/${broadcastId}/chats` && url.searchParams.has('after')) recoveries.push(url.search);
    });

    await guest.goto(`/broadcasts/${broadcastId}`);
    const log = guest.getByRole('log');
    const lines = log.getByRole('listitem');
    const shown = (text: string) => log.getByText(text, { exact: true });
    const reconnecting = guest.getByText('실시간 채팅에 다시 연결하고 있습니다.');
    await expect.poll(() => network.subscribed).toBe(1);
    await expect(lines).toHaveCount(5);
    await sendChat(owner, broadcastId, '끊기기 전 채팅');
    await expect(shown('끊기기 전 채팅')).toHaveCount(1);

    await test.step('heartbeat를 양방향 10초로 협상한다 (FE-D175)', () => {
      const [clientSends, clientWants] = heartbeats.client[0]!.split(',').map(Number);
      const [serverSends, serverWants] = heartbeats.server[0]!.split(',').map(Number);
      // 방향마다 보내는 쪽과 받는 쪽의 값이 모두 0이 아니어야 동작하고, 간격은 둘 중 큰 값이다
      for (const value of [clientSends, clientWants, serverSends, serverWants]) expect(value).toBeGreaterThan(0);
      expect(Math.max(clientSends!, serverWants!), '클라이언트 → 서버').toBe(10_000);
      expect(Math.max(serverSends!, clientWants!), '서버 → 클라이언트').toBe(10_000);
    });

    await test.step('두 화면의 채팅 연결을 접속자 수로 보이고 시청자 수와 구분한다 (FE-T108)', async () => {
      // 첫 조회가 집계 반영보다 빠르면 다음 주기(10초)에 맞춰진다
      const chat = guest.getByRole('region', { name: '실시간 채팅' });
      await expect(chat.getByText('채팅 접속 2', { exact: true })).toBeVisible({ timeout: 25_000 });
      await expect(chat.getByText('채팅 연결 기준', { exact: true })).toBeVisible();
      await expect(chat.getByText(/^시청/)).toHaveCount(0);
    });

    await test.step('끊기면 보던 채팅을 유지하고 다시 연결하고 있음을 알린다', async () => {
      network.down = true;
      await network.links[0]!.close();
      await expect(reconnecting).toBeVisible();
      await expect(lines).toHaveCount(6);
      await expect.poll(() => network.refused, '자동 재시도').toBeGreaterThan(0);
    });

    await test.step('끊긴 동안 새 메시지와 삭제가 생긴다', async () => {
      await sendChat(owner, broadcastId, '끊긴 동안 온 채팅');
      const target = owner.getByRole('log').getByRole('listitem').filter({ has: owner.getByText('기록 3', { exact: true }) });
      await target.getByRole('button', { name: /의 채팅 삭제$/ }).click();
      await target.getByRole('button', { name: '삭제', exact: true }).click();
      await expect(target).toHaveCount(0);
      // 시청자 화면은 아직 모른다
      await expect(shown('끊긴 동안 온 채팅')).toHaveCount(0);
      await expect(shown('기록 3')).toHaveCount(1);
      expect(recoveries).toEqual([]);
    });

    await test.step('다시 연결되면 빠진 메시지를 채우고 지워진 메시지를 없앤다', async () => {
      network.down = false;
      await expect(shown('끊긴 동안 온 채팅')).toHaveCount(1, { timeout: 30_000 });
      await expect(shown('기록 3')).toHaveCount(0);
      await expect(reconnecting).toHaveCount(0);
      await expect(lines).toHaveCount(6);
      await expect(lines.first()).toContainText('기록 1');
      await expect(lines.last()).toContainText('끊긴 동안 온 채팅');
      expect(recoveries).toHaveLength(1);
      expect(network.subscribed).toBe(2);
    });

    await test.step('새 연결로 실시간 채팅을 한 번씩 받는다', async () => {
      await sendChat(owner, broadcastId, '다시 연결된 뒤 채팅');
      await expect(shown('다시 연결된 뒤 채팅')).toHaveCount(1);
      await expect(lines).toHaveCount(7);
    });

    const ownerHint = owner.getByText('방송 중일 때만 채팅을 보낼 수 있습니다.');
    const ownerSend = owner.getByRole('button', { name: '보내기' });

    await test.step('INTERRUPTED가 되면 입력을 막고 연결과 보던 기록을 유지한다 (FE-D193 (2))', async () => {
      const linksBefore = network.links.length;
      const disconnectsBefore = network.disconnects;
      // 보내기 버튼은 입력이 있고 보낼 수 있을 때만 켜진다
      await owner.getByRole('textbox', { name: '채팅 입력' }).fill('중단 중에 보낼 채팅');
      await expect(ownerSend).toHaveAttribute('aria-disabled', 'false');
      await expect(ownerHint).toHaveCount(0);
      await advanceBroadcastState({ broadcastId, ownerId, state: 'INTERRUPTED' });
      // 상태 polling(5초) 안에 반영된다
      await expect(ownerHint).toBeVisible({ timeout: 15_000 });
      await expect(ownerSend).toHaveAttribute('aria-disabled', 'true');
      await expect(guest.getByText('재연결 대기').first()).toBeVisible({ timeout: 15_000 });
      expect(ownerProductSocket?.isClosed(), '소유자 연결 유지').toBe(false);
      expect(network.links, '시청자 새 연결 없음').toHaveLength(linksBefore);
      expect(network.disconnects, '시청자 연결 정리 없음').toBe(disconnectsBefore);
      await expect(reconnecting).toHaveCount(0);
      await expect(lines).toHaveCount(7);
      await expect(owner.getByRole('log').getByRole('listitem')).toHaveCount(7);
    });

    await test.step('ENDED가 되면 연결을 닫고 기록은 계속 조회된다 (FE-D193 (3))', async () => {
      const linksBefore = network.links.length;
      const disconnectsBefore = network.disconnects;
      await advanceBroadcastState({ broadcastId, ownerId, state: 'ENDED' });
      await expect.poll(() => network.disconnects, { message: '시청자 연결 정리(DISCONNECT)', timeout: 15_000 }).toBe(disconnectsBefore + 1);
      await expect.poll(() => ownerProductSocket?.isClosed(), { message: '소유자 연결 정리', timeout: 15_000 }).toBe(true);
      await expect(ownerHint).toBeVisible();
      await expect(lines).toHaveCount(7);
      // 종료된 방송은 채팅 접속자 수를 숨긴다(FE-D172 (2))
      await expect(guest.getByRole('region', { name: '실시간 채팅' }).getByText(/^채팅 접속/)).toHaveCount(0);

      // 처음부터 ENDED면 WebSocket을 열지 않고 REST 기록만 조회한다(FE-D163 (1))
      await guest.reload();
      await expect(lines).toHaveCount(7);
      await expect(lines.first()).toContainText('기록 1');
      await expect(lines.last()).toContainText('다시 연결된 뒤 채팅');
      // "연결을 열지 않음"은 바로 확인하면 늦게 열리는 연결을 놓친다. 짧게 지켜본 뒤 확인한다
      await guest.waitForTimeout(1_000);
      expect(network.links, '새로고침 뒤에도 새 연결 없음').toHaveLength(linksBefore);
    });
  } finally {
    await anonymous.close();
  }
});
