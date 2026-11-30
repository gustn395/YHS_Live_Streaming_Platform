import { readE2eEnv } from './support/env';

/** 점검 요청 하나의 시간 제한. 연결만 받고 응답하지 않는 서버에서 멈추지 않고 아래 안내로 끝낸다. */
const CHECK_TIMEOUT_MS = 5_000;
const GOOGLE_START = '/api/v1/auth/oauth2/authorization/google';

async function get(name: string, url: string): Promise<Response> {
  try {
    return await fetch(url, { redirect: 'manual', signal: AbortSignal.timeout(CHECK_TIMEOUT_MS) });
  } catch (error) {
    throw new Error(`E2E 환경 미기동: ${name}에 연결할 수 없습니다(${url}). test-spec의 기동 절차를 확인하세요.`, { cause: error });
  }
}

async function check(name: string, url: string, ok: (status: number) => boolean): Promise<void> {
  const { status } = await get(name, url);
  if (!ok(status)) throw new Error(`E2E 환경 미기동: ${name} 응답 ${status}(${url})`);
}

/**
 * Backend가 Google 로그인을 가짜 OIDC 공급자로 시작하는지 확인한다(FE-D071 (5)). 설정이 빠지면 Backend는 실제 Google 기본값을
 * 쓰므로, 테스트가 브라우저를 실제 Google로 보내기 전에 멈춘다. Location에는 state·nonce가 있으므로 오류 메시지에 넣지 않는다.
 * 브라우저 이동이 아니라 스텁 통계에는 잡히지 않는다. Backend의 서버 간 token·JWKS 설정은 Backend 기동 전 검사
 * (`.github/ci/oidc_env_check.py`, test-spec 3장)와 E2E-12 성공(스텁 code·서명은 실제 Google에서 통과할 수 없다)이 확인한다.
 */
async function checkGoogleStartsAtStub(baseUrl: string, stubUrl: string): Promise<void> {
  const name = 'Backend Google 로그인 시작(가짜 OIDC 공급자)';
  const response = await get(name, `${baseUrl}${GOOGLE_START}`);
  const location = response.headers.get('location') ?? '';
  if (response.status !== 302 || !location.startsWith(`${stubUrl}/authorize?`)) {
    throw new Error(
      `E2E 환경 설정 오류: ${name}의 이동 대상이 가짜 OIDC 공급자가 아닙니다(응답 ${response.status}). ` +
        'Backend의 MEMBER_OAUTH_GOOGLE_* 설정을 test-spec 3장대로 확인하세요. 실제 Google로 요청하지 않도록 테스트를 시작하지 않습니다.',
    );
  }
}

/**
 * 테스트 전에 Frontend·Backend(프록시 경유)·Mailpit·가짜 OIDC 공급자가 떠 있는지, Backend가 Google 로그인을 가짜 공급자로
 * 시작하는지 확인하고, 아니면 분명한 메시지로 멈춘다(FE-D039, FE-D071 (4)·(5)).
 */
export default async function globalSetup(): Promise<void> {
  const env = readE2eEnv();
  await check('Frontend 서버(로컬 dev 또는 CI preview)', `${env.baseUrl}/`, (s) => s === 200);
  await check('Backend(프록시 경유 CSRF 발급)', `${env.baseUrl}/api/v1/auth/csrf`, (s) => s === 204);
  await check('Mailpit API', `${env.mailpitUrl}/api/v1/info`, (s) => s === 200);
  await check('가짜 OIDC 공급자', `${env.oidcStubUrl}/healthz`, (s) => s === 200);
  await checkGoogleStartsAtStub(env.baseUrl, env.oidcStubUrl);
}
