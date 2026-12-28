import { expect, type Page } from '@playwright/test';

/** 실미디어 시나리오가 함께 쓰는 스튜디오 조작(FE-D138 (6)). 카메라 방식과 Chrome 가짜 장치로 송출한다. */

const WHIP_PATH = /^\/live\/([a-f0-9]{32})\/whip$/;

/** 카메라 방송 화면에서 카메라·마이크까지 켠다. */
export async function openCameraStudio(page: Page, id: number): Promise<void> {
  await page.goto(`/app/broadcasts/${id}/studio`);
  await page.getByLabel('카메라 방송').check();
  await page.getByRole('button', { name: '카메라 켜기' }).click();
  await page.getByRole('button', { name: '마이크 켜기' }).click();
  await expect(page.getByRole('combobox', { name: '마이크 장치' })).toBeVisible();
}

/** 방송을 시작해 LIVE가 될 때까지 기다리고 송출 경로(hex 32자)를 돌려준다. */
export async function startBroadcast(page: Page): Promise<string> {
  const whip = page.waitForRequest((r) => r.method() === 'POST' && WHIP_PATH.test(new URL(r.url()).pathname));
  await page.getByRole('button', { name: '방송 시작' }).click();
  const streamPath = WHIP_PATH.exec(new URL((await whip).url()).pathname)?.[1] ?? '';
  await expect(page.getByText('방송 상태: 방송 중')).toBeVisible();
  return streamPath;
}
