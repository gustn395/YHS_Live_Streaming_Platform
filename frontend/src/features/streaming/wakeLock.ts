export interface ScreenWakeLock {
  /** 화면 꺼짐을 막기 시작한다. 이미 시작했으면 무시한다. */
  start(): void;
  /** 풀고 리스너를 정리한다. 기다리던 요청이 늦게 성공해도 바로 푼다. */
  stop(): void;
}

/**
 * 화면 꺼짐 방지(FE-D123). 화면이 가려지면 브라우저가 스스로 풀기 때문에 다시 보일 때 다시 얻는다.
 * onUnavailable은 지원하지 않거나 얻지 못하거나 화면이 보이는데 풀리면 true, 얻었거나 멈추면 false를 알린다.
 */
export function createScreenWakeLock(onUnavailable: (unavailable: boolean) => void): ScreenWakeLock {
  let started = false;
  let held: WakeLockSentinel | null = null;
  /** held lock의 release 리스너를 뗀다. 그 lock을 놓을 때(멈춤·다시 얻음) 부른다(RF-F46). */
  let unwatch = () => {};
  /** 마지막 요청만 반영한다. 멈춰도 올려서 늦게 온 응답을 버린다. */
  let latest = 0;

  const free = (lock: WakeLockSentinel) => {
    lock.release().catch(() => undefined);
  };
  const acquire = async () => {
    const mine = ++latest;
    try {
      const wakeLock = navigator.wakeLock as WakeLock | undefined;
      if (wakeLock === undefined) throw new DOMException('화면 꺼짐 방지 미지원', 'NotSupportedError');
      const lock = await wakeLock.request('screen');
      if (mine !== latest) {
        free(lock);
        return;
      }
      unwatch();
      held = lock;
      // 화면이 보이는데 풀렸으면(배터리 부족 등) 알린다. 가려져서 풀린 것은 다시 보일 때 얻는다.
      const scope = new AbortController();
      lock.addEventListener(
        'release',
        () => {
          if (held === lock && document.visibilityState === 'visible') onUnavailable(true);
        },
        { signal: scope.signal },
      );
      unwatch = () => scope.abort();
      onUnavailable(false);
    } catch {
      if (mine === latest) onUnavailable(true);
    }
  };
  const onVisibilityChange = () => {
    if (document.visibilityState !== 'visible') return;
    if (held === null || held.released) void acquire();
  };

  return {
    start() {
      if (started) return;
      started = true;
      document.addEventListener('visibilitychange', onVisibilityChange);
      void acquire();
    },
    stop() {
      if (!started) return;
      started = false;
      latest += 1;
      document.removeEventListener('visibilitychange', onVisibilityChange);
      const lock = held;
      held = null;
      unwatch();
      unwatch = () => {};
      if (lock !== null) free(lock);
      onUnavailable(false);
    },
  };
}
