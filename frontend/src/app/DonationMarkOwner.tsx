import { useEffect } from 'react';
import { keepOrderMarksOf } from '../features/donation/orderMarkStore';
import { useMemberId } from './pages/donationFlowState';

/**
 * 로그인한 회원이 정해질 때마다 이전 회원의 후원 주문 표시를 지운다(FE-D220). Google 로그인은 /app으로 돌아와 결과 화면을 거치지 않을 수
 * 있어 앱 전체에 둔다.
 */
export function DonationMarkOwner() {
  const memberId = useMemberId();
  useEffect(() => {
    if (memberId !== null) keepOrderMarksOf(memberId);
  }, [memberId]);
  return null;
}
