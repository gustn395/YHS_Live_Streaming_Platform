import { act, createEvent, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { createQueryClient } from '../../shared/query/queryClient';
import type { ApiRequest } from '../../shared/api/requestOptions';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import type { Comment, CommentPage } from './commentApi';
import { CommentSection } from './CommentSection';
import { COMMENT_TEXT as T } from './commentText';

// FE-T112: 댓글 작성·수정·삭제(FE-D182~FE-D186). 응답 시점은 테스트가 정하고, 가짜 Client는 취소 신호를 무시하고 늦게라도 답한다.
interface Call {
  method: string;
  path: string;
  page?: number;
  content?: string;
  expectedMemberId?: number;
  signal?: AbortSignal;
  resolve: (value?: unknown) => Promise<void>;
  reject: (error: Error) => Promise<void>;
}
let calls: Call[];
const client = {
  request: ({ method, path, params, data, signal }: ApiRequest) =>
    new Promise((resolve, reject) => {
      calls.push({
        method,
        path,
        ...(params === undefined ? {} : { page: params.page as number }),
        ...(data === undefined ? {} : (data as { content: string; expectedMemberId?: number })),
        ...(signal === undefined ? {} : { signal }),
        resolve: (value) => act(async () => resolve(value)),
        reject: (error) => act(async () => reject(error)),
      });
    }),
} as unknown as ApiClient;
const lists = () => calls.filter((c) => c.method === 'get');
const writes = () => calls.filter((c) => c.method !== 'get');
const lastList = () => lists().at(-1)!;
const lastWrite = () => writes().at(-1)!;
const onBroadcastNotFound = vi.fn();
/** 공통 인증의 종료 보고. 이 파일에서는 보고만 확인하고, 실제 전환은 BroadcastDetailPage.memberMismatch.test.tsx가 본다. */
const reportSessionEnd = vi.fn<AuthContextValue['reportSessionEnd']>();

const ME = 3;
const comment = (id: number, over: Partial<Comment> = {}): Comment => ({
  id,
  broadcastId: 5,
  authorId: ME,
  authorNickname: `작성자${id}`,
  content: `댓글 ${id}`,
  createdAt: '2026-12-17T01:00:00Z',
  updatedAt: '2026-12-17T01:00:00Z',
  ...over,
});
const pageOf = (page: number, items: Comment[], totalElements = 45): CommentPage => ({
  items,
  page: page - 1,
  size: 20,
  totalElements,
  totalPages: Math.ceil(totalElements / 20),
});
const fail = (failure: ApiFailure) => new ApiError(failure);
const http = (status: number, code?: string) => fail({ kind: 'http', status, problem: code === undefined ? null : { code, fieldErrors: [] } });
const timeout = () => fail({ kind: 'timeout' });

const auth = (state: unknown) => ({ state, reportSessionEnd }) as unknown as AuthContextValue;
const member = (memberId = ME, epoch = 1) => auth({ status: 'authenticated', epoch, principal: { memberId, role: 'USER' } });
/** 409 불일치로 바뀐 상태(member()의 다음 세대). */
const reauth = auth({ status: 'unauthenticated', epoch: 2, reason: 'reauthRequired' });
const guest = auth({ status: 'unauthenticated', epoch: 2, reason: 'initial' });
const ui = (value: AuthContextValue) => (
  <MemoryRouter>
    <QueryClientProvider client={queryClient}>
      <AuthContext value={value}>
        <CommentSection client={client} broadcastId={5} loginHref="/login?from=%2Fbroadcasts%2F5" onBroadcastNotFound={onBroadcastNotFound} />
      </AuthContext>
    </QueryClientProvider>
  </MemoryRouter>
);
async function open(items: Comment[] = [comment(9), comment(8, { authorId: 4 })], value = member()) {
  const view = render(ui(value));
  await lastList().resolve(pageOf(1, items));
  return { ...view, user: userEvent.setup(), as: (next: AuthContextValue) => view.rerender(ui(next)) };
}
type User = ReturnType<typeof userEvent.setup>;

const section = () => screen.getByRole('region', { name: T.title });
const button = (name: string) => screen.getByRole('button', { name });
const maybeButton = (name: string) => screen.queryByRole('button', { name });
const draft = () => screen.getByRole<HTMLTextAreaElement>('textbox', { name: T.createInput });
const editInput = () => screen.getByRole<HTMLTextAreaElement>('textbox', { name: T.editInput });
const maybeEdit = () => screen.queryByRole('textbox', { name: T.editInput });
const write = (input: HTMLElement, value: string) => fireEvent.change(input, { target: { value } });
const contents = () => [...section().querySelectorAll('[data-part="content"]')].map((el) => el.textContent);
const statuses = () =>
  within(section())
    .getAllByRole('status')
    .map((el) => el.textContent)
    .join(' ');
const alerts = () =>
  within(section())
    .queryAllByRole('alert')
    .map((el) => el.textContent)
    .join(' ');
/** 수정창이 들어 있는 목록 항목. 목록 밖이면 null. */
const editItem = () => editInput().closest('li');

/** 2페이지로 옮겨 items를 보인다. */
async function toPage2(user: User, items: Comment[]) {
  await user.click(button(T.next));
  await lastList().resolve(pageOf(2, items));
}
async function submit(user: User, text: string) {
  write(draft(), text);
  await user.click(button(T.create));
}
/** 첫 번째 내 댓글의 수정창을 연다. */
async function startEdit(user: User, text?: string) {
  await user.click(screen.getAllByRole('button', { name: T.editLabel })[0]!);
  if (text !== undefined) write(editInput(), text);
}
/** 첫 번째 내 댓글을 확인까지 눌러 삭제한다. */
async function confirmDelete(user: User) {
  await user.click(screen.getAllByRole('button', { name: T.deleteLabel })[0]!);
  await user.click(button(T.deleteYes));
}

/** 테스트마다 새 캐시. 다시 그려도 같은 것을 쓴다. */
let queryClient: QueryClient;

beforeEach(() => {
  queryClient = createQueryClient();
  calls = [];
  onBroadcastNotFound.mockReset();
  reportSessionEnd.mockReset().mockReturnValue(true);
});
afterEach(() => {
  vi.restoreAllMocks();
});

describe('권한과 입력 영역 (FE-D182 (1))', () => {
  it('비로그인에게는 입력창 대신 이 화면으로 돌아오는 로그인 링크를 보인다', async () => {
    await open(undefined, guest);
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(screen.getByRole('link', { name: T.login })).toHaveAttribute('href', '/login?from=%2Fbroadcasts%2F5');
    expect(maybeButton(T.editLabel)).toBeNull();
    expect(maybeButton(T.deleteLabel)).toBeNull();
  });

  it.each([
    ['확인 중', { status: 'initializing', epoch: 0, initRequestId: 1, initError: null }, T.checkingLogin],
    ['확인 실패', { status: 'initializing', epoch: 0, initRequestId: 1, initError: 'unavailable' }, T.readOnly],
    ['회원 ID를 알 수 없음', { status: 'authenticated', epoch: 1, principal: {} }, T.readOnly],
  ])('로그인 %s이면 안내만 보이고 목록은 그대로 읽는다', async (_, state, text) => {
    await open(undefined, auth(state));
    expect(within(section()).getByText(text)).toBeInTheDocument();
    expect(screen.queryByRole('textbox')).toBeNull();
    expect(contents()).toEqual(['댓글 9', '댓글 8']);
  });

  it('수정·삭제는 내가 쓴 댓글에만 보인다', async () => {
    await open();
    const [mine, other] = within(section()).getAllByRole('listitem');
    expect(within(mine!).getAllByRole('button')).toHaveLength(2);
    expect(within(other!).queryAllByRole('button')).toHaveLength(0);
  });
});

describe('입력과 키보드 (FE-D182)', () => {
  const agent = (userAgent: string, touch = 0) => {
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(userAgent);
    Object.defineProperty(navigator, 'maxTouchPoints', { configurable: true, value: touch });
  };
  afterEach(() => {
    Object.defineProperty(navigator, 'maxTouchPoints', { configurable: true, value: 0 });
  });

  it('Windows에서는 Enter로 등록하고 Shift+Enter로 줄을 바꾸며, 정규화한 본문을 보낸다', async () => {
    agent('Windows NT 10.0');
    const { user } = await open();
    expect(screen.getByText(T.shortcut.enter(T.createAction))).toBeInTheDocument();
    await user.type(draft(), '  첫 줄{Shift>}{Enter}{/Shift}둘째 줄 ');
    expect(writes()).toHaveLength(0);
    await user.keyboard('{Enter}');
    expect(writes().map(({ method, path, content }) => [method, path, content])).toEqual([['post', '/v1/broadcasts/5/comments', '첫 줄\n둘째 줄']]);
  });

  it('Mac에서는 Enter가 줄바꿈이고 Cmd+Enter가 등록이다', async () => {
    agent('Macintosh');
    const { user } = await open();
    expect(screen.getByText(T.shortcut['cmd-enter'](T.createAction))).toBeInTheDocument();
    await user.type(draft(), '가{Enter}나');
    expect(writes()).toHaveLength(0);
    fireEvent.keyDown(draft(), { key: 'Enter', metaKey: true });
    expect(lastWrite().content).toBe('가\n나');
  });

  it('휴대폰에서는 Enter로 등록하지 않고 단축키 안내도 없다', async () => {
    agent('Android', 5);
    const { user } = await open();
    expect(section()).not.toHaveTextContent('줄바꿈');
    await user.type(draft(), '가{Enter}나');
    expect(writes()).toHaveLength(0);
    await user.click(button(T.create));
    expect(lastWrite().content).toBe('가\n나');
  });

  it('한글 조합 중인 Enter는 등록하지 않고 기본 동작을 막지 않는다', async () => {
    agent('Windows NT 10.0');
    await open();
    write(draft(), '안녕');
    const composing = createEvent.keyDown(draft(), { key: 'Enter', isComposing: true });
    fireEvent(draft(), composing);
    expect(composing.defaultPrevented).toBe(false);
    expect(writes()).toHaveLength(0);
  });

  it('Enter를 누르고 있어도 다시 등록하거나 줄을 바꾸지 않는다', async () => {
    agent('Windows NT 10.0');
    await open();
    write(draft(), '안녕');
    const held = createEvent.keyDown(draft(), { key: 'Enter', repeat: true });
    fireEvent(draft(), held);
    expect(held.defaultPrevented).toBe(true);
    expect(writes()).toHaveLength(0);
  });

  it('수정창도 같은 키와 같은 검사를 쓴다', async () => {
    agent('Windows NT 10.0');
    const { user } = await open();
    await startEdit(user, '   ');
    fireEvent.keyDown(editInput(), { key: 'Enter' });
    expect(writes()).toHaveLength(0);
    write(editInput(), ' 고침\n둘 ');
    fireEvent.keyDown(editInput(), { key: 'Enter', shiftKey: true });
    expect(writes()).toHaveLength(0);
    fireEvent.keyDown(editInput(), { key: 'Enter' });
    expect(lastWrite()).toMatchObject({ method: 'patch', path: '/v1/broadcasts/5/comments/9', content: '고침\n둘' });
  });

  it.each([
    ['빈 본문', ' \u00a0\n', ''],
    ['1,000자 초과', '😀'.repeat(1001), T.tooLong],
    ['허용하지 않는 문자', '가\u0007', T.invalidCharacter],
  ])('%s은 보내지 않는다', async (_, text, message) => {
    const { user } = await open();
    await submit(user, text);
    expect(button(T.create)).toHaveAttribute('aria-disabled', 'true');
    fireEvent.keyDown(draft(), { key: 'Enter' });
    expect(writes()).toHaveLength(0);
    if (message === '') return;
    expect(within(section()).getByText(message)).toBeInTheDocument();
    expect(draft()).toHaveAttribute('aria-invalid', 'true');
  });

  it('정규화한 본문의 코드 포인트 수를 보인다', async () => {
    await open();
    write(draft(), '  😀가 ');
    expect(within(section()).getByText('2/1000')).toBeInTheDocument();
  });
});

describe('작성 (FE-D183, FE-D184)', () => {
  it('등록하면 입력창을 비우고 1페이지를 다시 조회하며 포커스를 지킨다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    write(draft(), '새 댓글');
    draft().focus();
    fireEvent.keyDown(draft(), { key: 'Enter' });
    expect(draft()).toHaveAttribute('readonly');
    await lastWrite().resolve(comment(10, { content: '새 댓글' }));
    expect(draft()).toHaveValue('');
    expect(draft()).not.toHaveAttribute('readonly');
    expect(draft()).toHaveFocus();
    expect(statuses()).toContain(T.created);
    expect(lists().map((c) => c.page)).toEqual([0, 1, 0]);
    await lastList().resolve(pageOf(1, [comment(10, { content: '새 댓글' })]));
    expect(contents()).toEqual(['새 댓글']);
  });

  it('화면이 다시 그려지기 전에 두 번 눌러도 한 번만 보낸다', async () => {
    await open();
    write(draft(), '새 댓글');
    act(() => {
      button(T.create).click();
      button(T.create).click();
    });
    expect(writes()).toHaveLength(1);
  });

  it('쓰기가 끝나기 전에는 댓글 영역의 다른 쓰기도 시작하지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '고침');
    await submit(user, '새 댓글');
    await user.click(button(T.save));
    fireEvent.keyDown(editInput(), { key: 'Enter' });
    expect(writes()).toHaveLength(1);
    expect(button(T.save)).toHaveAttribute('aria-disabled', 'true');
    await lastWrite().reject(http(400, 'COMMON_INVALID_INPUT'));
    await user.click(button(T.save));
    expect(writes().map((c) => c.method)).toEqual(['post', 'patch']);
  });

  it('등록 전에 시작한 목록 조회가 늦게 끝나도 등록 뒤의 조회를 덮지 않는다', async () => {
    const { user } = await open();
    await user.click(button(T.refresh));
    const before = lastList();
    await submit(user, '새 댓글');
    await lastWrite().resolve(comment(10));
    expect(before.signal!.aborted).toBe(true);
    await before.resolve(pageOf(1, [comment(7)]));
    expect(contents()).toEqual(['댓글 9', '댓글 8']);
    await lastList().resolve(pageOf(1, [comment(10), comment(9)]));
    expect(contents()).toEqual(['댓글 10', '댓글 9']);
  });

  it('등록은 성공하고 목록 조회만 실패하면 다시 등록하게 하지 않고 조회만 다시 하게 한다', async () => {
    const { user } = await open();
    await submit(user, '새 댓글');
    await lastWrite().resolve(comment(10));
    await lastList().reject(http(500));
    expect(statuses()).toContain(`${T.created} ${T.savedButStale}`);
    expect(draft()).toHaveValue('');
    await user.click(button(T.retry));
    await lastList().resolve(pageOf(1, [comment(10)]));
    expect(writes()).toHaveLength(1);
    expect(statuses()).not.toContain(T.savedButStale);
  });

  it.each([
    ['시간 초과', timeout()],
    ['네트워크 오류', fail({ kind: 'network' })],
    ['2xx 형식 오류', fail({ kind: 'invalid-response', status: 201 })],
    ['500 COMMON_INTERNAL_ERROR', http(500, 'COMMON_INTERNAL_ERROR')],
    ['408', http(408)],
  ])('%s면 입력을 유지하고 1페이지를 다시 조회하며, 목록에 없어도 실패로 단정하지 않고 자동으로 다시 보내지 않는다', async (_, error) => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await submit(user, '새 댓글');
    await lastWrite().reject(error);
    expect(draft()).toHaveValue('새 댓글');
    expect(alerts()).toBe(T.createUnknown);
    expect(lastList().page).toBe(0);
    await lastList().resolve(pageOf(1, [comment(9)]));
    expect(alerts()).toBe(T.createUnknown);
    expect(writes()).toHaveLength(1);
    await user.click(button(T.create));
    expect(writes()).toHaveLength(2);
    // 다시 보내는 동안 이전 결과 안내를 남기지 않는다
    expect(alerts()).toBe('');
  });

  it.each([
    ['본문 거부', http(400, 'COMMON_INVALID_INPUT'), T.invalid],
    ['권한 없음', http(403, 'AUTH_ACCESS_DENIED'), T.forbidden],
    ['CSRF 오류', http(403, 'AUTH_CSRF_INVALID'), T.notSaved],
    ['세션 저장소 장애', http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), T.notSaved],
    ['인증 갱신', fail({ kind: 'session-renewed' }), T.renewed],
    ['쿠키 차단', new ApiError({ kind: 'csrf-unavailable' }, { beforeSend: true }), COMMON_TEXT.csrfUnavailable],
  ])('%s는 저장되지 않은 것이 분명하므로 입력을 유지하고 안내만 한다', async (_, error, text) => {
    const { user } = await open();
    await submit(user, '새 댓글');
    await lastWrite().reject(error);
    expect(alerts()).toBe(text);
    expect(draft()).toHaveValue('새 댓글');
    expect(lists()).toHaveLength(1);
    expect(writes()).toHaveLength(1);
  });

  it.each(['post', 'patch', 'delete'])('%s가 BROADCAST_NOT_FOUND면 상위 화면에 한 번 알린다', async (method) => {
    const { user } = await open();
    if (method === 'post') await submit(user, '새 댓글');
    else if (method === 'delete') await confirmDelete(user);
    else {
      await startEdit(user, '고침');
      await user.click(button(T.save));
    }
    expect(lastWrite().method).toBe(method);
    await lastWrite().reject(http(404, 'BROADCAST_NOT_FOUND'));
    expect(onBroadcastNotFound).toHaveBeenCalledTimes(1);
  });
});

