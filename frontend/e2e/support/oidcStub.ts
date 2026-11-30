import { createHash, generateKeyPairSync, randomBytes, sign, timingSafeEqual, type KeyObject } from 'node:crypto';
import { renameSync, writeFileSync } from 'node:fs';
import { createServer, type IncomingMessage, type Server, type ServerResponse } from 'node:http';
import { pathToFileURL } from 'node:url';

/**
 * E2E용 가짜 OIDC 공급자(Google 대역, FE-D071·FE-D072, 계약 FE-T071). 실제 Google로 대신 요청하는 코드는 없다.
 * Backend는 `MEMBER_OAUTH_GOOGLE_*` 설정만 이 서버로 바꾸고 제품 코드는 그대로다(기대값 표: test-spec FE-T072).
 *
 * - authorization: `GET /authorize`가 Backend 요청(code + PKCE S256 + nonce + state)을 확인하고 이메일·확인 여부 폼과
 *   허용·거절 버튼을 보인다. 요청 값은 서버 메모리의 1회용 요청 ID에만 묶고 화면에 싣지 않는다.
 *   `POST /authorize/decision`이 허용이면 1회용 code(60초), 거절이면 `error=access_denied`를 붙여 redirect_uri로 302한다.
 * - token: `POST /token`이 client_secret_basic·grant_type·code·redirect_uri·PKCE verifier를 확인하고 RS256 ID Token을 준다.
 * - JWKS: `GET /jwks`가 공개키만 준다. 키는 기동 때 메모리에서만 만들고 파일·로그에 남기지 않는다.
 * - 통계(`OIDC_STUB_STATS_FILE`)는 기동 때 0으로 만들고 요청마다 원자적으로(임시 파일 → rename) 다시 쓴다. 횟수만 쓰고
 *   Code·Verifier·State·Nonce·Token·Secret·키·이메일은 남기지 않는다. 거절도 정상 처리(authorization_ok)로 센다.
 * - 로그에는 유형 이름만 남긴다. 127.0.0.1에만 바인드하고, 포트가 쓰이고 있으면 실패한다.
 *
 * 실행: `OIDC_STUB_PORT=18098 OIDC_STUB_STATS_FILE=<경로> OIDC_STUB_CLIENT_ID=… OIDC_STUB_CLIENT_SECRET=…
 *        OIDC_STUB_REDIRECT_URI=<공개 출처>/api/v1/auth/oauth2/code/google node frontend/e2e/support/oidcStub.ts`
 */
const HOST = '127.0.0.1';
const ID_TOKEN_TTL_S = 300;
const CODE_TTL_MS = 60_000;
const REQUEST_TTL_MS = 10 * 60_000;
const MAX_BODY_BYTES = 16 * 1024;
const BASE64URL_43 = /^[A-Za-z0-9_-]{43}$/;
const TOKEN_ID = /^[A-Za-z0-9_-]{1,128}$/;

export interface OidcStubConfig {
  port: number;
  statsFile: string;
  clientId: string;
  clientSecret: string;
  redirectUri: string;
}

export interface RunningOidcStub {
  host: string;
  port: number;
  issuer: string;
  close: () => Promise<void>;
}

interface StubStats {
  authorization_ok: number;
  authorization_denied: number;
  token_ok: number;
  jwks_ok: number;
  health: number;
  unexpected: number;
}

interface PendingAuthorization {
  state: string;
  nonce: string;
  codeChallenge: string;
  expiresAt: number;
}

interface IssuedCode {
  email: string;
  emailVerified: boolean;
  nonce: string;
  codeChallenge: string;
  expiresAt: number;
}

interface Reply {
  kind: keyof StubStats | null;
  status: number;
  headers?: Record<string, string>;
  body?: string;
  type?: string;
}

const CONFIG_ENV = {
  port: 'OIDC_STUB_PORT',
  statsFile: 'OIDC_STUB_STATS_FILE',
  clientId: 'OIDC_STUB_CLIENT_ID',
  clientSecret: 'OIDC_STUB_CLIENT_SECRET',
  redirectUri: 'OIDC_STUB_REDIRECT_URI',
} as const;

