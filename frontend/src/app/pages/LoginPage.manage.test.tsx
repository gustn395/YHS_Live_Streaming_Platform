import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { AuthContext } from '../../features/auth/authContext';
import type { AuthState } from '../../features/auth/authState';
import { replaceDocument } from '../../features/auth/managePath';
import { appRoutes } from '../router';

vi.mock('../../features/auth/managePath', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../features/auth/managePath')>()),
  replaceDocument: vi.fn(),
}));

const CONTINUE = '관리 화면으로 계속';
const PRINCIPAL = { memberId: 7, role: 'USER', accessTokenExpiresAt: '2099-01-01T00:15:00Z' };

function renderLogin(url: string, state: AuthState<unknown>) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [url] });
  render(
    <AuthContext
      value={{ state, retry: vi.fn(), reportSessionEnd: vi.fn(() => false), completeLogin: vi.fn(() => true), logout: vi.fn(async () => 'busy' as const), completeSignOutAll: vi.fn(() => false) }}
    >
      <RouterProvider router={router} />
    </AuthContext>,
  );
  return router;
}

const authenticated = { status: 'authenticated', epoch: 1, principal: PRINCIPAL } as AuthState<unknown>;

// FE-T079(FE-D089 (2)): 세션이 회복된 로그인 화면은 자동 이동 없이 버튼으로만 관리 화면에 간다
describe('로그인 화면 — 관리 화면으로 계속', () => {
  beforeEach(() => {
    vi.mocked(replaceDocument).mockClear();
  });

  it('인증됨이고 from이 관리 화면이면 버튼만 보이고, 누르면 문서 이동한다', async () => {
    renderLogin('/login?from=%2Fmanage%3Fresult%3Dsaved', authenticated);
    const button = await screen.findByRole('button', { name: CONTINUE });
    expect(replaceDocument).not.toHaveBeenCalled();
    await userEvent.setup().click(button);
    expect(replaceDocument).toHaveBeenCalledTimes(1);
    expect(replaceDocument).toHaveBeenCalledWith('/manage?result=saved');
  });

  it('인증 초기화 중에는 버튼을 보이지 않는다', async () => {
    renderLogin('/login?from=%2Fmanage', { status: 'initializing', epoch: 0, initError: null } as AuthState<unknown>);
    await screen.findByRole('heading', { name: '로그인' });
    expect(screen.queryByRole('button', { name: CONTINUE })).not.toBeInTheDocument();
  });

  it('미인증이면 버튼 없이 기존 로그인 폼을 보인다', async () => {
    renderLogin('/login?from=%2Fmanage', { status: 'unauthenticated', epoch: 0, reason: 'initial' } as AuthState<unknown>);
    expect(await screen.findByLabelText('아이디', { selector: 'input' })).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: CONTINUE })).not.toBeInTheDocument();
  });

  it('from이 관리 화면이 아니면(/app, /management) 버튼을 보이지 않는다', async () => {
    for (const from of ['%2Fapp', '%2Fmanagement']) {
      const { unmount } = render(<></>);
      unmount();
      renderLogin(`/login?from=${from}`, authenticated);
      await screen.findByRole('heading', { name: '로그인' });
      expect(screen.queryByRole('button', { name: CONTINUE })).not.toBeInTheDocument();
      document.body.innerHTML = '';
    }
    expect(replaceDocument).not.toHaveBeenCalled();
  });
});