describe('수정 (FE-D183, FE-D185)', () => {
  it('댓글 자리에서 고치고, 성공하면 다시 조회하지 않고 그 댓글만 바꾼다', async () => {
    const { user } = await open();
    await startEdit(user);
    expect(editInput()).toHaveValue('댓글 9');
    expect(editInput()).toHaveFocus();
    expect(editItem()).toHaveTextContent('작성자9');
    write(editInput(), '고침');
    await user.click(button(T.save));
    await lastWrite().resolve(comment(9, { content: '고침', updatedAt: '2026-12-17T03:00:00Z' }));
    expect(contents()).toEqual(['고침', '댓글 8']);
    expect(maybeEdit()).toBeNull();
    expect(lists()).toHaveLength(1);
    expect(statuses()).toContain(T.updated);
    expect(button(T.editLabel)).toHaveFocus();
  });

  it('목록을 조회하는 중에 수정이 끝나면 그 조회를 버리고 다시 조회한다', async () => {
    const { user } = await open();
    await startEdit(user, '고침');
    await user.click(button(T.refresh));
    const before = lastList();
    await user.click(button(T.save));
    await lastWrite().resolve(comment(9, { content: '고침' }));
    expect(contents()).toEqual(['고침', '댓글 8']);
    expect(before.signal!.aborted).toBe(true);
    await before.resolve(pageOf(1, [comment(9)]));
    expect(contents()).toEqual(['고침', '댓글 8']);
    expect(lists()).toHaveLength(3);
    await lastList().resolve(pageOf(1, [comment(9, { content: '고침' })]));
    expect(contents()).toEqual(['고침']);
  });

  it('409면 목록을 다시 조회해 최신 본문과 내 입력을 함께 보이고 자동으로 다시 보내지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.save));
    await lastWrite().reject(http(409, 'COMMENT_CHANGE_CONFLICT'));
    expect(lists()).toHaveLength(2);
    await lastList().resolve(pageOf(1, [comment(9, { content: '다른 탭의 수정' })]));
    expect(contents()).toEqual(['다른 탭의 수정']);
    expect(editInput()).toHaveValue('내 수정');
    expect(alerts()).toBe(T.editConflict);
    expect(writes()).toHaveLength(1);
  });

  it('결과를 모르면 현재 페이지를 다시 조회하고 입력을 유지하며, 사용자가 누를 때만 다시 보낸다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await user.click(button(T.save));
    await lastWrite().reject(timeout());
    expect(lists().map((c) => c.page)).toEqual([0, 1, 1]);
    await lastList().resolve(pageOf(2, [comment(2)]));
    expect(alerts()).toBe(T.editUnknown);
    expect(editInput()).toHaveValue('내 수정');
    expect(writes()).toHaveLength(1);
    await user.click(button(T.save));
    expect(writes()).toHaveLength(2);
    expect(alerts()).toBe('');
  });

  it('COMMENT_NOT_FOUND면 삭제됐다고 알리고 수정을 끝내며 목록을 다시 조회한다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.save));
    await lastWrite().reject(http(404, 'COMMENT_NOT_FOUND'));
    expect(maybeEdit()).toBeNull();
    expect(alerts()).toBe(T.commentGone);
    expect(lists()).toHaveLength(2);
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
  });
});

