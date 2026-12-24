import { useState, type MouseEvent } from 'react';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { principalMemberId, useAuth } from '../auth';
import type { BroadcastStatus } from '../broadcast';
import { TOSS_CLIENT_KEY } from './donationConfig';
import { DONATION_TEXT } from './donationText';

/** 후원 창 크기. Toss 결제 오버레이(650×650)가 잘리지 않아야 한다. 모바일 브라우저는 크기를 무시하고 새 탭으로 연다. */
const WINDOW_FEATURES = 'popup,noopener,width=720,height=800';

/**
 * 방송 상세의 후원 진입 링크(FE-D206, FE-D207). LIVE이고 본인 방송이 아닐 때 보인다. 비로그인도 보이고, 최종 판정은 서버다.
 *
 * 새 창에서 이 창을 조작하지 못하게 noopener로 연다. 그러면 정상으로 열려도 null이 돌아와 차단됐는지 알 수 없으므로, 자동으로 다시
 * 열지 않고 직접 여는 링크를 함께 보인다.
 */
export function DonationEntryLink({ broadcastId, ownerId, status }: { broadcastId: number; ownerId: number; status: BroadcastStatus }) {
  const { state } = useAuth();
  const [opened, setOpened] = useState(false);
  if (TOSS_CLIENT_KEY === null || status !== 'LIVE') return null;
  // 확인하는 동안에는 방송자에게 잠깐 보이지 않게 기다린다. 확인에 실패하면 비로그인과 같이 보인다
  if (state.status === 'initializing' && state.initError === null) return null;
  if (state.status === 'authenticated' && principalMemberId(state.principal) === ownerId) return null;

  const href = `/app/broadcasts/${broadcastId}/donation`;
  const openWindow = (event: MouseEvent) => {
    if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
    event.preventDefault();
    window.open(href, '_blank', WINDOW_FEATURES);
    setOpened(true);
  };
  return (
    <div>
      <a href={href} target="_blank" rel="noopener" className={formStyles.secondary} onClick={openWindow}>
        {DONATION_TEXT.enter}
      </a>
      {opened && (
        <p className={formStyles.hint}>
          {DONATION_TEXT.openHint}{' '}
          <a href={href} target="_blank" rel="noopener">
            {DONATION_TEXT.openInTab}
          </a>
        </p>
      )}
    </div>
  );
}
