import { useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { fetchDonationOrder, type DonationOrder } from './donationApi';
import { decideFailReport, orderPhase, readPaymentError } from './donationOutcome';
import { DONATION_TEXT, orderCheckFailureText } from './donationText';
import { mountPaymentWidget, type PaymentWidget } from './tossWidget';
import { useCancelReport } from './useCancelReport';

const METHODS_ID = 'donation-payment-methods';
const AGREEMENT_ID = 'donation-payment-agreement';

const PAY_ERROR_TEXT: Readonly<Record<string, string>> = {
  NEED_AGREEMENT_WITH_REQUIRED_TERMS: DONATION_TEXT.payError.agreement,
  NOT_SELECTED_PAYMENT_METHOD: DONATION_TEXT.payError.method,
  NEED_CARD_PAYMENT_DETAIL: DONATION_TEXT.payError.card,
  USER_CANCEL: DONATION_TEXT.payError.canceled,
};

interface Props {
  client: ApiClient;
  clientKey: string;
  order: DonationOrder;
  /** 이 주문으로 더 결제할 수 없다. */
  onFinished: (order: DonationOrder) => void;
  /** 주문을 취소했고 내용을 고쳐 다시 후원한다. */
  onEdit: (order: DonationOrder) => void;
}

/**
 * 주문 한 건의 결제위젯과 결제 요청(FE-D209, FE-D210). 결제 요청과 위젯 다시 그리기 직전에 주문을 조회해, 서버가 결제할 수 있다고
 * 한 주문만 쓴다. 위젯은 이 화면이 없어질 때 지운다.
 */
export function PaymentSection({ client, clientKey, order, onFinished, onEdit }: Props) {
  const { orderId, amount } = order;
  const [mount, setMount] = useState<'loading' | 'ready' | 'error'>('loading');
  const [round, setRound] = useState(0);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const { state: reported, report } = useCancelReport(client, orderId);
  const widget = useRef<PaymentWidget | null>(null);
  /** 확인·결제·취소를 한 번에 하나만 한다. 화면이 다시 그려지기 전의 두 번째 클릭도 막는다. */
  const lock = useRef(false);
  const alive = useRef(false);
  /** 실행 번호. 복원된 화면에서 이전 실행이 늦게 끝나도 새 실행의 잠금과 주문을 건드리지 않게 한다. */
  const run = useRef(0);
  /** 결제를 요청해 결제창에 있거나 결제 화면으로 이동하는 중이다. */
  const paying = useRef(false);
  /** 실패한 보고를 다시 시도할 때 이어서 할 일. */
  const afterReport = useRef<'finish' | 'edit'>('finish');

  useEffect(() => {
    alive.current = true;
    // 결제 화면으로 이동한 뒤 뒤로 가기로 복원된 화면(bfcache)은 떠날 때의 잠금이 남아 있다. 조회·취소 중이었다면 끝날 때 스스로 풀린다
    const restored = (event: PageTransitionEvent) => {
      if (!event.persisted || !paying.current) return;
      paying.current = false;
      run.current += 1;
      lock.current = false;
      setBusy(false);
    };
    window.addEventListener('pageshow', restored);
    return () => {
      alive.current = false;
      window.removeEventListener('pageshow', restored);
    };
  }, []);

  useEffect(() => {
    let active = true;
    const mounted = mountPaymentWidget({ clientKey, amount, methodsSelector: `#${METHODS_ID}`, agreementSelector: `#${AGREEMENT_ID}` });
    mounted.ready.then(
      (ready) => {
        if (!active || ready === null) return;
        widget.current = ready;
        setMount('ready');
      },
      () => {
        if (active) setMount('error');
      },
    );
    return () => {
      active = false;
      widget.current = null;
      mounted.dispose();
    };
  }, [clientKey, amount, round]);

  /** 잠그고 실행한다. isCurrent는 화면이 남아 있고 복원으로 무효가 되지 않은 실행인지다. leaving을 돌려주면 다른 화면으로 이동하는 중이라 잠금을 풀지 않는다. */
  const exclusive = async (action: (isCurrent: () => boolean) => Promise<'leaving' | void>) => {
    if (lock.current) return;
    lock.current = true;
    setBusy(true);
    setError(null);
    run.current += 1;
    const started = run.current;
    const isCurrent = () => alive.current && run.current === started;
    const result = await action(isCurrent);
    if (result === 'leaving' || !isCurrent()) return;
    lock.current = false;
    setBusy(false);
  };

  /** 서버가 이 주문을 아직 결제할 수 있다고 하는지. 조회 응답은 만료를 반영한다. */
  const confirmPayable = async (isCurrent: () => boolean): Promise<boolean> => {
    try {
      const latest = await fetchDonationOrder(client, orderId);
      if (!isCurrent()) return false;
      if (orderPhase(latest.status) === 'payable') return true;
      onFinished(latest);
    } catch (failed) {
      if (isCurrent()) setError(orderCheckFailureText(failed));
    }
    return false;
  };

  const reportThen = async (next: 'finish' | 'edit') => {
    afterReport.current = next;
    const finished = await report();
    if (finished === null) return;
    if (next === 'edit' && finished.status === 'CANCELED') onEdit(finished);
    else onFinished(finished);
  };

  const pay = () =>
    exclusive(async (isCurrent) => {
      if (!(await confirmPayable(isCurrent)) || widget.current === null) return;
      const base = `${window.location.origin}/app/donations/${orderId}`;
      paying.current = true;
      try {
        await widget.current.requestPayment({ orderId, orderName: DONATION_TEXT.orderName, successUrl: `${base}/success`, failUrl: `${base}/fail` });
        return 'leaving';
      } catch (failed) {
        if (!isCurrent()) return;
        paying.current = false;
        const { code, orderIds } = readPaymentError(failed);
        const decision = decideFailReport(code, orderId, orderIds);
        if (decision === 'report') await reportThen('finish');
        else setError(decision === 'mismatch' ? DONATION_TEXT.mismatch : (PAY_ERROR_TEXT[code ?? ''] ?? DONATION_TEXT.payError.other));
      }
    });

  const redraw = () =>
    exclusive(async (isCurrent) => {
      if (!(await confirmPayable(isCurrent))) return;
      setMount('loading');
      setRound((current) => current + 1);
    });

  if (reported.kind === 'notFound') return <p role="alert">{DONATION_TEXT.orderNotFound}</p>;
  return (
    <div className={formStyles.form}>
      <p>{DONATION_TEXT.orderSummary(amount)}</p>
      <p role="status">{reported.kind === 'pending' ? DONATION_TEXT.canceling : mount === 'loading' ? DONATION_TEXT.widgetLoading : ''}</p>
      <div id={METHODS_ID} />
      <div id={AGREEMENT_ID} />
      {mount === 'error' && (
        <RetryableError message={DONATION_TEXT.widgetError} retryLabel={DONATION_TEXT.retry} onRetry={() => void redraw()} className={formStyles.secondary} busy={busy} />
      )}
      {error !== null && <p role="alert">{error}</p>}
      {reported.kind === 'failed' && (
        <RetryableError
          message={reported.text}
          retryLabel={DONATION_TEXT.retry}
          onRetry={() => void exclusive(() => reportThen(afterReport.current))}
          className={formStyles.secondary}
          busy={busy}
        />
      )}
      <button type="button" className={formStyles.submit} disabled={mount !== 'ready'} aria-disabled={busy} onClick={() => void pay()}>
        {DONATION_TEXT.pay}
      </button>
      <button type="button" className={formStyles.secondary} aria-disabled={busy} onClick={() => void exclusive(() => reportThen('edit'))}>
        {DONATION_TEXT.edit}
      </button>
      <button type="button" className={formStyles.secondary} aria-disabled={busy} onClick={() => void exclusive(() => reportThen('finish'))}>
        {DONATION_TEXT.cancel}
      </button>
    </div>
  );
}