describe('수정 중인 댓글이 목록에 없을 때 (FE-D186 (4))', () => {
  it('목록 위에 입력을 유지하고, 다시 나타나면 제자리로 돌아간다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.refresh));
    await lastList().resolve(pageOf(1, [comment(11), comment(10)]));
    expect(editItem()).toBeNull();
    expect(editInput()).toHaveValue('내 수정');
    expect(within(section()).getByText(T.editElsewhere)).toBeInTheDocument();
    await user.click(button(T.refresh));
    await lastList().resolve(pageOf(1, [comment(10), comment(9)]));
    expect(editItem()).toHaveTextContent('작성자9');
    expect(editInput()).toHaveValue('내 수정');
    expect(within(section()).queryByText(T.editElsewhere)).toBeNull();
  });

  it('수정에 성공해도 현재 목록에 끼워 넣지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.refresh));
    await lastList().resolve(pageOf(1, [comment(11)]));
    await user.click(button(T.save));
    await lastWrite().resolve(comment(9, { content: '내 수정' }));
    expect(contents()).toEqual(['댓글 11']);
    expect(maybeEdit()).toBeNull();
    expect(section()).toContainElement(document.activeElement as HTMLElement);
  });

  it('목록 조회가 실패하면 입력만 유지하고 이 페이지에 없다고 단정하지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.refresh));
    await lastList().reject(http(500));
    expect(editInput()).toHaveValue('내 수정');
    expect(within(section()).queryByText(T.editElsewhere)).toBeNull();
  });
});

