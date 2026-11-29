import type { AuthBridge } from '../../shared/api/apiClient';
import type { SessionEndReason } from './authState';

export interface SessionScope extends Omit<AuthBridge, 'recoverSession'> {
  isAuthenticated(): boolean;
  /** 초기화를 시작한 세대가 지금도 현재 세대일 때만 인증 성공을 반영한다. 반영하면 true. */
  markAuthenticated(startEpoch: number): boolean;
  /** 같은 세대의 세션 상실(401)을 한 번만 반영한다. endSession(epoch, 'sessionLost')와 같다. */
  reportSessionLost(epoch: number): void;
  /** 인증 상태를 사유와 함께 끝낸다(FE-D049·FE-D051·FE-D052). 인증 상태이고 세대가 같을 때만 반영하고 true. */
  endSession(epoch: number, reason: SessionEndReason): boolean;
  /** 세션 종료 리스너는 하나만 구독한다. 돌려준 함수로 해제한다. */
  subscribeSessionLost(listener: (epoch: number, reason: SessionEndReason) => void): () => void;
}

/**
 * 인증 세대와 세대별 취소를 React 렌더링과 별개로 동기적으로 관리한다(FE-D011).
 * 세대는 새 인증 성공·세션 종료에서만 올린다. 세대가 오르면 이전 세대의 session 요청만 abort한다.
 * abort는 FE의 기다림만 끊고, 이미 서버에 전달된 요청과 Set-Cookie 반영은 취소하지 못한다(FE-D050 (4)).
 */
export function createSessionScope(): SessionScope {
  let epoch = 0;
  let authenticated = false;
  let controller = new AbortController();
  let listener: ((epoch: number, reason: SessionEndReason) => void) | null = null;

  const advance = (nextAuthenticated: boolean) => {
    controller.abort();
    controller = new AbortController();
    epoch += 1;
    authenticated = nextAuthenticated;
  };

  const endSession = (endedEpoch: number, reason: SessionEndReason): boolean => {
    // 동시 401·중복 알림이 여러 번 와도 같은 세대에서 한 번만 전이한다(중복 로그아웃·이동·알림 방지).
    if (!authenticated || endedEpoch !== epoch) return false;
    advance(false);
    listener?.(endedEpoch, reason);
    return true;
  };

  return {
    currentEpoch: () => epoch,
    isAuthenticated: () => authenticated,

    sessionSignal(requested: number): AbortSignal {
      return requested === epoch ? controller.signal : AbortSignal.abort();
    },

    markAuthenticated(startEpoch: number): boolean {
      if (startEpoch !== epoch) return false;
      advance(true);
      return true;
    },

    reportSessionLost(lostEpoch: number): void {
      endSession(lostEpoch, 'sessionLost');
    },

    endSession,

    subscribeSessionLost(next) {
      if (listener !== null) throw new Error('세션 상실 리스너가 이미 있다');
      listener = next;
      return () => {
        if (listener === next) listener = null;
      };
    },
  };
}
