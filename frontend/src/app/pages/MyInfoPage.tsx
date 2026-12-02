import { useEffect, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router';
import { LogoutAllSection } from '../../features/auth/LogoutAllSection';
import { PASSWORD_TEXT } from '../../features/password/passwordText';
import { NicknameEditor } from '../../features/profile/NicknameEditor';
import { PROFILE_TEXT } from '../../features/profile/profileText';
import { useMemberProfile } from '../../features/profile/useMemberProfile';
import { WITHDRAWAL_TEXT } from '../../features/withdrawal/withdrawalText';
import { apiClient } from '../apiClient';
import styles from './MyInfoPage.module.css';
import { myInfoNoticeOf } from './myInfoFlowState';

/**
 * 내 정보 화면 `/app/me`(FE-D055·FE-D058). 표시 항목은 닉네임·이메일·로그인 방식이고 LOCAL만 아이디를 더한다.
 * memberId·role·accountStatus·emailVerified는 표시하지 않는다. LOCAL만 비밀번호 변경 링크를 둔다(FE-D063 (3)).
 * 모든 기기 로그아웃과 회원 탈퇴 링크는 회원 종류와 관계없이 둔다(FE-D075·FE-D081).
 * 비밀번호 변경 성공 안내는 history state로 받아 한 번 보인 뒤 지운다(FE-D066 (1)).
 */
export function MyInfoPage() {
  const { status, profile, owner, retry } = useMemberProfile();
  const location = useLocation();
  const navigate = useNavigate();
  const [notice] = useState(() => myInfoNoticeOf(location.state));

  useEffect(() => {
    if (myInfoNoticeOf(location.state) === null) return;
    void navigate({ pathname: location.pathname, search: location.search }, { replace: true, state: null });
  }, [location.pathname, location.search, location.state, navigate]);

  return (
    <main className={styles.page}>
      <h1>{PROFILE_TEXT.title}</h1>
      {notice !== null && <p role="status">{PASSWORD_TEXT.changeDone}</p>}
      {status === 'error' && (
        <div role="alert">
          <p>{PROFILE_TEXT.loadFailed}</p>
          <button type="button" onClick={retry}>
            {PROFILE_TEXT.retry}
          </button>
        </div>
      )}
      {status === 'loading' && <p role="status">{PROFILE_TEXT.loading}</p>}
      {profile !== null && owner !== null && (
        <dl className={styles.list}>
          <dt>{PROFILE_TEXT.loginMethod}</dt>
          <dd>{PROFILE_TEXT.accountType[profile.accountType]}</dd>
          {profile.accountType === 'LOCAL' && (
            <>
              <dt>{PROFILE_TEXT.username}</dt>
              <dd>{profile.username}</dd>
            </>
          )}
          <dt>{PROFILE_TEXT.email}</dt>
          <dd>{profile.email}</dd>
          <dt>{PROFILE_TEXT.nickname}</dt>
          <dd>
            {/* 인증 주체(세대·memberId)가 바뀌면 수정 상태를 새로 시작한다(FE-D057 (1)) */}
            <NicknameEditor key={`${owner.epoch}:${owner.memberId}`} client={apiClient} />
          </dd>
        </dl>
      )}
      {profile !== null && owner !== null && profile.accountType === 'LOCAL' && (
        <p>
          <Link to="/app/me/password">{PASSWORD_TEXT.changeLink}</Link>
        </p>
      )}
      {profile !== null && owner !== null && (
        // 계정 관리: 모든 기기 로그아웃은 LOCAL·GOOGLE 공통이다(FE-D075). 주체가 바뀌면 확인·결과 상태를 새로 시작한다.
        <LogoutAllSection key={`${owner.epoch}:${owner.memberId}`} client={apiClient} owner={owner} />
      )}
      {profile !== null && owner !== null && (
        // 계정 관리: 회원 탈퇴는 별도 화면이다(FE-D081 (1))
        <p>
          <Link to="/app/me/withdrawal">{WITHDRAWAL_TEXT.link}</Link>
        </p>
      )}
    </main>
  );
}