describe('수정 내용 폐기 확인 (FE-D186 (2)·(3)·(5))', () => {
  it('고친 내용이 있으면 페이지를 옮기기 전에 확인하고, 계속 수정하면 아무것도 바뀌지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.next));
    expect(lists()).toHaveLength(1);
    expect(button(T.discardNo)).toHaveFocus();
    await user.click(button(T.discardNo));
    expect(editInput()).toHaveValue('내 수정');
    expect(editInput()).toHaveFocus();
    await user.click(button(T.next));
    await user.click(button(T.discardYes));
    expect(lastList().page).toBe(1);
    expect(maybeEdit()).toBeNull();
  });

  it('고치지 않았으면 확인 없이 수정창을 닫고 옮긴다', async () => {
    const { user } = await open();
    await startEdit(user);
    await user.click(button(T.next));
    expect(lastList().page).toBe(1);
    expect(maybeEdit()).toBeNull();
  });

  it('수정창은 하나만 열고, 고친 내용이 있으면 다른 댓글의 수정이나 취소 전에 확인한다', async () => {
    const { user } = await open([comment(9), comment(7)]);
    await startEdit(user, '내 수정');
    await user.click(button(T.editLabel));
    expect(editInput()).toHaveValue('내 수정');
    await user.click(button(T.discardYes));
    expect(editInput()).toHaveValue('댓글 7');
    await user.click(button(T.cancelEdit));
    expect(maybeEdit()).toBeNull();

    await startEdit(user, '내 수정');
    await user.click(button(T.cancelEdit));
    expect(editInput()).toHaveValue('내 수정');
    await user.click(button(T.discardYes));
    expect(maybeEdit()).toBeNull();
    expect(writes()).toHaveLength(0);
  });

  it('2페이지에서 고치던 중이면 등록 요청 전에 동의를 받고, 등록에 성공한 뒤에 버린다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    expect(writes()).toHaveLength(0);
    expect(within(section()).getByText(T.discardOnCreate)).toBeInTheDocument();
    await user.click(button(T.discardYes));
    expect(lastWrite().content).toBe('새 댓글');
    expect(editInput()).toHaveValue('내 수정');
    await lastWrite().resolve(comment(10));
    expect(maybeEdit()).toBeNull();
    expect(lastList().page).toBe(0);
  });

  it('묻지 않고 등록한 뒤 응답을 기다리는 동안 고치기 시작한 내용은 버리지 않는다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user);
    await submit(user, '새 댓글');
    write(editInput(), '기다리며 고친 내용');
    await lastWrite().resolve(comment(10));
    await lastList().resolve(pageOf(1, [comment(10)]));
    expect(editInput()).toHaveValue('기다리며 고친 내용');
  });

  it('동의한 뒤 기다리는 동안 더 고친 내용은 버리지 않는다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    await user.click(button(T.discardYes));
    write(editInput(), '동의한 뒤 더 고친 글');
    await lastWrite().resolve(comment(10));
    await lastList().resolve(pageOf(1, [comment(10)]));
    expect(editItem()).toBeNull();
    expect(editInput()).toHaveValue('동의한 뒤 더 고친 글');
  });

  // 동의한 수정과 성공했을 때의 수정이 같은 세션임을 이 동작이 보장한다
  it('등록을 기다리는 동안 수정창을 닫아도 새 수정창은 열리지 않는다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2), comment(1)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    await user.click(button(T.discardYes));
    write(editInput(), '댓글 2');
    await user.click(button(T.cancelEdit));
    expect(maybeEdit()).toBeNull();
    for (const edit of screen.getAllByRole('button', { name: T.editLabel })) await user.click(edit);
    expect(maybeEdit()).toBeNull();
  });

  it('확인을 받는 동안 고친 글을 등록한다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    write(draft(), '새 댓글을 더 씀');
    await user.click(button(T.discardYes));
    expect(lastWrite().content).toBe('새 댓글을 더 씀');
  });

  it('확인을 받는 동안 보낼 수 없게 고쳤으면 보내지 않고 수정 내용을 유지한다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    write(draft(), ' ');
    await user.click(button(T.discardYes));
    expect(writes()).toHaveLength(0);
    expect(editInput()).toHaveValue('내 수정');
    expect(maybeButton(T.discardYes)).toBeNull();
  });

  it('확인을 받는 동안 목록이 바뀌었으면 최신 본문으로 수정창을 연다', async () => {
    const { user } = await open([comment(9), comment(7)]);
    await startEdit(user, '내 수정');
    await user.click(button(T.editLabel));
    await user.click(button(T.refresh));
    await lastList().resolve(pageOf(1, [comment(9), comment(7, { content: '다른 탭의 수정' })]));
    await user.click(button(T.discardYes));
    expect(editInput()).toHaveValue('다른 탭의 수정');
  });

  it('확인이 자리를 옮겨도 새 댓글을 쓰는 중이면 포커스를 빼앗지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.cancelEdit));
    await user.click(button(T.refresh));
    await user.click(draft());
    await lastList().resolve(pageOf(1, [comment(11)]));
    expect(editItem()).toBeNull();
    expect(draft()).toHaveFocus();
  });

  it.each([T.save, T.discardNo])('수정창이 자리를 옮기면 포커스가 있던 "%s" 버튼으로 돌아간다', async (name) => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.refresh));
    if (name === T.discardNo) await user.click(button(T.cancelEdit));
    else act(() => button(name).focus());
    await lastList().resolve(pageOf(1, [comment(11)]));
    expect(editItem()).toBeNull();
    expect(button(name)).toHaveFocus();
  });

  it('동의하고 등록했어도 서버가 거부하면 수정 내용을 유지한다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    await user.click(button(T.discardYes));
    await lastWrite().reject(http(400, 'COMMON_INVALID_INPUT'));
    expect(editInput()).toHaveValue('내 수정');
    expect(lists()).toHaveLength(2);
  });

  it('동의하고 등록했어도 결과를 모르면 1페이지의 목록 위에 수정 내용을 유지한다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2)]);
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    await user.click(button(T.discardYes));
    await lastWrite().reject(timeout());
    await lastList().resolve(pageOf(1, [comment(9)]));
    expect(editItem()).toBeNull();
    expect(editInput()).toHaveValue('내 수정');
    expect(draft()).toHaveValue('새 댓글');
  });

  it('1페이지에서 고치던 중이면 묻지 않고 등록하며 수정 내용도 유지한다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    await lastWrite().resolve(comment(10));
    await lastList().resolve(pageOf(1, [comment(10), comment(9)]));
    expect(editItem()).toHaveTextContent('작성자9');
    expect(editInput()).toHaveValue('내 수정');
  });

  it('쓰기 중에 수정창이 열려 있으면 페이지를 옮기지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.save));
    await user.click(button(T.next));
    expect(lists()).toHaveLength(1);
    expect(button(T.next)).toHaveAttribute('aria-disabled', 'true');
    expect(maybeButton(T.discardYes)).toBeNull();
  });
});