/** 기동 설정. 기본값을 두지 않는다: 값이 없으면 Backend와 다른 설정으로 뜰 수 있으므로 바로 멈춘다. */
export function readOidcStubConfig(env: Record<string, string | undefined>): OidcStubConfig {
  const required = (name: string): string => {
    const value = env[name];
    if (value === undefined || value.trim() === '') throw new Error(`환경변수 ${name}가 없습니다`);
    return value;
  };
  const portText = required(CONFIG_ENV.port);
  const port = /^[0-9]+$/.test(portText) ? Number(portText) : Number.NaN;
  if (!Number.isInteger(port) || port < 1024 || port > 65535) throw new Error(`${CONFIG_ENV.port}가 올바르지 않습니다`);
  return {
    port,
    statsFile: required(CONFIG_ENV.statsFile),
    clientId: required(CONFIG_ENV.clientId),
    clientSecret: required(CONFIG_ENV.clientSecret),
    redirectUri: required(CONFIG_ENV.redirectUri),
  };
}

function writeStats(file: string, stats: StubStats): void {
  const tmp = `${file}.tmp`;
  writeFileSync(tmp, JSON.stringify(stats), 'utf8');
  renameSync(tmp, file);
}

function randomId(): string {
  return randomBytes(32).toString('base64url'); // 43자
}

function s256(verifier: string): string {
  return createHash('sha256').update(verifier, 'ascii').digest('base64url');
}

function sameText(a: string, b: string): boolean {
  const x = Buffer.from(a, 'utf8');
  const y = Buffer.from(b, 'utf8');
  return x.length === y.length && timingSafeEqual(x, y);
}

function subjectOf(email: string): string {
  return `e2e-${createHash('sha256').update(email, 'utf8').digest('hex').slice(0, 32)}`;
}

function signJwt(header: object, payload: object, key: KeyObject): string {
  const encode = (value: object): string => Buffer.from(JSON.stringify(value), 'utf8').toString('base64url');
  const signingInput = `${encode(header)}.${encode(payload)}`;
  return `${signingInput}.${sign('sha256', Buffer.from(signingInput, 'ascii'), key).toString('base64url')}`;
}

/** Spring Security client_secret_basic: Base64(폼 인코딩(`URLEncoder`, 공백은 +)한 id ":" 폼 인코딩한 secret) */
function readBasic(header: string | undefined): { id: string; secret: string } | null {
  if (header === undefined || !header.startsWith('Basic ')) return null;
  const decoded = Buffer.from(header.slice('Basic '.length), 'base64').toString('utf8');
  const i = decoded.indexOf(':');
  if (i < 0) return null;
  const formDecode = (value: string): string => decodeURIComponent(value.replaceAll('+', ' '));
  try {
    return { id: formDecode(decoded.slice(0, i)), secret: formDecode(decoded.slice(i + 1)) };
  } catch {
    return null;
  }
}

function readBody(req: IncomingMessage): Promise<string | null> {
  return new Promise((resolve) => {
    const chunks: Buffer[] = [];
    let size = 0;
    let tooLarge = false;
    req.on('data', (chunk: Buffer) => {
      size += chunk.length;
      if (size > MAX_BODY_BYTES) tooLarge = true;
      else chunks.push(chunk);
    });
    req.on('end', () => resolve(tooLarge ? null : Buffer.concat(chunks).toString('utf8')));
    req.on('error', () => resolve(null));
  });
}

function isForm(req: IncomingMessage): boolean {
  return (req.headers['content-type'] ?? '').split(';')[0]?.trim().toLowerCase() === 'application/x-www-form-urlencoded';
}

