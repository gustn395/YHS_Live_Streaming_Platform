import { useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { fetchDonationOrder, type DonationOrder } from './donationApi';
import { orderPhase } from './donationOutcome';
import { DONATION_TEXT, orderCheckFailureText } from './donationText';
import { PaymentSection } from './PaymentSection';
import { useCancelReport } from './useCancelReport';

interface Props {
  client: ApiClient;
  /** null이면 후원 기능이 꺼져 있어 이어서 결제할 수 없다. 취소는 할 수 있다. */
  clientKey: string | null;
  orderId: string;
  /** 두 동작을 고르기 전의 안내. */
  intro: string | null;
  /** 더 결제할 수 없는 주문을 확인했다(취소했거나, 그사이 끝났거나, 결제가 진행됐다). */
  onOrder: (order: DonationOrder) => void;
  /** 주문을 취소했고 내용을 고쳐 다시 후원한다. */
  onRestart: (order: DonationOrder) => void;
}

/**
 * 결제되지 않은 주문을 같은 주문으로 이어서 결제하거나 취소한다(FE-D213, FE-D214, FE-D217). 실패 화면과 승인 결과 화면이 함께 쓴다.
 */
export function UnpaidOrder({ client, clientKey, orderId, intro, onOrder, onRestart }: Props) {
  const { state, report } = useCancelReport(client, orderId);
  /** 이어서 결제하려고 조회한, 결제할 수 있는 주문. */
  const [payable, setPayable] = useState<DonationOrder | null>(null);
  const [checking, setChecking] = useState(false);
  const [error, setError] = useState<string | null>(null);
  /** 조회하는 동안 취소하면 취소한 주문의 위젯을 그릴 수 있어 둘을 겹치지 않게 한다. */
  const lock = useRef(false);

  const resume = async () => {
    if (lock.current) return;
    lock.current = true;
    setChecking(true);
    setError(null);
    try {
      const order = await fetchDonationOrder(client, orderId);
      if (orderPhase(order.status) === 'payable') setPayable(order);
      else onOrder(order);
    } catch (failed) {
      setError(orderCheckFailureText(failed));
    } finally {
      lock.current = false;
      setChecking(false);
    }
  };
  const cancel = async () => {
    if (lock.current) return;
    const finished = await report();
    if (finished !== null) onOrder(finished);
  };

  if (clientKey !== null && payable !== null) {
    return <PaymentSection client={client} clientKey={clientKey} order={payable} onFinished={onOrder} onEdit={onRestart} />;
  }
  if (state.kind === 'notFound') return <p role="alert">{DONATION_TEXT.orderNotFound}</p>;
  // order는 onOrder를 받은 부모가 이 화면을 바꾸기 직전이다
  if (state.kind === 'pending' || state.kind === 'order') return <p role="status">{DONATION_TEXT.canceling}</p>;
  // 취소하지 못했으면 취소 버튼 자리에 다시 시도를 보인다. 주문이 남아 있을 수 있어 이어서 결제하기도 그대로 둔다
  const cancelControl =
    state.kind === 'failed' ? (
      <RetryableError message={state.text} retryLabel={DONATION_TEXT.retry} onRetry={() => void cancel()} className={formStyles.secondary} busy={checking} />
    ) : (
      <button type="button" className={formStyles.secondary} aria-disabled={checking} onClick={() => void cancel()}>
        {DONATION_TEXT.cancel}
      </button>
    );
  return (
    <div className={formStyles.form}>
      {intro !== null && <p>{intro}</p>}
      {clientKey !== null && <p>{DONATION_TEXT.failAsk}</p>}
      {error !== null && <p role="alert">{error}</p>}
      {clientKey !== null && (
        <button type="button" className={formStyles.submit} aria-disabled={checking} onClick={() => void resume()}>
          {DONATION_TEXT.resume}
        </button>
      )}
      {cancelControl}
    </div>
  );
}
