import { Link } from 'react-router';
import { useMemberProfile } from '../../features/profile/useMemberProfile';
import { WithdrawalForm } from '../../features/withdrawal/WithdrawalForm';
import { WITHDRAWAL_TEXT } from '../../features/withdrawal/withdrawalText';
import { apiClient } from '../apiClient';
import styles from './MyInfoPage.module.css';

/**
 * 회원 탈퇴 화면 `/app/me/withdrawal`(인증 필요, 앱 레이아웃 아래, FE-D081). 공유 회원 프로필로 계정 유형과 화면 주체를 본다:
 * 불러오는 중이면 로딩, 실패면 안내와 다시 시도. 인증 주체(세대·memberId)가 바뀌면 폼을 새로 만들어 이전 입력·발급 상태와
 * 요청을 버린다(FE-D057 (1), ④ 보완 2). 성공 뒤 이동은 인증 가드가 한다(FE-D084).
 */
export function WithdrawalPage() {
  const { status, profile, owner, retry } = useMemberProfile();

  let body;
  if (status === 'error') {
    body = (
      <div role="alert">
        <p>{WITHDRAWAL_TEXT.profileLoadFailed}</p>
        <button type="button" onClick={retry}>
          {WITHDRAWAL_TEXT.retryLoad}
        </button>
      </div>
    );
  } else if (profile === null || owner === null) {
    body = <p role="status">{WITHDRAWAL_TEXT.profileLoading}</p>;
  } else {
    body = <WithdrawalForm key={`${owner.epoch}:${owner.memberId}`} client={apiClient} owner={owner} accountType={profile.accountType} />;
  }

  return (
    <main className={styles.page}>
      <h1>{WITHDRAWAL_TEXT.title}</h1>
      {body}
      <p>
        <Link to="/app/me">{WITHDRAWAL_TEXT.backToMyInfo}</Link>
      </p>
    </main>
  );
}
