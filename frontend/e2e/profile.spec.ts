import { randomBytes } from 'node:crypto';
import { expect, test } from '@playwright/test';
import { logInToApp } from './support/session';

// FE-07 내 정보 화면(FE-D055~FE-D058). 화면 문구는 src/features/profile/profileText.ts와 같다(ESLint가 e2e → src import를 막는다).
// @slow: CI의 PR 실행에서는 빼고 main push·수동 실행에서 돈다(FE-D059).

test('E2E-09 Header의 내 정보에서 닉네임을 바꾸면 Header에 반영되고 새로고침 뒤에도 유지된다 @slow', async ({ page }) => {
  const account = await logInToApp(page);
  const header = page.getByRole('banner');
  await header.getByRole('link', { name: '내 정보', exact: true }).click();
  await expect(page).toHaveURL(/\/app\/me$/);
  await expect(page.getByRole('heading', { name: '내 정보' })).toBeVisible();

  const main = page.getByRole('main');
  await expect(main.getByText('아이디 로그인')).toBeVisible();
  await expect(main.getByText(account.username, { exact: true })).toBeVisible();
  await expect(main.getByText(account.email, { exact: true })).toBeVisible();

  const nickname = `닉${randomBytes(3).toString('hex')}`; // 7자, 닉네임 규칙 2~20자 안(MB-D008)
  await main.getByRole('button', { name: '수정' }).click();
  await main.getByRole('textbox', { name: '닉네임' }).fill(nickname);
  await main.getByRole('button', { name: '저장', exact: true }).click();
  await expect(page.getByRole('status')).toHaveText('닉네임을 변경했습니다.');
  await expect(main.getByRole('textbox')).toHaveCount(0);
  await expect(header.getByText(nickname, { exact: true })).toBeVisible();

  await page.reload();
  await expect(page.getByRole('main').getByText(nickname, { exact: true })).toBeVisible();
  await expect(page.getByRole('banner').getByText(nickname, { exact: true })).toBeVisible();
});
