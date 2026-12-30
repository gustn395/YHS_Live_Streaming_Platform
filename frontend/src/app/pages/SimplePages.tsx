import { Link } from 'react-router';
import { LAYOUT_TEXT } from '../layout/layoutText';

// 공개 첫 화면·로그인 뒤 홈·오류 화면. 로그인 화면은 FE-04의 LoginPage, 내 정보 화면은 FE-07의 MyInfoPage다.

export function PublicHome() {
  return (
    <main>
      <h1>YHS Live Streaming</h1>
      <Link to="/broadcasts">{LAYOUT_TEXT.broadcastsLink}</Link> · <Link to="/recordings">{LAYOUT_TEXT.recordingsLink}</Link> · <Link to="/app">내 화면</Link> · <Link to="/signup">회원가입</Link>
    </main>
  );
}

/** 로그인 뒤 홈(FE-D036·FE-D055). 로그아웃은 앱 레이아웃 Header에만 있다. */
export function ProtectedHome() {
  return (
    <main>
      <h1>내 화면</h1>
      <p>{LAYOUT_TEXT.welcome}</p>
      <Link to="/app/me">{LAYOUT_TEXT.myInfoLink}</Link> · <Link to="/broadcasts">{LAYOUT_TEXT.broadcastsLink}</Link> ·{' '}
      <Link to="/recordings">{LAYOUT_TEXT.recordingsLink}</Link>
    </main>
  );
}

export function Forbidden() {
  return (
    <main>
      <h1>접근 권한이 없습니다</h1>
      <Link to="/">처음으로</Link>
    </main>
  );
}

export function NotFound() {
  return (
    <main>
      <h1>페이지를 찾을 수 없습니다</h1>
      <Link to="/">처음으로</Link>
    </main>
  );
}