describe('서버가 거부한 본문 (FE-D028)', () => {
  const refusals: [string, Error][] = [
    ['요청 형식 오류', http(400, 'COMMON_BAD_REQUEST')],
    ['권한', http(403, 'AUTH_ACCESS_DENIED')],
    ['네트워크', fail({ kind: 'network' })],
  ];

  it('작성 입력창을 오류와 연결하고 포커스를 옮기며, 고치기 시작하면 지운다', async () => {
    const { user } = await open();
    await submit(user, '새 댓글');
    await lastWrite().reject(http(400, 'COMMON_INVALID_INPUT'));
    expect(draft()).toHaveAttribute('aria-invalid', 'true');
    expect(draft()).toHaveAccessibleDescription(expect.stringContaining(T.invalid));
    expect(draft()).toHaveFocus();
    write(draft(), '고친 댓글');
    expect(draft()).toHaveAttribute('aria-invalid', 'false');
    expect(alerts()).toBe('');
  });

  it('수정 입력창도 같다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.save));
    await lastWrite().reject(http(400, 'COMMON_INVALID_INPUT'));
    expect(editInput()).toHaveAttribute('aria-invalid', 'true');
    expect(editInput()).toHaveAccessibleDescription(expect.stringContaining(T.invalid));
    expect(editInput()).toHaveFocus();
    expect(draft()).toHaveAttribute('aria-invalid', 'false');
  });

  it.each(refusals)('%s 실패는 본문 오류로 표시하지 않고 포커스도 옮기지 않는다', async (_name, error) => {
    const { user } = await open();
    await submit(user, '새 댓글');
    await lastWrite().reject(error);
    expect(alerts()).not.toBe('');
    expect(draft()).toHaveAttribute('aria-invalid', 'false');
    expect(button(T.create)).toHaveFocus();
  });

  it('기다리는 동안 다른 곳으로 옮긴 포커스는 빼앗지 않는다', async () => {
    const { user } = await open();
    await submit(user, '새 댓글');
    await user.click(button(T.refresh));
    await lastWrite().reject(http(400, 'COMMON_INVALID_INPUT'));
    expect(draft()).toHaveAttribute('aria-invalid', 'true');
    expect(button(T.refresh)).toHaveFocus();
  });
});

