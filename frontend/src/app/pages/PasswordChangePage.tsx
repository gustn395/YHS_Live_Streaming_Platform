import { useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { PasswordChangeForm } from '../../features/password/PasswordChangeForm';
import { PASSWORD_TEXT } from '../../features/password/passwordText';
import { useMemberProfile } from '../../features/profile/useMemberProfile';
import { apiClient } from '../apiClient';
import styles from './MyInfoPage.module.css';
import { PASSWORD_CHANGED_NOTICE, type MyInfoPageState } from './myInfoFlowState';

const CHANGED_STATE: MyInfoPageState = { notice: PASSWORD_CHANGED_NOTICE };

/**
 * 비밀번호 변경 화면 `/app/me/password`(인증 필요, 앱 레이아웃 아래, FE-D063 (3)·(4)·FE-D066).
 * 공유 회원 프로필로 계정 유형을 본다: 불러오는 중이면 로딩, 실패면 안내와 다시 시도, GOOGLE이면 폼 없이 안내.
 * 인증 주체(세대·memberId)가 바뀌면 폼을 새로 만들어 이전 입력과 요청을 버린다(FE-D057 (1)).
 */
export function PasswordChangePage() {
  const navigate = useNavigate();
  const { status, profile, owner, retry } = useMemberProfile();
  // 서버가 GOOGLE이라 거절한 주체. 주체가 바뀌면 다시 판정한다
  const [notAllowedFor, setNotAllowedFor] = useState<string | null>(null);
  const ownerKey = owner === null ? null : `${owner.epoch}:${owner.memberId}`;

  let body;
  if (status === 'error') {
    body = (
      <div role="alert">
        <p>{PASSWORD_TEXT.profileLoadFailed}</p>
        <button type="button" onClick={retry}>
          {PASSWORD_TEXT.retry}
        </button>
      </div>
    );
  } else if (profile === null || owner === null || ownerKey === null) {
    body = <p role="status">{PASSWORD_TEXT.profileLoading}</p>;
  } else if (
    profile.accountType !== 'LOCAL' ||
    // 프로필 파서가 LOCAL의 username을 문자열로 보장한다(FE-D060). 이 조건은 아래에서 username을 문자열로 좁히기 위한 것이다
    profile.username === null ||
    notAllowedFor === ownerKey
  ) {
    body = (
      <>
        <p role="status">{PASSWORD_TEXT.googleAccount}</p>
        <p>
          <Link to="/app/me">{PASSWORD_TEXT.backToMyInfo}</Link>
        </p>
      </>
    );
  } else {
    body = (
      <PasswordChangeForm
        key={ownerKey}
        client={apiClient}
        username={profile.username}
        onSuccess={() => void navigate('/app/me', { replace: true, state: CHANGED_STATE })}
        onNotAllowed={() => setNotAllowedFor(ownerKey)}
      />
    );
  }

  return (
    <main className={styles.page}>
      <h1>{PASSWORD_TEXT.changeTitle}</h1>
      {body}
    </main>
  );
}
