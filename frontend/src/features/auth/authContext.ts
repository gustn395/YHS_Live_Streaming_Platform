import { createContext } from 'react';
import type { AuthState, ReportedSessionEnd, ServerSignOutReason } from './authState';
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
  /**
   * 모든 기기 로그아웃·회원 탈퇴 204를 받은 뒤의 인증 상태 전환(FE-D077·FE-D084). 요청은 보내지 않는다(`/auth/logout` 추가
   * 호출 없음). epoch는 그 요청을 시작한 세대다. 인증 상태이고 세대가 같을 때만 로그아웃과 같은 전환(세대 올림·이 탭 사유
   * reason(기본 signedOutAll)·결과 불명 표시 해제·다른 탭 로그아웃 알림)을 하고 true. 응답을 받은 같은 마이크로태스크 흐름에서
   * 불러야 잠금을 놓은 뒤 다른 작업이 끼어들지 않는다.
   */
  completeSignOutAll: (epoch: number, reason?: ServerSignOutReason) => boolean;
  /**
   * 화면 요청(회원 프로필)이 받은 응답으로 인증을 끝낸다(FE-D057 (3)). epoch는 그 요청을 시작한 세대다. 인증 상태이고 세대가
   * 같을 때만 끝내고 true. accountDisabled는 확정 세션 상실로 다른 탭에 알리고(FE-D051), reauthRequired는 재인증 필요
   * 표시를 남기며 알리지 않는다(FE-D049). 서버 로그아웃은 보내지 않는다. 인증 데이터를 저장하는 진입점이 아니다.
   */
  reportSessionEnd: (epoch: number, reason: ReportedSessionEnd) => boolean;
  /** 공통 잠금 안의 OTP 확인(FE-D046). 실제 어댑터일 때만 있다. 없으면 화면이 직접 보낸다. */
  verifyOtp?: (code: string, signal?: AbortSignal) => Promise<AuthPrincipal>;
}

export const AuthContext = createContext<AuthContextValue | null>(null);
