import { createContext } from 'react';
import type { AuthState } from './authState';
import type { AuthPrincipal } from './memberAuthApi';

/** signedOut: 서버가 204로 세션을 끝냈다. failed: 503·network·timeout 등(인증 유지) 또는 로그아웃할 수 없는 어댑터. busy: 이미 진행 중. */
export type LogoutResult = 'signedOut' | 'failed' | 'busy';

export interface AuthContextValue {
  state: AuthState<unknown>;
  /** initError가 있을 때만 초기화를 다시 시작한다. */
  retry: () => void;
  /**
   * 로그인(OTP 확인) 성공을 반영한다(FE-D034). Reducer와 세대 관리(sessionScope)를 같은 세대로 함께 올리고, 이전 세대의
   * session 요청은 취소된다. 초기화가 끝나기 전이면 반영하지 않고 false를 돌려준다. 성공하면 재인증 필요·결과 불명
   * 표시를 지우고 다른 탭에 로그인을 알린다(FE-D049·FE-D051).
   */
  completeLogin: (principal: unknown) => boolean;
  /** 로그아웃(FE-D052). 진행 중이면 다시 실행하지 않는다. */
  logout: () => Promise<LogoutResult>;
  /** 공통 잠금 안의 OTP 확인(FE-D046). 실제 어댑터일 때만 있다. 없으면 화면이 직접 보낸다. */
  verifyOtp?: (code: string, signal?: AbortSignal) => Promise<AuthPrincipal>;
}

export const AuthContext = createContext<AuthContextValue | null>(null);
