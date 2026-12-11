import { useEffect } from 'react';
import { useBlocker } from 'react-router';

/** 송출 중 화면 이탈을 막는다(FE-D117). React 이동은 blocker로 확인 영역을 열고, 브라우저 이탈은 브라우저의 확인 창을 쓴다. */
export function useLeaveGuard(active: boolean) {
  const blocker = useBlocker(({ currentLocation, nextLocation }) => active && nextLocation.pathname !== currentLocation.pathname);
  // 확인하는 동안 송출이 끝나면 사용자가 고르지 않은 이동은 취소하고 결과를 보인다.
  useEffect(() => {
    if (!active && blocker.state === 'blocked') blocker.reset();
  }, [active, blocker]);
  useEffect(() => {
    if (!active) return;
    const onBeforeUnload = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener('beforeunload', onBeforeUnload);
    return () => window.removeEventListener('beforeunload', onBeforeUnload);
  }, [active]);
  return blocker;
}
