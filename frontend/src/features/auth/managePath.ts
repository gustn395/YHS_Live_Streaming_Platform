/** 관리 화면(JSP) 첫 화면. 로그인 화면이 이 아래 경로를 `from`으로 받는다(G-D021). */
const MANAGE_PATH = '/manage';

/**
 * 관리 화면(JSP) 경로인지(FE-D089 (1)). `/manage` 또는 `/manage/`로 시작하는 경로만 해당하고(세그먼트 경계),
 * `/management`·`/manage-other`는 아니다. 쿼리·해시는 경로 판정에 쓰지 않는다. 안전한 내부 경로인지는
 * `safeRedirect`(FE-D012)가 먼저 검사한다.
 */
export function isManagePath(path: string): boolean {
  const pathname = path.split(/[?#]/, 1)[0] ?? '';
  return pathname === MANAGE_PATH || pathname.startsWith(`${MANAGE_PATH}/`);
}

/**
 * 관리 화면은 React 라우트가 아니라 Backend가 렌더링하므로 문서로 이동한다. replace라서 로그인 화면이 방문 기록에 남지
 * 않는다(FE-D089 (1)). 테스트에서 대역으로 바꿀 수 있게 따로 둔다.
 */
export function replaceDocument(path: string): void {
  window.location.replace(path);
}
