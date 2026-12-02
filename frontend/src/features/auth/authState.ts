/**
 * 초기화가 "미인증"이 아닌 이유로 끝나지 못한 것(FE-D009). 미인증으로 보지 않고 재시도를 안내한다.
 * - unavailable: 503 AUTH_SESSION_STORE_UNAVAILABLE(G-D007)
 * - server: 그 밖의 HTTP 오류(ProblemDetail이 아닌 401 포함)
 * - deadline: 초기화 전체 상한(AuthProvider의 AUTH_INIT_DEADLINE_MS) 초과
 */
export type InitError =
  | { kind: 'unavailable'; status: number; code?: string }
  | { kind: 'server'; status: number; code?: string }
  | { kind: 'network' }
  | { kind: 'timeout' }
  | { kind: 'invalid-response'; status: number }
  | { kind: 'deadline' }
  /** Refresh를 보냈는데 Rotation 여부를 알 수 없다(FE-D048 (4)). 다시 시도하면 Refresh 없이 `/me`로만 확인한다. */
  | { kind: 'refresh-unknown' }
  /** 공통 인증 잠금 대기 상한 초과(FE-D046 (4)). 요청은 보내지 않았다. */
  | { kind: 'lock-timeout' }
  | { kind: 'unexpected' };

/**
 * 인증이 끝난 사유(FE-D048·FE-D049·FE-D052·FE-D077). reauthRequired는 명시적 로그인·OTP 성공 전까지 자동 복원하지 않는다.
 * signedOutAll은 이 탭에서 모든 기기 로그아웃이, withdrawn은 이 탭에서 회원 탈퇴가 성공한 것이다(FE-D084). 다른 탭은 로그아웃
 * 알림으로 signedOut이 된다.
 */
export type SessionEndReason = 'sessionLost' | 'reauthRequired' | 'signedOut' | 'signedOutAll' | 'withdrawn' | 'accountDisabled';
/** 서버가 이 브라우저의 세션 종료를 확인한 요청(모든 기기 로그아웃·회원 탈퇴)이 이 탭에 남기는 사유. */
export type ServerSignOutReason = Extract<SessionEndReason, 'signedOutAll' | 'withdrawn'>;
export type UnauthenticatedReason = 'initial' | SessionEndReason;
/** 화면 요청이 받은 응답으로 알리는 종료 사유(FE-D057 (3)). */
export type ReportedSessionEnd = Extract<SessionEndReason, 'accountDisabled' | 'reauthRequired'>;

/** 회원 정보 P의 모양은 어댑터가 정한다(운영은 memberId·role, FE-D050). */
export type AuthState<P> =
  | { status: 'initializing'; epoch: number; initRequestId: number; initError: InitError | null }
  | { status: 'unauthenticated'; epoch: number; reason: UnauthenticatedReason }
  | { status: 'authenticated'; epoch: number; principal: P };

export type InitResult<P> =
  | { authenticated: true; principal: P }
  | { authenticated: false; reason?: 'initial' | 'reauthRequired' | 'accountDisabled' };

/** 초기화 이벤트의 epoch는 그 초기화를 시작한 세대다. */
export type AuthEvent<P> =
  | { type: 'INIT_STARTED'; requestId: number; epoch: number }
  | { type: 'INIT_RETRY'; requestId: number; epoch: number }
  | { type: 'INIT_SUCCEEDED'; requestId: number; epoch: number; result: InitResult<P> }
  | { type: 'INIT_FAILED'; requestId: number; epoch: number; error: InitError }
  /** 인증 상태를 끝낸다. 사유를 생략하면 sessionLost. 세대 +1. */
  | { type: 'SESSION_LOST'; epoch: number; reason?: SessionEndReason }
  /** 로그인(OTP 확인) 성공(FE-D034). epoch는 성공을 반영하기 직전 세대다. */
  | { type: 'LOGIN_SUCCEEDED'; epoch: number; principal: P }
  /** 같은 회원의 정보 갱신(role 변경 등). 세대를 유지한다(FE-D050). memberId 비교는 호출자가 한다. */
  | { type: 'PRINCIPAL_UPDATED'; epoch: number; principal: P };

export const initialAuthState: AuthState<never> = {
  status: 'initializing',
  epoch: 0,
  initRequestId: 0,
  initError: null,
};

/**
 * 순수 함수다(FE-D009). 반영하지 않는 이벤트는 같은 참조를 돌려준다.
 * 세대는 새 인증 성공(초기화·로그인)과 세션 상실에서만 올린다(FE-D011, FE-D034).
 */
export function authReducer<P>(state: AuthState<P>, event: AuthEvent<P>): AuthState<P> {
  switch (event.type) {
    case 'INIT_STARTED':
      if (state.status !== 'initializing' || state.epoch !== event.epoch) return state;
      return { status: 'initializing', epoch: state.epoch, initRequestId: event.requestId, initError: null };

    case 'INIT_RETRY':
      if (state.status !== 'initializing' || state.initError === null || state.epoch !== event.epoch) return state;
      return { status: 'initializing', epoch: state.epoch, initRequestId: event.requestId, initError: null };

    case 'INIT_SUCCEEDED':
      if (!isCurrentInit(state, event)) return state;
      return event.result.authenticated
        ? { status: 'authenticated', epoch: state.epoch + 1, principal: event.result.principal }
        : { status: 'unauthenticated', epoch: state.epoch, reason: event.result.reason ?? 'initial' };

    case 'INIT_FAILED':
      if (!isCurrentInit(state, event)) return state;
      return { status: 'initializing', epoch: state.epoch, initRequestId: state.initRequestId, initError: event.error };

    case 'SESSION_LOST':
      if (state.status !== 'authenticated' || state.epoch !== event.epoch) return state;
      return { status: 'unauthenticated', epoch: state.epoch + 1, reason: event.reason ?? 'sessionLost' };

    case 'PRINCIPAL_UPDATED':
      if (state.status !== 'authenticated' || state.epoch !== event.epoch) return state;
      return { status: 'authenticated', epoch: state.epoch, principal: event.principal };

    case 'LOGIN_SUCCEEDED':
      // 초기화가 끝난 상태에서만 연다. 같은 탭 재로그인은 주체를 바꾼다(FE-D034, FE-D016은 다시 초기화하지 않는다).
      if (state.status === 'initializing' || state.epoch !== event.epoch) return state;
      return { status: 'authenticated', epoch: state.epoch + 1, principal: event.principal };
  }
}

function isCurrentInit<P>(
  state: AuthState<P>,
  event: { requestId: number; epoch: number },
): state is Extract<AuthState<P>, { status: 'initializing' }> {
  return state.status === 'initializing' && state.initRequestId === event.requestId && state.epoch === event.epoch;
}
