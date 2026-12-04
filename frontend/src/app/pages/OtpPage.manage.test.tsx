import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthContext } from '../../features/auth/authContext';
import { replaceDocument } from '../../features/auth/managePath';
import { server } from '../../test/msw/server';
import { appRoutes } from '../router';

vi.mock('../../features/auth/managePath', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../features/auth/managePath')>()),
  replaceDocument: vi.fn(),
}));

const SUCCESS = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2099-01-01T00:15:00Z' };

function renderOtp(from: string) {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
  server.use(http.post('*/api/v1/auth/otp/verify', () => HttpResponse.json(SUCCESS)));
  const router = createMemoryRouter(appRoutes, { initialEntries: [{ pathname: '/login/otp', state: { from } }] });
  render(
    <AuthContext
      value={{ state: { status: 'unauthenticated', epoch: 0, reason: 'initial' }, retry: vi.fn(), reportSessionEnd: vi.fn(() => false), completeLogin: vi.fn(() => true), logout: vi.fn(async () => 'busy' as const), completeSignOutAll: vi.fn(() => false) }}
    >
      <RouterProvider router={router} />
    </AuthContext>,
  );
  return router;
}

async function verify() {
  const user = userEvent.setup();
  await user.type(screen.getByLabelText('인증 번호', { selector: 'input' }), '0420');
  await user.click(screen.getByRole('button', { name: '확인' }));
}

// FE-T078(FE-D089 (1)): 로그인 성공 뒤 관리 화면(JSP)은 문서 이동(replace), 그 밖은 기존 router 이동(FE-D036)
describe('OTP 성공 뒤 관리 화면 이동', () => {
  beforeEach(() => {
    vi.mocked(replaceDocument).mockClear();
  });

  it('from이 관리 화면 경로면 쿼리까지 그대로 문서 이동하고 router로는 이동하지 않는다', async () => {
    const router = renderOtp('/manage/broadcasts?page=2');
    await verify();
    await waitFor(() => expect(replaceDocument).toHaveBeenCalledTimes(1));
    expect(replaceDocument).toHaveBeenCalledWith('/manage/broadcasts?page=2');
    expect(router.state.location.pathname).toBe('/login/otp');
  });

  it('접두어만 같은 경로(/management)는 기존처럼 router로 이동한다', async () => {
    const router = renderOtp('/management');
    await verify();
    await waitFor(() => expect(router.state.location.pathname).toBe('/management'));
    expect(replaceDocument).not.toHaveBeenCalled();
  });

  it('안전하지 않은 from(//manage)은 FE-D012대로 "/"로 보내고 문서 이동하지 않는다', async () => {
    const router = renderOtp('//manage');
    await verify();
    await waitFor(() => expect(router.state.location.pathname).not.toBe('/login/otp'));
    expect(replaceDocument).not.toHaveBeenCalled();
  });
});
