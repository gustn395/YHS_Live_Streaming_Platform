// @vitest-environment node
import { createHash, createPublicKey, verify } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { connect } from 'node:net';
import os from 'node:os';
import path from 'node:path';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { readOidcStubConfig, startOidcStub, type RunningOidcStub } from './oidcStub';

/**
 * OIDC 스텁 계약(FE-T071, FE-D071·FE-D072). 기준은 Backend Google 로그인(member MB-D023·MB-D024, `MemberOAuthSecurityConfig`):
 * authorization code + PKCE(S256) + nonce, client 인증은 client_secret_basic, ID Token은 RS256이고 JWKS로 검증한다.
 * 통계에는 횟수만 남고 실제 값(Code·Verifier·State·Nonce·Token·Secret·키·이메일)은 남지 않는다.
 */
const CLIENT_ID = 'e2e-client';
const CLIENT_SECRET = 'e2e-secret-value';
const REDIRECT_URI = 'http://localhost:4173/api/v1/auth/oauth2/code/google';
const STATS_KEYS = ['authorization_ok', 'authorization_denied', 'token_ok', 'jwks_ok', 'health', 'unexpected'];

let dir: string;
let statsFile: string;
let stub: RunningOidcStub;

beforeEach(async () => {
  dir = mkdtempSync(path.join(os.tmpdir(), 'oidc-stub-test-'));
  statsFile = path.join(dir, 'stats.json');
  stub = await startOidcStub({ port: 0, statsFile, clientId: CLIENT_ID, clientSecret: CLIENT_SECRET, redirectUri: REDIRECT_URI });
});

afterEach(async () => {
  await stub.close();
  rmSync(dir, { recursive: true, force: true });
});

interface RawResponse {
  status: number;
  headers: Record<string, string>;
  body: string;
}

/** 공통 setup의 MSW가 fetch·http 클라이언트를 가로채므로 TCP 소켓으로 HTTP/1.1 요청을 직접 보낸다(HIBP 스텁 테스트와 같은 방식). */
function request(
  target: string,
  init: { method?: string; headers?: Record<string, string>; body?: string } = {},
): Promise<RawResponse> {
  const { method = 'GET', headers = {}, body } = init;
  const lines = [`${method} ${target} HTTP/1.1`, `Host: 127.0.0.1:${stub.port}`, 'Connection: close'];
  for (const [name, value] of Object.entries(headers)) lines.push(`${name}: ${value}`);
  if (body !== undefined) lines.push(`Content-Length: ${Buffer.byteLength(body)}`);
  return new Promise((resolve, reject) => {
    const socket = connect(stub.port, '127.0.0.1');
    const chunks: Buffer[] = [];
    socket.on('data', (chunk: Buffer) => chunks.push(chunk));
    socket.on('error', reject);
    socket.on('end', () => {
      const raw = Buffer.concat(chunks).toString('utf8');
      const split = raw.indexOf('\r\n\r\n');
      const [statusLine = '', ...headerLines] = raw.slice(0, split).split('\r\n');
      const parsed: Record<string, string> = {};
      for (const line of headerLines) {
        const i = line.indexOf(':');
        parsed[line.slice(0, i).trim().toLowerCase()] = line.slice(i + 1).trim();
      }
      resolve({ status: Number(statusLine.split(' ')[1]), headers: parsed, body: raw.slice(split + 4) });
    });
    socket.write(`${lines.join('\r\n')}\r\n\r\n${body ?? ''}`);
  });
}

function form(values: Record<string, string>): { headers: Record<string, string>; body: string } {
  return { headers: { 'Content-Type': 'application/x-www-form-urlencoded' }, body: new URLSearchParams(values).toString() };
}

function base64url(data: Buffer): string {
  return data.toString('base64url');
}

const VERIFIER = base64url(Buffer.alloc(32, 7));
const CHALLENGE = base64url(createHash('sha256').update(VERIFIER).digest());

