import { randomBytes } from 'node:crypto';
import { expect, test, type Response } from '@playwright/test';
import { logInToApp } from './support/session';

const ME_PATH = '/api/v1/members/me';

// FE-07 내 정보 화면(FE-D055~FE-D058). 화면 문구는 src/features/profile/profileText.ts와 같다(ESLint가 e2e → src import를 막는다).
// @slow: CI의 PR 실행에서는 빼고 main push·수동 실행에서 돈다(FE-D059).

test('E2E-09 Header의 내 정보에서 닉네임을 바꾸면 Header에 반영되고 새로고침 뒤에도 유지된다 @slow', async ({ page }) => {
  // FE-D200 (4): 저장 본문의 expectedMemberId는 화면을 구성할 때 받은 `/me` 응답(인증 초기화·프로필 조회, 같은 회원)의 memberId와 비교한다.
  // 테스트는 저장 직전에 따로 조회하지 않는다. 값을 잡으면 리스너를 떼어 새로고침·종료 중의 본문 읽기 실패가 남지 않게 한다.
  let screenMemberId: number | null = null;
  const captureScreenMember = async (response: Response) => {
    if (response.request().method() !== 'GET' || new URL(response.url()).pathname !== ME_PATH || response.status() !== 200) return;
    try {
      const data = (await response.json()) as { memberId?: unknown };
      if (typeof data.memberId === 'number') screenMemberId = data.memberId;
    } catch {
      // 페이지 이동·종료로 본문을 읽지 못한 응답은 비교 기준으로 쓰지 않는다
    }
  };
  page.on('response', captureScreenMember);
  // 요청 순서. 저장 클릭부터 PATCH 요청까지만 본다(PATCH 뒤의 정상 인증 갱신, 예: 401 복구의 /me는 대상이 아니다)
  const requests: string[] = [];
  page.on('request', (request) => requests.push(`${request.method()} ${new URL(request.url()).pathname}`));
  const account = await logInToApp(page);
  const header = page.getByRole('banner');
  await header.getByRole('link', { name: '내 정보', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/me$/);
  await expect(page.getByRole('heading', { name: '내 정보' })).toBeVisible();

  const main = page.getByRole('main');
  await expect(main.getByText('아이디 로그인')).toBeVisible();
  await expect(main.getByText(account.username, { exact: true })).toBeVisible();
  await expect(main.getByText(account.email, { exact: true })).toBeVisible();

  await expect.poll(() => screenMemberId, { message: '화면을 구성한 /me 응답의 memberId' }).not.toBeNull();
  page.off('response', captureScreenMember);

  const nickname = `닉${randomBytes(3).toString('hex')}`; // 7자, 닉네임 규칙 2~20자 안(MB-D008)
  await main.getByRole('button', { name: '수정' }).click();
  await main.getByRole('textbox', { name: '닉네임' }).fill(nickname);
  const fromSave = requests.length;
  const patch = page.waitForRequest((r) => r.method() === 'PATCH' && new URL(r.url()).pathname === ME_PATH);
  await main.getByRole('button', { name: '저장', exact: true }).click();
  expect((await patch).postDataJSON(), '저장 본문').toEqual({ nickname, expectedMemberId: screenMemberId });
  const patchAt = requests.indexOf(`PATCH ${ME_PATH}`, fromSave);
  expect(patchAt, 'PATCH 요청 기록').toBeGreaterThanOrEqual(fromSave);
  expect(requests.slice(fromSave, patchAt), '저장 클릭부터 PATCH까지 /me 재조회 없음').not.toContain(`GET ${ME_PATH}`);
  // 현재 main Backend가 새 본문(여분 필드)을 받아 정상 처리하는지도 이 성공 안내로 확인한다(새 FE → 기존 BE 호환)
  await expect(page.getByRole('status')).toHaveText('닉네임을 변경했습니다.');
  await expect(main.getByRole('textbox')).toHaveCount(0);
  await expect(header.getByText(nickname, { exact: true })).toBeVisible();

  await page.reload();
  await expect(page.getByRole('main').getByText(nickname, { exact: true })).toBeVisible();
  await expect(page.getByRole('banner').getByText(nickname, { exact: true })).toBeVisible();
});
