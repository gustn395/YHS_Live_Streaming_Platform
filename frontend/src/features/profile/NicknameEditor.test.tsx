import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { server } from '../../test/msw/server';
import { createApiClient, type AuthBridge } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { MESSAGES as SIGNUP_MESSAGES } from '../signup/signupValidation';
import { MemberProfileProvider } from './MemberProfileProvider';
import { NicknameEditor } from './NicknameEditor';
import { PROFILE_TEXT } from './profileText';
import { useMemberProfile } from './useMemberProfile';

// FE-T056(수정 흐름)·FE-T057(PATCH 오류 분류). 인증 상태는 세대 1, 회원 7로 고정한다.

const ME = '*/api/v1/members/me';
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const body = (nickname: string, memberId = 7) => ({
  memberId,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname,
  role: 'USER',
  accountStatus: 'ACTIVE',
});

function hold() {
  let open = () => undefined as void;
  const wait = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { wait, open: () => open() };
}

/** 같은 공유 프로필을 보는 다른 소비자(Header 역할). */
function SharedNickname() {
  const { profile } = useMemberProfile();
  return <p data-testid="shared">{profile?.nickname ?? '-'}</p>;
}

function setup(options: { recover?: AuthBridge['recoverSession']; lock?: NonNullable<AuthBridge['runWithAuthLock']> } = {}) {
  const counts = { get: 0, patch: 0, bodies: [] as unknown[] };
  server.use(
    http.get(ME, () => {
      counts.get += 1;
      return HttpResponse.json(body('테스터'));
    }),
  );
  const client = createApiClient();
  client.attachAuthBridge(
    createFakeAuthBridge({
      ...(options.recover === undefined ? {} : { recover: options.recover }),
      ...(options.lock === undefined ? {} : { lock: options.lock }),
    }).bridge,
  );
  const reportSessionEnd = vi.fn(() => true);
  const auth: AuthContextValue = {
    state: { status: 'authenticated', epoch: 1, principal: { memberId: 7, role: 'USER' } },
    retry: () => undefined,
    completeLogin: () => false,
    logout: async () => 'busy',
    completeSignOutAll: () => false,
    reportSessionEnd,
  };
  render(
    <AuthContext value={auth}>
      <MemberProfileProvider client={client}>
        <SharedNickname />
        <NicknameEditor client={client} />
      </MemberProfileProvider>
    </AuthContext>,
  );
  return { counts, reportSessionEnd, user: userEvent.setup() };
}

function patchWith(counts: { patch: number; bodies: unknown[] }, respond: () => Response | Promise<Response>) {
  server.use(
    http.patch(ME, async ({ request }) => {
      counts.patch += 1;
      counts.bodies.push(await request.json());
      return respond();
    }),
  );
}

const input = () => screen.getByRole('textbox', { name: PROFILE_TEXT.nickname });
const saveButton = () => screen.getByRole('button', { name: PROFILE_TEXT.save });
const cancelButton = () => screen.getByRole('button', { name: PROFILE_TEXT.cancel });

async function startEdit(user: ReturnType<typeof userEvent.setup>) {
  await user.click(await screen.findByRole('button', { name: PROFILE_TEXT.edit }));
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t1; path=/';
});

