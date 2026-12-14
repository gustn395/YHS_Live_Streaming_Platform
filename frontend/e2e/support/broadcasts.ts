import { expect, type Page } from '@playwright/test';

/** JSP 내 방송 목록에서 그 제목의 줄. */
export function jspRow(page: Page, title: string) {
  return page.getByRole('row').filter({ hasText: title });
}

/** JSP 내 방송 목록에서 그 제목 줄의 수정 링크로 방송 ID를 읽는다. */
export async function editLinkId(page: Page, title: string): Promise<number> {
  const href = await jspRow(page, title).getByRole('link', { name: '수정' }).getAttribute('href');
  const id = Number(/^\/manage\/broadcasts\/(\d+)\/edit$/.exec(href ?? '')?.[1]);
  expect(Number.isSafeInteger(id) && id > 0, '수정 링크의 방송 ID').toBe(true);
  return id;
}

/**
 * 준비 단계: 로그인한 페이지에서 JSP 등록 폼으로 READY 방송을 만들고 내 방송 목록의 수정 링크에서 ID를 읽는다.
 * Broadcast E2E와 Streaming 실미디어 E2E(FE-D138)가 함께 쓴다.
 */
export async function createReadyBroadcast(page: Page, title: string): Promise<number> {
  await page.goto('/manage/broadcasts/new');
  await page.getByLabel('제목').fill(title);
  await page.getByRole('button', { name: '등록' }).click();
  await expect(page.getByRole('status')).toHaveText('방송을 등록했습니다.');
  return editLinkId(page, title);
}
