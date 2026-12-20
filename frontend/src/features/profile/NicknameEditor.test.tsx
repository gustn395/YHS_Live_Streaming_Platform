import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { server } from '../../test/msw/server';
import { createApiClient, type AuthBridge } from '../../shared/api/apiClient';
import { ApiError } from '../../shared/api/apiError';
import { createFakeAuthBridge } from '../../test/fakeAuthBridge';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { MESSAGES as SIGNUP_MESSAGES } from '../signup/signupValidation';
import { MemberProfileContext, type MemberProfileContextValue } from './memberProfileContext';
import { MemberProfileProvider } from './MemberProfileProvider';
import { NicknameEditor } from './NicknameEditor';
import { PROFILE_TEXT } from './profileText';
import { useMemberProfile } from './useMemberProfile';

// FE-T056(수정 흐름)·FE-T057(PATCH 오류 분류)·FE-T119(예상 memberId 전송·불일치 처리, FE-D200). 인증 상태는 세대 1, 회원 7에서 시작한다.
// 저장 중 로그아웃 뒤 늦은 성공 응답을 버리는 것은 AppLayout.test.tsx(FE-T059)가 본다.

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

/** 인증된 상태의 인증 Context 값(세대·회원). */
function authValue(principal: { epoch: number; memberId: number }, reportSessionEnd: AuthContextValue['reportSessionEnd']): AuthContextValue {
  return {
    state: { status: 'authenticated', epoch: principal.epoch, principal: { memberId: principal.memberId, role: 'USER' } },
    retry: () => undefined,
    completeLogin: () => false,
    logout: async () => 'busy',
    completeSignOutAll: () => false,
    reportSessionEnd,
  };
}

/** 늦게 끝나는 응답·Effect가 반영될 시간을 준다. */
const settle = () => act(() => new Promise((resolve) => setTimeout(resolve, 20)));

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
  const auth = (epoch: number, memberId: number) => authValue({ epoch, memberId }, reportSessionEnd);
  const ui = (value: AuthContextValue) => (
    <AuthContext value={value}>
      <MemberProfileProvider client={client}>
        <SharedNickname />
        <NicknameEditor client={client} />
      </MemberProfileProvider>
    </AuthContext>
  );
  const view = render(ui(auth(1, 7)));
  /** 인증 상태만 바꾼다(다른 탭의 로그인 등으로 세대·회원이 바뀐 경우). */
  const changeAuth = (epoch: number, memberId: number) => view.rerender(ui(auth(epoch, memberId)));
  return { counts, reportSessionEnd, changeAuth, user: userEvent.setup() };
}

/**
 * 프로필 Context를 고정해 화면 주체(세대 1·회원 7)와 지금 인증 주체가 다른 순간을 만든다.
 * 실제 화면은 주체가 바뀌면 다시 그려지지만, 그 전에 실행된 제출도 보내지 않아야 한다(FE-T119 (2)).
 */
function setupStaleScreen(now: { epoch: number; memberId: number }) {
  const counts = { patch: 0 };
  server.use(
    http.patch(ME, () => {
      counts.patch += 1;
      return HttpResponse.json(body('새이름'));
    }),
  );
  const client = createApiClient();
  client.attachAuthBridge(createFakeAuthBridge().bridge);
  const reportSessionEnd = vi.fn(() => true);
  const owner = { epoch: 1, memberId: 7 };
  const profile: MemberProfileContextValue = {
    status: 'ready',
    profile: { ...body('테스터'), accountType: 'LOCAL', accountStatus: 'ACTIVE' },
    owner,
    retry: () => undefined,
    replaceProfile: vi.fn(() => true),
  };
  render(
    <AuthContext value={authValue(now, reportSessionEnd)}>
      <MemberProfileContext value={profile}>
        <NicknameEditor client={client} />
      </MemberProfileContext>
    </AuthContext>,
  );
  return { counts, reportSessionEnd, profile, user: userEvent.setup() };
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

/** 수정을 열고 새 값을 넣어 저장한다. */
async function saveNew(user: ReturnType<typeof userEvent.setup>, value = '새이름') {
  await startEdit(user);
  await user.clear(input());
  await user.type(input(), value);
  await user.click(saveButton());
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
    // 화면 주체의 회원 ID를 싣고, 저장 직전에 /me를 다시 보내지 않는다(FE-T119 (1))
    expect(counts.bodies).toEqual([{ nickname: '새이름', expectedMemberId: 7 }]);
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
    expect(counts.bodies).toEqual([
      { nickname: '새이름', expectedMemberId: 7 },
      { nickname: '새이름', expectedMemberId: 7 },
    ]);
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
    // 옛 Backend의 사후 탐지: 다른 회원의 닉네임이 이미 바뀌었을 수 있어 변경되지 않았다고 안내하지 않는다(FE-T119 (5))
    expect(screen.queryByRole('alert')).toBeNull();
  });
});

