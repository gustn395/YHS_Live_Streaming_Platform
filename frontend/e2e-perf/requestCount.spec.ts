import { mkdirSync, writeFileSync } from 'node:fs';
import path from 'node:path';
import { expect, test, type Page } from '@playwright/test';
import { CONNECTED_KEY, OUT_FILE, countRequests, env, missingEnv, record } from './requestCounting';

/**
 * RF-01 FE 요청 횟수 기준선 — 비로그인 시나리오(RF-D011 (3), RF-D016). RF-06(Query 전환) 전후를 같은 조건으로 비교하려고 조건을 고정한다.
 * - Backend: 대역 응답 없이 실제 측정 서버에 붙는다(실행 방법·환경변수는 requestCounting.ts).
 * - 빌드: Production Build(`vite preview`). 캐시: 테스트마다 새 브라우저 컨텍스트(빈 캐시·저장소).
 * - 인증 상태: 비로그인(실제 서버가 members/me·refresh에 401). 탭: 활성(visible)을 확인하고 시작한다.
 * - 사용자 행동·측정 시간: 시나리오마다 아래에 적은 그대로. 시계는 실제 시간이다.
 */
const missing = missingEnv(['FRONTEND_API_PROXY_TARGET', 'PERF_BROADCAST_ID']);

const listResponse = (page: Page, matches: (url: URL) => boolean) =>
  page.waitForResponse((r) => {
    const url = new URL(r.url());
    return url.pathname === '/api/v1/broadcasts' && r.request().method() === 'GET' && matches(url);
  });

const commentsResponse = (page: Page, pageIndex: number) =>
  page.waitForResponse((r) => {
    const url = new URL(r.url());
    return (
      url.pathname === `/api/v1/broadcasts/${env('PERF_BROADCAST_ID')}/comments` &&
      r.request().method() === 'GET' &&
      (url.searchParams.get('page') ?? '0') === String(pageIndex)
    );
  });

test.beforeAll(() => {
  mkdirSync(path.dirname(OUT_FILE), { recursive: true });
  writeFileSync(OUT_FILE, `# RF-01 FE 요청 횟수 기준선\n\n- 실행 시각: ${new Date().toISOString()}\n\n`);
});

test.beforeEach(() => {
  test.skip(missing.length > 0, `실제 Backend 측정 환경변수가 없습니다: ${missing.join(', ')}`);
});

test('공개 방송 목록: 첫 진입 → 다음 페이지 → 제목 검색 → 10초 대기 (실제 Backend)', async ({ page }) => {
  const counts = countRequests(page);
  const first = listResponse(page, (url) => (url.searchParams.get('page') ?? '0') === '0');
  await page.goto('/broadcasts');
  expect(await page.evaluate(() => document.visibilityState)).toBe('visible');
  expect((await first).status(), '목록 첫 페이지 응답').toBe(200);
  const next = listResponse(page, (url) => url.searchParams.get('page') === '1');
  await page.getByRole('navigation', { name: '페이지 이동' }).getByRole('button', { name: '다음' }).click();
  expect((await next).status(), '목록 다음 페이지 응답').toBe(200);
  const searched = listResponse(page, (url) => url.searchParams.has('keyword'));
  await page.getByLabel('방송 제목 검색').fill('게임');
  await page.getByRole('search').getByRole('button', { name: '검색' }).click();
  expect((await searched).status(), '제목 검색 응답').toBe(200);
  await expect(page).toHaveURL(/keyword=/);
  await page.waitForTimeout(10_000);
  record('공개 방송 목록 (실제 Backend)', '비로그인, 탭 활성, 빈 캐시. 첫 진입 → 다음 → 검색 "게임" → 10초 대기', counts);
});

test('방송 상세(LIVE): 첫 진입 후 60초 체류 (실제 Backend)', async ({ page }) => {
  const counts = countRequests(page);
  await page.goto(`/broadcasts/${env('PERF_BROADCAST_ID')}`);
  expect(await page.evaluate(() => document.visibilityState)).toBe('visible');
  await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
  await page.waitForTimeout(60_000);
  expect(counts.get(CONNECTED_KEY) ?? 0, '채팅 연결이 실제 Backend에서 성립').toBeGreaterThan(0);
  record(
    '방송 상세(LIVE) (실제 Backend)',
    '비로그인, 탭 활성, 빈 캐시. 첫 진입 후 60초 입력 없음(댓글 1페이지·채팅 기록·폴링 포함)',
    counts,
  );
});

test('방송 상세(LIVE): 댓글 다음 페이지 → 이전 페이지 → 10초 대기 (실제 Backend)', async ({ page }) => {
  const counts = countRequests(page);
  const first = commentsResponse(page, 0);
  await page.goto(`/broadcasts/${env('PERF_BROADCAST_ID')}`);
  expect(await page.evaluate(() => document.visibilityState)).toBe('visible');
  expect((await first).status(), '댓글 첫 페이지 응답').toBe(200);
  const nav = page.getByRole('navigation', { name: '댓글 페이지 이동' });
  const next = commentsResponse(page, 1);
  await nav.getByRole('button', { name: '다음' }).click();
  expect((await next).status(), '댓글 다음 페이지 응답').toBe(200);
  const back = commentsResponse(page, 0);
  await nav.getByRole('button', { name: '이전' }).click();
  expect((await back).status(), '댓글 이전 페이지 응답').toBe(200);
  await page.waitForTimeout(10_000);
  record('방송 상세 댓글 이동 (실제 Backend)', '비로그인, 탭 활성, 빈 캐시. 첫 진입 → 댓글 다음 → 이전 → 10초 대기(폴링 포함)', counts);
});
