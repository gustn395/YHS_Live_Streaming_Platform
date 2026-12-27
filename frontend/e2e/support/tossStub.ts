import { createHash } from 'node:crypto';
import { createServer, type IncomingMessage, type ServerResponse } from 'node:http';
import { pathToFileURL } from 'node:url';

/**
 * E2E용 Toss 결제 승인·조회 API 스텁(FE-D238, FE-T118). Backend `toss.payments.base-url`(`TOSS_PAYMENTS_BASEURL`)을 이 서버로 지정한다.
 *
 * - 요청 기준은 Backend TossPaymentsClient다. `paymentKey`가 {@link paymentKeyFor}로 다시 계산한 값과 같을 때만 승인한다. 결제위젯 대역
 *   (tossWidgetStub.ts)이 같은 함수로 만들므로, 대역끼리 통신하지 않아도 다른 주문이나 금액의 승인을 거른다.
 * - 어긋난 요청은 400, 모르는 경로는 404이고 unexpected로 센다. 실제 Toss로 대신 요청하는 코드는 없다.
 * - `GET /received`는 승인한 요청의 `orderId`·`amount`를 받은 순서대로 준다(같은 승인을 또 받으면 또 남긴다). 테스트가 주문 생성 응답과
 *   대조한다. `paymentKey`와 인증 값은 주지도 로그에 남기지도 않는다. 127.0.0.1에만 바인드한다.
 *
 * 실행: `TOSS_STUB_PORT=18097 node frontend/e2e/support/tossStub.ts`
 */
const HOST = '127.0.0.1';
/** 시크릿 키가 사용자 이름이고 비밀번호는 없다. */
const TEST_KEY_AUTH = /^test_gsk_[A-Za-z0-9_]+:$/;
const LOOKUP_PATH = /^\/v1\/payments\/(e2e_[0-9a-f]{64})$/;

export interface Received {
  approved: { orderId: string; amount: number }[];
  unexpected: number;
}

export interface RunningStub {
  host: string;
  port: number;
  close: () => Promise<void>;
}

/** 그 주문과 금액의 결제 인증이 만드는 `paymentKey`. */
export function paymentKeyFor(orderId: string, amount: number): string {
  return `e2e_${createHash('sha256').update(`${orderId}:${amount}`).digest('hex')}`;
}

function hasTestKey(req: IncomingMessage): boolean {
  const [scheme, value = ''] = (req.headers.authorization ?? '').split(' ');
  return scheme === 'Basic' && TEST_KEY_AUTH.test(Buffer.from(value, 'base64').toString('utf8'));
}

async function readJson(req: IncomingMessage): Promise<unknown> {
  const chunks: Buffer[] = [];
  for await (const chunk of req) chunks.push(chunk as Buffer);
  try {
    return JSON.parse(Buffer.concat(chunks).toString('utf8'));
  } catch {
    return null;
  }
}

/** 결제 인증과 일치하는 승인 요청이면 그 값, 아니면 null. */
function matchedConfirm(req: IncomingMessage, body: unknown): { orderId: string; amount: number; paymentKey: string } | null {
  const { orderId, amount, paymentKey } = (body ?? {}) as Record<string, unknown>;
  if (typeof orderId !== 'string' || typeof amount !== 'number' || typeof paymentKey !== 'string') return null;
  if (paymentKey !== paymentKeyFor(orderId, amount)) return null;
  return req.headers['idempotency-key'] === `donation-confirm-${orderId}` ? { orderId, amount, paymentKey } : null;
}

export async function startTossStub(options: { port: number }): Promise<RunningStub> {
  const received: Received = { approved: [], unexpected: 0 };
  const payments = new Map<string, object>();

  const answer = async (req: IncomingMessage): Promise<[status: number, body: object]> => {
    const target = `${req.method} ${req.url}`;
    const body = await readJson(req);
    if (target === 'GET /healthz') return [200, { status: 'ok' }];
    if (target === 'GET /received') return [200, received];
    if (hasTestKey(req)) {
      const lookup = req.method === 'GET' ? LOOKUP_PATH.exec(req.url ?? '')?.[1] : undefined;
      if (lookup !== undefined) {
        const payment = payments.get(lookup);
        return payment === undefined ? [404, { code: 'NOT_FOUND_PAYMENT', message: '없는 결제' }] : [200, payment];
      }
      const confirm = target === 'POST /v1/payments/confirm' ? matchedConfirm(req, body) : null;
      if (confirm !== null) {
        const { orderId, amount, paymentKey } = confirm;
        received.approved.push({ orderId, amount });
        const payment = payments.get(paymentKey) ?? {
          paymentKey,
          orderId,
          status: 'DONE',
          totalAmount: amount,
          balanceAmount: amount,
          currency: 'KRW',
          method: '카드',
          approvedAt: new Date().toISOString(),
        };
        payments.set(paymentKey, payment);
        return [200, payment];
      }
    }
    received.unexpected += 1;
    return [target === 'POST /v1/payments/confirm' ? 400 : 404, { code: 'E2E_UNEXPECTED_REQUEST', message: '예상 밖 요청' }];
  };

  const server = createServer((req: IncomingMessage, res: ServerResponse) => {
    answer(req).then(
      ([status, body]) => {
        const text = JSON.stringify(body);
        res.writeHead(status, {
          'Content-Type': 'application/json;charset=UTF-8',
          'Content-Length': Buffer.byteLength(text),
          Connection: 'close',
        });
        res.end(text);
      },
      () => res.destroy(),
    );
  });
  await new Promise<void>((resolve, reject) => {
    server.once('error', reject);
    server.listen(options.port, HOST, () => {
      server.off('error', reject);
      resolve();
    });
  });
  const address = server.address();
  if (address === null || typeof address === 'string') throw new Error('Toss 스텁 주소를 확인할 수 없습니다');
  return {
    host: address.address,
    port: address.port,
    close: () =>
      new Promise<void>((resolve) => {
        server.closeAllConnections();
        server.close(() => resolve());
      }),
  };
}

async function main(): Promise<void> {
  const port = Number(process.env.TOSS_STUB_PORT);
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error('TOSS_STUB_PORT가 없거나 올바르지 않습니다');
  const stub = await startTossStub({ port });
  console.log(`toss-stub: listening ${stub.host}:${stub.port}`);
  const stop = (): void => {
    void stub.close().then(() => process.exit(0));
  };
  process.once('SIGTERM', stop);
  process.once('SIGINT', stop);
}

if (process.argv[1] !== undefined && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error: unknown) => {
    console.error(`toss-stub: 기동 실패 — ${error instanceof Error ? error.message : '알 수 없는 오류'}`);
    process.exit(1);
  });
}
