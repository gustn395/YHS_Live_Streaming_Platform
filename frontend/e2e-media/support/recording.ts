import { expect, type Page } from '@playwright/test';
import { outboundVideo } from './media';

/** 실제 녹화 시나리오의 도구(FE-D265). 서명 URL은 값으로만 들고 있고 출력하거나 단언에 넣지 않는다. */

/** 페이지에서 같은 출처의 API를 읽는다. Playwright의 요청 API는 실패할 때 쿠키가 든 헤더를 출력하므로 쓰지 않는다. */
export function getJson(page: Page, path: string): Promise<{ status: number; body: unknown }> {
  return page.evaluate(async (url) => {
    const response = await fetch(url, { signal: AbortSignal.timeout(10_000) });
    return { status: response.status, body: (await response.json().catch(() => null)) as unknown };
  }, path);
}

export async function readOk<T>(page: Page, path: string): Promise<T> {
  const { status, body } = await getJson(page, path);
  expect(status, `${path} 응답`).toBe(200);
  return body as T;
}

export interface Section {
  videoStartMs: number;
  videoEndMs: number;
  startedAt: string;
}

const startOf = (section: Section) => Date.parse(section.startedAt);
const endOf = (section: Section) => startOf(section) + section.videoEndMs - section.videoStartMs;

/** 그 시각들이 모두 들어가는 무송출 구간의 다음 구간. 없으면 null이다. */
export function sectionAfterGap(timeline: readonly Section[], instants: readonly number[]): Section | null {
  return timeline.find((section, i) => i > 0 && instants.every((at) => at >= endOf(timeline[i - 1]!) && at < startOf(section))) ?? null;
}

/** 그때 쓴 채팅 옆에 보여야 할 영상 위치(RC-D018). 제품의 변환 코드를 쓰지 않고 응답의 타임라인으로 다시 계산한다. 한 시간보다 짧은 영상만 다룬다. */
export function shownPosition(timeline: readonly Section[], instant: number): string {
  const section = timeline.find((candidate) => instant < endOf(candidate));
  if (section === undefined) throw new Error('뒤따르는 영상이 없는 채팅');
  const seconds = Math.floor((section.videoStartMs + Math.max(0, instant - startOf(section))) / 1000);
  return `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, '0')}`;
}

/** 지금 연결로 영상을 이만큼 더 보낼 때까지 기다린다. 고정 시간이 아니라 실제로 인코딩한 프레임 수로 본다. */
export async function sendMoreFrames(page: Page, frames: number): Promise<void> {
  const base = await outboundVideo(page);
  await expect
    .poll(
      async () => {
        const now = await outboundVideo(page);
        return base !== null && now !== null && now.peer === base.peer ? now.framesEncoded - base.framesEncoded : -1;
      },
      { message: '송출한 영상 프레임 수', timeout: 120_000, intervals: [1_000] },
    )
    .toBeGreaterThanOrEqual(frames);
}

const player = (page: Page) => page.getByLabel('다시보기 영상');

interface Playback {
  currentTime: number;
  readyState: number;
  failed: boolean;
  shown: boolean;
  videoFrames: number;
  audioBytes: number;
}

/** 재생 상태. 주소는 읽지 않는다. 디코딩한 음성은 Chrome의 비표준 값으로 본다. */
export function playback(page: Page): Promise<Playback> {
  return player(page).evaluate((element) => {
    const video = element as HTMLVideoElement & { webkitAudioDecodedByteCount?: number };
    return {
      currentTime: video.currentTime,
      readyState: video.readyState,
      failed: video.error !== null,
      shown: video.videoWidth > 0,
      videoFrames: video.getVideoPlaybackQuality().totalVideoFrames,
      audioBytes: video.webkitAudioDecodedByteCount ?? 0,
    };
  });
}

/** 멈춘 채로 그 위치로 옮긴다. */
export async function seekPaused(page: Page, seconds: number): Promise<void> {
  await player(page).evaluate(async (element, to) => {
    const video = element as HTMLVideoElement;
    video.pause();
    const moved = new Promise<void>((resolve) => video.addEventListener('seeked', () => resolve(), { once: true }));
    video.currentTime = to;
    await moved;
  }, seconds);
}

