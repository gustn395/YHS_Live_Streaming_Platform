import type { AuthLockedSend } from '../../shared/api/apiClient';
import type { AuthChannelHandle, AuthMessage } from './authChannel';
import type { AuthMarkers } from './authMarkers';
import type { InitResult } from './authState';
import type { AuthPrincipal } from './memberAuthApi';
import type { CheckOptions, CheckResult } from './refreshCoordinator';

/**
 * 인증 초기화를 Backend 계약과 분리하는 인터페이스(FE-D005). 운영은 실제 어댑터(FE-D045)다.
 * 실패는 ApiError 또는 AuthInitFailure로 reject한다. 분류는 classifyInitFailure가 한다.
 * epoch는 초기화를 시작한 인증 세대다.
 */
export interface AuthAdapter<P> {
  initialize(context: { signal: AbortSignal; epoch: number }): Promise<InitResult<P>>;
  /** 실제 어댑터만 제공한다(FE-05). 없으면 Provider는 FE-04까지의 동작(401이면 세션 상실)을 한다. */
  readonly lifecycle?: AuthLifecycle;
}

export type LogoutOutcome = { ok: true } | { ok: false; reason: 'failed' | 'canceled' };

/** 인증 생명주기 기능(FE-D046~FE-D052). Provider가 세대와 연결해 쓴다. */
export interface AuthLifecycle {
  /** 인증 세대를 연결하고 탭 간 채널을 연다. 돌려준 함수로 채널을 닫는다. */
  attach(scope: { currentEpoch(): number }, onMessage: (message: AuthMessage) => void): () => void;
  check(options: CheckOptions): Promise<CheckResult>;
  post: AuthChannelHandle['post'];
  readonly markers: AuthMarkers;
  /** 공통 잠금 안의 OTP 확인. 실패는 ApiError로 reject한다. */
  verifyOtp(code: string, signal?: AbortSignal): Promise<AuthPrincipal>;
  /** 공통 잠금 안의 로그아웃. 204만 ok. */
  logout(signal?: AbortSignal): Promise<LogoutOutcome>;
  /**
   * 인증 쿠키를 바꿀 수 있는 화면 요청을 공통 잠금 안에서 실행한다(FE-D061). fn은 보유 상한 signal을 받는다.
   * Web Locks가 없으면 FE-D046 미지원 예외대로 잠금 없이 실행한다. 대기 초과는 timeout, 대기 중 취소는 canceled이고
   * 둘 다 beforeSend(전송 전)다. 로그아웃·OTP 확인의 기존 분류는 바꾸지 않는다.
   */
  runExclusive<T>(fn: AuthLockedSend<T>, signal: AbortSignal | undefined): Promise<T>;
}