describe('예상 memberId 불일치(FE-T119)', () => {
  const problem = (status: number, code?: string) => () =>
    HttpResponse.json(code === undefined ? { status } : { status, code }, { status, headers: PROBLEM });

  it.each([
    ['회원은 같고 세대가 다르면', { epoch: 2, memberId: 7 }],
    ['세대는 같고 회원이 다르면', { epoch: 1, memberId: 8 }],
  ])('%s 보내지 않는다 (2)', async (_name, now) => {
    const { counts, reportSessionEnd, profile, user } = setupStaleScreen(now);
    await saveNew(user);
    await settle();
    expect(counts.patch).toBe(0);
    expect(reportSessionEnd).not.toHaveBeenCalled();
    expect(profile.replaceProfile).not.toHaveBeenCalled();
  });

  it('409 MEMBER_EXPECTED_MEMBER_MISMATCH면 시작 세대로 재인증 필요만 보고하고 안내·추가 요청이 없다 (3)', async () => {
    const { counts, user, reportSessionEnd } = setup();
    patchWith(counts, problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH'));
    await saveNew(user);
    await waitFor(() => expect(reportSessionEnd).toHaveBeenCalledWith(1, 'reauthRequired'));
    expect(reportSessionEnd).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('alert')).toBeNull();
    expect(screen.getByTestId('shared')).toHaveTextContent('테스터');
    expect(counts.patch).toBe(1);
    expect(counts.get).toBe(1);
  });

  it.each([
    ['다른 코드의 409', problem(409, 'MEMBER_NICKNAME_CONFLICT')],
    ['코드 없는 409', problem(409)],
    ['같은 코드의 400', problem(400, 'MEMBER_EXPECTED_MEMBER_MISMATCH')],
    ['같은 코드의 403', problem(403, 'MEMBER_EXPECTED_MEMBER_MISMATCH')],
  ])('%s는 회원 불일치로 처리하지 않고 기존 흐름대로 저장하지 못했다고 안내한다 (4)', async (_name, respond) => {
    const { counts, user, reportSessionEnd } = setup();
    patchWith(counts, respond);
    await saveNew(user);
    expect(await screen.findByRole('alert')).toHaveTextContent(PROFILE_TEXT.rejected);
    expect(reportSessionEnd).not.toHaveBeenCalled();
    expect(input()).toHaveValue('새이름');
  });

  it('저장 중 세대가 바뀌면 늦게 온 409로 재인증 보고·안내를 하지 않는다', async () => {
    const { counts, user, reportSessionEnd, changeAuth } = setup();
    const held = hold();
    patchWith(counts, async () => {
      await held.wait;
      return problem(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH')();
    });
    await saveNew(user);
    // 요청이 대역 서버에 도착해 응답을 기다리는 중에 세대가 바뀐다
    await waitFor(() => expect(counts.patch).toBe(1));
    changeAuth(2, 7);
    // 새 주체의 프로필을 다시 받아 편집기가 다시 그려졌고, 이전 요청은 아직 저장 중이다
    await waitFor(() => expect(counts.get).toBe(2));
    expect(await screen.findByRole('button', { name: PROFILE_TEXT.cancel })).toBeDisabled();
    held.open();
    // 완료 신호: 응답 처리 경로(catch → finally)가 끝나야 저장 중 상태가 풀려 취소가 다시 켜진다. 그 뒤에 부재를 단언한다.
    // 전제: setup은 편집기에 key를 주지 않아 세대가 바뀌어도 편집기가 다시 만들어지지 않는다(ownerRef가 null이 아니어야 finally가 저장 중을 푼다)
    await waitFor(() => expect(cancelButton()).toBeEnabled());
    expect(counts.patch).toBe(1);
    expect(reportSessionEnd).not.toHaveBeenCalled();
    expect(screen.queryByRole('alert')).toBeNull();
  });
});
