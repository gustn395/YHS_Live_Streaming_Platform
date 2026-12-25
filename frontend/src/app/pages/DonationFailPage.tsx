import { Navigate, useParams, useSearchParams } from 'react-router';
import { isDonationOrderId } from '../../features/donation/donationApi';
import { TOSS_CLIENT_KEY } from '../../features/donation/donationConfig';
import { DonationFailure } from '../../features/donation/DonationFailure';
import { DONATION_TEXT } from '../../features/donation/donationText';
import { hasOrderMark, orderMarkState } from '../../features/donation/paymentReturn';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';
import { useDonationRestart, useDonationSubject, useOrderMarks } from './donationFlowState';

/**
 * 결제 실패 Redirect 화면 `/app/donations/:orderId/fail`(FE-D214). 같은 주문이라도 쿼리가 바뀌면 새로 판정한다. 202나 불일치 표시가 있는
 * 주문은 결제나 취소를 할 수 없어, 결과 화면에서 실제 상태만 보인다(FE-D221).
 */
export function DonationFailPage() {
  const { orderId = '' } = useParams();
  const [query] = useSearchParams();
  const subject = useDonationSubject();
  const restart = useDonationRestart(subject);
  const marks = useOrderMarks(orderId);

  if (isDonationOrderId(orderId) && hasOrderMark(marks)) {
    return <Navigate to={`/app/donations/${orderId}/success`} replace state={orderMarkState(orderId, marks)} />;
  }

  return (
    <main className={styles.page}>
      <h1>{DONATION_TEXT.failTitle}</h1>
      {isDonationOrderId(orderId) ? (
        <DonationFailure
          key={`${subject}:${orderId}?${query.toString()}`}
          client={apiClient}
          clientKey={TOSS_CLIENT_KEY}
          orderId={orderId}
          tossOrderIds={query.getAll('orderId')}
          onRestart={restart}
        />
      ) : (
        <p role="alert">{DONATION_TEXT.orderNotFound}</p>
      )}
    </main>
  );
}
