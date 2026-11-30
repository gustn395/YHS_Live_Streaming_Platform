import { expect, type Page } from '@playwright/test';
import { createAccount, type TestAccount } from './accounts';
import { messageIds, waitForNewOtp } from './mailpit';

/** 인증 쿠키 이름(member module.md, MB-D012~D014). 값은 출력하지 않는다. */
export const ACCESS_COOKIE = '__Host-yhs_at';
export const REFRESH_COOKIE = '__Secure-yhs_rt';

/** 새 계정을 만들고 `/app`까지 로그인한다(일반 로그인 → 이메일 OTP). 테스트마다 계정을 하나 만든다(HIBP 스텁 최소 호출 수, `@google` 제외). */
export async function logInToApp(page: Page): Promise<TestAccount> {
  const account = await createAccount();
  await logIn(page, account);
  return account;
}

/** 주어진 계정으로 `/app`까지 로그인한다. 비밀번호를 바꾼 뒤에는 account에 새 비밀번호를 넣어 부른다. */
export async function logIn(page: Page, account: TestAccount): Promise<void> {
  await page.goto('/login?from=%2Fapp');
  await page.getByLabel('아이디').fill(account.username);
  await page.getByLabel('비밀번호', { exact: true }).fill(account.password);
  const before = await messageIds(account.email);
  await page.getByRole('button', { name: '로그인', exact: true }).click();
  await expect(page.getByRole('heading', { name: '인증 번호 확인' })).toBeVisible();
  const otp = await waitForNewOtp(account.email, before);
  await page.getByLabel('인증 번호').fill(otp);
  await page.getByRole('button', { name: '확인', exact: true }).click();
  await expect(page.getByRole('heading', { name: '내 화면' })).toBeVisible();
}

/** 페이지가 보낸 인증 API 요청 수를 경로별로 센다(메서드 포함). */
export function countAuthRequests(page: Page) {
  const counts = { me: 0, refresh: 0 };
  page.on('request', (request) => {
    const path = new URL(request.url()).pathname;
    if (path === '/api/v1/members/me' && request.method() === 'GET') counts.me += 1;
    if (path === '/api/v1/auth/refresh' && request.method() === 'POST') counts.refresh += 1;
  });
  return counts;
}

/** 쿠키 이름 목록만 돌려준다(실패 출력에 값이 찍히지 않게). */
export async function cookieNames(page: Page): Promise<string[]> {
  return (await page.context().cookies()).map((c) => c.name).sort();
}

/** 같은 출처의 공통 인증 잠금 상태(Web Locks). 잠금 이름은 FE-D046 구현 상수와 같다. */
export async function authLockState(page: Page): Promise<{ held: number; pending: number }> {
  return page.evaluate(async () => {
    const snapshot = await navigator.locks.query();
    const count = (list: LockInfo[] | undefined) => (list ?? []).filter((l) => l.name === 'yhs-auth').length;
    return { held: count(snapshot.held), pending: count(snapshot.pending) };
  });
}