function authorizeQuery(overrides: Record<string, string | null> = {}): string {
  const params: Record<string, string | null> = {
    response_type: 'code',
    client_id: CLIENT_ID,
    scope: 'openid email profile',
    state: 'state-value-123',
    redirect_uri: REDIRECT_URI,
    nonce: 'nonce-value-456',
    code_challenge: CHALLENGE,
    code_challenge_method: 'S256',
    ...overrides,
  };
  const query = new URLSearchParams();
  for (const [k, v] of Object.entries(params)) if (v !== null) query.set(k, v);
  return `/authorize?${query.toString()}`;
}

function basic(id = CLIENT_ID, secret = CLIENT_SECRET): string {
  return `Basic ${Buffer.from(`${encodeURIComponent(id)}:${encodeURIComponent(secret)}`).toString('base64')}`;
}

function readStats(): Record<string, unknown> {
  return JSON.parse(readFileSync(statsFile, 'utf8')) as Record<string, unknown>;
}

/** authorize 화면을 열고 결정을 제출한다. 반환: 302 Location */
async function decide(decision: 'allow' | 'deny', email = 'g-user@e2e.test', verified = true): Promise<URL> {
  const page = await request(authorizeQuery());
  expect(page.status).toBe(200);
  const requestId = /name="request" value="([A-Za-z0-9_-]+)"/.exec(page.body)?.[1];
  expect(requestId).toBeDefined();
  const values: Record<string, string> = { request: requestId ?? '', decision, email };
  if (verified) values.email_verified = 'true';
  const res = await request('/authorize/decision', { method: 'POST', ...form(values) });
  expect(res.status).toBe(302);
  return new URL(res.headers.location ?? '');
}

async function exchange(code: string, overrides: Record<string, string> = {}, auth = basic()): Promise<RawResponse> {
  return request('/token', {
    method: 'POST',
    ...form({ grant_type: 'authorization_code', code, redirect_uri: REDIRECT_URI, code_verifier: VERIFIER, ...overrides }),
    headers: { 'Content-Type': 'application/x-www-form-urlencoded', Authorization: auth },
  });
}

function decodeJwt(token: string): { header: Record<string, unknown>; payload: Record<string, unknown>; signed: string; signature: Buffer } {
  const [h = '', p = '', s = ''] = token.split('.');
  return {
    header: JSON.parse(Buffer.from(h, 'base64url').toString('utf8')) as Record<string, unknown>,
    payload: JSON.parse(Buffer.from(p, 'base64url').toString('utf8')) as Record<string, unknown>,
    signed: `${h}.${p}`,
    signature: Buffer.from(s, 'base64url'),
  };
}

