// @vitest-environment node
import { createServer } from 'node:http';
import { connect } from 'node:net';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { paymentKeyFor, startTossStub, type RunningStub } from './tossStub';

/** 승인 스텁 계약(FE-T118, FE-D238). 기준은 Backend TossPaymentsClient다. */
const ORDER_ID = '0198f0a0-0000-7000-8000-000000000001';
const OTHER_ORDER_ID = '0198f0a0-0000-7000-8000-000000000002';
const AMOUNT = 12_300;
const PAYMENT_KEY = paymentKeyFor(ORDER_ID, AMOUNT);
const basic = (key: string) => `Basic ${Buffer.from(`${key}:`).toString('base64')}`;
const HEADERS = {
  Authorization: basic('test_gsk_fake'),
  'Content-Type': 'application/json',
  'Idempotency-Key': `donation-confirm-${ORDER_ID}`,
};
const BODY = { paymentKey: PAYMENT_KEY, orderId: ORDER_ID, amount: AMOUNT };

let stub: RunningStub;
beforeEach(async () => {
  stub = await startTossStub({ port: 0 });
});
afterEach(() => stub.close());

/** 공통 setup의 MSW가 http 클라이언트를 가로채므로 TCP 소켓으로 직접 보낸다. */
function send(method: string, target: string, headers: Record<string, string> = {}, body = ''): Promise<{ status: number; json: unknown; raw: string }> {
  const lines = [`${method} ${target} HTTP/1.1`, 'Host: 127.0.0.1', 'Connection: close', `Content-Length: ${Buffer.byteLength(body)}`];
  for (const [name, value] of Object.entries(headers)) lines.push(`${name}: ${value}`);
  return new Promise((resolve, reject) => {
    const socket = connect(stub.port, '127.0.0.1');
    const chunks: Buffer[] = [];
    socket.on('data', (chunk: Buffer) => chunks.push(chunk));
    socket.on('error', reject);
    socket.on('end', () => {
      const text = Buffer.concat(chunks).toString('utf8');
      const raw = text.slice(text.indexOf('\r\n\r\n') + 4);
      resolve({ status: Number(text.split(' ')[1]), json: JSON.parse(raw), raw });
    });
    socket.write(`${lines.join('\r\n')}\r\n\r\n${body}`);
  });
}
const confirm = (body: unknown = BODY, headers: Record<string, string> = HEADERS) =>
  send('POST', '/v1/payments/confirm', headers, typeof body === 'string' ? body : JSON.stringify(body));
const received = async () => (await send('GET', '/received')).json;

describe('Toss 승인 스텁', () => {
  it('결제 인증과 일치하는 승인 요청에 Backend가 성공으로 보는 결제를 돌려주고, 받은 주문과 금액을 남긴다', async () => {
    const { status, json } = await confirm();
    expect(status).toBe(200);
    expect(json).toMatchObject({ paymentKey: PAYMENT_KEY, orderId: ORDER_ID, status: 'DONE', totalAmount: AMOUNT, balanceAmount: AMOUNT, currency: 'KRW', method: '카드' });
    expect((json as { approvedAt: string }).approvedAt).toMatch(/^\d{4}-\d\d-\d\dT[\d:.]+(Z|[+-]\d\d:\d\d)$/);
    expect(await received()).toEqual({ approved: [{ orderId: ORDER_ID, amount: AMOUNT }], unexpected: 0 });
  });

  it.each([
    ['다른 orderId', { ...BODY, orderId: OTHER_ORDER_ID }, { ...HEADERS, 'Idempotency-Key': `donation-confirm-${OTHER_ORDER_ID}` }],
    ['다른 amount', { ...BODY, amount: AMOUNT + 1 }, HEADERS],
    ['다른 paymentKey', { ...BODY, paymentKey: paymentKeyFor(ORDER_ID, AMOUNT + 1) }, HEADERS],
    ['문자열 amount', { ...BODY, amount: String(AMOUNT) }, HEADERS],
    ['빠진 paymentKey', { orderId: ORDER_ID, amount: AMOUNT }, HEADERS],
    ['다른 멱등키', BODY, { ...HEADERS, 'Idempotency-Key': 'donation-confirm-x' }],
    ['인증 없음', BODY, { 'Content-Type': 'application/json', 'Idempotency-Key': HEADERS['Idempotency-Key'] }],
    ['테스트 키가 아닌 인증', BODY, { ...HEADERS, Authorization: basic('live_gsk_fake') }],
    ['JSON이 아닌 본문', '{', HEADERS],
    ['객체가 아닌 본문', 'null', HEADERS],
  ])('%s이면 승인하지 않고 예상 밖 요청으로 센다', async (_name, body, headers) => {
    expect((await confirm(body, headers)).status).toBe(400);
    expect(await received()).toEqual({ approved: [], unexpected: 1 });
  });

  it('승인한 결제만 조회되고, 승인하지 않은 결제는 Toss처럼 404 NOT_FOUND_PAYMENT다', async () => {
    const auth = { Authorization: HEADERS.Authorization };
    const before = await send('GET', `/v1/payments/${PAYMENT_KEY}`, auth);
    expect(before.status).toBe(404);
    expect(before.json).toMatchObject({ code: 'NOT_FOUND_PAYMENT' });
    await confirm();
    const after = await send('GET', `/v1/payments/${PAYMENT_KEY}`, auth);
    expect(after.status).toBe(200);
    expect(after.json).toMatchObject({ orderId: ORDER_ID, status: 'DONE', totalAmount: AMOUNT });
  });

  it('같은 승인을 다시 받으면 받은 횟수가 늘어 추가 승인을 알 수 있다', async () => {
    await confirm();
    await confirm();
    expect(await received()).toMatchObject({ approved: [{ orderId: ORDER_ID }, { orderId: ORDER_ID }] });
  });

  it('받은 요청 목록에는 paymentKey와 인증 값이 없다', async () => {
    await confirm();
    const { raw } = await send('GET', '/received');
    expect(raw).not.toContain(PAYMENT_KEY);
    expect(raw).not.toContain('gsk');
  });

  it('Health Check는 세지 않고, 모르는 경로는 404이며 예상 밖 요청으로 센다', async () => {
    expect((await send('GET', '/healthz')).status).toBe(200);
    expect(await received()).toMatchObject({ unexpected: 0 });
    expect((await send('GET', '/v1/other')).status).toBe(404);
    expect(await received()).toMatchObject({ unexpected: 1 });
  });

  it('127.0.0.1에만 바인드하고, 포트가 쓰이고 있으면 실패한다', async () => {
    expect(stub.host).toBe('127.0.0.1');
    const blocker = createServer();
    await new Promise<void>((resolve) => blocker.listen(0, '127.0.0.1', resolve));
    const { port } = blocker.address() as { port: number };
    try {
      await expect(startTossStub({ port })).rejects.toThrow();
    } finally {
      await new Promise<void>((resolve) => blocker.close(() => resolve()));
    }
  });
});
