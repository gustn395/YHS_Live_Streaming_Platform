import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { act, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { StrictMode } from 'react';
import { MemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import type { ApiRequest } from '../../shared/api/requestOptions';
import { createQueryClient } from '../../shared/query/queryClient';
import { ownerStatus, recording, recordingPage } from '../../test/recordingFixtures';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { ReplayLink } from './ReplayLink';
import { broadcastRecordingsQuery, recordingDetailQuery, recordingListQuery } from './recordingQueries';

// FE-T131: 방송자의 녹화 관리(FE-D258~FE-D262). 응답 시점은 테스트가 정하고, 가짜 Client는 취소 신호를 무시하고 늦게라도 답한다.
interface Call {
  method: string;
  path: string;
  signal: AbortSignal | undefined;
  resolve: (value?: unknown) => Promise<void>;
  reject: (error: Error) => Promise<void>;
}
let calls: Call[];
let queryClient: QueryClient;
/** 화면이 조회나 삭제를 기다리는 중이 아니다. 이 영역의 조회가 남아 있으면 화면도 계속 기다리므로 확인하지 않는다. */
async function settled() {
  if (queryClient.isMutating() > 0 || queryClient.isFetching({ predicate: ({ queryKey }) => queryKey[1] === 'status' || queryKey[1] === 'broadcast' }) > 0) return;
  await waitFor(() => {
    const region = screen.queryByRole('region', { name: '다시보기' });
    expect(region?.querySelector('[aria-disabled="true"]') ?? null).toBeNull();
    expect(region?.textContent ?? '').not.toContain('확인하고 있습니다');
  });
}
/** 응답하고, 마지막 응답이면 화면이 결과를 보일 때까지 기다린다. */
async function answer(respond: () => void) {
  await act(async () => respond());
  await settled();
}
const client = {
  request: ({ method, path, signal }: ApiRequest) =>
    new Promise((resolve, reject) => {
      calls.push({ method, path, signal, resolve: (value) => answer(() => resolve(value)), reject: (error) => answer(() => reject(error)) });
    }),
} as unknown as ApiClient;

const OWNER = 3;
const of = (path: string, method = 'get') => calls.filter((call) => call.method === method && call.path === path);
const statusCalls = () => of('/v1/broadcasts/5/recording/status');
const linkCalls = () => of('/v1/broadcasts/5/recordings');
const deletes = () => of('/v1/recordings/9', 'delete');
const last = (list: Call[]) => list.at(-1)!;

const http = (status: number, code?: string) => new ApiError({ kind: 'http', status, problem: code === undefined ? null : { code, fieldErrors: [] } });
const failed = (failure: ApiFailure) => new ApiError(failure);
const published = () => recordingPage([recording(9, { broadcastId: 5 })]);
const none = () => recordingPage([]);

const auth = (state: unknown) => ({ state }) as unknown as AuthContextValue;
const member = (memberId = OWNER, epoch = 1) => auth({ status: 'authenticated', epoch, principal: { memberId, role: 'USER' } });
const guest = (epoch = 2) => auth({ status: 'unauthenticated', epoch, reason: 'signedOut' });
/** 보고 있는 방송. */
interface Place {
  broadcastId: number;
  ownerId: number;
}
const HOME: Place = { broadcastId: 5, ownerId: OWNER };
const ui = (value: AuthContextValue, place = HOME) => (
  <StrictMode>
    <MemoryRouter>
      <QueryClientProvider client={queryClient}>
        <AuthContext value={value}>
          <ReplayLink client={client} {...place} />
        </AuthContext>
      </QueryClientProvider>
    </MemoryRouter>
  </StrictMode>
);
function mount(value = member()) {
  const view = render(ui(value));
  return { ...view, user: userEvent.setup(vi.isFakeTimers() ? { advanceTimers: vi.advanceTimersByTime } : {}), as: (next: AuthContextValue, place = HOME) => view.rerender(ui(next, place)) };
}
/** 두 첫 조회까지 끝낸 화면. */
async function open(status: unknown = ownerStatus(), links: unknown = published()) {
  const view = mount();
  await last(linkCalls()).resolve(links);
  await last(statusCalls()).resolve(status);
  return view;
}
type User = ReturnType<typeof userEvent.setup>;

const area = () => screen.getByRole('region', { name: '다시보기' });
const link = () => screen.queryByRole('link', { name: '다시보기 보러 가기' });
const button = (name: string) => screen.queryByRole('button', { name });
const recheck = (user: User) => user.click(button('다시 확인')!);
async function confirmDelete(user: User) {
  await user.click(await screen.findByRole('button', { name: '다시보기 삭제' }));
  await user.click(button('삭제')!);
}
const UNFINISHED = '삭제가 끝났는지 확인하지 못했습니다. 서버에서 아직 처리하고 있을 수 있으니 잠시 후 상태를 다시 확인해 주세요.';
const UNCHECKED = '삭제 결과를 확인할 수 없습니다. 상태를 다시 확인해 주세요.';
const STATUS_ERROR = '녹화 상태를 확인하지 못했습니다.';
const LINK_ERROR = '다시보기를 확인하지 못했습니다.';
const DELETED = '삭제된 다시보기입니다.';

beforeEach(() => {
  calls = [];
  queryClient = createQueryClient();
});
afterEach(() => {
  vi.useRealTimers();
});
/** 가만히 두어도 요청이 더 나가지 않는다. 가짜 시계를 쓰는 테스트에서만 부른다. */
async function expectNoMoreCalls() {
  const count = calls.length;
  await act(() => vi.advanceTimersByTimeAsync(10 * 60_000));
  expect(calls).toHaveLength(count);
}

describe('권한 (FE-D258)', () => {
  it.each([
    ['비로그인', guest()],
    ['다른 회원', member(4)],
    ['로그인 확인 중', auth({ status: 'initializing', epoch: 0, initRequestId: 1, initError: null })],
  ])('%s에게는 상태를 조회하지 않고 공개 링크만 보인다', async (_name, value) => {
    mount(value);
    await last(linkCalls()).resolve(published());
    expect(link()).toHaveAttribute('href', '/recordings/9');
    expect(statusCalls()).toEqual([]);
    expect(button('다시보기 삭제')).toBeNull();
    expect(button('다시 확인')).toBeNull();
  });

  it('로그인 확인이 끝나 방송자로 밝혀져도 공개 링크를 다시 조회하지 않는다', async () => {
    const { as } = mount(auth({ status: 'initializing', epoch: 0, initRequestId: 1, initError: null }));
    const before = linkCalls().length;
    as(member());
    expect(statusCalls()).not.toEqual([]);
    expect(linkCalls()).toHaveLength(before);
  });
});

describe('상태와 이유 (FE-D259)', () => {
  it.each([
    ['RECORDING', '녹화 파일을 모으고 있습니다.'],
    ['PROCESSING', '녹화를 처리하고 있습니다. 처리와 검증이 정상적으로 완료되면 자동으로 공개됩니다.'],
    ['WITHHELD', '공개가 보류되었습니다.'],
    ['UNAVAILABLE', '볼 수 있는 녹화가 없습니다.'],
    ['FAILED', '녹화를 처리하지 못했습니다.'],
  ])('%s: 문구를 보이고 공개 링크는 없으며 삭제할 수 있다', async (status, text) => {
    await open(ownerStatus({ status, expiresAt: null }));
    expect(within(area()).getByText(text)).toBeInTheDocument();
    expect(link()).toBeNull();
    expect(button('다시보기 삭제')).toBeInTheDocument();
    expect(area()).not.toHaveTextContent('만료');
  });

  it('공개됨은 만료일과 공개 링크를 함께 보인다', async () => {
    await open();
    expect(within(area()).getByText('공개됨')).toBeInTheDocument();
    expect(area().querySelector('time')).toHaveAttribute('dateTime', '2099-01-29T02:01:05Z');
    expect(link()).toBeInTheDocument();
    expect(button('다시보기 삭제')).toBeInTheDocument();
  });

  it('만료됨은 만료일을 보이고 삭제할 수 있지만 링크는 없다', async () => {
    await open(ownerStatus({ status: 'EXPIRED', expiresAt: '2026-12-01T00:00:00Z' }));
    expect(within(area()).getByText('보관 기간이 끝나 더 이상 볼 수 없습니다.')).toBeInTheDocument();
    expect(area().querySelector('time')).toHaveAttribute('dateTime', '2026-12-01T00:00:00Z');
    expect(link()).toBeNull();
    expect(button('다시보기 삭제')).toBeInTheDocument();
  });

  it('삭제됨은 링크와 삭제 버튼이 없다', async () => {
    await open(ownerStatus({ status: 'DELETED', expiresAt: null }));
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
    expect(link()).toBeNull();
    expect(button('다시보기 삭제')).toBeNull();
  });

  it.each([
    ['DURATION_LIMIT', '방송 시간이 녹화 한도를 넘어 녹화가 도중에 멈췄습니다.'],
    ['SIZE_LIMIT', '영상 크기가 녹화 한도를 넘어 녹화가 도중에 멈췄습니다.'],
    ['UNSUPPORTED_CODEC', '녹화할 수 없는 영상 형식으로 송출되어 녹화가 제한되었습니다.'],
    ['DISK_LOW', '서버의 저장 공간 사정으로 녹화가 제한되었습니다.'],
    ['DISK_UNKNOWN', '서버의 저장 공간 사정으로 녹화가 제한되었습니다.'],
    ['STORAGE_LIMIT', '서버의 저장 공간 사정으로 녹화가 제한되었습니다.'],
  ])('중지 이유 %s는 공개됨과 따로 보인다', async (stopReason, text) => {
    await open(ownerStatus({ stopReason }));
    expect(within(area()).getByText('공개됨')).toBeInTheDocument();
    expect(within(area()).getByText(text)).toBeInTheDocument();
    expect(link()).toBeInTheDocument();
  });

  it.each([
    ['LOST', '영상이나 음성의 일부가 빠졌거나 파일이 손상되었습니다.'],
    ['UNDETERMINED', '영상에 빈 시간이 있지만 원인을 확인할 수 없습니다.'],
    ['UNSUPPORTED_TRACKS', '하나로 합칠 수 없는 영상·음성 구성입니다.'],
    ['BOUNDARY_UNKNOWN', '공개해도 되는 녹화 범위를 확인할 수 없습니다.'],
  ])('보류 이유 %s', async (holdReason, text) => {
    await open(ownerStatus({ status: 'WITHHELD', holdReason, expiresAt: null }));
    expect(within(area()).getByText(text)).toBeInTheDocument();
  });

  it('녹화가 없으면 링크와 삭제 버튼 없이 알린다', async () => {
    await open(null);
    expect(within(area()).getByText('이 방송의 녹화가 없습니다.')).toBeInTheDocument();
    expect(link()).toBeNull();
    expect(button('다시보기 삭제')).toBeNull();
  });
});

describe('조회와 갱신 (FE-D260)', () => {
  it('다시 확인은 상태와 공개 링크를 한 번씩 함께 조회하고, 조회하는 동안 겹쳐 보내지 않는다', async () => {
    const { user } = await open(ownerStatus({ status: 'PROCESSING', expiresAt: null }), none());
    const [statuses, links] = [statusCalls().length, linkCalls().length];
    await recheck(user);
    await recheck(user);
    expect(statusCalls()).toHaveLength(statuses + 1);
    expect(linkCalls()).toHaveLength(links + 1);
    await last(linkCalls()).resolve(published());
    await last(statusCalls()).resolve(ownerStatus());
    expect(within(area()).getByText('공개됨')).toBeInTheDocument();
    expect(link()).toBeInTheDocument();
  });

  it('상태를 확인하는 동안에는 공개 링크를 먼저 보이지 않는다', async () => {
    const { as } = mount();
    await last(linkCalls()).resolve(published());
    as(member()); // 받아 둔 공개 조회 결과로 다시 그린다
    expect(link()).toBeNull();
    expect(within(area()).getByText('녹화 상태를 확인하고 있습니다.')).toBeInTheDocument();
  });

  it('상태 조회만 실패하면 실패를 알리고 공개 조회 결과를 따르며 삭제는 제공하지 않는다', async () => {
    mount();
    await last(linkCalls()).resolve(published());
    await last(statusCalls()).reject(http(404));
    expect(within(area()).getByText(STATUS_ERROR)).toBeInTheDocument();
    expect(within(area()).queryByText('이 방송의 녹화가 없습니다.')).toBeNull();
    expect(link()).toBeInTheDocument();
    expect(button('다시보기 삭제')).toBeNull();
    expect(button('다시 확인')).toBeInTheDocument();
  });

  it('공개 링크 조회만 실패하면 상태를 보이고 링크 쪽 실패만 알린다', async () => {
    mount();
    await last(linkCalls()).reject(http(500));
    await last(statusCalls()).resolve(ownerStatus());
    expect(within(area()).getByText('공개됨')).toBeInTheDocument();
    expect(within(area()).getByText(LINK_ERROR)).toBeInTheDocument();
    expect(within(area()).queryByText(STATUS_ERROR)).toBeNull();
  });

  it('갱신에서 공개가 아닌 상태가 확인되면 링크 조회가 실패해도 이전 링크를 남기지 않는다', async () => {
    const { user } = await open();
    expect(link()).toBeInTheDocument();
    await recheck(user);
    await last(statusCalls()).resolve(ownerStatus({ status: 'WITHHELD', holdReason: 'LOST', expiresAt: null }));
    await last(linkCalls()).reject(http(500));
    expect(link()).toBeNull();
    expect(within(area()).getByText(LINK_ERROR)).toBeInTheDocument();
  });

  it('갱신이 실패하면 이전 상태를 지금 상태처럼 보이지 않는다', async () => {
    const { user } = await open();
    await recheck(user);
    await last(linkCalls()).resolve(published());
    await last(statusCalls()).reject(http(500));
    expect(within(area()).getByText(STATUS_ERROR)).toBeInTheDocument();
    expect(within(area()).queryByText('공개됨')).toBeNull();
    expect(button('다시보기 삭제')).toBeNull();
  });

  it('공개됨인데 링크를 찾지 못했으면 그렇게 알리고 자동으로 되풀이하지 않는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    await open(ownerStatus(), none());
    expect(within(area()).getByText('공개된 다시보기를 아직 찾지 못했습니다. 잠시 후 다시 확인해 주세요.')).toBeInTheDocument();
    await expectNoMoreCalls();
  });
});

describe('삭제 (FE-D261)', () => {
  const list = () => queryClient.getQueryData(recordingListQuery(client, 1).queryKey);
  const detail = () => queryClient.getQueryData(recordingDetailQuery(client, 9).queryKey);
  const links = () => queryClient.getQueryData(broadcastRecordingsQuery(client, 5).queryKey);
  function fillCache() {
    queryClient.setQueryData(recordingListQuery(client, 1).queryKey, { page: 1, data: published() as never });
    queryClient.setQueryData(recordingDetailQuery(client, 9).queryKey, recording(9, { broadcastId: 5 }) as never);
  }

  it('확인 문구를 보이고 취소하면 보내지 않는다', async () => {
    const { user } = await open();
    await user.click(button('다시보기 삭제')!);
    const text =
      '다시보기를 삭제할까요? 삭제하면 되돌릴 수 없습니다. 방송, 채팅, 댓글은 그대로 남습니다. 삭제 전에 발급된 재생 주소로는 최대 1시간 동안 영상을 더 볼 수 있습니다.';
    expect(screen.getByRole('group', { name: '다시보기 삭제 확인' })).toHaveTextContent(text);
    expect(button('취소')).toHaveFocus();
    // 삭제 버튼은 확인을 여닫는다
    expect(button('다시보기 삭제')).toHaveAttribute('aria-expanded', 'true');
    await user.click(button('다시보기 삭제')!);
    expect(button('취소')).toBeNull();
    await user.click(button('다시보기 삭제')!);
    await user.click(button('취소')!);
    expect(deletes()).toEqual([]);
    expect(button('다시보기 삭제')).toHaveFocus();
  });

  it('한 번만 보내고, 204면 삭제됨으로 바꾸고 링크와 캐시를 없앤다', async () => {
    fillCache();
    const { user } = await open();
    await user.click(button('다시보기 삭제')!);
    // 화면이 다시 그려지기 전의 두 번째 클릭
    const yes = button('삭제')!;
    await act(async () => {
      yes.click();
      yes.click();
    });
    expect(deletes()).toHaveLength(1);
    const reads = statusCalls().length;
    await last(deletes()).resolve();
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
    expect(link()).toBeNull();
    expect(button('다시보기 삭제')).toBeNull();
    expect(list()).toBeUndefined();
    expect(detail()).toBeUndefined();
    expect(links()).toMatchObject({ items: [] });
    expect(statusCalls()).toHaveLength(reads);
    expect(button('다시 확인')).toHaveFocus();
  });

  it('삭제 전에 시작한 공개 조회가 늦게 끝나도 링크와 캐시가 되살아나지 않는다', async () => {
    const { user } = await open();
    await recheck(user);
    const lateLinks = last(linkCalls());
    await last(statusCalls()).resolve(ownerStatus());
    void queryClient.fetchQuery(recordingListQuery(client, 1)).catch(() => undefined);
    void queryClient.fetchQuery(recordingDetailQuery(client, 9)).catch(() => undefined);
    const [lateList, lateDetail] = [last(of('/v1/recordings')), last(of('/v1/recordings/9'))];
    await confirmDelete(user);
    await last(deletes()).resolve();
    await lateLinks.resolve(published());
    await lateList.resolve(published());
    await lateDetail.resolve(recording(9, { broadcastId: 5 }));
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
    expect(link()).toBeNull();
    expect(links()).toMatchObject({ items: [] });
    expect(list()).toBeUndefined();
    expect(detail()).toBeUndefined();
  });

  it('조회에서 삭제됨이 확인돼도 같은 캐시를 없애고, 함께 시작한 공개 조회의 늦은 응답을 버린다', async () => {
    const { user } = await open();
    fillCache();
    await recheck(user);
    const lateLinks = last(linkCalls());
    await last(statusCalls()).resolve(ownerStatus({ status: 'DELETED', expiresAt: null }));
    await lateLinks.resolve(published());
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
    expect(within(area()).queryByText(LINK_ERROR)).toBeNull();
    expect(link()).toBeNull();
    expect(links()).toMatchObject({ items: [] });
    expect(list()).toBeUndefined();
    expect(detail()).toBeUndefined();
  });

  it('삭제된 뒤에는 다시 확인의 상태 조회가 실패해도 링크를 되살리지 않는다', async () => {
    const { user } = await open();
    await confirmDelete(user);
    await last(deletes()).resolve();
    await recheck(user);
    await last(linkCalls()).resolve(published());
    await last(statusCalls()).reject(http(500));
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
    expect(link()).toBeNull();
  });

  describe('결과 불명', () => {
    async function unknown(error: Error = failed({ kind: 'timeout' })) {
      const view = await open();
      await confirmDelete(view.user);
      const reads = statusCalls().length;
      await last(deletes()).reject(error);
      expect(statusCalls()).toHaveLength(reads + 1);
      return view;
    }

    it.each([
      ['시간 초과', failed({ kind: 'timeout' })],
      ['연결 끊김', failed({ kind: 'network' })],
      ['서버 오류', http(500, 'COMMON_INTERNAL_ERROR')],
      ['코드가 없는 503', http(503)],
      ['이미 없는 녹화', http(404, 'RECORDING_NOT_FOUND')],
    ])('%s이면 상태를 한 번 조회하고, 삭제됨이면 삭제된 것으로 본다', async (_name, error) => {
      await unknown(error);
      await last(statusCalls()).resolve(ownerStatus({ status: 'DELETED', expiresAt: null }));
      expect(within(area()).getByText(DELETED)).toBeInTheDocument();
      expect(link()).toBeNull();
      expect(area()).not.toHaveTextContent('확인하지 못했습니다');
      expect(deletes()).toHaveLength(1);
    });

    it('시간 초과 뒤 아직 공개됨이어도 실패로 단정하지 않고, 자동으로 다시 조회하거나 보내지 않는다', async () => {
      vi.useFakeTimers({ shouldAdvanceTime: true });
      const { user } = await unknown();
      await last(statusCalls()).resolve(ownerStatus());
      expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
      expect(area()).not.toHaveTextContent('삭제하지 못했습니다');
      expect(button('다시보기 삭제')).toBeInTheDocument();
      await expectNoMoreCalls();
      // 늦게 끝난 서버의 삭제는 다시 확인으로 드러난다
      await recheck(user);
      await last(linkCalls()).resolve(none());
      await last(statusCalls()).resolve(ownerStatus({ status: 'DELETED', expiresAt: null }));
      expect(within(area()).getByText(DELETED)).toBeInTheDocument();
      expect(within(area()).queryByText(UNFINISHED)).toBeNull();
    });

    it('재조회도 실패하면 결과를 단정하지 않고 삭제 대신 다시 확인만 제공한다', async () => {
      const { user } = await unknown();
      await last(statusCalls()).reject(failed({ kind: 'network' }));
      expect(within(area()).getByText(UNCHECKED)).toBeInTheDocument();
      expect(button('다시보기 삭제')).toBeNull();
      await recheck(user);
      await last(linkCalls()).resolve(published());
      await last(statusCalls()).resolve(ownerStatus());
      expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
      expect(button('다시보기 삭제')).toBeInTheDocument();
    });

    it('다시 보낸 삭제가 거부돼도 앞선 요청의 결과가 불명이라는 안내를 지우지 않는다', async () => {
      const { user } = await unknown();
      await last(statusCalls()).resolve(ownerStatus());
      await confirmDelete(user);
      await last(deletes()).reject(http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'));
      expect(deletes()).toHaveLength(2);
      expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
      expect(within(area()).getByText('삭제 요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.')).toBeInTheDocument();
    });

    it('재조회에서 녹화 없음이면 그렇게 알리고 삭제를 제공하지 않는다', async () => {
      await unknown();
      await last(statusCalls()).resolve(null);
      expect(within(area()).getByText('이 방송의 녹화가 없습니다.')).toBeInTheDocument();
      expect(button('다시보기 삭제')).toBeNull();
    });
  });

  it.each([
    ['방송이 끝나지 않음', http(409, 'RECORDING_DELETE_NOT_ALLOWED'), '끝난 방송의 다시보기만 삭제할 수 있습니다.', true],
    ['세션 저장소 장애', http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), '삭제 요청을 처리하지 못했습니다. 잠시 후 다시 시도해 주세요.', true],
    ['인증만 갱신됨', failed({ kind: 'session-renewed' }), '로그인 상태를 갱신했습니다. 다시 시도해 주세요.', true],
    ['권한 없음', http(403, 'AUTH_ACCESS_DENIED'), '이 다시보기를 삭제할 권한이 없습니다.', false],
    ['인증 없음', http(401, 'AUTH_UNAUTHENTICATED'), '로그인 상태를 확인하지 못해 삭제하지 않았습니다.', false],
  ])('명시적 거부는 상태를 다시 조회하지 않고 알린다: %s', async (_name, error, text, retryable) => {
    const { user } = await open();
    await confirmDelete(user);
    const count = calls.length;
    await last(deletes()).reject(error);
    expect(within(area()).getByText(text)).toBeInTheDocument();
    expect(calls).toHaveLength(count);
    expect(button('다시보기 삭제') !== null).toBe(retryable);
    expect(within(area()).getByText('공개됨')).toBeInTheDocument();
  });

  it('권한 없음으로 거부된 뒤에는 상태를 다시 확인해야 삭제할 수 있다', async () => {
    const { user } = await open();
    await confirmDelete(user);
    await last(deletes()).reject(http(403, 'AUTH_ACCESS_DENIED'));
    expect(button('다시보기 삭제')).toBeNull();
    await recheck(user);
    await last(linkCalls()).resolve(published());
    await last(statusCalls()).resolve(ownerStatus());
    expect(button('다시보기 삭제')).toBeInTheDocument();
    expect(area()).not.toHaveTextContent('권한이 없습니다');
  });

  it('화면을 떠난 뒤 삭제가 끝나도 캐시에 이전 다시보기를 남기지 않는다', async () => {
    fillCache();
    const { user, unmount } = await open();
    await confirmDelete(user);
    unmount();
    await last(deletes()).resolve();
    expect(list()).toBeUndefined();
    expect(detail()).toBeUndefined();
    expect(links()).toMatchObject({ items: [] });
  });
});

describe('삭제하는 동안 나갔다 돌아온 화면 (FE-D261)', () => {
  /** 삭제를 보내고 나갔다가 같은 방송으로 돌아온다. */
  async function leaveAndReturn() {
    const first = await open();
    await confirmDelete(first.user);
    first.unmount();
    // 이전 화면의 상태 캐시가 지워진 뒤에 돌아온다
    await waitFor(() => expect(queryClient.getQueryCache().findAll({ queryKey: ['recording', 'status'] })).toEqual([]));
    return mount();
  }

  it('첫 상태 조회가 끝나기 전에 삭제가 성공하면 삭제됨을 보인다', async () => {
    await leaveAndReturn();
    const late = last(statusCalls());
    await last(deletes()).resolve();
    await late.resolve(ownerStatus());
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
    expect(link()).toBeNull();
    expect(button('다시보기 삭제')).toBeNull();
  });

  it('삭제가 끝나기 전에는 상태를 받아도 두 번째 삭제를 보낼 수 없다', async () => {
    await leaveAndReturn();
    await last(linkCalls()).resolve(published());
    await last(statusCalls()).resolve(ownerStatus());
    expect(await within(area()).findByText('공개됨')).toBeInTheDocument();
    expect(within(area()).getByText('다시보기를 삭제하고 있습니다.')).toBeInTheDocument();
    expect(button('다시보기 삭제')).toBeNull();
    expect(deletes()).toHaveLength(1);
  });

  it('결과를 모르면 삭제가 끝난 뒤의 상태를 다시 조회하고 안내를 남긴다', async () => {
    await leaveAndReturn();
    const before = last(statusCalls());
    await last(deletes()).reject(failed({ kind: 'timeout' }));
    const after = last(statusCalls());
    expect(after).not.toBe(before);
    await last(linkCalls()).resolve(published());
    await after.resolve(ownerStatus());
    expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
  });
});

describe('삭제하는 동안 다른 방송으로 이동 (FE-D261·FE-D262)', () => {
  const MINE: Place = { broadcastId: 6, ownerId: OWNER };
  const THEIRS: Place = { broadcastId: 7, ownerId: 4 };
  const DELETING = '다시보기를 삭제하고 있습니다.';
  const places: [string, Place][] = [
    ['본인', MINE],
    ['타인', THEIRS],
  ];
  const deletions = () => queryClient.getMutationCache().getAll();
  /** 방송 5의 삭제를 보낸 화면. */
  async function deleting() {
    const view = await open();
    await confirmDelete(view.user);
    return view;
  }
  /** 방송 5의 삭제 결과를 모르는 화면. */
  async function unknown() {
    const view = await deleting();
    await last(deletes()).reject(failed({ kind: 'timeout' }));
    await last(statusCalls()).resolve(ownerStatus());
    expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
    return view;
  }
  /** 본인의 방송 6에서 상태까지 받는다. */
  async function visitMine(as: (next: AuthContextValue, place?: Place) => void) {
    as(member(), MINE);
    await last(of('/v1/broadcasts/6/recordings')).resolve(none());
    await last(of('/v1/broadcasts/6/recording/status')).resolve(ownerStatus({ recordingId: 16, broadcastId: 6, status: 'FAILED', expiresAt: null }));
    expect(await within(area()).findByText('녹화를 처리하지 못했습니다.')).toBeInTheDocument();
  }

  it.each(places)('%s 방송에 다녀와도 삭제 중임을 보이고 두 번째 삭제를 막는다', async (_name, place) => {
    const { as } = await deleting();
    as(member(), place);
    as(member());
    await last(statusCalls()).resolve(ownerStatus());
    expect(await within(area()).findByText('공개됨')).toBeInTheDocument();
    expect(within(area()).getByText(DELETING)).toBeInTheDocument();
    expect(button('다시보기 삭제')).toBeNull();
    expect(deletes()).toHaveLength(1);
  });

  it.each(places)('%s 방송에 다녀와도 결과를 모르는 삭제의 안내를 남긴다', async (_name, place) => {
    const { as } = await unknown();
    as(member(), place);
    as(member());
    await last(statusCalls()).resolve(ownerStatus());
    expect(await within(area()).findByText('공개됨')).toBeInTheDocument();
    expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
  });

  it('거부된 삭제의 안내는 다른 방송에 다녀오면 지운다', async () => {
    const { as } = await deleting();
    await last(deletes()).reject(http(403, 'AUTH_ACCESS_DENIED'));
    expect(button('다시보기 삭제')).toBeNull();
    as(member(), MINE);
    as(member());
    await last(statusCalls()).resolve(ownerStatus());
    expect(await screen.findByRole('button', { name: '다시보기 삭제' })).toBeInTheDocument();
  });

  it('진행 중인 삭제는 다른 방송의 표시와 삭제에 영향을 주지 않는다', async () => {
    const { user, as } = await deleting();
    await visitMine(as);
    expect(within(area()).queryByText(DELETING)).toBeNull();
    await confirmDelete(user);
    expect(of('/v1/recordings/16', 'delete')).toHaveLength(1);
    // 방송 5의 결과를 몰라도 방송 6의 상태를 다시 조회하지 않는다
    const before = calls.length;
    await last(deletes()).reject(failed({ kind: 'timeout' }));
    expect(calls).toHaveLength(before);
    await last(of('/v1/recordings/16', 'delete')).resolve();
    expect(within(area()).getByText(DELETED)).toBeInTheDocument();
  });

  it('결과를 모르는 삭제는 다른 방송에 보이지 않고, 그 방송의 다시 확인으로 지워지지 않는다', async () => {
    const { user, as } = await unknown();
    await visitMine(as);
    expect(within(area()).queryByText(UNFINISHED)).toBeNull();
    expect(button('다시보기 삭제')).toBeInTheDocument();
    await recheck(user);
    as(member());
    await last(statusCalls()).resolve(ownerStatus());
    expect(await within(area()).findByText(UNFINISHED)).toBeInTheDocument();
  });

  it.each([
    ['로그아웃', guest()],
    ['다른 회원', member(4, 2)],
    ['같은 회원의 새 로그인', member(OWNER, 2)],
  ])('다른 방송을 보다가 인증이 바뀌면(%s) 진행 중이거나 결과를 모르는 기록을 모두 지운다', async (_name, next) => {
    const { user, as } = await unknown();
    await visitMine(as);
    await confirmDelete(user);
    as(member(), THEIRS);
    expect(deletions()).toHaveLength(2);
    as(next, THEIRS);
    expect(deletions()).toEqual([]);
  });

  it('결과를 모르는 기록은 그 방송을 떠나고 5분까지만 남는다', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    const { as } = await unknown();
    as(member(), THEIRS);
    await act(() => vi.advanceTimersByTimeAsync(4 * 60_000 + 50_000));
    expect(deletions()).toHaveLength(1);
    await act(() => vi.advanceTimersByTimeAsync(11_000));
    expect(deletions()).toEqual([]);
  });
});