function authorizePage(requestId: string): string {
  return `<!doctype html>
<html lang="ko">
<head><meta charset="utf-8"><link rel="icon" href="data:,"><title>OIDC 테스트 공급자</title></head>
<body>
<main>
<h1>OIDC 테스트 공급자</h1>
<p>E2E 전용 가짜 Google 로그인 화면입니다.</p>
<form method="post" action="/authorize/decision">
<input type="hidden" name="request" value="${requestId}">
<p><label for="email">이메일</label> <input id="email" name="email" type="email" autocomplete="off"></p>
<p><input id="email_verified" name="email_verified" type="checkbox" value="true"> <label for="email_verified">이메일 확인됨</label></p>
<p><button type="submit" name="decision" value="allow">허용</button> <button type="submit" name="decision" value="deny">거절</button></p>
</form>
</main>
</body>
</html>
`;
}

export async function startOidcStub(config: OidcStubConfig): Promise<RunningOidcStub> {
  const stats: StubStats = { authorization_ok: 0, authorization_denied: 0, token_ok: 0, jwks_ok: 0, health: 0, unexpected: 0 };
  writeStats(config.statsFile, stats);
  const { privateKey, publicKey } = generateKeyPairSync('rsa', { modulusLength: 2048 });
  const kid = randomBytes(8).toString('hex');
  const jwks = JSON.stringify({ keys: [{ ...publicKey.export({ format: 'jwk' }), kid, alg: 'RS256', use: 'sig' }] });
  const pending = new Map<string, PendingAuthorization>();
  const codes = new Map<string, IssuedCode>();
  let issuer = '';

  const bad = (): Reply => ({ kind: 'unexpected', status: 400, body: 'bad request' });
  const badGrant = (): Reply => ({ kind: 'unexpected', status: 400, type: 'application/json', body: '{"error":"invalid_grant"}' });

  function authorize(url: URL): Reply {
    const q = url.searchParams;
    const scopes = (q.get('scope') ?? '').split(' ');
    const state = q.get('state') ?? '';
    const nonce = q.get('nonce') ?? '';
    const challenge = q.get('code_challenge') ?? '';
    const valid =
      q.get('response_type') === 'code' &&
      q.get('client_id') === config.clientId &&
      q.get('redirect_uri') === config.redirectUri &&
      scopes.includes('openid') &&
      state !== '' &&
      nonce !== '' &&
      q.get('code_challenge_method') === 'S256' &&
      BASE64URL_43.test(challenge);
    if (!valid) return bad();
    const requestId = randomId();
    pending.set(requestId, { state, nonce, codeChallenge: challenge, expiresAt: Date.now() + REQUEST_TTL_MS });
    return { kind: null, status: 200, type: 'text/html; charset=utf-8', headers: { 'Cache-Control': 'no-store' }, body: authorizePage(requestId) };
  }

  function decide(form: URLSearchParams): Reply {
    const requestId = form.get('request') ?? '';
    const request = TOKEN_ID.test(requestId) ? pending.get(requestId) : undefined;
    const decision = form.get('decision');
    const email = (form.get('email') ?? '').trim();
    if (request === undefined || request.expiresAt < Date.now()) return bad();
    if (decision !== 'allow' && decision !== 'deny') return bad();
    if (decision === 'allow' && email === '') return bad();
    pending.delete(requestId);
    const target = new URL(config.redirectUri);
    if (decision === 'deny') {
      target.searchParams.set('error', 'access_denied');
      target.searchParams.set('state', request.state);
      stats.authorization_denied += 1;
    } else {
      const code = randomId();
      codes.set(code, {
        email,
        emailVerified: form.get('email_verified') === 'true',
        nonce: request.nonce,
        codeChallenge: request.codeChallenge,
        expiresAt: Date.now() + CODE_TTL_MS,
      });
      target.searchParams.set('code', code);
      target.searchParams.set('state', request.state);
    }
    return { kind: 'authorization_ok', status: 302, headers: { Location: target.toString(), 'Cache-Control': 'no-store' } };
  }

  function token(req: IncomingMessage, form: URLSearchParams): Reply {
    const code = form.get('code') ?? '';
    const issued = codes.get(code);
    codes.delete(code); // 성공·실패와 관계없이 한 번만 쓴다
    const client = readBasic(req.headers.authorization);
    const verifier = form.get('code_verifier') ?? '';
    const valid =
      issued !== undefined &&
      issued.expiresAt >= Date.now() &&
      client !== null &&
      sameText(client.id, config.clientId) &&
      sameText(client.secret, config.clientSecret) &&
      form.get('grant_type') === 'authorization_code' &&
      form.get('redirect_uri') === config.redirectUri &&
      /^[A-Za-z0-9._~-]{43,128}$/.test(verifier) &&
      sameText(s256(verifier), issued.codeChallenge);
    if (!valid || issued === undefined) return badGrant();
    const now = Math.floor(Date.now() / 1000);
    const idToken = signJwt(
      { alg: 'RS256', typ: 'JWT', kid },
      {
        iss: issuer,
        aud: config.clientId,
        sub: subjectOf(issued.email),
        email: issued.email,
        email_verified: issued.emailVerified,
        nonce: issued.nonce,
        iat: now,
        exp: now + ID_TOKEN_TTL_S,
      },
      privateKey,
    );
    const body = JSON.stringify({
      access_token: randomId(),
      token_type: 'Bearer',
      expires_in: ID_TOKEN_TTL_S,
      scope: 'openid email profile',
      id_token: idToken,
    });
    return { kind: 'token_ok', status: 200, type: 'application/json', headers: { 'Cache-Control': 'no-store' }, body };
  }

  async function route(req: IncomingMessage): Promise<Reply> {
    const url = new URL(req.url ?? '/', 'http://stub.invalid');
    const key = `${req.method ?? ''} ${url.pathname}`;
    if (key === 'GET /healthz') return { kind: 'health', status: 200, body: 'ok' };
    if (key === 'GET /jwks') return { kind: 'jwks_ok', status: 200, type: 'application/json', body: jwks };
    if (key === 'GET /authorize') return authorize(url);
    if (key === 'POST /authorize/decision' || key === 'POST /token') {
      if (!isForm(req)) return bad();
      const body = await readBody(req);
      if (body === null) return bad();
      const form = new URLSearchParams(body);
      return key === 'POST /token' ? token(req, form) : decide(form);
    }
    return { kind: 'unexpected', status: 404, body: 'not found' };
  }

  const server: Server = createServer((req: IncomingMessage, res: ServerResponse) => {
    route(req)
      .catch((): Reply => ({ kind: 'unexpected', status: 500, body: 'error' }))
      .then((reply) => {
        req.resume();
        if (reply.kind !== null) {
          stats[reply.kind] += 1;
          writeStats(config.statsFile, stats);
        }
        const body = reply.body ?? '';
        res.writeHead(reply.status, {
          'Content-Type': reply.type ?? 'text/plain; charset=utf-8',
          'Content-Length': Buffer.byteLength(body),
          Connection: 'close',
          ...reply.headers,
        });
        res.end(body);
      });
  });
  await new Promise<void>((resolve, reject) => {
    server.once('error', reject);
    server.listen(config.port, HOST, () => {
      server.off('error', reject);
      resolve();
    });
  });
  const address = server.address();
  if (address === null || typeof address === 'string') throw new Error('OIDC 스텁 주소를 확인할 수 없습니다');
  issuer = `http://${HOST}:${address.port}`;
  return {
    host: address.address,
    port: address.port,
    issuer,
    close: () =>
      new Promise<void>((resolve) => {
        server.closeAllConnections();
        server.close(() => resolve());
      }),
  };
}

async function main(): Promise<void> {
  const stub = await startOidcStub(readOidcStubConfig(process.env));
  console.log(`oidc-stub: listening ${stub.host}:${stub.port}`);
  const stop = (): void => {
    void stub.close().then(() => process.exit(0));
  };
  process.once('SIGTERM', stop);
  process.once('SIGINT', stop);
}

if (process.argv[1] !== undefined && import.meta.url === pathToFileURL(process.argv[1]).href) {
  main().catch((error: unknown) => {
    console.error(`oidc-stub: 기동 실패 — ${error instanceof Error ? error.message : '알 수 없는 오류'}`);
    process.exit(1);
  });
}