describe('닉네임 수정 흐름(FE-T056)', () => {
  it('수정을 누르면 현재 닉네임이 든 입력 칸이 열리고, 정규화 값이 같으면 저장할 수 없다', async () => {
    const { counts, user } = setup();
    await startEdit(user);
    expect(input()).toHaveValue('테스터');
    expect(saveButton()).toBeDisabled();
    await user.clear(input());
    await user.type(input(), '  테스터 ');
    expect(saveButton()).toBeDisabled();
    expect(counts.patch).toBe(0);
  });

  it('가입 화면과 같은 검증에 걸리면 요청을 보내지 않고 칸 옆에 알린다', async () => {
    const { counts, user } = setup();
    await startEdit(user);
    await user.clear(input());
    await user.type(input(), 'a');
    await user.click(saveButton());
    expect(screen.getByText(SIGNUP_MESSAGES.nicknamePattern)).toBeInTheDocument();
    expect(input()).toHaveFocus(); // 제출 실패 시 오류 필드로 포커스(FE-D028)
    expect(input()).toHaveAccessibleDescription(SIGNUP_MESSAGES.nicknamePattern);
    expect(counts.patch).toBe(0);
  });

  it('저장 중에는 저장·취소를 막고, 성공하면 응답으로 공유 프로필을 바꾸며 GET을 다시 부르지 않는다', async () => {
    const { counts, user } = setup();
    const held = hold();
    patchWith(counts, async () => {
      await held.wait;
      return HttpResponse.json(body('새이름'));
    });
    await startEdit(user);
    await user.clear(input());
    await user.type(input(), ' 새이름 ');
    await user.click(saveButton());
    expect(saveButton()).toBeDisabled();
    expect(cancelButton()).toBeDisabled();
    // 저장 중에는 제출값이 바뀌지 않게 입력을 막는다(서버 필드 오류가 다른 값에 붙지 않게, CR1)
    await user.type(input(), '추가');
    expect(input()).toHaveValue(' 새이름 ');
    await user.click(saveButton());
    held.open();
    await waitFor(() => expect(screen.getByRole('status')).toHaveTextContent(PROFILE_TEXT.saved));
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(screen.getByTestId('shared')).toHaveTextContent('새이름');
    expect(counts.patch).toBe(1);
    expect(counts.bodies).toEqual([{ nickname: '새이름' }]);
    expect(counts.get).toBe(1);
  });

  it('취소하면 기존 닉네임을 유지한다', async () => {
    const { counts, user } = setup();
    await startEdit(user);
    await user.clear(input());
    await user.type(input(), '바꿀이름');
    await user.click(cancelButton());
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(screen.getByTestId('shared')).toHaveTextContent('테스터');
    expect(counts.patch).toBe(0);
  });
});