describe('삭제 (FE-D183, FE-D185)', () => {
  it('댓글 자리에서 확인받고, 취소하면 보내지 않는다', async () => {
    const { user } = await open();
    await user.click(button(T.deleteLabel));
    expect(within(section()).getByRole('group', { name: T.deleteConfirm }).closest('li')).toHaveTextContent('댓글 9');
    expect(button(T.deleteNo)).toHaveFocus();
    await user.click(button(T.deleteNo));
    expect(writes()).toHaveLength(0);
    expect(button(T.deleteLabel)).toHaveFocus();
  });

  it('삭제하면 현재 페이지를 다시 조회한다', async () => {
    const { user } = await open();
    await toPage2(user, [comment(2), comment(1)]);
    await confirmDelete(user);
    expect(lastWrite()).toMatchObject({ method: 'delete', path: '/v1/broadcasts/5/comments/2' });
    await lastWrite().resolve();
    expect(statuses()).toContain(T.deleted);
    expect(lists().map((c) => c.page)).toEqual([0, 1, 1]);
    await lastList().resolve(pageOf(2, [comment(1)]));
    expect(contents()).toEqual(['댓글 1']);
    expect(section()).toContainElement(document.activeElement as HTMLElement);
  });

  it('삭제로 현재 페이지가 비면 앞 페이지로 옮긴다', async () => {
    const { user } = await open([comment(9)]);
    await user.click(button(T.next));
    await user.click(button(T.next));
    await lastList().resolve(pageOf(3, [comment(1)], 41));
    await confirmDelete(user);
    await lastWrite().resolve();
    await lastList().resolve(pageOf(3, [], 40));
    expect(lastList().page).toBe(1);
    expect(statuses()).not.toContain(T.pageOutOfRange);
    await lastList().resolve(pageOf(2, [comment(2)], 40));
    expect(contents()).toEqual(['댓글 2']);
  });

  it.each([
    ['409', http(409, 'COMMENT_CHANGE_CONFLICT'), T.deleteConflict],
    ['결과 불명', timeout(), T.deleteUnknown],
    ['COMMENT_NOT_FOUND', http(404, 'COMMENT_NOT_FOUND'), T.commentGone],
  ])('%s면 안내하고 목록을 다시 조회하며 자동으로 다시 보내지 않는다', async (_, error, text) => {
    const { user } = await open();
    await confirmDelete(user);
    await lastWrite().reject(error);
    expect(alerts()).toBe(text);
    expect(lists()).toHaveLength(2);
    await lastList().resolve(pageOf(1, [comment(9)]));
    expect(writes()).toHaveLength(1);
  });
});

