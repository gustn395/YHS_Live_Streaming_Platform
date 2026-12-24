import { useNavigate, useParams, useSearchParams } from 'react-router';
import { principalMemberId } from '../../features/auth/memberAuthApi';
import { useAuth } from '../../features/auth/useAuth';
import { isDonationOrderId, type DonationOrder } from '../../features/donation/donationApi';
import { TOSS_CLIENT_KEY } from '../../features/donation/donationConfig';
import { DonationFailure } from '../../features/donation/DonationFailure';
import { DONATION_TEXT } from '../../features/donation/donationText';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';
import { donationSubject, useDonationFlow } from './donationFlowState';

/** 결제 실패 Redirect 화면 `/app/donations/:orderId/fail`(FE-D210). 같은 주문이라도 쿼리가 바뀌면 새로 판정한다. */
export function DonationFailPage() {
  const { orderId = '' } = useParams();
  const [query] = useSearchParams();
  const { state } = useAuth();
  const { carry } = useDonationFlow();
  const navigate = useNavigate();
  const memberId = state.status === 'authenticated' ? principalMemberId(state.principal) : null;
  const subject = donationSubject(state.epoch, memberId);

  const restart = ({ broadcastId, amount, message }: DonationOrder) => {
    carry({ subject, broadcastId, amount, message });
    void navigate(`/app/broadcasts/${broadcastId}/donation`, { replace: true });
  };
  return (
    <main className={styles.page}>
      <h1>{DONATION_TEXT.failTitle}</h1>
      {isDonationOrderId(orderId) ? (
        <DonationFailure
          key={`${subject}:${orderId}?${query.toString()}`}
          client={apiClient}
          clientKey={TOSS_CLIENT_KEY}
          orderId={orderId}
          code={query.get('code')}
          tossOrderIds={query.getAll('orderId')}
          onRestart={restart}
        />
      ) : (
        <p role="alert">{DONATION_TEXT.orderNotFound}</p>
      )}
    </main>
  );
}