describe('PATCH 오류(FE-T057)', () => {
  async function saveNew(user: ReturnType<typeof userEvent.setup>, value = '새이름') {
    await startEdit(user);
    await user.clear(input());
    await user.type(input(), value);
    await user.click(saveButton());
  }

  it('400 필드 오류는 입력값을 유지하고 칸 옆에 서버 문구를 보인다', async () => {
    const { counts, user } = setup();
    patchWith(counts, () =>
      HttpResponse.json(
        { status: 400, code: 'COMMON_INVALID_INPUT', errors: [{ field: 'nickname', message: '닉네임 형식이 올바르지 않습니다.' }] },
        { status: 400, headers: PROBLEM },
      ),
    );
    await saveNew(user);
    expect(await screen.findByText('닉네임 형식이 올바르지 않습니다.')).toBeInTheDocument();
    expect(input()).toHaveValue('새이름');
    expect(input()).toHaveFocus();
  });

  it.each([
    ['network', () => HttpResponse.error()],
    ['2xx 형식 오류', () => HttpResponse.json({ memberId: 7, nickname: 3 })],
  ])('%s는 결과 불명으로 안내하고 공유 프로필을 바꾸지 않으며 자동으로 다시 보내지 않는다', async (_name, respond) => {
    const { counts, user } = setup();
    patchWith(counts, respond);
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.unknown);
    expect(input()).toHaveValue('새이름');
    expect(screen.getByTestId('shared')).toHaveTextContent('테스터');
    expect(counts.patch).toBe(1);
    expect(counts.get).toBe(1);
    // 사용자가 다시 저장하면 같은 정규화 값을 보낸다(멱등 조건, FE-D058 (4))
    patchWith(counts, () => HttpResponse.json(body('새이름')));
    await user.click(saveButton());
    await waitFor(() => expect(screen.getByTestId('shared')).toHaveTextContent('새이름'));
    expect(counts.bodies).toEqual([{ nickname: '새이름' }, { nickname: '새이름' }]);
  });

  it.each([
    ['503', 503, 'AUTH_SESSION_STORE_UNAVAILABLE'],
    ['500', 500, 'COMMON_INTERNAL_ERROR'],
  ])('%s는 반영되지 않았다고 단정하지 않는 안내를 보이고 입력값을 유지한다', async (_name, status, code) => {
    const { counts, user } = setup();
    patchWith(counts, () => HttpResponse.json({ status, code }, { status, headers: PROBLEM }));
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.serverError);
    expect(input()).toHaveValue('새이름');
    expect(counts.patch).toBe(1);
  });

  it('CSRF 403은 다시 저장하도록 안내하고 자동으로 다시 보내지 않는다', async () => {
    const { counts, user } = setup();
    patchWith(counts, () => HttpResponse.json({ status: 403, code: 'AUTH_CSRF_INVALID' }, { status: 403, headers: PROBLEM }));
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.csrfRetry);
    expect(counts.patch).toBe(1);
  });

  it('401 뒤 인증을 갱신해도 PATCH를 다시 보내지 않고 다시 저장하도록 안내한다', async () => {
    const { counts, user } = setup({ recover: async () => 'usable' });
    patchWith(counts, () => HttpResponse.json({ status: 401, code: 'AUTH_UNAUTHENTICATED' }, { status: 401, headers: PROBLEM }));
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.renewed);
    expect(counts.patch).toBe(1);
    expect(input()).toHaveValue('새이름');
  });

  it('403 MEMBER_ACCOUNT_DISABLED는 시작 세대로 계정 사용 중지를 보고한다', async () => {
    const { counts, user, reportSessionEnd } = setup();
    patchWith(counts, () => HttpResponse.json({ status: 403, code: 'MEMBER_ACCOUNT_DISABLED' }, { status: 403, headers: PROBLEM }));
    await saveNew(user);
    await waitFor(() => expect(reportSessionEnd).toHaveBeenCalledWith(1, 'accountDisabled'));
  });

  it('잠금 대기 초과(전송 전 실패)는 저장하지 못했다고 안내하고 PATCH를 보내지 않는다', async () => {
    let lockCalls = 0;
    const { counts, user } = setup({
      lock: async <T,>(send: (lockSignal: AbortSignal | undefined) => Promise<T>) => {
        lockCalls += 1;
        // 첫 호출은 프로필 조회라 통과시키고, 그다음(PATCH)은 대기 초과로 끝낸다
        if (lockCalls === 1) return send(new AbortController().signal);
        throw new ApiError({ kind: 'timeout' }, { beforeSend: true });
      },
    });
    patchWith(counts, () => HttpResponse.json(body('새이름')));
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.rejected);
    expect(counts.patch).toBe(0);
    expect(input()).toHaveValue('새이름');
  });

  it('전송을 시작한 뒤 보유 상한으로 끊기면 결과 불명으로 안내한다', async () => {
    let lockCalls = 0;
    const { counts, user } = setup({
      lock: async <T,>(send: (lockSignal: AbortSignal | undefined) => Promise<T>) => {
        lockCalls += 1;
        const hold = new AbortController();
        if (lockCalls > 1) setTimeout(() => hold.abort(new DOMException('hold timeout', 'TimeoutError')), 30);
        return send(hold.signal);
      },
    });
    patchWith(counts, async () => {
      await new Promise((resolve) => setTimeout(resolve, 300));
      return HttpResponse.json(body('새이름'));
    });
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.unknown);
    expect(counts.patch).toBe(1);
    expect(screen.getByTestId('shared')).toHaveTextContent('테스터');
  });

  it('응답의 memberId가 다르면 재인증 필요를 보고하고 공유 프로필을 바꾸지 않는다', async () => {
    const { counts, user, reportSessionEnd } = setup();
    patchWith(counts, () => HttpResponse.json(body('다른회원', 8)));
    await saveNew(user);
    await waitFor(() => expect(reportSessionEnd).toHaveBeenCalledWith(1, 'reauthRequired'));
    expect(screen.getByTestId('shared')).toHaveTextContent('테스터');
  });
});