describe('인증 세대·화면 이탈 (FE-D184 (5), FE-D186 (1))', () => {
  it.each([
    ['로그아웃', guest],
    ['다른 회원', member(4, 2)],
    ['같은 회원의 새 로그인', member(ME, 2)],
  ])('%s 뒤에는 쓰던 내용을 버린다', async (_, next) => {
    const { user, as } = await open();
    write(draft(), '쓰던 글');
    await startEdit(user, '내 수정');
    as(next);
    expect(maybeEdit()).toBeNull();
    expect(screen.queryByDisplayValue('쓰던 글')).toBeNull();
    expect(contents()).toEqual(['댓글 9', '댓글 8']);
  });

  it.each([
    ['성공', (call: Call) => call.resolve(comment(10))],
    ['결과 불명', (call: Call) => call.reject(timeout())],
    ['거부', (call: Call) => call.reject(http(400, 'COMMON_INVALID_INPUT'))],
    ['BROADCAST_NOT_FOUND', (call: Call) => call.reject(http(404, 'BROADCAST_NOT_FOUND'))],
  ])('이전 회원의 늦은 %s 응답은 입력·목록·알림을 바꾸지 않고 새 요청의 잠금도 풀지 않는다', async (_, settle) => {
    const { user, as } = await open();
    await submit(user, '이전 회원의 글');
    const old = lastWrite();
    as(member(4, 2));
    await submit(user, '새 회원의 글');
    expect(writes()).toHaveLength(2);
    await settle(old);
    expect(draft()).toHaveValue('새 회원의 글');
    expect(draft()).toHaveAttribute('readonly');
    expect(button(T.creating)).toHaveAttribute('aria-disabled', 'true');
    fireEvent.keyDown(draft(), { key: 'Enter' });
    expect(writes()).toHaveLength(2);
    expect(lists()).toHaveLength(1);
    expect(alerts()).toBe('');
    expect(statuses()).not.toContain(T.created);
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
  });

  it('인증 전환으로 취소된 응답은 저장 실패로 안내하지 않는다', async () => {
    const { user } = await open();
    await submit(user, '새 댓글');
    await lastWrite().reject(fail({ kind: 'canceled' }));
    expect(alerts()).toBe('');
    expect(writes()).toHaveLength(1);
  });

  it('화면을 떠난 뒤의 늦은 BROADCAST_NOT_FOUND는 알리지 않는다', async () => {
    const { user, unmount } = await open();
    await submit(user, '새 댓글');
    unmount();
    await lastWrite().reject(http(404, 'BROADCAST_NOT_FOUND'));
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
  });

  it('StrictMode에서도 등록 결과를 반영한다', async () => {
    render(<StrictMode>{ui(member())}</StrictMode>);
    await lastList().resolve(pageOf(1, [comment(9)]));
    write(draft(), '새 댓글');
    fireEvent.click(button(T.create));
    await lastWrite().resolve(comment(10));
    await waitFor(() => expect(draft()).toHaveValue(''));
  });
});

