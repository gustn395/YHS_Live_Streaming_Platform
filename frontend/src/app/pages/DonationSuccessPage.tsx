import { useContext, useState } from 'react';
import { useLocation, useNavigate, useParams } from 'react-router';
import { isDonationOrderId } from '../../features/donation/donationApi';
import { TOSS_CLIENT_KEY } from '../../features/donation/donationConfig';
import { DonationConfirm } from '../../features/donation/DonationConfirm';
import { DONATION_TEXT } from '../../features/donation/donationText';
import { saveOrderMarks } from '../../features/donation/orderMarkStore';
import { orderMarkState } from '../../features/donation/paymentReturn';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';
import { PaymentReturnContext, useDonationRestart, useDonationSubject, useMemberId, useOrderMarks } from './donationFlowState';

/** 결제 성공 Redirect 화면 `/app/donations/:orderId/success`(FE-D215). 주소의 값은 DonationReturn이 지우고 메모리로 넘긴다. */
export function DonationSuccessPage() {
  const { orderId = '' } = useParams();
  const subject = useDonationSubject();
  return (
    <main className={styles.page}>
      <h1>{DONATION_TEXT.successTitle}</h1>
      {isDonationOrderId(orderId) ? (
        // 회원이나 인증 세대가 바뀌면 새로 마운트해 이전 승인·조회의 결과를 버린다(FE-D215 (5))
        <ConfirmSection key={`${subject}:${orderId}`} orderId={orderId} subject={subject} />
      ) : (
        <p role="alert">{DONATION_TEXT.orderNotFound}</p>
      )}
    </main>
  );
}

function ConfirmSection({ orderId, subject }: { orderId: string; subject: string }) {
  const { claim, discard } = useContext(PaymentReturnContext);
  const { pathname } = useLocation();
  const navigate = useNavigate();
  const memberId = useMemberId();
  const restart = useDonationRestart(subject);
  const marks = useOrderMarks(orderId);
  const [entry] = useState(() => ({ payment: claim(subject), marks }));
  return (
    <DonationConfirm
      client={apiClient}
      clientKey={TOSS_CLIENT_KEY}
      orderId={orderId}
      payment={entry.payment}
      marks={entry.marks}
      onMarks={(changed) => {
        saveOrderMarks(orderId, memberId, changed);
        void navigate(pathname, { replace: true, state: orderMarkState(orderId, changed) });
      }}
      onPaymentDiscard={discard}
      onRestart={restart}
    />
  );
}
