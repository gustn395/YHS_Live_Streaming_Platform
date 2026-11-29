/**
 * 재설정 메일 링크의 fragment 토큰(FE-D064). Backend 형식은 Base64url 43자(`[A-Za-z0-9_-]{43}`, RandomTokens)다.
 * 토큰은 화면 메모리에만 두고 저장소·history.state·로그에 남기지 않는다. 유효기간·사용 여부는 Backend가 판정한다.
 */
export type ResetTokenRead = { kind: 'token'; token: string } | { kind: 'missing' } | { kind: 'malformed' };

const TOKEN_FORMAT = /^[A-Za-z0-9_-]{43}$/;

/**
 * fragment(`#token=…`)를 읽는다. 순수 함수다. 토큰 키가 없으면 누락, 토큰 키가 있는데 값이 형식에 맞지 않거나
 * 키가 둘 이상이거나 다른 키가 섞이면 형식 오류다(어느 값을 쓸지 모호한 입력을 쓰지 않는다). 디코딩하지 않는다.
 */
export function readResetToken(hash: string): ResetTokenRead {
  const body = hash.startsWith('#') ? hash.slice(1) : hash;
  if (body === '') return { kind: 'missing' };
  const parts = body.split('&');
  const tokenParts = parts.filter((part) => part === 'token' || part.startsWith('token='));
  if (tokenParts.length === 0) return { kind: 'missing' };
  if (tokenParts.length !== 1 || parts.length !== 1) return { kind: 'malformed' };
  const value = parts[0]!.slice('token='.length);
  return parts[0]!.startsWith('token=') && TOKEN_FORMAT.test(value) ? { kind: 'token', token: value } : { kind: 'malformed' };
}

/**
 * 주소에서 fragment만 지운다. 경로·쿼리와 React Router가 쓰는 기존 history.state는 그대로 두고 새 기록을 만들지 않는다.
 * fragment가 없으면 아무것도 하지 않아 여러 번 불러도 같다(StrictMode 재실행).
 */
export function clearResetFragment(): void {
  if (window.location.hash === '') return;
  window.history.replaceState(window.history.state, '', `${window.location.pathname}${window.location.search}`);
}
