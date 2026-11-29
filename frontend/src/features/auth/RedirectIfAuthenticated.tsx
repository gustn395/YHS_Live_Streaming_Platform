import type { ReactNode } from 'react';
import { Navigate } from 'react-router';
import { AUTH_TEXT } from './authText';
import { useAuth } from './useAuth';

/**
 * 인증된 사용자가 가입 화면(`/signup`·`/signup/complete`)에 오면 `/app`으로 보낸다(FE-D053). 초기화 중에는 로딩을 보이고,
 * 미인증·초기화 오류에서는 화면을 그대로 보인다. 화면 흐름일 뿐 보안 장치가 아니다(FE-D012).
 */
export function RedirectIfAuthenticated({ children }: { children: ReactNode }) {
  const { state } = useAuth();
  if (state.status === 'authenticated') return <Navigate to="/app" replace />;
  // 초기화 오류일 때는 공개 화면을 막지 않는다(재시도 안내는 보호 화면의 가드가 맡는다)
  if (state.status === 'initializing' && state.initError === null) return <p role="status">{AUTH_TEXT.checking}</p>;
  return children;
}
