import { useOutletContext } from 'react-router';
import type { DonationDraft } from '../../features/donation/DonationForm';

/** 인증 세대와 회원. 둘 중 하나라도 바뀌면 달라진다. */
export const donationSubject = (epoch: number, memberId: number | null) => `${epoch}:${memberId}`;

/** 실패 화면이 후원 화면에 넘기는 입력(FE-D211). subject({@link donationSubject})와 방송이 같을 때만 쓴다. */
export interface CarriedDraft extends DonationDraft {
  subject: string;
  broadcastId: number;
}

export interface DonationFlowContext {
  carried: CarriedDraft | null;
  carry: (draft: CarriedDraft) => void;
}

export const useDonationFlow = () => useOutletContext<DonationFlowContext>();
