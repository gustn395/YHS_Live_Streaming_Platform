/** 비밀번호 변경 화면이 성공 뒤 내 정보 화면으로 넘기는 안내(FE-D066 (1)). */
export const PASSWORD_CHANGED_NOTICE = 'passwordChanged';

/** 내 정보 화면이 받는 history state. 화면 흐름일 뿐이며 한 번 보인 뒤 지운다(FE-D042 (2)와 같은 방식). */
export interface MyInfoPageState {
  notice: typeof PASSWORD_CHANGED_NOTICE;
}

/** history state는 조작될 수 있으므로 정해진 안내만 받는다. */
export function myInfoNoticeOf(raw: unknown): MyInfoPageState['notice'] | null {
  if (typeof raw !== 'object' || raw === null) return null;
  return (raw as Partial<Record<keyof MyInfoPageState, unknown>>).notice === PASSWORD_CHANGED_NOTICE ? PASSWORD_CHANGED_NOTICE : null;
}
