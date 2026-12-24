import { useCallback, useEffect, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { cancelDonationOrder, fetchDonationOrder, type DonationOrder } from './donationApi';
import { classifyOrderFailure, orderPhase } from './donationOutcome';
import { DONATION_TEXT } from './donationText';

export type ReportState =
  | { kind: 'idle' }
  | { kind: 'pending' }
  /** 주문이 끝났거나 결제가 진행된 것이 확인됐다. */
  | { kind: 'order'; order: DonationOrder }
  | { kind: 'notFound' }
  | { kind: 'failed'; text: string };

async function reportCancel(client: ApiClient, orderId: string): Promise<ReportState> {
  try {
    return { kind: 'order', order: await cancelDonationOrder(client, orderId) };
  } catch (error) {
    const failure = classifyOrderFailure(error);
    if (failure === 'orderNotFound') return { kind: 'notFound' };
    if (failure === 'canceled') return { kind: 'idle' };
    if (failure === 'cookieBlocked' || failure === 'renewed') return { kind: 'failed', text: DONATION_TEXT.failure[failure] };
    if (failure !== 'notCancelable') return { kind: 'failed', text: DONATION_TEXT.cancelFailed };
  }
  // 이미 끝났거나 결제가 진행된 주문이다. 무엇인지 조회해서 보인다
  try {
    const order = await fetchDonationOrder(client, orderId);
    if (orderPhase(order.status) !== 'payable') return { kind: 'order', order };
  } catch {
    // 아래에서 다시 시도를 안내한다
  }
  return { kind: 'failed', text: DONATION_TEXT.cancelFailed };
}

/** 결제 포기 보고(FE-D210 (6), FE-D214). 사용자가 취소나 금액 수정을 누를 때만 부른다. 진행 중이면 겹쳐 보내지 않고, 실패해도 자동으로 반복하지 않는다. 화면을 떠난 뒤의 결과는 버린다. */
export function useCancelReport(client: ApiClient, orderId: string) {
  const [state, setState] = useState<ReportState>({ kind: 'idle' });
  const pending = useRef(false);
  const alive = useRef(false);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  /** 끝난 주문을 확인했으면 그 주문을, 아니면 null을 돌려준다. */
  const report = useCallback(async (): Promise<DonationOrder | null> => {
    if (pending.current) return null;
    pending.current = true;
    setState({ kind: 'pending' });
    const result = await reportCancel(client, orderId);
    pending.current = false;
    if (!alive.current) return null;
    setState(result);
    return result.kind === 'order' ? result.order : null;
  }, [client, orderId]);

  return { state, report };
}
