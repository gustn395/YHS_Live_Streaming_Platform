import { randomBytes } from 'node:crypto';
import http from 'node:http';
import { expect, test, type Page, type WebSocket } from '@playwright/test';
import { createReadyBroadcast } from './support/broadcasts';
import { buildChatClientBundle, type ChatClientBundle } from './support/chatClientBundle';
import { readE2eEnv } from './support/env';
import { ACCESS_COOKIE, logInToApp } from './support/session';

/**
 * E2E-20 채팅 연결 기반(FE-T104, FE-D146). 앱 화면이 아직 없으므로 이번 채팅 클라이언트를 테스트 번들로 주입해 실제 브라우저 →
 * Frontend 서버 프록시(`/ws/chat`, FE-D145) → Backend 인증·인가(CH-D015~D017)를 확인한다.
 *
 * 판정 근거(Backend 계약 안):
 * - HTTP Upgrade: 브라우저 WebSocket이 열려 클라이언트가 CONNECT 프레임을 보냈다(열리지 않으면 프레임을 보낼 수 없다).
 * - STOMP CONNECT: CONNECTED 프레임을 받았다.
 * - SUBSCRIBE: 구독 응답 프레임은 계약에 없다. 클라이언트를 닫을 때 보내는 DISCONNECT(receipt)에 ERROR 없이 RECEIPT가 오면, 그보다
 *   먼저 받은 SUBSCRIBE가 인가를 통과했다는 뜻이다(인가는 받은 순서대로 처리하고 거부는 ERROR와 연결 종료다). 없는 방송의 거부를 대조로 둔다.
 * 한계: Topic 메시지 도착은 보낼 경로(SEND 처리기, CH-BE-04)가 없어 확인하지 않는다. 로그인 연결 여부는 서버 내부 판정이라 화면에서 볼 수 없고,
 * 인증 쿠키가 있는 페이지에서 연결했다는 것만 확인한다.
 */

interface Frames {
  socket: () => WebSocket | undefined;
  sent: string[];
  received: string[];
}

function command(frame: string): string {
  return frame.split('\n')[0] ?? '';
}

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

    await page.evaluate((h) => window.chatE2e!.close(h), handle);
    await expect.poll(() => frames.received.map(command)).toContain('RECEIPT');

    const disconnect = frames.sent.find((f) => command(f) === 'DISCONNECT');
    const receipt = frames.received.find((f) => command(f) === 'RECEIPT');
    expect(frames.sent.map(command)).toEqual(['CONNECT', 'SUBSCRIBE', 'UNSUBSCRIBE', 'DISCONNECT']);
    expect(header(receipt!, 'receipt-id'), 'DISCONNECT에 대한 RECEIPT').toBe(header(disconnect!, 'receipt'));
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
