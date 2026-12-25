import { Navigate, Outlet, useLocation } from 'react-router';
import { DONATION_TEXT } from '../../features/donation/donationText';
import styles from './BroadcastListPage.module.css';

/**
 * 성공 Redirect의 쿼리(paymentKey 등)를 주소에서 지운다. RequireAuth 바깥에 두어 로그인 복귀 주소에도 남지 않게 한다.
 * 승인을 구현하는 DN-FE-02가 이 값을 어떻게 받을지 정하면서 대체한다.
 */
export function DropPaymentQuery() {
  const { pathname, search, hash } = useLocation();
  return search === '' && hash === '' ? <Outlet /> : <Navigate replace to={pathname} />;
}

/** 결제 성공 Redirect의 임시 화면(FE-D211 (2)). 결제 인증은 승인이 아니므로 완료로 보이지 않고 승인도 부르지 않는다. */
export function DonationSuccessPage() {
  return (
    <main className={styles.page}>
      <h1>{DONATION_TEXT.successTitle}</h1>
      <p role="status">{DONATION_TEXT.notCompleted}</p>
    </main>
  );
}
