import { useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import type { DonationOrder } from './donationApi';
import { isOrderMismatch } from './donationOutcome';
import { DONATION_TEXT } from './donationText';
import { OrderResult } from './OrderResult';
import { UnpaidOrder } from './UnpaidOrder';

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
  /** 더 결제할 수 없다고 확인한 주문. */
  const [finished, setFinished] = useState<DonationOrder | null>(null);

  if (isOrderMismatch(orderId, tossOrderIds)) return <p role="alert">{DONATION_TEXT.mismatch}</p>;
  if (finished !== null) return <OrderResult order={finished} onRestart={onRestart} />;
  return <UnpaidOrder client={client} clientKey={clientKey} orderId={orderId} intro={null} onOrder={setFinished} onRestart={onRestart} />;
}
