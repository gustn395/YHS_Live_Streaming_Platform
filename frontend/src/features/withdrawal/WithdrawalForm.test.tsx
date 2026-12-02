import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { describe, expect, it, vi } from 'vitest';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import type { AuthState } from '../auth/authState';
import { createApiClient } from '../../shared/api/apiClient';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { server } from '../../test/msw/server';
import { WithdrawalForm } from './WithdrawalForm';
import { WITHDRAWAL_TEXT } from './withdrawalText';

// FE-T076·④ 보완 3: 화면이 그대로 있어도 요청을 시작한 세대가 지금 세대와 다르면 발급·탈퇴 응답을 반영하지 않는다.
const WITHDRAWAL_OTP = '*/api/v1/members/me/withdrawal/otp';
const WITHDRAWAL = '*/api/v1/members/me/withdrawal';

function contextValue(state: AuthState<unknown>, overrides: Partial<AuthContextValue> = {}): AuthContextValue {
  return {
    state,
    retry: vi.fn(),
    reportSessionEnd: vi.fn(() => false),
    completeLogin: vi.fn(() => false),
    logout: vi.fn(async () => 'busy' as const),
    completeSignOutAll: vi.fn(() => false),
    ...overrides,
  };
}

const authed = (epoch: number): AuthState<unknown> => ({ status: 'authenticated', epoch, principal: { memberId: 7, role: 'USER' } });

function gated<T>(make: () => T) {
  let release = () => undefined as void;
  const gate = new Promise<void>((resolve) => {
    release = resolve;
  });
  const calls = { count: 0 };
  const handler = async () => {
    calls.count += 1;
    await gate;
    return make();
  };
  return { handler, release, calls };
}

function renderForm(accountType: 'LOCAL' | 'GOOGLE', value: AuthContextValue) {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
  const client = createApiClient();
  client.attachAuthBridge(createFakeAuthBridge().bridge);
  const owner = { epoch: 1, memberId: 7 };
  const ui = (v: AuthContextValue) => (
    <AuthContext value={v}>
      <WithdrawalForm client={client} owner={owner} accountType={accountType} />
    </AuthContext>
  );
  const view = render(ui(value));
  return { rerender: (v: AuthContextValue) => view.rerender(ui(v)), user: userEvent.setup() };
}

const flush = () =>
  act(async () => {
    await new Promise((resolve) => setTimeout(resolve, 20));
  });

describe('WithdrawalForm: 이전 세대 응답 무시', () => {
  it('발급 요청 중 세대가 바뀌면 늦게 온 202를 반영하지 않는다', async () => {
    const issue = gated(() => HttpResponse.json({ otpExpiresAt: new Date(Date.now() + 300_000).toISOString() }, { status: 202 }));
    server.use(http.post(WITHDRAWAL_OTP, issue.handler));
    const { rerender, user } = renderForm('GOOGLE', contextValue(authed(1)));
    await user.click(screen.getByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.issueOtp }));
    expect(issue.calls.count).toBe(1);
    rerender(contextValue(authed(2)));
    issue.release();
    await flush();
    expect(screen.queryByRole('textbox', { name: WITHDRAWAL_TEXT.otpLabel })).toBeNull();
    expect(screen.queryByText(WITHDRAWAL_TEXT.issued)).toBeNull();
  });

  it('탈퇴 요청 중 세대가 바뀌면 늦게 온 204로 인증 전환을 부르지 않는다', async () => {
    const done = gated(() => new HttpResponse(null, { status: 204 }));
    server.use(http.post(WITHDRAWAL, done.handler));
    const completeSignOutAll = vi.fn(() => false);
    const { rerender, user } = renderForm('LOCAL', contextValue(authed(1), { completeSignOutAll }));
    await user.click(screen.getByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.type(screen.getByLabelText(WITHDRAWAL_TEXT.passwordLabel), 'current pass 1234');
    await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.submit }));
    rerender(contextValue(authed(2), { completeSignOutAll }));
    done.release();
    await flush();
    expect(completeSignOutAll).not.toHaveBeenCalled();
  });

  it('지금 인증 주체가 화면 주체와 다르면 보내지 않고 입력을 지운다', async () => {
    const calls = { count: 0 };
    server.use(
      http.post(WITHDRAWAL, () => {
        calls.count += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    const { rerender, user } = renderForm('LOCAL', contextValue(authed(1)));
    await user.click(screen.getByRole('checkbox', { name: WITHDRAWAL_TEXT.agree }));
    await user.type(screen.getByLabelText(WITHDRAWAL_TEXT.passwordLabel), 'current pass 1234');
    rerender(contextValue({ status: 'authenticated', epoch: 1, principal: { memberId: 8, role: 'USER' } }));
    await user.click(screen.getByRole('button', { name: WITHDRAWAL_TEXT.submit }));
    await flush();
    expect(calls.count).toBe(0);
    expect(screen.getByLabelText(WITHDRAWAL_TEXT.passwordLabel)).toHaveValue('');
  });
});
