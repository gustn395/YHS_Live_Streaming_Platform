import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient, type AuthBridge } from '../../shared/api/apiClient';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { server } from '../../test/msw/server';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { MemberProfileProvider } from '../profile/MemberProfileProvider';
import { PasswordChangeForm } from './PasswordChangeForm';
import { PASSWORD_TEXT } from './passwordText';

// FE-T066(보완): session-renewed·403 DISABLED의 세대 처리(FE-D047·FE-D057 (3)·FE-D066). 인증 상태는 세대 1, 회원 7.

const ME = '*/api/v1/members/me';
const CHANGE = '*/api/v1/members/me/password';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const CURRENT = '현재 비밀번호 1234';
const NEXT = '바꿀 새 비밀번호 99';
const profile = {
  memberId: 7,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname: '테스터',
  role: 'USER',
  accountStatus: 'ACTIVE',
};

function setup(options: { recover?: AuthBridge['recoverSession'] } = {}) {
  server.use(http.get(ME, () => HttpResponse.json(profile)));
  const client = createApiClient();
  client.attachAuthBridge(createFakeAuthBridge(options.recover === undefined ? {} : { recover: options.recover }).bridge);
  const reportSessionEnd = vi.fn(() => true);
  const onSuccess = vi.fn();
  const onNotAllowed = vi.fn();
  const auth: AuthContextValue = {
    state: { status: 'authenticated', epoch: 1, principal: { memberId: 7, role: 'USER' } },
    retry: () => undefined,
    completeLogin: () => false,
    logout: async () => 'busy',
    completeSignOutAll: () => false,
    reportSessionEnd,
  };
  const view = render(
    <AuthContext value={auth}>
      <MemberProfileProvider client={client}>
        <PasswordChangeForm client={client} username="tester01" onSuccess={onSuccess} onNotAllowed={onNotAllowed} />
      </MemberProfileProvider>
    </AuthContext>,
  );
  return { reportSessionEnd, onSuccess, user: userEvent.setup(), unmount: view.unmount };
}

async function fillAndSubmit(user: ReturnType<typeof userEvent.setup>) {
  await user.type(await screen.findByLabelText(PASSWORD_TEXT.currentPassword), CURRENT);
  await user.type(screen.getByLabelText(PASSWORD_TEXT.newPassword), NEXT);
  await user.type(screen.getByLabelText(PASSWORD_TEXT.newPasswordConfirm), NEXT);
  await user.click(screen.getByRole('button', { name: PASSWORD_TEXT.changeSubmit }));
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

describe('비밀번호 변경 세대 처리', () => {
  it('401 뒤 인증만 갱신되면(session-renewed) 다시 보내지 않고 재시도 안내, 입력 유지', async () => {
    let calls = 0;
    server.use(
      http.put(CHANGE, () => {
        calls += 1;
        return HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM });
      }),
    );
    const { user, onSuccess } = setup({ recover: async () => 'usable' });
    await fillAndSubmit(user);
    expect(await screen.findByText(PASSWORD_TEXT.renewed)).toBeInTheDocument();
    expect(calls).toBe(1);
    expect(screen.getByLabelText(PASSWORD_TEXT.currentPassword)).toHaveValue(CURRENT);
    expect(onSuccess).not.toHaveBeenCalled();
  });

  it('403 DISABLED는 요청을 시작한 세대로 세션 종료를 보고한다', async () => {
    server.use(http.put(CHANGE, () => HttpResponse.json({ status: 403, code: 'MEMBER_ACCOUNT_DISABLED' }, { status: 403, headers: PROBLEM })));
    const { user, reportSessionEnd } = setup();
    await fillAndSubmit(user);
    await waitFor(() => expect(reportSessionEnd).toHaveBeenCalledWith(1, 'accountDisabled'));
  });

  it('같은 세대여도 화면을 떠난 뒤 온 성공 응답으로는 onSuccess를 부르지 않는다', async () => {
    let release = () => undefined as void;
    const gate = new Promise<void>((resolve) => {
      release = resolve;
    });
    let calls = 0;
    server.use(
      http.put(CHANGE, async () => {
        calls += 1;
        await gate;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const { user, onSuccess, unmount } = setup();
    await fillAndSubmit(user);
    await waitFor(() => expect(calls).toBe(1));
    unmount();
    release();
    await new Promise((resolve) => setTimeout(resolve, 30));
    expect(onSuccess).not.toHaveBeenCalled();
  });

  it('204면 onSuccess를 한 번 부른다', async () => {
    server.use(http.put(CHANGE, () => new HttpResponse(null, { status: 204 })));
    const { user, onSuccess } = setup();
    await fillAndSubmit(user);
    await waitFor(() => expect(onSuccess).toHaveBeenCalledTimes(1));
  });
});
