import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { deferred, FakeWakeLock, installFakeWakeLock } from '../../test/fakeMedia';
import { createScreenWakeLock } from './wakeLock';

// FE-T096 (6): 카메라 송출 중 화면 꺼짐 방지(FE-D123).
let fake: ReturnType<typeof installFakeWakeLock>;
const onUnavailable = vi.fn<(unavailable: boolean) => void>();

const flush = async () => {
  for (let i = 0; i < 10; i += 1) await Promise.resolve();
};
const setVisibility = (value: 'visible' | 'hidden') => {
  Object.defineProperty(document, 'visibilityState', { configurable: true, value });
  document.dispatchEvent(new Event('visibilitychange'));
};
const next = (lock: FakeWakeLock) => fake.request.mockResolvedValueOnce(lock);

beforeEach(() => {
  fake = installFakeWakeLock();
  onUnavailable.mockReset();
});
afterEach(() => {
  fake.uninstall();
  Reflect.deleteProperty(document, 'visibilityState');
});

describe('화면 꺼짐 방지', () => {
  it('시작하면 얻고 멈추면 푼다', async () => {
    const lock = new FakeWakeLock();
    next(lock);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    expect(fake.request).toHaveBeenCalledWith('screen');
    expect(lock.release).not.toHaveBeenCalled();
    wakeLock.stop();
    expect(lock.release).toHaveBeenCalledTimes(1);
  });

  it('이미 시작했으면 다시 요청하지 않는다', async () => {
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    wakeLock.start();
    await flush();
    expect(fake.request).toHaveBeenCalledTimes(1);
    wakeLock.stop();
  });

  it('지원하지 않으면 알린다', () => {
    fake.uninstall();
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    expect(onUnavailable).toHaveBeenLastCalledWith(true);
    wakeLock.stop();
    expect(onUnavailable).toHaveBeenLastCalledWith(false);
  });

  it('얻지 못하면 알리고, 화면이 다시 켜져 얻으면 안내를 지운다', async () => {
    fake.request.mockRejectedValueOnce(new DOMException('', 'NotAllowedError'));
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    expect(onUnavailable).toHaveBeenLastCalledWith(true);
    setVisibility('visible');
    await flush();
    expect(fake.request).toHaveBeenCalledTimes(2);
    expect(onUnavailable).toHaveBeenLastCalledWith(false);
    wakeLock.stop();
  });

  it('브라우저가 풀었으면 화면이 다시 보일 때만 다시 얻는다', async () => {
    const first = new FakeWakeLock();
    const second = new FakeWakeLock();
    next(first);
    next(second);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    setVisibility('hidden');
    first.releaseByBrowser();
    await flush();
    expect(onUnavailable).not.toHaveBeenCalledWith(true);
    expect(fake.request).toHaveBeenCalledTimes(1);
    setVisibility('visible');
    await flush();
    expect(fake.request).toHaveBeenCalledTimes(2);
    wakeLock.stop();
    expect(second.release).toHaveBeenCalledTimes(1);
  });

  it('화면이 보이는데 브라우저가 풀면 알리고, 스스로 다시 요청하지 않는다', async () => {
    const lock = new FakeWakeLock();
    next(lock);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    lock.releaseByBrowser();
    await flush();
    expect(onUnavailable).toHaveBeenLastCalledWith(true);
    expect(fake.request).toHaveBeenCalledTimes(1);
    wakeLock.stop();
    expect(onUnavailable).toHaveBeenLastCalledWith(false);
  });

  it('스스로 풀 때는 알리지 않는다', async () => {
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    wakeLock.stop();
    await flush();
    expect(onUnavailable).not.toHaveBeenCalledWith(true);
  });

  it('가지고 있으면 화면이 다시 보여도 또 요청하지 않는다', async () => {
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    setVisibility('visible');
    expect(fake.request).toHaveBeenCalledTimes(1);
    wakeLock.stop();
  });

  it('멈춘 뒤 늦게 얻은 것은 바로 풀고 알리지 않는다', async () => {
    const late = deferred<FakeWakeLock>();
    fake.request.mockReturnValueOnce(late.promise);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    wakeLock.stop();
    const lock = new FakeWakeLock();
    late.resolve(lock);
    await flush();
    expect(lock.release).toHaveBeenCalledTimes(1);
    expect(onUnavailable).not.toHaveBeenCalledWith(true);
  });

  it('멈춘 뒤 늦게 실패해도 알리지 않는다', async () => {
    const late = deferred<FakeWakeLock>();
    fake.request.mockReturnValueOnce(late.promise);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    wakeLock.stop();
    late.reject(new Error('늦은 실패'));
    await flush();
    expect(onUnavailable).not.toHaveBeenCalledWith(true);
  });

  it('기다리는 동안 다시 요청했으면 먼저 온 것을 풀고 하나만 가진다', async () => {
    const slow = deferred<FakeWakeLock>();
    const kept = new FakeWakeLock();
    fake.request.mockReturnValueOnce(slow.promise);
    next(kept);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    setVisibility('visible');
    await flush();
    const lost = new FakeWakeLock();
    slow.resolve(lost);
    await flush();
    expect(lost.release).toHaveBeenCalledTimes(1);
    expect(kept.release).not.toHaveBeenCalled();
    wakeLock.stop();
    expect(kept.release).toHaveBeenCalledTimes(1);
  });

  it('멈추면 리스너를 남기지 않는다', async () => {
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    wakeLock.stop();
    setVisibility('visible');
    await flush();
    expect(fake.request).toHaveBeenCalledTimes(1);
  });

  // RF-F46: lock마다 붙인 release 리스너는 그 lock을 놓을 때 뗀다. 리스너 제거와 lock 해제(release 호출)를 따로 본다.
  it('멈추면 잡고 있던 lock의 리스너를 떼고 lock도 푼다', async () => {
    const lock = new FakeWakeLock();
    next(lock);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    expect(lock.listenerCount('release')).toBe(1);
    wakeLock.stop();
    expect(lock.listenerCount()).toBe(0);
    expect(lock.release).toHaveBeenCalledTimes(1);
  });

  it('브라우저가 푼 lock 대신 새로 얻으면 옛 lock의 리스너만 떼고 새 lock 리스너는 남긴다', async () => {
    const first = new FakeWakeLock();
    const second = new FakeWakeLock();
    next(first);
    next(second);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    await flush();
    setVisibility('hidden');
    first.releaseByBrowser();
    setVisibility('visible');
    await flush();
    expect(first.listenerCount()).toBe(0);
    expect(second.listenerCount('release')).toBe(1);
    // 남은 리스너는 여전히 동작한다
    second.releaseByBrowser();
    expect(onUnavailable).toHaveBeenLastCalledWith(true);
    wakeLock.stop();
  });

  it('멈춘 뒤 늦게 얻은 lock은 리스너를 붙이지 않고 바로 푼다', async () => {
    const late = deferred<FakeWakeLock>();
    fake.request.mockReturnValueOnce(late.promise);
    const wakeLock = createScreenWakeLock(onUnavailable);
    wakeLock.start();
    wakeLock.stop();
    const lock = new FakeWakeLock();
    late.resolve(lock);
    await flush();
    expect(lock.listenerCount()).toBe(0);
    expect(lock.release).toHaveBeenCalledTimes(1);
  });
});
