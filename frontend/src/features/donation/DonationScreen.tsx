import { useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import type { DonationOrder } from './donationApi';
import { DonationForm, type DonationDraft } from './DonationForm';
import { orderPhase } from './donationOutcome';
import { OrderResult } from './OrderResult';
import { PaymentSection } from './PaymentSection';

type Stage = { kind: 'form'; draft: DonationDraft | null } | { kind: 'payment' | 'result'; order: DonationOrder };

interface Props {
  client: ApiClient;
  clientKey: string;
  broadcastId: number;
  memberId: number;
  draft: DonationDraft | null;
  onMemberMismatch: () => void;
}

/**
 * 후원 한 번의 흐름: 입력 → 결제위젯 → (결제 화면으로 이동) 또는 끝난 주문 안내(FE-D208~FE-D211). 주문과 키는 이 화면의 메모리에만 있다.
 * 인증 세대나 회원이 바뀌면 호출자가 key로 새로 마운트해 모두 버린다.
 */
export function DonationScreen({ client, clientKey, broadcastId, memberId, draft, onMemberMismatch }: Props) {
  const [stage, setStage] = useState<Stage>({ kind: 'form', draft });
  const finish = (order: DonationOrder) => setStage({ kind: 'result', order });
  const restart = ({ amount, message }: DonationDraft) => setStage({ kind: 'form', draft: { amount, message } });

  switch (stage.kind) {
    case 'form':
      return (
        <DonationForm
          client={client}
          broadcastId={broadcastId}
          memberId={memberId}
          draft={stage.draft}
          // 같은 키의 기존 주문(200)은 이미 끝났거나 결제가 진행됐을 수 있다
          onOrder={(order) => (orderPhase(order.status) === 'payable' ? setStage({ kind: 'payment', order }) : finish(order))}
          onMemberMismatch={onMemberMismatch}
        />
      );
    case 'payment':
      return <PaymentSection key={stage.order.orderId} client={client} clientKey={clientKey} order={stage.order} onFinished={finish} onEdit={restart} />;
    case 'result':
      return <OrderResult order={stage.order} onRestart={restart} />;
  }
}