describe('OIDC 스텁', () => {
  it('127.0.0.1에만 바인드하고 issuer는 그 출처다', () => {
    expect(stub.host).toBe('127.0.0.1');
    expect(stub.issuer).toBe(`http://127.0.0.1:${stub.port}`);
  });

  it('기동 때 통계를 0으로 만들고 Health Check는 따로 센다', async () => {
    expect(readStats()).toEqual(Object.fromEntries(STATS_KEYS.map((k) => [k, 0])));
    const res = await request('/healthz');
    expect(res.status).toBe(200);
    expect(readStats()).toMatchObject({ health: 1, unexpected: 0, authorization_ok: 0 });
  });

  it('올바른 authorization 요청에 이메일·확인 여부 입력과 허용·거절 버튼 화면을 보인다', async () => {
    const res = await request(authorizeQuery());
    expect(res.status).toBe(200);
    expect(res.headers['content-type']).toContain('text/html');
    expect(res.body).toContain('<label for="email">이메일</label>');
    expect(res.body).toContain('<label for="email_verified">이메일 확인됨</label>');
    expect(res.body).toContain('value="allow">허용</button>');
    expect(res.body).toContain('value="deny">거절</button>');
    // 화면에 state·nonce·challenge 원문을 싣지 않는다(서버 메모리의 1회용 요청 ID만)
    expect(res.body).not.toContain('state-value-123');
    expect(res.body).not.toContain('nonce-value-456');
    expect(res.body).not.toContain(CHALLENGE);
    expect(readStats()).toMatchObject({ authorization_ok: 0, unexpected: 0 });
  });

  it.each([
    ['response_type', { response_type: 'token' }],
    ['client_id', { client_id: 'other' }],
    ['redirect_uri', { redirect_uri: `${REDIRECT_URI}/` }],
    ['scope에 openid 없음', { scope: 'email profile' }],
    ['state 없음', { state: null }],
    ['nonce 없음', { nonce: null }],
    ['PKCE 방식 plain', { code_challenge_method: 'plain' }],
    ['PKCE challenge 없음', { code_challenge: null }],
    ['PKCE challenge 형식', { code_challenge: 'short' }],
  ])('잘못된 authorization 요청은 400이고 예상 밖으로 센다: %s', async (_name, overrides) => {
    const res = await request(authorizeQuery(overrides));
    expect(res.status).toBe(400);
    expect(readStats()).toMatchObject({ unexpected: 1, authorization_ok: 0 });
  });

  it('허용하면 code와 state를 붙여 redirect_uri로 보내고, token 교환으로 서명된 ID Token을 준다', async () => {
    const location = await decide('allow', 'g-user@e2e.test', true);
    expect(`${location.origin}${location.pathname}`).toBe(REDIRECT_URI);
    expect(location.searchParams.get('state')).toBe('state-value-123');
    const code = location.searchParams.get('code') ?? '';
    expect(code).toMatch(/^[A-Za-z0-9_-]{43}$/);

    const res = await exchange(code);
    expect(res.status).toBe(200);
    expect(res.headers['cache-control']).toBe('no-store');
    const body = JSON.parse(res.body) as Record<string, unknown>;
    expect(body).toMatchObject({ token_type: 'Bearer', expires_in: 300, scope: 'openid email profile' });
    expect(typeof body.access_token).toBe('string');

    const jwt = decodeJwt(String(body.id_token));
    expect(jwt.header).toMatchObject({ alg: 'RS256', typ: 'JWT' });
    const jwksRes = await request('/jwks');
    expect(jwksRes.status).toBe(200);
    const jwks = JSON.parse(jwksRes.body) as { keys: Record<string, unknown>[] };
    expect(jwks.keys).toHaveLength(1);
    const jwk = jwks.keys[0] ?? {};
    expect(jwk).toMatchObject({ kty: 'RSA', alg: 'RS256', use: 'sig', kid: jwt.header.kid });
    expect(jwk).not.toHaveProperty('d'); // 공개키만
    const key = createPublicKey({ key: jwk as never, format: 'jwk' });
    expect(verify('sha256', Buffer.from(jwt.signed), key, jwt.signature)).toBe(true);

    const p = jwt.payload;
    expect(p).toMatchObject({ iss: stub.issuer, aud: CLIENT_ID, email: 'g-user@e2e.test', email_verified: true, nonce: 'nonce-value-456' });
    expect(p.sub).toMatch(/^e2e-[0-9a-f]{32}$/);
    expect(Number(p.exp) - Number(p.iat)).toBe(300);
    expect(readStats()).toEqual({ authorization_ok: 1, authorization_denied: 0, token_ok: 1, jwks_ok: 1, health: 0, unexpected: 0 });
  });

  it('이메일 확인을 체크하지 않으면 email_verified=false인 ID Token이고 정상 교환으로 센다', async () => {
    const location = await decide('allow', 'g-unverified@e2e.test', false);
    const res = await exchange(location.searchParams.get('code') ?? '');
    expect(res.status).toBe(200);
    const { payload } = decodeJwt(String((JSON.parse(res.body) as Record<string, unknown>).id_token));
    expect(payload.email_verified).toBe(false);
    expect(readStats()).toMatchObject({ authorization_ok: 1, token_ok: 1, unexpected: 0 });
  });

  it('sub는 이메일에서 결정적으로 만들어진다', async () => {
    const subOf = async (email: string): Promise<unknown> => {
      const location = await decide('allow', email);
      const res = await exchange(location.searchParams.get('code') ?? '');
      return decodeJwt(String((JSON.parse(res.body) as Record<string, unknown>).id_token)).payload.sub;
    };
    const a1 = await subOf('a@e2e.test');
    expect(await subOf('a@e2e.test')).toBe(a1);
    expect(await subOf('b@e2e.test')).not.toBe(a1);
  });

  it('거절하면 code 없이 error=access_denied와 state로 보내고 정상 처리·거절로 센다', async () => {
    const location = await decide('deny');
    expect(`${location.origin}${location.pathname}`).toBe(REDIRECT_URI);
    expect(location.searchParams.get('error')).toBe('access_denied');
    expect(location.searchParams.get('state')).toBe('state-value-123');
    expect(location.searchParams.has('code')).toBe(false);
    expect(readStats()).toMatchObject({ authorization_ok: 1, authorization_denied: 1, unexpected: 0 });
  });

  it('같은 authorization 요청 ID로 두 번 결정할 수 없다', async () => {
    const page = await request(authorizeQuery());
    const requestId = /name="request" value="([A-Za-z0-9_-]+)"/.exec(page.body)?.[1] ?? '';
    const values = { request: requestId, decision: 'allow', email: 'g@e2e.test', email_verified: 'true' };
    expect((await request('/authorize/decision', { method: 'POST', ...form(values) })).status).toBe(302);
    expect((await request('/authorize/decision', { method: 'POST', ...form(values) })).status).toBe(400);
    expect(readStats()).toMatchObject({ authorization_ok: 1, unexpected: 1 });
  });

  it.each([
    ['알 수 없는 요청 ID', { request: 'unknown', decision: 'allow', email: 'g@e2e.test' }],
    ['알 수 없는 결정', { decision: 'maybe', email: 'g@e2e.test' }],
    ['허용인데 이메일 없음', { decision: 'allow', email: '' }],
  ])('잘못된 결정 제출은 400이다: %s', async (_name, values) => {
    const page = await request(authorizeQuery());
    const requestId = /name="request" value="([A-Za-z0-9_-]+)"/.exec(page.body)?.[1] ?? '';
    const res = await request('/authorize/decision', { method: 'POST', ...form({ request: requestId, ...values }) });
    expect(res.status).toBe(400);
    expect(readStats()).toMatchObject({ authorization_ok: 0, unexpected: 1 });
  });

  it.each([
    ['PKCE verifier 불일치', { code_verifier: base64url(Buffer.alloc(32, 8)) }, basic()],
    ['redirect_uri 불일치', { redirect_uri: `${REDIRECT_URI}/` }, basic()],
    ['grant_type', { grant_type: 'refresh_token' }, basic()],
    ['client secret 불일치', {}, basic(CLIENT_ID, 'wrong')],
    ['client id 불일치', {}, basic('other', CLIENT_SECRET)],
    ['client 인증 없음', {}, ''],
  ])('token 교환을 거부한다: %s', async (_name, overrides, auth) => {
    const location = await decide('allow');
    const res = await exchange(location.searchParams.get('code') ?? '', overrides, auth);
    expect(res.status).toBe(400);
    expect(JSON.parse(res.body)).toEqual({ error: 'invalid_grant' });
    expect(readStats()).toMatchObject({ token_ok: 0, unexpected: 1 });
  });

  it('Spring의 client_secret_basic 폼 인코딩(공백 → +)을 받아들인다', async () => {
    await stub.close();
    stub = await startOidcStub({ port: 0, statsFile, clientId: 'id with space', clientSecret: 'a b+c', redirectUri: REDIRECT_URI });
    const page = await request(authorizeQuery({ client_id: 'id with space' }));
    const requestId = /name="request" value="([A-Za-z0-9_-]+)"/.exec(page.body)?.[1] ?? '';
    const res = await request('/authorize/decision', {
      method: 'POST',
      ...form({ request: requestId, decision: 'allow', email: 'g@e2e.test', email_verified: 'true' }),
    });
    const code = new URL(res.headers.location ?? '').searchParams.get('code') ?? '';
    // Spring은 URLEncoder.encode(값, UTF-8)로 인코딩한다: 공백은 +, +는 %2B
    const springBasic = `Basic ${Buffer.from('id+with+space:a+b%2Bc').toString('base64')}`;
    expect((await exchange(code, {}, springBasic)).status).toBe(200);
  });

  it('authorization 화면은 아이콘 요청을 만들지 않는다(예상 밖 요청 방지)', async () => {
    const res = await request(authorizeQuery());
    expect(res.body).toContain('<link rel="icon" href="data:,">');
  });

  it('code는 한 번만 쓸 수 있다', async () => {
    const code = (await decide('allow')).searchParams.get('code') ?? '';
    expect((await exchange(code)).status).toBe(200);
    expect((await exchange(code)).status).toBe(400);
    expect((await exchange('unknown-code')).status).toBe(400);
    expect(readStats()).toMatchObject({ token_ok: 1, unexpected: 2 });
  });

  it.each([
    ['GET', '/'],
    ['GET', '/token'],
    ['POST', '/jwks'],
    ['GET', '/.well-known/openid-configuration'],
  ])('정해지지 않은 요청은 예상 밖으로 센다: %s %s', async (method, target) => {
    const res = await request(target, { method });
    expect([400, 404, 405]).toContain(res.status);
    expect(readStats()).toMatchObject({ unexpected: 1 });
  });

  it('통계 파일에는 정해진 횟수 키만 있고 인증 값은 없다', async () => {
    const code = (await decide('allow', 'g-secret@e2e.test')).searchParams.get('code') ?? '';
    const res = await exchange(code);
    const idToken = String((JSON.parse(res.body) as Record<string, unknown>).id_token);
    const text = readFileSync(statsFile, 'utf8');
    expect(Object.keys(JSON.parse(text) as object).sort()).toEqual([...STATS_KEYS].sort());
    for (const secret of [code, VERIFIER, CHALLENGE, 'state-value-123', 'nonce-value-456', CLIENT_SECRET, 'g-secret@e2e.test', idToken]) {
      expect(text).not.toContain(secret);
    }
  });
});

