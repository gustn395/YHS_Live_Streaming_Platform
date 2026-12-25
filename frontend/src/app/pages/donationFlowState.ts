import { createContext } from 'react';
import { useLocation, useNavigate, useOutletContext } from 'react-router';
import { principalMemberId } from '../../features/auth/memberAuthApi';
import { useAuth } from '../../features/auth/useAuth';
import type { DonationOrder, DonationPayment } from '../../features/donation/donationApi';
import type { DonationDraft } from '../../features/donation/DonationForm';
import { loadOrderMarks } from '../../features/donation/orderMarkStore';
import { mergeOrderMarks, NO_MARKS, readOrderMarks, type OrderMarks } from '../../features/donation/paymentReturn';

/** 인증 세대와 회원. 둘 중 하나라도 바뀌면 달라진다. */
export const donationSubject = (epoch: number, memberId: number | null) => `${epoch}:${memberId}`;

/** 지금 로그인한 회원. 로그인하지 않았거나 확인 전이면 null이다. */
export function useMemberId(): number | null {
  const { state } = useAuth();
  return state.status === 'authenticated' ? principalMemberId(state.principal) : null;
}

/** 지금 로그인한 회원의 {@link donationSubject}. */
export function useDonationSubject(): string {
  const memberId = useMemberId();
  return donationSubject(useAuth().state.epoch, memberId);
}

/** 지금 회원에게 남은 이 주문의 표시. 새로고침(history.state)과 재로그인(저장소, FE-D220) 뒤의 것을 합친다. */
export function useOrderMarks(orderId: string): OrderMarks {
  const { state } = useLocation();
  const memberId = useMemberId();
  return mergeOrderMarks(readOrderMarks(state, orderId), memberId === null ? NO_MARKS : loadOrderMarks(orderId, memberId));
}

/** 실패·결과 화면이 후원 화면에 넘기는 입력(FE-D211). subject({@link donationSubject})와 방송이 같을 때만 쓴다. */
export interface CarriedDraft extends DonationDraft {
  subject: string;
  broadcastId: number;
}

export interface DonationFlowContext {
  carried: CarriedDraft | null;
  carry: (draft: CarriedDraft) => void;
}

export const useDonationFlow = () => useOutletContext<DonationFlowContext>();

/** 끝난 주문의 내용으로 폼을 채워 후원 화면으로 간다(FE-D211). */
export function useDonationRestart(subject: string) {
  const { carry } = useDonationFlow();
  const navigate = useNavigate();
  return ({ broadcastId, amount, message }: DonationOrder) => {
    carry({ subject, broadcastId, amount, message });
    void navigate(`/app/broadcasts/${broadcastId}/donation`, { replace: true });
  };
}

/** 결제 성공 Redirect로 받은 값(FE-D215). */
export interface PaymentReturnAccess {
  /** 처음 부른 subject의 것이 되고, 다른 subject에는 주지 않는다. 같은 subject로 다시 불러도 결과가 같다. */
  claim: (subject: string) => DonationPayment | null;
  discard: () => void;
}
export const PaymentReturnContext = createContext<PaymentReturnAccess>({ claim: () => null, discard: () => undefined });
