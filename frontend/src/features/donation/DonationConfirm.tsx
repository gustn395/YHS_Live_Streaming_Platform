import { useState, useSyncExternalStore } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { createConfirmSession, type ConfirmView } from './confirmSession';
import { confirmDonationOrder, fetchDonationOrder, type DonationOrder, type DonationPayment } from './donationApi';
import { isEndedStatus } from './donationOutcome';
import { publishDonationCompleted } from './donationSignal';
import { DONATION_TEXT } from './donationText';
import { OrderResult } from './OrderResult';
import type { OrderMarks } from './paymentReturn';
import { UnpaidOrder } from './UnpaidOrder';

interface Props {
  client: ApiClient;
  /** null이면 후원 기능이 꺼져 있어 승인하거나 이어서 결제할 수 없다(FE-D222). 조회와 취소는 할 수 있다. */
  clientKey: string | null;
  /** 경로의 주문 ID. 형식은 호출자가 확인했다. */
  orderId: string;
  payment: DonationPayment | null;
  marks: OrderMarks;
  onMarks: (marks: OrderMarks) => void;
  onPaymentDiscard: () => void;
  onRestart: (order: DonationOrder) => void;
}

/** 결제 성공 Redirect의 승인 결과 화면(FE-D215~FE-D222). 회원이나 주문이 바뀌면 호출자가 key로 새로 마운트한다. */
export function DonationConfirm({ client, clientKey, orderId, payment, marks, onMarks, onPaymentDiscard, onRestart }: Props) {
  const [session] = useState(() =>
    createConfirmSession({
      payment,
      marks,
      canConfirm: clientKey !== null,
      confirm: (value) => confirmDonationOrder(client, orderId, value),
      check: () => fetchDonationOrder(client, orderId),
      onMarks,
      onPaymentDiscard,
      onCompleted: (order) => publishDonationCompleted(order.broadcastId),
    }),
  );
  const view = useSyncExternalStore(session.subscribe, session.getView);

  if (view.kind === 'unpaid') {
    return <UnpaidOrder client={client} clientKey={clientKey} orderId={orderId} intro={DONATION_TEXT.unpaid} onOrder={session.applyOrder} onRestart={onRestart} />;
  }
  return (
    <>
      {'mismatch' in view && view.mismatch && <p role="alert">{DONATION_TEXT.mismatch}</p>}
      <Result view={view} onConfirm={session.confirm} onRecheck={session.recheck} onRestart={onRestart} />
    </>
  );
}

interface ResultProps {
  view: Exclude<ConfirmView, { kind: 'unpaid' }>;
  onConfirm: () => void;
  onRecheck: () => void;
  onRestart: (order: DonationOrder) => void;
}

function Result({ view, onConfirm, onRecheck, onRestart }: ResultProps) {
  switch (view.kind) {
    case 'confirming':
      return <p role="status">{DONATION_TEXT.confirming}</p>;
    case 'checking':
      return <p role="status">{DONATION_TEXT.checking}</p>;
    case 'notFound':
      return <p role="alert">{DONATION_TEXT.orderNotFound}</p>;
    case 'unconfirmed':
      return <RetryableError message={DONATION_TEXT.unconfirmed} retryLabel={DONATION_TEXT.confirmAgain} onRetry={onConfirm} className={formStyles.submit} />;
    case 'unchecked':
      return (
        <RetryableError
          message={view.signedOut ? DONATION_TEXT.uncheckedAuth : DONATION_TEXT.unchecked}
          retryLabel={DONATION_TEXT.recheck}
          onRetry={onRecheck}
          className={formStyles.secondary}
        />
      );
    case 'processing':
      return (
        <div className={formStyles.form}>
          <p role="status">{view.auto ? DONATION_TEXT.processing : DONATION_TEXT.processingStopped}</p>
          {!view.auto && (
            <button
              type="button"
              className={formStyles.secondary}
              aria-disabled={view.busy}
              onClick={() => {
                if (!view.busy) onRecheck();
              }}
            >
              {DONATION_TEXT.recheck}
            </button>
          )}
        </div>
      );
    case 'order':
      return <FinalOrder order={view.order} mismatch={view.mismatch} onRestart={onRestart} />;
  }
}

/** 서버가 확인한 주문. 결제 정보가 다르면 다시 후원하기도 보이지 않는다(FE-D218). */
function FinalOrder({ order, mismatch, onRestart }: { order: DonationOrder; mismatch: boolean; onRestart: (order: DonationOrder) => void }) {
  const { status, amount, message } = order;
  if (status === 'COMPLETED') {
    return (
      <>
        <p role="status">{DONATION_TEXT.completed}</p>
        <p>{DONATION_TEXT.orderSummary(amount)}</p>
        {message !== null && <p>{message}</p>}
        <p>{DONATION_TEXT.closeWindow}</p>
      </>
    );
  }
  if (isEndedStatus(status)) {
    return mismatch ? <p role="status">{DONATION_TEXT.ended[status]}</p> : <OrderResult order={order} onRestart={onRestart} />;
  }
  return <p role="status">{status === 'REFUNDED' ? DONATION_TEXT.refunded : DONATION_TEXT.stillPending}</p>;
}