describe('readOidcStubConfig', () => {
  const env = {
    OIDC_STUB_PORT: '18098',
    OIDC_STUB_STATS_FILE: '/tmp/oidc.json',
    OIDC_STUB_CLIENT_ID: CLIENT_ID,
    OIDC_STUB_CLIENT_SECRET: CLIENT_SECRET,
    OIDC_STUB_REDIRECT_URI: REDIRECT_URI,
  };

  it('환경변수에서 설정을 읽는다', () => {
    expect(readOidcStubConfig(env)).toEqual({
      port: 18098,
      statsFile: '/tmp/oidc.json',
      clientId: CLIENT_ID,
      clientSecret: CLIENT_SECRET,
      redirectUri: REDIRECT_URI,
    });
  });

  it.each(Object.keys(env))('%s가 없거나 비면 기동하지 않는다(기본값 없음)', (name) => {
    expect(() => readOidcStubConfig({ ...env, [name]: undefined })).toThrow(name);
    expect(() => readOidcStubConfig({ ...env, [name]: ' ' })).toThrow(name);
  });

  it.each(['0', '80', '65536', 'x', '18098.5'])('포트가 올바르지 않으면 기동하지 않는다: %s', (port) => {
    expect(() => readOidcStubConfig({ ...env, OIDC_STUB_PORT: port })).toThrow('OIDC_STUB_PORT');
  });
});
