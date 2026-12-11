import { beforeEach, describe, expect, it, vi } from 'vitest';
import { playWithFallback } from './autoplay';

// FE-T097 (2): 소리 재생 → 음소거 재생 → 직접 재생(FE-D125). jsdom에는 재생이 없어 play()만 바꿔 끼운다.
const denied = () => Promise.reject(new DOMException('거부', 'NotAllowedError'));
const ok = () => Promise.resolve();

let video: HTMLVideoElement;
let mutedAtPlay: boolean[];
let controller: AbortController;

/** play()를 부를 때마다 차례로 결과를 낸다. */
function plays(...results: (() => Promise<void>)[]) {
  video.play = vi.fn(() => {
    mutedAtPlay.push(video.muted);
    return (results.shift() ?? ok)();
  });
}

beforeEach(() => {
  video = document.createElement('video');
  mutedAtPlay = [];
  controller = new AbortController();
});

describe('playWithFallback', () => {
  it('허용되면 소리를 켠 채 재생한다', async () => {
    video.muted = true;
    plays(ok);
    expect(await playWithFallback(video, controller.signal)).toBe('sound');
    expect(mutedAtPlay).toEqual([false]);
  });

  it('소리 재생이 막히면 음소거로 다시 재생한다', async () => {
    plays(denied, ok);
    expect(await playWithFallback(video, controller.signal)).toBe('muted');
    expect(mutedAtPlay).toEqual([false, true]);
  });

  it('음소거 재생도 막히면 blocked다', async () => {
    plays(denied, denied);
    expect(await playWithFallback(video, controller.signal)).toBe('blocked');
    expect(mutedAtPlay).toEqual([false, true]);
  });

  it('자동재생 제한이 아닌 재생 실패는 음소거로 다시 시도하지 않고 blocked다', async () => {
    plays(() => Promise.reject(new DOMException('형식', 'NotSupportedError')));
    expect(await playWithFallback(video, controller.signal)).toBe('blocked');
    expect(mutedAtPlay).toEqual([false]);
  });

  it('영상이 치워져 중단된 재생은 aborted다', async () => {
    plays(() => Promise.reject(new DOMException('중단', 'AbortError')));
    expect(await playWithFallback(video, controller.signal)).toBe('aborted');
  });

  it('기다리는 동안 취소되면 음소거로 다시 시도하지 않는다', async () => {
    plays(() => {
      controller.abort();
      return denied();
    });
    expect(await playWithFallback(video, controller.signal)).toBe('aborted');
    expect(mutedAtPlay).toEqual([false]);
    expect(video.muted).toBe(false);
  });

  it('음소거 재생을 기다리는 동안 취소돼도 aborted다', async () => {
    plays(denied, () => {
      controller.abort();
      return ok();
    });
    expect(await playWithFallback(video, controller.signal)).toBe('aborted');
  });
});
