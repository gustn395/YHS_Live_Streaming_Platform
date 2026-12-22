import { focusManager, onlineManager, QueryObserver } from '@tanstack/react-query';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { createQueryClient } from './queryClient';

// FE-T120: QueryClient 기본값(RF-D023 (3)). TanStack Query 자체의 자동 동작(재시도, 포커스·재연결 재조회, 오프라인 보류)이 없다.

afterEach(() => {
  focusManager.setFocused(undefined);
  onlineManager.setOnline(true);
});

describe('createQueryClient', () => {
  it('화면이 구독한 조회가 실패해도 자동으로 다시 보내지 않는다', async () => {
    vi.useFakeTimers();
    try {
      const client = createQueryClient();
      const fn = vi.fn().mockRejectedValue(new Error('실패'));
      const observer = new QueryObserver(client, { queryKey: ['t', 'retry'], queryFn: fn });
      const unsubscribe = observer.subscribe(() => undefined);

      await vi.advanceTimersByTimeAsync(60_000);

      expect(observer.getCurrentResult().status).toBe('error');
      expect(fn).toHaveBeenCalledTimes(1);
      unsubscribe();
    } finally {
      vi.useRealTimers();
    }
  });

  it('받아 둔 결과가 있으면 화면이 새로 구독해도 자동으로 다시 조회하지 않는다(다시 조회는 각 화면이 정한다)', async () => {
    const client = createQueryClient();
    client.setQueryData(['t', 'mount'], 'cached');
    const fn = vi.fn().mockResolvedValue('fresh');
    const observer = new QueryObserver(client, { queryKey: ['t', 'mount'], queryFn: fn });
    const unsubscribe = observer.subscribe(() => undefined);
    await Promise.resolve();

    expect(observer.getCurrentResult().isStale).toBe(true);
    expect(fn).not.toHaveBeenCalled();
    unsubscribe();
  });

  it('실패한 쓰기를 자동으로 다시 보내지 않는다', async () => {
    vi.useFakeTimers();
    try {
      const client = createQueryClient();
      const fn = vi.fn().mockRejectedValue(new Error('실패'));
      const done = client.getMutationCache().build(client, { mutationFn: fn }).execute(undefined).catch((error: unknown) => error);

      await vi.advanceTimersByTimeAsync(60_000);

      expect(await done).toEqual(new Error('실패'));
      expect(fn).toHaveBeenCalledTimes(1);
    } finally {
      vi.useRealTimers();
    }
  });

  it('창 포커스·네트워크 복구로 다시 조회하지 않는다', async () => {
    const client = createQueryClient();
    // 포커스·온라인 이벤트 연결은 Provider가 부르는 mount()가 한다
    client.mount();
    const fn = vi.fn().mockResolvedValue('값');
    const observer = new QueryObserver(client, { queryKey: ['t', 'focus'], queryFn: fn });
    const unsubscribe = observer.subscribe(() => undefined);
    await vi.waitFor(() => expect(observer.getCurrentResult().fetchStatus).toBe('idle'));
    expect(observer.getCurrentResult().isStale).toBe(true);

    focusManager.setFocused(false);
    focusManager.setFocused(true);
    onlineManager.setOnline(false);
    onlineManager.setOnline(true);
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(fn).toHaveBeenCalledTimes(1);
    unsubscribe();
    client.unmount();
  });

  it('오프라인이어도 조회·쓰기를 보류하지 않고 바로 실행한다(복구 뒤 자동 실행 없음)', async () => {
    const client = createQueryClient();
    client.mount();
    onlineManager.setOnline(false);
    const query = vi.fn().mockRejectedValue(new Error('network'));
    const write = vi.fn().mockRejectedValue(new Error('network'));

    await expect(client.fetchQuery({ queryKey: ['t', 'offline'], queryFn: query })).rejects.toThrow('network');
    await expect(client.getMutationCache().build(client, { mutationFn: write }).execute(undefined)).rejects.toThrow('network');
    onlineManager.setOnline(true);
    await new Promise((resolve) => setTimeout(resolve, 0));

    expect(query).toHaveBeenCalledTimes(1);
    expect(write).toHaveBeenCalledTimes(1);
    client.unmount();
  });

  it('조회 결과는 곧바로 다시 조회 대상(staleTime 0)이고 쓰지 않는 캐시는 5분 뒤 지운다', () => {
    const { queries } = createQueryClient().getDefaultOptions();

    expect(queries?.staleTime).toBe(0);
    expect(queries?.gcTime).toBe(5 * 60_000);
  });

  it('만들 때마다 새 클라이언트다(테스트 독립)', () => {
    expect(createQueryClient()).not.toBe(createQueryClient());
  });
});
