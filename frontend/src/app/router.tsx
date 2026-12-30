import { createBrowserRouter, Outlet, type RouteObject } from 'react-router';
import { RedirectIfAuthenticated } from '../features/auth/RedirectIfAuthenticated';
import { RequireAuth } from '../features/auth/RequireAuth';
import { AppLayout } from './layout/AppLayout';
import { BroadcastDetailPage } from './pages/BroadcastDetailPage';
import { BroadcastListPage } from './pages/BroadcastListPage';
import { DonationFailPage } from './pages/DonationFailPage';
import { DonationFlow } from './pages/DonationFlow';
import { DonationPage } from './pages/DonationPage';
import { DonationReturn } from './pages/DonationReturn';
import { DonationSuccessPage } from './pages/DonationSuccessPage';
import { LoginPage } from './pages/LoginPage';
import { MyInfoPage } from './pages/MyInfoPage';
import { OtpPage } from './pages/OtpPage';
import { PasswordChangePage } from './pages/PasswordChangePage';
import { PasswordResetPage } from './pages/PasswordResetPage';
import { PasswordResetRequestPage } from './pages/PasswordResetRequestPage';
import { RecordingDetailPage } from './pages/RecordingDetailPage';
import { RecordingListPage } from './pages/RecordingListPage';
import { RouteError } from './pages/RouteError';
import { SignupCompletePage } from './pages/SignupCompletePage';
import { SignupPage } from './pages/SignupPage';
import { StudioPage } from './pages/StudioPage';
import { WithdrawalPage } from './pages/WithdrawalPage';
import { Forbidden, NotFound, ProtectedHome, PublicHome } from './pages/SimplePages';

/** React Router data 모드 경로(FE-D012). 공개 경로와 인증 필요 경로(RequireAuth 아래)를 나눈다. */
export const appRoutes: RouteObject[] = [
  {
    path: '/',
    element: <Outlet />,
    errorElement: <RouteError />,
    children: [
      // 공개 레이아웃: 인증 없이 보는 화면
      {
        element: <Outlet />,
        children: [
          { index: true, element: <PublicHome /> },
          // 로그인·OTP(FE-D034~FE-D038). OTP 화면은 일반 로그인과 Google 로그인(Backend 302)이 함께 쓴다
          { path: 'login', element: <LoginPage /> },
          { path: 'login/otp', element: <OtpPage /> },
          // 공개 경로다. 인증된 사용자는 /app으로 보낸다(FE-D053)
          { path: 'signup', element: <RedirectIfAuthenticated><SignupPage /></RedirectIfAuthenticated> },
          { path: 'signup/complete', element: <RedirectIfAuthenticated><SignupCompletePage /></RedirectIfAuthenticated> },
          // 비밀번호 재설정(FE-D063). 인증 상태와 관계없이 보인다. 확정 화면 경로는 메일 링크 형식(MB-D034)과 같다
          { path: 'password-reset/request', element: <PasswordResetRequestPage /> },
          { path: 'password-reset', element: <PasswordResetPage /> },
          // 공개 방송 목록(FE-D093). 비로그인으로 보고 인증 초기화를 기다리지 않는다
          { path: 'broadcasts', element: <BroadcastListPage /> },
          // 공개 방송 상세(FE-D101). 목록과 같이 인증 초기화를 기다리지 않는다
          { path: 'broadcasts/:id', element: <BroadcastDetailPage /> },
          // 공개 다시보기(FE-D247). 방송 목록·상세와 같이 인증 초기화를 기다리지 않는다
          { path: 'recordings', element: <RecordingListPage /> },
          { path: 'recordings/:id', element: <RecordingDetailPage /> },
          { path: 'forbidden', element: <Forbidden /> },
        ],
      },
      // 인증 필요 레이아웃: 앱 레이아웃(Header·공유 회원 프로필) 아래에 둔다(FE-D055)
      {
        element: <RequireAuth />,
        children: [
          {
            element: <AppLayout />,
            children: [
              { path: 'app', element: <ProtectedHome /> },
              { path: 'app/me', element: <MyInfoPage /> },
              // 방송 스튜디오(FE-D113)
              { path: 'app/broadcasts/:id/studio', element: <StudioPage /> },
              { path: 'app/me/password', element: <PasswordChangePage /> },
              { path: 'app/me/withdrawal', element: <WithdrawalPage /> },
            ],
          },
        ],
      },
      // 후원(FE-D206): 작은 창으로 여는 화면이라 앱 레이아웃을 쓰지 않는다. 결제 성공 Redirect의 paymentKey는 로그인 확인보다 먼저
      // 주소에서 지운다(FE-D215)
      {
        element: <DonationReturn />,
        children: [
          {
            element: <RequireAuth />,
            children: [
              {
                element: <DonationFlow />,
                children: [
                  { path: 'app/broadcasts/:id/donation', element: <DonationPage /> },
                  { path: 'app/donations/:orderId/fail', element: <DonationFailPage /> },
                  { path: 'app/donations/:orderId/success', element: <DonationSuccessPage /> },
                ],
              },
            ],
          },
        ],
      },
      { path: '*', element: <NotFound /> },
    ],
  },
];

export function createAppRouter() {
  return createBrowserRouter(appRoutes);
}