/**
 * 지금 위치부터 재생해 채팅이 하나씩 처음 나타난 순간의 영상 위치(초, ids 순서). 밖에서 반복해 물으면 늦게 읽으므로 화면을 그릴 때마다
 * 페이지 안에서 본다.
 */
export function firstShownAt(page: Page, ids: readonly number[], timeoutMs: number): Promise<number[]> {
  return player(page).evaluate(
    async (element, { ids, limit }) => {
      const video = element as HTMLVideoElement;
      const shown = new Map<number, number>();
      const deadline = performance.now() + limit;
      await video.play();
      for (;;) {
        for (const id of ids) {
          if (!shown.has(id) && document.querySelector(`[role=log] [data-message-id="${id}"]`) !== null) shown.set(id, video.currentTime);
        }
        if (shown.size === ids.length) return ids.map((id) => shown.get(id)!);
        if (performance.now() > deadline) throw new Error(`채팅 ${ids.length}건 중 ${shown.size}건만 나옴(위치 ${video.currentTime})`);
        await new Promise((resolve) => requestAnimationFrame(resolve));
      }
    },
    { ids, limit: timeoutMs },
  );
}

/** 목록 화면을 열고, 화면이 보낸 목록 조회의 조건과 응답에 든 다시보기 ID를 돌려준다. */
export async function openRecordingList(page: Page): Promise<{ query: string; ids: number[] }> {
  const listed = page.waitForResponse((r) => new URL(r.url()).pathname === '/api/v1/recordings');
  await page.goto('/recordings');
  const response = await listed;
  expect(response.status(), '다시보기 목록 응답').toBe(200);
  const { items } = (await response.json()) as { items: { id: number }[] };
  return { query: new URL(response.url()).search, ids: items.map((item) => item.id) };
}

/** 그 위치로 옮겨 재생하고, 거기서부터 영상과 음성이 실제로 디코딩되며 시각이 나아가는지 본다. */
export async function expectPlayingFrom(page: Page, seconds: number): Promise<void> {
  await player(page).evaluate(async (element, to) => {
    const video = element as HTMLVideoElement;
    video.currentTime = to;
    await new Promise<void>((resolve) => (video.seeking ? video.addEventListener('seeked', () => resolve(), { once: true }) : resolve()));
    await video.play();
  }, seconds);
  const before = await playback(page);
  expect(before.currentTime, '탐색한 위치').toBeGreaterThanOrEqual(seconds - 0.5);
  await expect
    .poll(async () => {
      const now = await playback(page);
      return !now.failed && now.shown && now.currentTime > before.currentTime + 1 && now.videoFrames > before.videoFrames && now.audioBytes > before.audioBytes;
    }, `${seconds}초부터의 영상·음성 재생`)
    .toBe(true);
}

export const pause = (page: Page): Promise<void> => player(page).evaluate((element) => (element as HTMLVideoElement).pause());

/** Chat Replay에 지금 보이는 채팅의 ID와 영상 위치(보이는 순서). */
export function replayLines(page: Page): Promise<{ id: number; position: string }[]> {
  return page
    .getByRole('log', { name: '채팅 메시지' })
    .getByRole('listitem')
    .evaluateAll((items) => items.map((item) => ({ id: Number(item.getAttribute('data-message-id')), position: item.lastElementChild?.textContent ?? '' })));
}

/** 서명 URL에 첫 1바이트만 요청한 응답 상태. 응답이 없으면 null이다. 오류 내용은 주소가 들어갈 수 있어 버린다. */
export async function probeObject(url: string): Promise<number | null> {
  try {
    const response = await fetch(url, { headers: { Range: 'bytes=0-0' }, redirect: 'manual', signal: AbortSignal.timeout(10_000) });
    await response.body?.cancel();
    return response.status;
  } catch {
    return null;
  }
}
