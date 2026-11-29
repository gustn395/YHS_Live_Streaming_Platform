import { beforeEach, describe, expect, it } from 'vitest';
import { createAuthMarkers, REAUTH_KEY, REFRESH_STATE_KEY } from './authMarkers';

/** 접근할 때마다 던지는 저장소(차단된 저장소·용량 초과 흉내). */
const throwingStorage = {
  getItem: () => {
    throw new Error('blocked');
  },
  setItem: () => {
    throw new Error('blocked');
  },
  removeItem: () => {
    throw new Error('blocked');
  },
} as unknown as Storage;

beforeEach(() => {
  sessionStorage.clear();
  localStorage.clear();
});

describe('재인증 필요 표시(FE-D049, FE-T047)', () => {
  it('표시가 없으면 false, 남기면 탭 sessionStorage에 고정 값만 둔다', () => {
    const markers = createAuthMarkers();
    expect(markers.isReauthRequired()).toBe(false);
    markers.setReauthRequired();
    expect(markers.isReauthRequired()).toBe(true);
    expect(sessionStorage.getItem(REAUTH_KEY)).toBe('1');
    expect(localStorage.getItem(REAUTH_KEY)).toBeNull();
  });

  it('새로 만든 표시 객체(새로고침)도 남은 표시를 읽는다', () => {
    createAuthMarkers().setReauthRequired();
    expect(createAuthMarkers().isReauthRequired()).toBe(true);
  });

  it('지우면 false', () => {
    const markers = createAuthMarkers();
    markers.setReauthRequired();
    markers.clearReauthRequired();
    expect(markers.isReauthRequired()).toBe(false);
    expect(sessionStorage.getItem(REAUTH_KEY)).toBeNull();
  });

  it('저장소를 읽을 수 없으면 표시가 있는 것으로 본다', () => {
    expect(createAuthMarkers({ session: throwingStorage }).isReauthRequired()).toBe(true);
  });

  it('저장소가 없으면(접근 예외) 표시가 있는 것으로 본다', () => {
    expect(createAuthMarkers({ session: null }).isReauthRequired()).toBe(true);
  });

  it('쓰기에 실패해도 던지지 않고 이 탭에서는 표시를 유지한다', () => {
    const working = createAuthMarkers();
    expect(() => working.setReauthRequired()).not.toThrow();
    const broken = createAuthMarkers({ session: throwingStorage });
    expect(() => broken.setReauthRequired()).not.toThrow();
    expect(() => broken.clearReauthRequired()).not.toThrow();
  });
});

describe('Refresh 결과 불명 표시(FE-D048 (5), FE-T047)', () => {
  it('표시가 없으면 Refresh할 수 있다', () => {
    expect(createAuthMarkers().refreshBlocked()).toBe(false);
  });

  it('진행 중 표시는 localStorage(탭 공유)에 고정 값으로 남고 Refresh를 막는다', () => {
    const markers = createAuthMarkers();
    expect(markers.markRefreshPending()).toBe(true);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('pending');
    expect(createAuthMarkers().refreshBlocked()).toBe(true);
  });

  it('결과 확정으로 지우면 다시 Refresh할 수 있다', () => {
    const markers = createAuthMarkers();
    markers.markRefreshPending();
    markers.clearRefreshState();
    expect(markers.refreshBlocked()).toBe(false);
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBeNull();
  });

  it('결과 불명으로 바꾸면 다른 탭(새 객체)도 Refresh를 막는다', () => {
    const markers = createAuthMarkers();
    markers.markRefreshPending();
    markers.markRefreshUnknown();
    expect(localStorage.getItem(REFRESH_STATE_KEY)).toBe('unknown');
    expect(createAuthMarkers().refreshBlocked()).toBe(true);
  });

  it('다른 탭이 공유 표시를 지우면(명시적 로그인) 이 탭도 따른다', () => {
    const markers = createAuthMarkers();
    markers.markRefreshPending();
    markers.markRefreshUnknown();
    createAuthMarkers().clearRefreshState();
    expect(markers.refreshBlocked()).toBe(false);
  });

  it('결과 불명을 공유 저장소에 쓰지 못하면 이 탭의 메모리로 계속 막는다', () => {
    const failingWrite = {
      getItem: () => null,
      setItem: () => {
        throw new Error('quota');
      },
      removeItem: () => undefined,
    } as unknown as Storage;
    const markers = createAuthMarkers({ local: failingWrite });
    markers.markRefreshUnknown();
    expect(markers.refreshBlocked()).toBe(true);
    markers.clearRefreshState();
    expect(markers.refreshBlocked()).toBe(false);
  });

  it('모르는 값이 들어 있어도 Refresh를 막는다', () => {
    localStorage.setItem(REFRESH_STATE_KEY, 'garbage');
    expect(createAuthMarkers().refreshBlocked()).toBe(true);
  });

  it('공유 저장소를 읽을 수 없으면 Refresh를 막는다', () => {
    expect(createAuthMarkers({ local: throwingStorage }).refreshBlocked()).toBe(true);
    expect(createAuthMarkers({ local: null }).refreshBlocked()).toBe(true);
  });

  it('진행 중 표시를 쓸 수 없으면 false를 돌려준다(호출자는 Refresh를 보내지 않는다)', () => {
    expect(createAuthMarkers({ local: throwingStorage }).markRefreshPending()).toBe(false);
  });

  it('저장 값에 Token·회원 정보가 들어가지 않는다(고정 값만)', () => {
    const markers = createAuthMarkers();
    markers.setReauthRequired();
    markers.markRefreshPending();
    markers.markRefreshUnknown();
    const stored = [sessionStorage.getItem(REAUTH_KEY), localStorage.getItem(REFRESH_STATE_KEY)];
    expect(stored).toEqual(['1', 'unknown']);
  });
});
