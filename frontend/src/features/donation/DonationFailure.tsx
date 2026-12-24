import { useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { fetchDonationOrder, type DonationOrder } from './donationApi';
import { isOrderMismatch, orderPhase } from './donationOutcome';
import { DONATION_TEXT, orderCheckFailureText } from './donationText';
import { OrderResult } from './OrderResult';
import { PaymentSection } from './PaymentSection';
import { useCancelReport } from './useCancelReport';

interface Props {
  client: ApiClient;
  /** null이면 후원 기능이 꺼져 있어 이어서 결제할 수 없다. 취소는 할 수 있다. */
  clientKey: string | null;
  /** 경로의 주문 ID. 형식은 호출자가 확인했다. */
  orderId: string;
  /** Toss가 실패 URL에 붙인 주문 ID. code와 message는 쓰지 않으므로 받지 않는다. */
  tossOrderIds: readonly string[];
  onRestart: (order: DonationOrder) => void;
}

/**
 * 결제 실패 Redirect 화면(FE-D214). 들어온 것만으로는 취소하지 않는다. 이전 결제 시도의 실패 주소를 다시 열어도 같은 주문으로 결제하는
 * 중일 수 있어, 사용자가 이어서 결제하거나 취소하게 한다.
 */
export function DonationFailure({ client, clientKey, orderId, tossOrderIds, onRestart }: Props) {
  const { state, report } = useCancelReport(client, orderId);
  /** 이어서 결제하려고 조회한 주문. 상태에 따라 결제하거나 끝났음을 보인다. */
  const [checked, setChecked] = useState<DonationOrder | null>(null);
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
      setChecked(await fetchDonationOrder(client, orderId));
    } catch (failed) {
      setError(orderCheckFailureText(failed));
    } finally {
      lock.current = false;
      setChecking(false);
    }
  };
  const cancel = () => {
    if (!lock.current) void report();
  };

  if (isOrderMismatch(orderId, tossOrderIds)) return <p role="alert">{DONATION_TEXT.mismatch}</p>;
  if (checked !== null) {
    return clientKey !== null && orderPhase(checked.status) === 'payable' ? (
      <PaymentSection client={client} clientKey={clientKey} order={checked} onFinished={setChecked} onEdit={onRestart} />
    ) : (
      <OrderResult order={checked} onRestart={onRestart} />
    );
  }
  switch (state.kind) {
    case 'pending':
      return <p role="status">{DONATION_TEXT.canceling}</p>;
    case 'order':
      return <OrderResult order={state.order} onRestart={onRestart} />;
    case 'notFound':
      return <p role="alert">{DONATION_TEXT.orderNotFound}</p>;
    case 'failed':
    case 'idle': {
      // 취소하지 못했으면 취소 버튼 자리에 다시 시도를 보인다. 주문이 남아 있을 수 있어 이어서 결제하기도 그대로 둔다
      const cancelControl =
        state.kind === 'failed' ? (
          <RetryableError message={state.text} retryLabel={DONATION_TEXT.retry} onRetry={cancel} className={formStyles.secondary} busy={checking} />
        ) : (
          <button type="button" className={formStyles.secondary} aria-disabled={checking} onClick={cancel}>
            {DONATION_TEXT.cancel}
          </button>
        );
      return (
        <div className={formStyles.form}>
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
  }
}
