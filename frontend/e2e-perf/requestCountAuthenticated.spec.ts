import { expect, test } from '@playwright/test';
import { CONNECTED_KEY, countRequests, env, missingEnv, record } from './requestCounting';

/**
 * RF-01 FE 요청 횟수 기준선 — 로그인 상태 댓글 쓰기(RF-D015 (1)). 대역 응답 없이 실제 Backend와 정상 인증 세션으로 잰다.
 * - Backend: 비로그인 시나리오와 같은 측정 서버(실행 방법·FRONTEND_API_PROXY_TARGET·PERF_BROADCAST_ID는 requestCounting.ts). 더해서
 *   PERF_MAILPIT_URL(OTP 메일 읽기), PERF_LOGIN_USERNAME·PERF_LOGIN_PASSWORD(시드 계정)가 필요하다. 기본값은 없다.
 *   같은 계정으로 60초 안에 다시 로그인하면 OTP 재발급 간격(MB-D015)에 걸려 429다. 연달아 실행할 때는 시드 계정(perf_login_01~31)을 바꾼다.
 * - 로그인은 화면에서 일반 로그인 → 이메일 OTP로 한다(OTP·요청 제한·세션 정책을 그대로 거친다). 로그인 요청은 세지 않고,
 *   로그인이 끝난 뒤 방송 상세에 새로 들어가는 순간부터 센다. 탭은 활성(visible)을 확인한다. 재생(WHEP)은 미디어 서버가 없다.
 */
const OTP_LINE = /로그인 인증 번호: (\d{4})/;
const missing = missingEnv([
  'FRONTEND_API_PROXY_TARGET',
  'PERF_MAILPIT_URL',
  'PERF_BROADCAST_ID',
  'PERF_LOGIN_USERNAME',
  'PERF_LOGIN_PASSWORD',
]);

async function mailIds(email: string): Promise<string[]> {
  const query = encodeURIComponent(`to:"${email}"`);
  const response = await fetch(`${env('PERF_MAILPIT_URL')}/api/v1/search?query=${query}`);
  const body = (await response.json()) as { messages: { ID: string }[] | null };
  return (body.messages ?? []).map((m) => m.ID);
}

/** before에 없던 새 OTP 메일 한 통의 번호. 번호는 출력하지 않는다. */
async function waitForNewOtp(email: string, before: readonly string[]): Promise<string> {
  const deadline = Date.now() + 15_000;
  while (Date.now() < deadline) {
    const fresh = (await mailIds(email)).filter((id) => !before.includes(id));
    if (fresh[0] !== undefined) {
      const message = (await (await fetch(`${env('PERF_MAILPIT_URL')}/api/v1/message/${fresh[0]}`)).json()) as { Text: string };
      const code = OTP_LINE.exec(message.Text)?.[1];
      if (code === undefined) throw new Error('OTP 메일 본문에서 인증 번호를 찾지 못했습니다');
      return code;
    }
    await new Promise((resolve) => setTimeout(resolve, 250));
  }
  throw new Error('새 OTP 메일이 오지 않았습니다');
}

test('로그인 상태 방송 상세(LIVE): 댓글 작성 → 수정 → 삭제 → 10초 대기 (실제 Backend)', async ({ page }) => {
  test.skip(missing.length > 0, `실제 Backend 측정 환경변수가 없습니다: ${missing.join(', ')}`);
  const username = env('PERF_LOGIN_USERNAME');
  const email = `${username}@example.com`;

  await page.goto('/login?from=%2Fapp');
  await page.getByLabel('아이디').fill(username);
  await page.getByLabel('비밀번호', { exact: true }).fill(env('PERF_LOGIN_PASSWORD'));
  const before = await mailIds(email);
  const loginResponse = page.waitForResponse(
    (r) => new URL(r.url()).pathname === '/api/v1/auth/login' && r.request().method() === 'POST',
  );
  await page.getByRole('button', { name: '로그인', exact: true }).click();
  expect((await loginResponse).status(), '로그인 응답(429면 같은 계정의 OTP 재발급 간격 60초 안)').toBe(200);
  await expect(page.getByRole('heading', { name: '인증 번호 확인' })).toBeVisible();
  await page.getByLabel('인증 번호').fill(await waitForNewOtp(email, before));
  await page.getByRole('button', { name: '확인', exact: true }).click();
  await expect(page.getByRole('heading', { name: '내 화면' })).toBeVisible();

  const counts = countRequests(page);
  const id = env('PERF_BROADCAST_ID');
  const commentsPath = `/api/v1/broadcasts/${id}/comments`;
  await page.goto(`/broadcasts/${id}`);
  expect(await page.evaluate(() => document.visibilityState)).toBe('visible');
  const comments = page.getByRole('region', { name: '댓글', exact: true });
  await expect(comments.getByRole('listitem').first()).toBeVisible();

  const token = `측정 ${Date.now()}`;
  const written = page.waitForResponse((r) => new URL(r.url()).pathname === commentsPath && r.request().method() === 'POST');
  await comments.getByRole('textbox', { name: '댓글 입력' }).fill(`${token} 처음 쓴 댓글`);
  await comments.getByRole('button', { name: '댓글 등록' }).click();
  expect((await written).status(), '댓글 작성 응답').toBe(201);
  await expect(comments.getByText('댓글을 등록했습니다.')).toBeVisible();

  const item = (content: string) =>
    comments.getByRole('listitem').filter({ has: page.locator('[data-part="content"]', { hasText: content }) });
  await item(`${token} 처음 쓴 댓글`).getByRole('button', { name: '내 댓글 수정' }).click();
  await comments.getByRole('textbox', { name: '댓글 수정 입력' }).fill(`${token} 고친 댓글`);
  const updated = page.waitForResponse((r) => new URL(r.url()).pathname.startsWith(`${commentsPath}/`) && r.request().method() === 'PATCH');
  await comments.getByRole('button', { name: '수정 저장' }).click();
  expect((await updated).status(), '댓글 수정 응답').toBe(200);
  await expect(comments.getByText('댓글을 수정했습니다.')).toBeVisible();

  await item(`${token} 고친 댓글`).getByRole('button', { name: '내 댓글 삭제' }).click();
  const deleted = page.waitForResponse((r) => new URL(r.url()).pathname.startsWith(`${commentsPath}/`) && r.request().method() === 'DELETE');
  await comments.getByRole('button', { name: '댓글 삭제' }).click();
  expect((await deleted).status(), '댓글 삭제 응답').toBe(204);
  await expect(comments.getByText('댓글을 삭제했습니다.')).toBeVisible();

  await page.waitForTimeout(10_000);
  expect(counts.get(CONNECTED_KEY) ?? 0, '채팅 연결이 실제 Backend에서 성립').toBeGreaterThan(0);
  record(
    '로그인 상태 댓글 쓰기 (실제 Backend)',
    '정상 로그인(일반 로그인 → 이메일 OTP) 뒤 같은 컨텍스트에서 상세에 새로 진입, 탭 활성. 작성 → 수정 → 삭제 → 10초 대기(폴링 포함). 로그인 요청은 세지 않음',
    counts,
  );
});