describe('회원 변경과 로그아웃 (FE-D262)', () => {
  it('결과를 모르는 삭제가 남아 있어도 다시 로그인한 화면과 캐시에는 없다', async () => {
    const { user, as } = await open();
    await confirmDelete(user);
    await last(deletes()).reject(failed({ kind: 'timeout' }));
    await last(statusCalls()).resolve(ownerStatus());
    expect(within(area()).getByText(UNFINISHED)).toBeInTheDocument();
    as(member(OWNER, 2));
    await last(statusCalls()).resolve(ownerStatus());
    expect(within(area()).queryByText(UNFINISHED)).toBeNull();
    expect(queryClient.getMutationCache().getAll()).toEqual([]);
  });

  const cachedStatuses = () => queryClient.getQueryCache().findAll({ queryKey: ['recording', 'status'] });

  it.each([
    ['로그아웃', guest()],
    ['다른 회원', member(4, 2)],
  ])('%s하면 상태와 관리 기능을 지우고 진행 중인 조회를 취소하며 늦은 응답을 버린다', async (_name, next) => {
    const { user, as } = await open(ownerStatus({ stopReason: 'SIZE_LIMIT' }));
    await recheck(user);
    const late = last(statusCalls());
    as(next);
    expect(late.signal?.aborted).toBe(true);
    expect(within(area()).queryByText('공개됨')).toBeNull();
    expect(area()).not.toHaveTextContent('녹화 한도');
    expect(button('다시보기 삭제')).toBeNull();
    await late.resolve(ownerStatus({ status: 'FAILED', expiresAt: null }));
    await waitFor(() => expect(cachedStatuses()).toEqual([]));
    expect(within(area()).queryByText('녹화를 처리하지 못했습니다.')).toBeNull();
  });

  it('같은 회원이 다시 로그인하면 이전 안내 없이 새로 조회한다', async () => {
    const { user, as } = await open();
    await confirmDelete(user);
    await last(deletes()).reject(http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'));
    const before = statusCalls().length;
    as(member(OWNER, 2));
    expect(statusCalls().length).toBeGreaterThan(before);
    expect(within(area()).queryByText('공개됨')).toBeNull();
    expect(area()).not.toHaveTextContent('삭제 요청을 처리하지 못했습니다');
  });

  it('이전 회원의 삭제가 늦게 끝나도 새 화면의 상태를 바꾸지 않는다', async () => {
    const { user, as } = await open();
    await confirmDelete(user);
    const late = last(deletes());
    as(member(OWNER, 2));
    await last(statusCalls()).resolve(ownerStatus());
    // 세대가 바뀐 요청은 공통 Client가 취소로 끝낸다(FE-D011)
    await late.reject(failed({ kind: 'canceled' }));
    expect(within(area()).getByText('공개됨')).toBeInTheDocument();
    expect(area()).not.toHaveTextContent('확인하지 못했습니다');
    expect(button('다시보기 삭제')).toBeInTheDocument();
  });
});
