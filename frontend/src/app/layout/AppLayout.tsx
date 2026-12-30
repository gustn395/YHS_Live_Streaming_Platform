import { Link, Outlet } from 'react-router';
import { LogoutButton } from '../../features/auth/LogoutButton';
import { MemberProfileProvider } from '../../features/profile/MemberProfileProvider';
import { useMemberProfile } from '../../features/profile/useMemberProfile';
import { apiClient } from '../apiClient';
import styles from './AppLayout.module.css';
import { LAYOUT_TEXT } from './layoutText';

function AppHeader() {
  const { profile } = useMemberProfile();
  return (
    <header className={styles.header}>
      <Link to="/app" className={styles.brand}>
        {LAYOUT_TEXT.serviceName}
      </Link>
      <nav className={styles.nav}>
        <Link to="/broadcasts">{LAYOUT_TEXT.broadcastsLink}</Link>
        <Link to="/recordings">{LAYOUT_TEXT.recordingsLink}</Link>
        <Link to="/app/me">{LAYOUT_TEXT.myInfo}</Link>
        {/* 관리 화면은 JSP 문서라 router Link가 아니라 문서 이동이다(FE-D099) */}
        <a href="/manage/broadcasts">{LAYOUT_TEXT.manageBroadcasts}</a>
        {/* 조회 전·실패면 닉네임 자리만 비운다(FE-D058 (3)). 긴 닉네임은 말줄임하고 전체는 title로 보인다 */}
        {profile !== null && (
          <span className={styles.nickname} title={profile.nickname}>
            {profile.nickname}
          </span>
        )}
        <LogoutButton />
      </nav>
    </header>
  );
}

/**
 * 인증 필요 영역의 앱 레이아웃(FE-D055). RequireAuth 아래에만 둔다. 회원 프로필은 이 레이아웃 범위의 공유 Context다(FE-D056).
 */
export function AppLayout() {
  return (
    <MemberProfileProvider client={apiClient}>
      <AppHeader />
      <Outlet />
    </MemberProfileProvider>
  );
}
