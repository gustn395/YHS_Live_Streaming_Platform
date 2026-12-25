import { useCallback, useLayoutEffect, useMemo, useRef } from 'react';
import { Outlet, useLocation, useMatch, useNavigate } from 'react-router';
import type { DonationPayment } from '../../features/donation/donationApi';
import { saveOrderMarks } from '../../features/donation/orderMarkStore';
import { NO_MARKS, orderMarkState, readPaymentReturn } from '../../features/donation/paymentReturn';
import { PaymentReturnContext, useMemberId } from './donationFlowState';

/**
 * 결제 성공 Redirect의 값을 화면 메모리로 옮기고 주소에서 지운다(FE-D215 (1)). RequireAuth 바깥에 두어 로그인 복귀 주소에도 남지 않게
 * 한다. 주문과 맞지 않는 값은 버리고 불일치 표시만 남긴다(FE-D218, FE-D220). 결제 정보는 처음 확인한 인증 세대와 회원에게만 주고,
 * 로그인으로 이동하거나 성공 화면을 떠나면 버린다.
 */
export function DonationReturn() {
  const { pathname, search, hash } = useLocation();
  const orderId = useMatch('/app/donations/:orderId/success')?.params.orderId;
  const navigate = useNavigate();
  const memberId = useMemberId();
  const held = useRef<{ payment: DonationPayment; subject: string | null } | null>(null);
  const dirty = orderId !== undefined && (search !== '' || hash !== '');

  useLayoutEffect(() => {
    if (orderId === undefined) held.current = null;
    if (orderId === undefined || !dirty) return;
    const received = readPaymentReturn(orderId, new URLSearchParams(search));
    held.current = received.kind === 'payment' ? { payment: { paymentKey: received.paymentKey, amount: received.amount }, subject: null } : null;
    const mismatch = received.kind === 'mismatch';
    // 앞서 받은 202 표시는 저장소에 그대로 남는다(FE-D221)
    if (mismatch) saveOrderMarks(orderId, memberId, { mismatch });
    void navigate(pathname, { replace: true, state: orderMarkState(orderId, { ...NO_MARKS, mismatch }) });
  }, [orderId, dirty, search, pathname, navigate, memberId]);

  const claim = useCallback((subject: string): DonationPayment | null => {
    if (held.current !== null && held.current.subject !== null && held.current.subject !== subject) held.current = null;
    if (held.current === null) return null;
    held.current.subject = subject;
    return held.current.payment;
  }, []);
  const discard = useCallback(() => {
    held.current = null;
  }, []);
  const context = useMemo(() => ({ claim, discard }), [claim, discard]);

  return <PaymentReturnContext value={context}>{dirty ? null : <Outlet />}</PaymentReturnContext>;
}
