import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, expect, it, vi } from 'vitest';
import { AUTH_CHANNEL_NAME } from '../../features/auth/authChannel';
import { REAUTH_KEY } from '../../features/auth/authMarkers';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { CHAT_TEXT } from '../../features/chat/chatText';
import { COMMENT_TEXT as T } from '../../features/comment/commentText';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { FakeWebSocket } from '../../test/fakeStompSocket';
import { server } from '../../test/msw/server';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T114: 댓글 작성의 회원 불일치(FE-D189, FE-D190). 실제 인증 Provider·공통 Client·방송 상세 화면으로 확인한다(회원 7).
const PROBLEM = { 'Content-Type': 'application/problem+json' };
const broadcast = (id: number) => ({
  id,
  ownerId: 100,
  ownerNickname: '방송자',
  title: `방송 ${id}`,
  description: '설명',
  status: 'READY',
  startedAt: null,
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: null,
  createdAt: '2026-12-18T01:00:00Z',
});

/** 서버가 받은 요청("METHOD 경로"). 자동 요청이 없는지 본다. */
let seen: string[];
let bodies: unknown[];
/** 지금 쿠키가 가리키는 회원. */
let cookieMember: number;
let issueCsrf: () => Promise<void>;
const count = (line: string) => seen.filter((s) => s === line).length;
const POST = 'POST /api/v1/broadcasts/5/comments';

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  seen = [];
  bodies = [];
  cookieMember = 7;
  issueCsrf = async () => undefined;
  FakeWebSocket.instances = [];
  vi.stubGlobal('WebSocket', FakeWebSocket);
  document.cookie = 'XSRF-TOKEN=test-token; path=/';
  const log = ({ request }: { request: Request }) => {
    seen.push(`${request.method} ${new URL(request.url).pathname}`);
  };
  server.use(
    http.all('*/api/*', log),
    http.get('*/api/v1/members/me', () =>
      HttpResponse.json({
        memberId: cookieMember,
        accountType: 'LOCAL',
        username: 'u',
        email: 'u@example.com',
        emailVerified: true,
        nickname: `회원${cookieMember}`,
        role: 'USER',
        accountStatus: 'ACTIVE',
      }),
    ),
    http.get('*/api/v1/auth/csrf', async () => {
      await issueCsrf();
      document.cookie = 'XSRF-TOKEN=new-token; path=/';
      return new HttpResponse(null, { status: 204 });
    }),
    http.get('*/api/v1/broadcasts/:id/viewers', ({ params }) => HttpResponse.json({ broadcastId: Number(params.id), viewerCount: 0 })),
    http.get('*/api/v1/broadcasts/:id/chats/connections', ({ params }) => HttpResponse.json({ broadcastId: Number(params.id), connectionCount: 0 })),
    http.get('*/api/v1/broadcasts/:id/chats', () => HttpResponse.json({ items: [], nextCursor: null, hasNext: false })),
    http.get('*/api/v1/broadcasts/:id/comments', () => HttpResponse.json({ items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 })),
    http.get('*/api/v1/broadcasts/:id', ({ params }) => HttpResponse.json(broadcast(Number(params.id)))),
    http.post('*/api/v1/broadcasts/5/comments', async ({ request }) => {
      bodies.push(await request.json());
      return HttpResponse.json({ status: 409, code: 'MEMBER_EXPECTED_MEMBER_MISMATCH' }, { status: 409, headers: PROBLEM });
    }),
  );
});
afterEach(() => {
  vi.unstubAllGlobals();
  localStorage.clear();
  sessionStorage.clear();
});

const comments = () => within(screen.getByRole('region', { name: T.title }));

/** 회원 7로 방송 5를 열고 작성창에 글을 쓴다. */
async function openAndWrite() {
  const fake = createFakeBroadcastChannelClass();
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: fake.Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: ['/broadcasts/5'] });
  render(<AppProviders router={router} adapter={adapter} client={apiClient} />);
  const user = userEvent.setup();
  await user.type(await screen.findByRole('textbox', { name: T.createInput }), '회원 7의 글');
  await screen.findByText(T.empty);
  return { user, router, fake };
}

it('다른 탭의 로그인을 모르고 쓰면 409 뒤 재인증 필요가 되고, 안내는 새로고침에 남고 방송을 바꾸면 사라진다. 알림·자동 요청은 없다', async () => {
  const { user, router, fake } = await openAndWrite();
  cookieMember = 8; // 알림을 받지 못한 채 공용 쿠키만 바뀌었다
  const me = count('GET /api/v1/members/me');
  await user.click(comments().getByRole('button', { name: T.create }));

  expect(await comments().findByRole('alert')).toHaveTextContent(T.memberMismatch);
  expect(bodies).toEqual([{ content: '회원 7의 글', expectedMemberId: 7 }]);
  expect(sessionStorage.getItem(REAUTH_KEY)).not.toBeNull();
  expect(comments().queryByRole('textbox')).toBeNull();
  expect(comments().getByRole('link', { name: T.login })).toHaveFocus();
  // 채팅은 Comment가 건드리지 않고 공통 인증 상태를 보고 스스로 바뀐다
  expect(screen.getByRole('link', { name: CHAT_TEXT.login })).toBeInTheDocument();

  const lists = count('GET /api/v1/broadcasts/5/comments');
  await user.click(comments().getByRole('button', { name: T.refresh }));
  await waitFor(() => expect(count('GET /api/v1/broadcasts/5/comments')).toBe(lists + 1));
  await comments().findByText(T.empty);
  expect(comments().getByRole('alert')).toHaveTextContent(T.memberMismatch);

  expect(fake.posted).toEqual([]);
  expect(count('GET /api/v1/members/me')).toBe(me);
  expect(count('POST /api/v1/auth/logout')).toBe(0);
  expect(count('POST /api/v1/auth/refresh')).toBe(0);
  expect(count(POST)).toBe(1);

  await act(() => router.navigate('/broadcasts/6'));
  await screen.findByRole('heading', { name: '방송 6' });
  expect(await comments().findByText(T.loginRequired)).toBeInTheDocument();
  expect(comments().queryByRole('alert')).toBeNull();
});

it('CSRF 토큰을 준비하는 동안 다른 탭의 로그인으로 인증 세대가 끝나면 기존 글을 보내지 않고 불일치 안내도 없다', async () => {
  const { user, fake } = await openAndWrite();
  document.cookie = 'XSRF-TOKEN=; path=/; max-age=0';
  let release!: () => void;
  issueCsrf = () => new Promise<void>((resolve) => (release = resolve));
  await user.click(comments().getByRole('button', { name: T.create }));
  await waitFor(() => expect(count('GET /api/v1/auth/csrf')).toBe(1));

  cookieMember = 8;
  act(() => fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'login', id: crypto.randomUUID(), sender: 'other-tab' }));
  await comments().findByText(T.loginRequired);
  await act(async () => release());
  await waitFor(() => expect(document.cookie).toContain('XSRF-TOKEN=new-token'));
  await act(async () => undefined);
  expect(bodies).toEqual([]);
  expect(count(POST)).toBe(0);
  expect(comments().queryByRole('alert')).toBeNull();
});