describe('작성의 회원 불일치 (FE-D189, FE-D190)', () => {
  const mismatch = () => http(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH');

  it('작성창을 보여 준 회원의 ID를 보내고, 회원이 바뀌면 새 회원의 글에만 새 ID를 쓴다', async () => {
    const { user, as } = await open();
    await submit(user, '이전 회원의 글');
    as(member(4, 2));
    await submit(user, '새 회원의 글');
    expect(writes().map(({ content, expectedMemberId }) => [content, expectedMemberId])).toEqual([
      ['이전 회원의 글', ME],
      ['새 회원의 글', 4],
    ]);
  });

  it('요청을 시작한 세대로 재인증 필요를 한 번 알리고, 등록되지 않았다는 안내와 로그인 링크를 보이며 쓰던 내용을 버린다', async () => {
    const { user, as } = await open();
    await startEdit(user, '내 수정');
    await submit(user, '새 댓글');
    await lastWrite().reject(mismatch());
    expect(reportSessionEnd.mock.calls).toEqual([[1, 'reauthRequired']]);
    as(reauth);
    expect(alerts()).toBe(T.memberMismatch);
    expect(screen.queryByText(T.loginRequired)).toBeNull();
    expect(screen.getByRole('link', { name: T.login })).toHaveFocus();
    expect(maybeEdit()).toBeNull();
    expect(screen.queryByDisplayValue('새 댓글')).toBeNull();
    // 결과 불명이 아니므로 다시 조회하지도, 다시 보내지도 않는다
    expect(lists()).toHaveLength(1);
    expect(writes()).toHaveLength(1);
  });

  it('안내는 목록을 다시 조회해도 남고, 다시 로그인하면 사라져 이후의 로그아웃에도 나오지 않는다', async () => {
    const { user, as } = await open();
    await submit(user, '새 댓글');
    await lastWrite().reject(mismatch());
    as(reauth);
    await user.click(button(T.refresh));
    await lastList().resolve(pageOf(1, [comment(9)]));
    expect(alerts()).toBe(T.memberMismatch);
    as(member(4, 3));
    expect(alerts()).toBe('');
    expect(draft()).toHaveValue('');
    as(auth({ status: 'unauthenticated', epoch: 4, reason: 'signedOut' }));
    expect(alerts()).toBe('');
    expect(screen.getByText(T.loginRequired)).toBeInTheDocument();
  });

  it('인증 전환이 일어나지 않았으면(이전 세대의 응답) 안내하지 않는다', async () => {
    reportSessionEnd.mockReturnValue(false);
    const { user, as } = await open();
    await submit(user, '새 댓글');
    await lastWrite().reject(mismatch());
    as(guest);
    expect(alerts()).toBe('');
    expect(screen.getByText(T.loginRequired)).toBeInTheDocument();
  });

  it('인증 세대가 바뀐 뒤 도착한 불일치는 알리지도 안내하지도 않는다', async () => {
    const { user, as } = await open();
    await submit(user, '이전 회원의 글');
    as(guest);
    await lastWrite().reject(mismatch());
    expect(reportSessionEnd).not.toHaveBeenCalled();
    expect(alerts()).toBe('');
  });

  it('등록을 기다리는 동안 화면을 떠나도 같은 세대의 불일치는 공통 인증에 알린다', async () => {
    const { user, unmount } = await open();
    await submit(user, '새 댓글');
    unmount();
    await lastWrite().reject(mismatch());
    expect(reportSessionEnd.mock.calls).toEqual([[1, 'reauthRequired']]);
  });

  it('기다리는 동안 다른 곳으로 옮긴 포커스는 로그인 링크로 빼앗지 않는다', async () => {
    const { user, as } = await open();
    await submit(user, '새 댓글');
    act(() => (document.activeElement as HTMLElement).blur());
    await lastWrite().reject(mismatch());
    as(reauth);
    expect(document.body).toHaveFocus();
  });

  it('계약에 없는 수정·삭제의 불일치는 결과 불명으로 두고 인증을 끝내지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '내 수정');
    await user.click(button(T.save));
    expect(lastWrite().expectedMemberId).toBeUndefined();
    await lastWrite().reject(mismatch());
    expect(alerts()).toBe(T.editUnknown);
    await user.click(button(T.cancelEdit));
    await user.click(button(T.discardYes));
    await lastList().resolve(pageOf(1, [comment(9)]));
    await confirmDelete(user);
    await lastWrite().reject(mismatch());
    expect(alerts()).toBe(T.deleteUnknown);
    expect(reportSessionEnd).not.toHaveBeenCalled();
  });
});

describe('저장과 거의 동시에 도착한 이전 조회 (FE-D183 (3))', () => {
  it('저장한 본문을 덮지 않고 방송 없음도 알리지 않는다', async () => {
    const { user } = await open();
    await startEdit(user, '고친 글');
    await user.click(button(T.refresh));
    const before = lastList();
    await user.click(button(T.save));
    const saving = lastWrite();
    // 화면이 다시 그려지기 전에 두 응답이 이어서 온다
    await act(async () => {
      void saving.resolve(comment(9, { content: '고친 글', updatedAt: '2026-12-17T02:00:00Z' }));
      for (let i = 0; i < 3; i++) await Promise.resolve();
      void before.resolve(pageOf(1, [comment(9), comment(8, { authorId: 4 })]));
    });
    expect(before.signal?.aborted).toBe(true);
    expect(contents()[0]).toBe('고친 글');
    expect(onBroadcastNotFound).not.toHaveBeenCalled();
    await lastList().resolve(pageOf(1, [comment(9, { content: '고친 글' })]));
    expect(contents()).toEqual(['고친 글']);
  });
});
