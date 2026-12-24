import formStyles from '../../shared/ui/AuthForm.module.css';
import type { DonationOrder } from './donationApi';
import { isEndedStatus } from './donationOutcome';
import { DONATION_TEXT } from './donationText';

/** 더 결제할 수 없는 주문의 안내. 결제되지 않고 끝난 주문만 새 후원을 안내하고, 나머지는 이중 결제를 막기 위해 유도하지 않는다. */
export function OrderResult({ order, onRestart }: { order: DonationOrder; onRestart: (order: DonationOrder) => void }) {
  const { status } = order;
  if (!isEndedStatus(status)) return <p role="status">{DONATION_TEXT.settled}</p>;
  return (
    <div className={formStyles.form}>
      <p role="status">{DONATION_TEXT.ended[status]}</p>
      <button type="button" className={formStyles.submit} onClick={() => onRestart(order)}>
        {DONATION_TEXT.restart}
      </button>
    </div>
  );
}
