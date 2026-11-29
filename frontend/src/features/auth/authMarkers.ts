/** 재인증 필요 표시(탭별 sessionStorage, FE-D049). */
export const REAUTH_KEY = 'yhs.auth.reauthRequired';
/** Refresh 진행 중·결과 불명 표시(같은 출처 탭 공유 localStorage, FE-D048 (5)). */
export const REFRESH_STATE_KEY = 'yhs.auth.refreshState';

const REAUTH_VALUE = '1';
type RefreshState = 'pending' | 'unknown';

/**
 * 인증 표시 저장소. 값은 고정 문자열뿐이고 Token·memberId·이메일·쿠키 값은 넣지 않는다.
 * 이 표시는 Token 저장소도 잠금 대용도 아니다. 탭 사이 배타는 Web Locks가 맡는다(FE-D046).
 * 저장소를 읽을 수 없으면 언제나 "표시 있음"으로 본다(자동 복원·Refresh를 하지 않는 쪽, FE-D048·FE-D049).
 */
export interface AuthMarkers {
  isReauthRequired(): boolean;
  setReauthRequired(): void;
  clearReauthRequired(): void;
  /** 진행 중·결과 불명 표시가 있거나 읽을 수 없으면 true. Refresh를 보내지 않는다. */
  refreshBlocked(): boolean;
  /** 잠금 안에서 Refresh를 보내기 직전에 남긴다. 쓰지 못하면 false이고 호출자는 Refresh를 보내지 않는다. */
  markRefreshPending(): boolean;
  markRefreshUnknown(): void;
  clearRefreshState(): void;
}

interface StorageSources {
  /** null은 저장소 접근 자체가 실패한 경우다. 생략하면 window의 저장소를 쓴다. */
  session?: Storage | null;
  local?: Storage | null;
}

function resolve(kind: 'sessionStorage' | 'localStorage', given: Storage | null | undefined): Storage | null {
  if (given !== undefined) return given;
  try {
    return window[kind];
  } catch {
    return null;
  }
}

export function createAuthMarkers(sources: StorageSources = {}): AuthMarkers {
  const session = resolve('sessionStorage', sources.session);
  const local = resolve('localStorage', sources.local);
  // 쓰기에 실패해도 이 탭에서는 표시를 지킨다(새로고침 뒤 유지는 못 한다, FE-D049 (4)).
  let reauthInMemory = false;
  let refreshInMemory: RefreshState | null = null;

  const read = (storage: Storage | null, key: string): string | null | undefined => {
    if (storage === null) return undefined;
    try {
      return storage.getItem(key);
    } catch {
      return undefined;
    }
  };
  const write = (storage: Storage | null, key: string, value: string | null): boolean => {
    if (storage === null) return false;
    try {
      if (value === null) storage.removeItem(key);
      else storage.setItem(key, value);
      return true;
    } catch {
      return false;
    }
  };

  return {
    isReauthRequired() {
      if (reauthInMemory) return true;
      const value = read(session, REAUTH_KEY);
      return value === undefined || value !== null;
    },
    setReauthRequired() {
      reauthInMemory = true;
      write(session, REAUTH_KEY, REAUTH_VALUE);
    },
    clearReauthRequired() {
      reauthInMemory = false;
      write(session, REAUTH_KEY, null);
    },

    refreshBlocked() {
      if (refreshInMemory !== null) return true;
      const value = read(local, REFRESH_STATE_KEY);
      return value === undefined || value !== null;
    },
    markRefreshPending() {
      return write(local, REFRESH_STATE_KEY, 'pending');
    },
    markRefreshUnknown() {
      // 공유 저장소에 남기지 못했을 때만 이 탭의 메모리로 지킨다. 남겼다면 다른 탭의 명시적 로그인이 지운 것을 그대로 따른다.
      if (!write(local, REFRESH_STATE_KEY, 'unknown')) refreshInMemory = 'unknown';
    },
    clearRefreshState() {
      refreshInMemory = null;
      write(local, REFRESH_STATE_KEY, null);
    },
  };
}
