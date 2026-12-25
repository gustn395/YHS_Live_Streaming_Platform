import { useState } from 'react';
import { Outlet } from 'react-router';
import type { CarriedDraft, DonationFlowContext } from './donationFlowState';

/**
 * 후원 화면과 실패 화면의 공통 부모. 다시 후원할 입력을 화면 메모리로만 넘긴다(FE-D211). RequireAuth 아래라 로그아웃하면 함께 사라진다.
 */
export function DonationFlow() {
  const [carried, carry] = useState<CarriedDraft | null>(null);
  return <Outlet context={{ carried, carry } satisfies DonationFlowContext} />;
}
