import { act, render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { StrictMode } from 'react';
import { createMemoryRouter } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, onTestFinished, vi } from 'vitest';
import { LOGOUT_TEXT } from '../../features/auth/logoutText';
import { createMemberAuthAdapter } from '../../features/auth/memberAuthAdapter';
import { BROADCAST_DETAIL_TEXT } from '../../features/broadcast/broadcastText';
import { startPublish, type MediaConnectionState, type PublishOptions, type SessionCleanup } from '../../features/streaming/mediaConnection';
import { CAMERA_FAILURE_TEXT, CAMERA_TEXT as C, MICROPHONE_FAILURE_TEXT, publishText, SCREEN_FAILURE_TEXT, STUDIO_TEXT as T } from '../../features/streaming/studioText';
import { MediaError } from '../../features/streaming/mediaFetch';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { createFakeLocks } from '../../test/fakeLocks';
import { cameraStream, deferred, FakeAudioContext, type FakeMediaStream, installFakeMedia, installFakeWakeLock, micStream, screenStream } from '../../test/fakeMedia';
import { server } from '../../test/msw/server';
import { LAYOUT_TEXT } from '../layout/layoutText';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T093~FE-T096: 방송 스튜디오 화면(FE-D113~FE-D123). 실제 라우터·인증·공통 Client로 띄우고, WHIP 연결과 미디어 장치만 가짜다.
vi.mock('../../features/streaming/mediaConnection', async (importOriginal) => ({
  ...(await importOriginal<typeof import('../../features/streaming/mediaConnection')>()),
  startPublish: vi.fn(),
}));

const PROBLEM = { 'Content-Type': 'application/problem+json' };
const problem = (status: number, code: string) => HttpResponse.json({ status, code }, { status, headers: PROBLEM });
const TIME = '2026-12-11T10:00:00Z';
type Status = 'READY' | 'LIVE' | 'INTERRUPTED' | 'ENDED';
const detail = (status: Status, ownerId = 7) => ({
  id: 5,
  ownerId,
  ownerNickname: '테스터',
  title: '내 방송 5',
  description: null,
  status,
  startedAt: status === 'READY' ? null : TIME,
  interruptedAt: status === 'INTERRUPTED' ? TIME : null,
  reconnectDeadlineAt: status === 'INTERRUPTED' ? '2999-12-11T10:03:00Z' : null,
  endedAt: status === 'ENDED' ? TIME : null,
  createdAt: TIME,
});
const ME = {
  memberId: 7,
  accountType: 'LOCAL',
  username: 'tester01',
  email: 'tester@example.com',
  emailVerified: true,
  nickname: '테스터',
  role: 'USER',
  accountStatus: 'ACTIVE',
};
const PREPARED = {
  broadcastId: 5,
  streamSessionId: '3f2b8c1e-7a4d-4e5f-9b6a-1c2d3e4f5a6b',
  publishUrl: 'http://localhost:3000/live/0123456789abcdef0123456789abcdef/whip',
  publishCredential: 'secret',
  credentialExpiresAt: TIME,
};

const publishMock = vi.mocked(startPublish);
const close = vi.fn<() => Promise<SessionCleanup>>();
let media: ReturnType<typeof installFakeMedia>;
let respondDetail: () => Response | Promise<Response>;
let respondStart: () => Response | Promise<Response>;
let respondReconnect: () => Response | Promise<Response>;
let respondStop: () => Response | Promise<Response>;
let detailCalls = 0;
let startCalls = 0;
let reconnectCalls = 0;
let stopCalls = 0;
let csrf = 0;

const emit = (state: MediaConnectionState) => act(() => (publishMock.mock.calls.at(-1)?.[0] as PublishOptions).onStateChange(state));
const allEnded = (stream: FakeMediaStream) => stream.tracks.every((t) => t.readyState === 'ended');
/** 조회 응답으로 종료가 확인되면 정리는 화면 문구가 바뀐 뒤 effect에서 실행된다. 문구가 아니라 정리 자체를 기다린다(FE-D154). */
const released = (stream: FakeMediaStream) => waitFor(() => expect(allEnded(stream)).toBe(true));
const button = (name: string) => screen.getByRole('button', { name });
const dialog = () => screen.queryByRole('alertdialog');

function renderApp(path = '/app/broadcasts/5/studio') {
  const adapter = createMemberAuthAdapter({ client: apiClient, locks: createFakeLocks() as unknown as LockManager, Channel: createFakeBroadcastChannelClass().Channel });
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(
    <StrictMode>
      <AppProviders router={router} adapter={adapter} client={apiClient} />
    </StrictMode>,
  );
  return { router, user: userEvent.setup() };
}

async function ready() {
  const app = renderApp();
  await screen.findByRole('heading', { name: '내 방송 5' });
  return app;
}
async function selected(stream = screenStream(true)) {
  const app = await ready();
  media.mediaDevices.getDisplayMedia.mockResolvedValueOnce(stream);
  await app.user.click(button(T.selectScreen));
  await screen.findByRole('button', { name: T.changeScreen });
  return { ...app, stream };
}
async function publishing(stream = screenStream(true)) {
  const app = await selected(stream);
  await app.user.click(button(T.start));
  await waitFor(() => expect(publishMock).toHaveBeenCalled());
  emit({ kind: 'connected' });
  return app;
}
/** 다음 상태 조회를 탭 복귀로 앞당긴다. */
async function poll() {
  const before = detailCalls;
  act(() => void document.dispatchEvent(new Event('visibilitychange')));
  await waitFor(() => expect(detailCalls).toBeGreaterThan(before));
}

beforeEach(() => {
  localStorage.clear();
  sessionStorage.clear();
  csrf += 1;
  document.cookie = `XSRF-TOKEN=studio${csrf}; path=/`;
  media = installFakeMedia();
  publishMock.mockReset();
  close.mockReset();
  close.mockResolvedValue('deleted');
  publishMock.mockImplementation(() => ({ close, replaceVideoTrack: () => Promise.resolve() }));
  detailCalls = 0;
  startCalls = 0;
  reconnectCalls = 0;
  stopCalls = 0;
  respondDetail = () => HttpResponse.json(detail('READY'));
  respondStart = () => HttpResponse.json(PREPARED, { status: 201 });
  respondReconnect = () => HttpResponse.json({ ...PREPARED, publishCredential: 'fresh' }, { status: 201 });
  respondStop = () => HttpResponse.json({ broadcastId: 5, status: 'ENDED', mediaStopped: true });
  server.use(
    http.get('*/api/v1/members/me', () => HttpResponse.json(ME)),
    http.post('*/api/v1/auth/refresh', () => problem(401, 'AUTH_REFRESH_INVALID')),
    http.post('*/api/v1/auth/logout', () => new HttpResponse(null, { status: 204 })),
    http.get('*/api/v1/auth/csrf', () => {
      csrf += 1;
      document.cookie = `XSRF-TOKEN=studio${csrf}; path=/`;
      return new HttpResponse(null, { status: 204 });
    }),
    http.get('*/api/v1/broadcasts/5', () => {
      detailCalls += 1;
      return respondDetail();
    }),
    http.post('*/api/v1/broadcasts/5/start', () => {
      startCalls += 1;
      return respondStart();
    }),
    http.post('*/api/v1/broadcasts/5/reconnect', () => {
      reconnectCalls += 1;
      return respondReconnect();
    }),
    http.post('*/api/v1/broadcasts/5/stop', () => {
      stopCalls += 1;
      return respondStop();
    }),
  );
});
afterEach(() => {
  media.uninstall();
  vi.unstubAllGlobals();
});

describe('진입', () => {
  it('로그인하지 않았으면 로그인 화면으로 보내고 방송을 조회하지 않는다', async () => {
    server.use(http.get('*/api/v1/members/me', () => problem(401, 'AUTH_UNAUTHENTICATED')));
    const { router } = renderApp();
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(router.state.location.search).toBe('?from=%2Fapp%2Fbroadcasts%2F5%2Fstudio');
    expect(detailCalls).toBe(0);
  });

  it('다른 회원의 방송이면 안내만 보인다', async () => {
    respondDetail = () => HttpResponse.json(detail('READY', 8));
    renderApp();
    expect(await screen.findByText(T.notOwner)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.selectScreen })).toBeNull();
  });

  it('ENDED 방송이면 송출할 수 없다고 안내한다', async () => {
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    renderApp();
    expect(await screen.findByText(T.notReady)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.selectScreen })).toBeNull();
  });

  it('INTERRUPTED 방송이면 들어와 캡처한 뒤 다시 연결할 수 있다(FE-D129)', async () => {
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    const app = renderApp();
    await screen.findByRole('heading', { name: '내 방송 5' });
    expect(button(T.reconnect)).toBeDisabled();
    expect(screen.getByText(T.reconnectNeedsCapture)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.start })).toBeNull();
    media.mediaDevices.getDisplayMedia.mockResolvedValueOnce(screenStream(true));
    await app.user.click(button(T.selectScreen));
    await waitFor(() => expect(button(T.reconnect)).toBeEnabled());
    await app.user.click(button(T.reconnect));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(1));
    expect(reconnectCalls).toBe(1);
    expect(startCalls).toBe(0);
    expect((publishMock.mock.calls[0]?.[0] as PublishOptions).credential).toBe('fresh');
  });

  it('LIVE 방송이면 안내와 상태 조회만 하고, INTERRUPTED가 확인되면 캡처를 연다(FE-D129)', async () => {
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    renderApp();
    expect(await screen.findByText(T.liveWaiting)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.selectScreen })).toBeNull();
    expect(screen.queryByRole('button', { name: T.end })).toBeNull();
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    expect(await screen.findByRole('button', { name: T.selectScreen })).toBeInTheDocument();
  });

  it('LIVE 대기 중 상태 조회가 실패하면 알리고 다시 시도할 수 있다', async () => {
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    const { user } = renderApp();
    await screen.findByText(T.liveWaiting);
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    await poll();
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.staleWarning)).toBeInTheDocument();
    expect(screen.getByText(T.liveWaiting)).toBeInTheDocument();
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await user.click(button(BROADCAST_DETAIL_TEXT.retry));
    expect(await screen.findByRole('button', { name: T.selectScreen })).toBeInTheDocument();
  });

  it('없는 방송과 요청할 수 없는 ID를 안내한다', async () => {
    respondDetail = () => problem(404, 'BROADCAST_NOT_FOUND');
    const { router } = renderApp();
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.notFound)).toBeInTheDocument();
    const before = detailCalls;
    await act(() => router.navigate('/app/broadcasts/abc/studio'));
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.notFound)).toBeInTheDocument();
    expect(detailCalls).toBe(before);
  });

  it('앞자리 0인 ID는 표준 주소로 바꾼다', async () => {
    const { router } = renderApp('/app/broadcasts/005/studio');
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/broadcasts/5/studio'));
  });

  it('조회에 실패하면 다시 시도할 수 있다', async () => {
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user } = renderApp();
    await screen.findByText(BROADCAST_DETAIL_TEXT.loadError);
    respondDetail = () => HttpResponse.json(detail('READY'));
    await user.click(button(BROADCAST_DETAIL_TEXT.retry));
    expect(await screen.findByRole('button', { name: T.selectScreen })).toBeInTheDocument();
  });
});

describe('캡처와 미리보기', () => {
  it('화면을 고르기 전에는 시작할 수 없고, 고르면 소리 없는 미리보기를 보인다', async () => {
    const { user } = await ready();
    expect(button(T.start)).toBeDisabled();
    const stream = screenStream(true);
    media.mediaDevices.getDisplayMedia.mockResolvedValueOnce(stream);
    await user.click(button(T.selectScreen));
    const video = await screen.findByLabelText<HTMLVideoElement>(T.preview);
    expect(video.srcObject).toBe(stream);
    expect(video.muted).toBe(true);
    expect(button(T.start)).toBeEnabled();
    expect(startCalls).toBe(0);
  });

  it('화면 선택 취소와 마이크 거부를 안내한다', async () => {
    const { user } = await ready();
    const deny = () => Promise.reject(new DOMException('', 'NotAllowedError'));
    media.mediaDevices.getDisplayMedia.mockImplementationOnce(deny);
    media.mediaDevices.getUserMedia.mockImplementationOnce(deny);
    await user.click(button(T.selectScreen));
    expect(await screen.findByText(SCREEN_FAILURE_TEXT.denied)).toBeInTheDocument();
    await user.click(button(T.openMicrophone));
    expect(await screen.findByText(MICROPHONE_FAILURE_TEXT.denied)).toBeInTheDocument();
  });

  it('소리가 없으면 경고하되 시작할 수 있고, 마이크를 켜면 경고가 사라진다', async () => {
    const { user } = await selected(screenStream(false));
    expect(screen.getByText(T.noSound)).toBeInTheDocument();
    expect(screen.getByText(T.noScreenAudio)).toBeInTheDocument();
    expect(button(T.start)).toBeEnabled();
    await user.click(button(T.openMicrophone));
    await waitFor(() => expect(screen.queryByText(T.noSound)).toBeNull());
    await user.click(button(T.mute));
    expect(screen.getByText(T.noSound)).toBeInTheDocument();
    await user.click(button(T.unmute));
    expect(screen.queryByText(T.noSound)).toBeNull();
  });

  it('마이크 장치를 바꾼다', async () => {
    const { user } = await ready();
    await user.click(button(T.openMicrophone));
    const select = await screen.findByLabelText(T.microphoneDevice);
    expect(select).toHaveValue('mic-1');
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(micStream('mic-2'));
    await user.selectOptions(select, 'mic-2');
    await waitFor(() => expect(screen.getByLabelText(T.microphoneDevice)).toHaveValue('mic-2'));
  });
});

describe('송출', () => {
  it('시작을 여러 번 눌러도 송출 준비 요청은 한 번이다', async () => {
    const { user } = await selected();
    await user.dblClick(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(1));
    expect(startCalls).toBe(1);
  });

  it('연결돼도 방송 상태는 서버 응답대로 보이고, LIVE가 되어도 스튜디오를 유지한다', async () => {
    await publishing();
    expect(screen.getByText(publishText({ kind: 'connected' }))).toBeInTheDocument();
    expect(screen.getByText(T.broadcastStatus('방송 예정'))).toBeInTheDocument();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    expect(await screen.findByText(T.broadcastStatus('방송 중'))).toBeInTheDocument();
    expect(button(T.stop)).toBeInTheDocument();
  });

  it('송출 서버 장애(503)는 다른 송출 진행 중과 구분해 안내한다', async () => {
    respondStart = () => problem(503, 'MEDIA_SERVER_UNAVAILABLE');
    const { user } = await selected();
    await user.click(button(T.start));
    expect(await screen.findByText(/송출 서버에 일시적으로 연결할 수 없습니다/)).toBeInTheDocument();
    expect(screen.queryByText(/다른 송출이 진행 중/)).toBeNull();
  });

  it('송출 준비가 거부되면 이유를 안내하고 다시 시작할 수 있다', async () => {
    respondStart = () => problem(409, 'STREAM_SESSION_IN_USE');
    const { user } = await selected();
    await user.click(button(T.start));
    expect(await screen.findByText(/다른 송출이 진행 중/)).toBeInTheDocument();
    expect(button(T.start)).toBeEnabled();
  });

  it('연결이 끊겨도 방송 종료로 단정하지 않고, 서버가 INTERRUPTED가 되면 시작 대신 다시 연결을 보인다', async () => {
    await publishing();
    const failure = { kind: 'connection-failed' } as const;
    emit({ kind: 'failed', failure });
    expect(screen.getByText(publishText({ kind: 'failed', error: new MediaError(failure) }))).toBeInTheDocument();
    expect(screen.getByText(T.broadcastStatus('방송 예정'))).toBeInTheDocument();
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    expect(await screen.findByRole('button', { name: T.reconnect })).toBeEnabled();
    expect(screen.queryByRole('button', { name: T.start })).toBeNull();
    expect(screen.queryByText(T.ended)).toBeNull();
  });

  it('연결이 끊긴 뒤 남은 화면과 마이크를 끌 수 있다', async () => {
    const { stream, user } = await publishing();
    const mic = micStream();
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(mic);
    await user.click(button(T.openMicrophone));
    await screen.findByLabelText(T.microphoneDevice);
    expect(screen.queryByRole('button', { name: T.releaseCapture })).toBeNull();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    expect(allEnded(stream) || allEnded(mic)).toBe(false);
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    await screen.findByRole('button', { name: T.reconnect });
    await user.click(button(T.releaseCapture));
    expect(allEnded(stream) && allEnded(mic)).toBe(true);
    expect(FakeAudioContext.all.every((c) => c.state === 'closed')).toBe(true);
    expect(screen.queryByRole('button', { name: T.releaseCapture })).toBeNull();
    expect(screen.queryByText(T.ended)).toBeNull();
  });

  it('송출 중 화면 공유가 끝나면 다시 고르게 안내하고 연결을 유지한다', async () => {
    const { stream } = await publishing();
    act(() => stream.tracks.forEach((t) => t.endByUser()));
    expect(screen.getByText(T.screenEndedPublishing)).toBeInTheDocument();
    expect(button(T.stop)).toBeInTheDocument();
    expect(close).not.toHaveBeenCalled();
  });
});

describe('서버 상태', () => {
  it('ENDED가 확인되면 미디어를 모두 정리한다', async () => {
    const { stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    await poll();
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    await released(stream);
    expect(close).toHaveBeenCalledTimes(1);
    expect(FakeAudioContext.all.every((c) => c.state === 'closed')).toBe(true);
    expect(screen.queryByRole('button', { name: T.start })).toBeNull();
  });

  it('상태 조회가 실패해도 송출을 유지하고 다시 확인할 수 있다', async () => {
    const { stream, user } = await publishing();
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    await poll();
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.staleWarning)).toBeInTheDocument();
    expect(close).not.toHaveBeenCalled();
    expect(allEnded(stream)).toBe(false);
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await user.click(button(BROADCAST_DETAIL_TEXT.retry));
    expect(await screen.findByText(T.broadcastStatus('방송 중'))).toBeInTheDocument();
  });
});

describe('캡처하는 동안의 상태 조회(FE-D118)', () => {
  const setHidden = (hidden: boolean) =>
    act(() => {
      Object.defineProperty(document, 'visibilityState', { configurable: true, value: hidden ? 'hidden' : 'visible' });
      document.dispatchEvent(new Event('visibilitychange'));
    });
  /** 조회 간격(5초)보다 길게 흘려보낸다. */
  const passInterval = () => act(() => vi.advanceTimersByTimeAsync(6_000));

  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
  });
  afterEach(() => {
    Reflect.deleteProperty(document, 'visibilityState');
    vi.useRealTimers();
  });

  it('조회가 실패해도 다음 주기에 다시 조회해 ENDED를 알아내고 정리한다', async () => {
    const { stream } = await publishing();
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    await passInterval();
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.staleWarning)).toBeInTheDocument();
    expect(allEnded(stream)).toBe(false);
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    await passInterval();
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    await released(stream);
  });

  it('탭이 가려져 있어도 ENDED를 알아내고 정리한 뒤 조회를 멈춘다', async () => {
    const { stream } = await publishing();
    setHidden(true);
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    await passInterval();
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    await released(stream);
    const before = detailCalls;
    await passInterval();
    expect(detailCalls).toBe(before);
  });

  it('조회가 실패한 뒤에 캡처를 시작해도 조회를 다시 시작한다', async () => {
    const { user } = await ready();
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    await passInterval();
    await screen.findByText(BROADCAST_DETAIL_TEXT.staleWarning);
    respondDetail = () => HttpResponse.json(detail('READY'));
    await user.click(button(T.selectScreen));
    await passInterval();
    await waitFor(() => expect(screen.queryByText(BROADCAST_DETAIL_TEXT.staleWarning)).toBeNull());
  });

  it('캡처하지 않으면 기존대로 실패·탭 숨김에서 멈춘다', async () => {
    await ready();
    setHidden(true);
    let before = detailCalls;
    await passInterval();
    expect(detailCalls).toBe(before);
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    setHidden(false);
    await screen.findByText(BROADCAST_DETAIL_TEXT.staleWarning);
    before = detailCalls;
    await passInterval();
    expect(detailCalls).toBe(before);
  });

  it('중단해 캡처를 끝내면 가려진 탭에서 더 조회하지 않는다', async () => {
    const { user } = await publishing();
    await user.click(button(T.stop));
    setHidden(true);
    await user.click(button(T.confirmStop));
    const before = detailCalls;
    await passInterval();
    expect(detailCalls).toBe(before);
  });
});

describe('중단과 이탈', () => {
  it('중단을 취소하면 송출을 유지한다', async () => {
    const { user, stream } = await publishing();
    await user.click(button(T.stop));
    expect(dialog()).toBeInTheDocument();
    expect(button(T.keep)).toHaveFocus();
    await user.click(button(T.keep));
    expect(dialog()).toBeNull();
    expect(button(T.stop)).toHaveFocus();
    expect(close).not.toHaveBeenCalled();
    expect(allEnded(stream)).toBe(false);
  });

  it('중단을 확인하면 연결과 캡처를 정리하고 서버 정리 실패를 알린다', async () => {
    close.mockResolvedValue('delete-failed');
    const { user, stream } = await publishing();
    await user.click(button(T.stop));
    await user.click(button(T.confirmStop));
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream)).toBe(true);
    expect(await screen.findByText(publishText({ kind: 'stopped', cleanup: 'delete-failed' }))).toBeInTheDocument();
    expect(screen.getByText(T.broadcastStatus('방송 예정'))).toBeInTheDocument();
  });

  it('송출 중 화면 이동은 확인하고, 취소하면 남는다', async () => {
    const { user, router, stream } = await publishing();
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    expect(dialog()).toBeInTheDocument();
    await user.click(button(T.keep));
    expect(dialog()).toBeNull();
    expect(router.state.location.pathname).toBe('/app/broadcasts/5/studio');
    expect(allEnded(stream)).toBe(false);
  });

  it('이동을 확인하면 정리하고 나간다', async () => {
    const { user, router, stream } = await publishing();
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    await user.click(button(T.confirmLeave));
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me'));
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream)).toBe(true);
  });

  it('송출 준비 중에도 이동을 확인한다', async () => {
    respondStart = () => new Promise<Response>(() => undefined);
    const { user } = await selected();
    await user.click(button(T.start));
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    expect(dialog()).toBeInTheDocument();
  });

  it('이동을 확인하는 동안 연결이 끊기면 멋대로 이동하지 않고 화면에 남아 안내한다', async () => {
    const { user, router, stream } = await publishing();
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    const failure = { kind: 'connection-failed' } as const;
    emit({ kind: 'failed', failure });
    await waitFor(() => expect(dialog()).toBeNull());
    expect(router.state.location.pathname).toBe('/app/broadcasts/5/studio');
    expect(screen.getByText(publishText({ kind: 'failed', error: new MediaError(failure) }))).toBeInTheDocument();
    expect(allEnded(stream)).toBe(false);
  });

  it('로그인한 채 로그인 화면으로 가는 이동(뒤로 가기)도 확인한다', async () => {
    const { router, stream } = await publishing();
    await act(() => router.navigate('/login'));
    expect(dialog()).toBeInTheDocument();
    expect(router.state.location.pathname).toBe('/app/broadcasts/5/studio');
    expect(allEnded(stream)).toBe(false);
  });

  it('중단을 확인하는 동안 시작이 실패하면, 다시 시작할 때 확인이 저절로 뜨지 않는다', async () => {
    let fail!: () => void;
    respondStart = () => new Promise<Response>((resolve) => (fail = () => resolve(problem(409, 'STREAM_SESSION_CONFLICT'))));
    const { user } = await selected();
    await user.click(button(T.start));
    await user.click(button(T.stop));
    expect(dialog()).toBeInTheDocument();
    await waitFor(() => expect(startCalls).toBe(1));
    fail();
    await screen.findByText(/송출 요청이 겹쳤습니다/);
    respondStart = () => HttpResponse.json(PREPARED, { status: 201 });
    await user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalled());
    expect(dialog()).toBeNull();
  });

  it('송출 전에는 확인 없이 이동하고 캡처를 정리한다', async () => {
    const { user, router, stream } = await selected();
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me'));
    expect(allEnded(stream)).toBe(true);
  });

  it('브라우저 이탈은 송출 중일 때만 막는다', async () => {
    const leave = () => {
      const event = new Event('beforeunload', { cancelable: true });
      window.dispatchEvent(event);
      return event.defaultPrevented;
    };
    const { user } = await selected();
    expect(leave()).toBe(false);
    await user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalled());
    expect(leave()).toBe(true);
    await user.click(button(T.stop));
    await user.click(button(T.confirmStop));
    expect(leave()).toBe(false);
  });

  it('로그아웃하면 확인 없이 정리하고 로그인 화면으로 간다', async () => {
    const { user, router, stream } = await publishing();
    await user.click(button(LOGOUT_TEXT.button));
    await waitFor(() => expect(router.state.location.pathname).toBe('/login'));
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream)).toBe(true);
    expect(dialog()).toBeNull();
  });
});

describe('방송 방식(FE-D119)', () => {
  const radio = (name: string) => screen.getByRole('radio', { name });
  const ANDROID = 'Mozilla/5.0 (Linux; Android 17; SM-S942N) AppleWebKit/537.36 Chrome/158.0.0.0 Mobile Safari/537.36';

  it('PC에서는 화면 방송이 기본이고 카메라 방송으로 바꿀 수 있다', async () => {
    const { user } = await ready();
    expect(radio(T.modeScreen)).toBeChecked();
    await user.click(radio(T.modeCamera));
    expect(button(C.open)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.selectScreen })).toBeNull();
  });

  it('모바일에서는 카메라 방송이 기본이고 화면 방송도 막지 않는다', async () => {
    vi.spyOn(navigator, 'userAgent', 'get').mockReturnValue(ANDROID);
    const { user } = await ready();
    expect(radio(T.modeCamera)).toBeChecked();
    await user.click(radio(T.modeScreen));
    expect(button(T.selectScreen)).toBeInTheDocument();
  });

  it('화면 캡처를 지원하지 않으면 카메라 방송이 기본이다', async () => {
    Reflect.deleteProperty(media.mediaDevices, 'getDisplayMedia');
    await ready();
    expect(radio(T.modeCamera)).toBeChecked();
  });

  it('화면을 고른 뒤에는 바꿀 수 없고, 모두 끄면 다시 바꿀 수 있다', async () => {
    const { user, stream } = await selected();
    expect(radio(T.modeCamera)).toBeDisabled();
    expect(screen.getByText(T.modeLocked)).toBeInTheDocument();
    await user.click(button(T.releaseCapture));
    expect(allEnded(stream)).toBe(true);
    expect(radio(T.modeCamera)).toBeEnabled();
  });

  it('캡처를 요청하는 중에도 바꿀 수 없고, 거부되면 다시 바꿀 수 있다', async () => {
    const pending = deferred<FakeMediaStream>();
    const { user } = await ready();
    media.mediaDevices.getDisplayMedia.mockReturnValueOnce(pending.promise);
    await user.click(button(T.selectScreen));
    expect(radio(T.modeCamera)).toBeDisabled();
    await act(async () => {
      pending.reject(new DOMException('', 'NotAllowedError'));
      await pending.promise.catch(() => undefined);
    });
    await waitFor(() => expect(radio(T.modeCamera)).toBeEnabled());
  });

  it('카메라만 켜도, 마이크만 켜도 바꿀 수 없다', async () => {
    const { user } = await ready();
    await user.click(radio(T.modeCamera));
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(cameraStream());
    await user.click(button(C.open));
    await screen.findByLabelText(C.preview);
    expect(radio(T.modeScreen)).toBeDisabled();
    await user.click(button(C.release));
    expect(radio(T.modeScreen)).toBeEnabled();
    await user.click(button(T.openMicrophone));
    await screen.findByLabelText(T.microphoneDevice);
    expect(radio(T.modeScreen)).toBeDisabled();
  });

  it('카메라 송출 중에는 바꿀 수 없고, 방송이 끝나면 선택을 보이지 않는다', async () => {
    const { user } = await ready();
    await user.click(radio(T.modeCamera));
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(cameraStream());
    await user.click(button(C.open));
    await screen.findByLabelText(C.preview);
    await user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalled());
    expect(radio(T.modeScreen)).toBeDisabled();
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    await poll();
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    expect(screen.queryByRole('radio')).toBeNull();
  });
});

describe('카메라 방송(FE-T096)', () => {
  let wake: ReturnType<typeof installFakeWakeLock>;
  beforeEach(() => {
    wake = installFakeWakeLock();
  });
  afterEach(() => wake.uninstall());

  const nextCamera = (stream: FakeMediaStream) => media.mediaDevices.getUserMedia.mockResolvedValueOnce(stream);
  const failNext = (name: string) => media.mediaDevices.getUserMedia.mockImplementationOnce(() => Promise.reject(new DOMException('', name)));
  async function cameraMode() {
    const app = await ready();
    await app.user.click(screen.getByRole('radio', { name: T.modeCamera }));
    return app;
  }
  async function opened(stream = cameraStream()) {
    const app = await cameraMode();
    nextCamera(stream);
    await app.user.click(button(C.open));
    await screen.findByLabelText(C.preview);
    return { ...app, stream };
  }
  async function live() {
    const app = await opened();
    await app.user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalled());
    emit({ kind: 'connected' });
    return app;
  }

  it('카메라를 켜기 전에는 시작할 수 없고, 켜면 소리 없는 미리보기를 보인다', async () => {
    const { user } = await cameraMode();
    expect(button(T.start)).toBeDisabled();
    const stream = cameraStream();
    nextCamera(stream);
    await user.click(button(C.open));
    const video = await screen.findByLabelText<HTMLVideoElement>(C.preview);
    expect(video.srcObject).toBe(stream);
    expect(video.muted).toBe(true);
    expect(button(T.start)).toBeEnabled();
    expect(startCalls).toBe(0);
  });

  it.each([
    ['NotAllowedError', CAMERA_FAILURE_TEXT.denied],
    ['NotFoundError', CAMERA_FAILURE_TEXT['not-found']],
    ['NotReadableError', CAMERA_FAILURE_TEXT.failed],
    ['NotSupportedError', CAMERA_FAILURE_TEXT.unsupported],
  ])('%s를 안내하고 다시 켤 수 있다', async (name, text) => {
    const { user } = await cameraMode();
    failNext(name);
    await user.click(button(C.open));
    expect(await screen.findByText(text)).toBeInTheDocument();
    nextCamera(cameraStream());
    await user.click(button(C.open));
    await screen.findByLabelText(C.preview);
    expect(screen.queryByText(text)).toBeNull();
  });

  it('마이크가 거부돼도 경고와 함께 송출한다', async () => {
    const { user } = await opened();
    failNext('NotAllowedError');
    await user.click(button(T.openMicrophone));
    expect(await screen.findByText(MICROPHONE_FAILURE_TEXT.denied)).toBeInTheDocument();
    expect(screen.getByText(C.noSound)).toBeInTheDocument();
    await user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(1));
  });

  it('미리보기는 전면 카메라만 좌우를 뒤집는다', async () => {
    const { user } = await opened();
    expect(screen.getByLabelText(C.preview).className).toMatch(/mirrored/i);
    nextCamera(cameraStream('environment'));
    await user.click(button(C.switch));
    await waitFor(() => expect(screen.getByLabelText(C.preview).className).not.toMatch(/mirrored/i));
  });

  it('마이크가 없으면 소리가 송출된다고 안내하지 않는다', async () => {
    await opened();
    expect(screen.getByText(C.noSound)).toBeInTheDocument();
    expect(screen.queryByText(/시청자에게는 소리가 송출됩니다/)).toBeNull();
  });

  it('카메라를 바꾸는 동안에는 끈 카메라의 중단 안내를 보이지 않는다', async () => {
    const { user, stream } = await opened();
    act(() => stream.getVideoTracks()[0]?.setMuted(true));
    expect(screen.getByText(C.muted)).toBeInTheDocument();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(deferred<FakeMediaStream>().promise);
    await user.click(button(C.switch));
    expect(screen.getByText(C.pending)).toBeInTheDocument();
    expect(screen.queryByText(C.muted)).toBeNull();
  });

  it('송출 중 카메라를 바꿔도 연결과 송출 준비는 한 번뿐이다', async () => {
    const { user } = await live();
    const rear = cameraStream('environment');
    nextCamera(rear);
    await user.click(button(C.switch));
    await waitFor(() => expect(screen.getByLabelText<HTMLVideoElement>(C.preview).srcObject).toBe(rear));
    expect(publishMock).toHaveBeenCalledTimes(1);
    expect(startCalls).toBe(1);
    expect(close).not.toHaveBeenCalled();
  });

  it('전환 중에는 전환과 시작을 막는다', async () => {
    const { user } = await opened();
    media.mediaDevices.getUserMedia.mockReturnValueOnce(deferred<FakeMediaStream>().promise);
    await user.click(button(C.switch));
    expect(button(C.switch)).toBeDisabled();
    expect(button(T.start)).toBeDisabled();
    expect(screen.getByText(C.pending)).toBeInTheDocument();
  });

  it('전환에 실패해 되돌렸으면 안내한다', async () => {
    const { user } = await live();
    failNext('OverconstrainedError');
    nextCamera(cameraStream());
    await user.click(button(C.switch));
    expect(await screen.findByText(CAMERA_FAILURE_TEXT['switch-failed'])).toBeInTheDocument();
    expect(button(T.stop)).toBeInTheDocument();
  });

  it('카메라가 잠시 멈추면 안내하고 풀리면 지운다', async () => {
    const { stream } = await live();
    act(() => stream.tracks[0]?.setMuted(true));
    expect(screen.getByText(C.muted)).toBeInTheDocument();
    act(() => stream.tracks[0]?.setMuted(false));
    expect(screen.queryByText(C.muted)).toBeNull();
  });

  it('카메라가 끝나면 연결을 유지한 채 다시 켜도록 안내한다', async () => {
    const { user, stream } = await live();
    act(() => stream.tracks[0]?.endByUser());
    expect(screen.getByText(C.endedPublishing)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: C.switch })).toBeNull();
    expect(close).not.toHaveBeenCalled();
    nextCamera(cameraStream());
    await user.click(button(C.reopen));
    await waitFor(() => expect(screen.queryByText(C.endedPublishing)).toBeNull());
    expect(startCalls).toBe(1);
  });

  it('화면 꺼짐을 막지 못하면 안내하고 송출을 유지한다', async () => {
    wake.uninstall();
    await live();
    expect(screen.getByText(C.wakeLockUnavailable)).toBeInTheDocument();
    expect(button(T.stop)).toBeInTheDocument();
  });

  it('중단을 확인하면 연결과 카메라를 정리한다', async () => {
    const { user, stream } = await live();
    await user.click(button(T.stop));
    expect(allEnded(stream)).toBe(false);
    await user.click(button(T.confirmStop));
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream)).toBe(true);
    expect(button(C.open)).toBeInTheDocument();
  });

  it('송출 중 화면 이동은 확인하고, 나가면 정리한다', async () => {
    const { user, router, stream } = await live();
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    expect(dialog()).toBeInTheDocument();
    expect(allEnded(stream)).toBe(false);
    await user.click(button(T.confirmLeave));
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me'));
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream)).toBe(true);
  });

  it('연결이 끊기면 카메라를 유지하고, 남은 카메라를 끌 수 있다', async () => {
    const { user, stream } = await live();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    expect(allEnded(stream)).toBe(false);
    await user.click(button(C.release));
    expect(allEnded(stream)).toBe(true);
  });

  it('ENDED가 확인되면 모두 정리한다', async () => {
    const { stream } = await live();
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    await poll();
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    await released(stream);
    expect(close).toHaveBeenCalledTimes(1);
  });
});

// FE-T100 (2)·(4): 방송자 재연결(FE-D130)
describe('재연결', () => {
  async function interrupted() {
    const app = await publishing();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    return app;
  }

  it('서버가 아직 LIVE면 끊김을 확인하는 중이라고 안내하고 재연결을 보내지 않는다', async () => {
    await interrupted();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    expect(await screen.findByText(T.checkingDisconnect)).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: T.reconnect })).toBeNull();
    expect(reconnectCalls).toBe(0);
  });

  it('INTERRUPTED면 남은 시간과 함께 다시 연결하고, 여러 번 눌러도 요청과 연결은 하나다', async () => {
    // 남은 시간의 분(511742999분)에도 마감 연도 2999가 들어가는 시각으로 고정한다
    vi.useFakeTimers({ toFake: ['Date'], now: new Date('2026-12-15T08:03:42Z') });
    onTestFinished(() => void vi.useRealTimers());
    const { user, stream } = await interrupted();
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    expect(await screen.findByText(/2999/, { selector: 'time' })).toBeInTheDocument();
    await user.dblClick(button(T.reconnect));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(2));
    expect(reconnectCalls).toBe(1);
    expect((publishMock.mock.calls[1]?.[0] as PublishOptions).stream.getVideoTracks()[0]).toBe(stream.getVideoTracks()[0]);
    emit({ kind: 'connected' });
    expect(screen.getByText(publishText({ kind: 'connected' }))).toBeInTheDocument();
  });

  it('재연결이 거부되면 이유를 안내하고 캡처를 유지해 다시 시도할 수 있다', async () => {
    respondReconnect = () => problem(503, 'MEDIA_SERVER_UNAVAILABLE');
    const { user, stream } = await interrupted();
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    await user.click(await screen.findByRole('button', { name: T.reconnect }));
    expect(await screen.findByText(/송출 서버에 일시적으로 연결할 수 없습니다/)).toBeInTheDocument();
    expect(allEnded(stream)).toBe(false);
    respondReconnect = () => problem(409, 'STREAM_RECONNECT_EXPIRED');
    await user.click(button(T.reconnect));
    expect(await screen.findByText(/재연결 가능 시간이 지나/)).toBeInTheDocument();
    expect(reconnectCalls).toBe(2);
  });

  it('송출을 중단해 캡처를 모두 끈 뒤에도 INTERRUPTED면 다시 캡처해 재연결한다', async () => {
    const { user, stream } = await publishing();
    await user.click(button(T.stop));
    await user.click(button(T.confirmStop));
    expect(allEnded(stream)).toBe(true);
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    expect(await screen.findByRole('button', { name: T.reconnect })).toBeDisabled();
    expect(screen.getByText(T.reconnectNeedsCapture)).toBeInTheDocument();
    const next = screenStream(true);
    media.mediaDevices.getDisplayMedia.mockResolvedValueOnce(next);
    await user.click(button(T.selectScreen));
    await waitFor(() => expect(button(T.reconnect)).toBeEnabled());
    await user.click(button(T.reconnect));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(2));
    expect(reconnectCalls).toBe(1);
    expect((publishMock.mock.calls[1]?.[0] as PublishOptions).stream.getVideoTracks()[0]).toBe(next.getVideoTracks()[0]);
  });

  it('연결이 끊긴 채 남아 있어도 서버가 INTERRUPTED면 그 연결을 닫고 같은 캡처로 다시 연결한다', async () => {
    const { user, stream } = await publishing();
    emit({ kind: 'disconnected' });
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    expect(screen.queryByRole('button', { name: T.reconnect })).toBeNull();
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    await user.dblClick(await screen.findByRole('button', { name: T.reconnect }));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(2));
    expect(reconnectCalls).toBe(1);
    expect(close).toHaveBeenCalledTimes(1);
    expect((publishMock.mock.calls[1]?.[0] as PublishOptions).stream.getVideoTracks()[0]).toBe(stream.getVideoTracks()[0]);
    // 누른 다시 연결 버튼이 사라지므로 포커스를 송출 중단 버튼으로 옮긴다
    expect(button(T.stop)).toHaveFocus();
  });

  it('끊긴 채 남은 연결이 있어도 화면 공유가 끝났으면 다시 고르라고 안내한다', async () => {
    const { stream } = await publishing();
    emit({ kind: 'disconnected' });
    act(() => stream.tracks.forEach((t) => t.endByUser()));
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    expect(await screen.findByRole('button', { name: T.reconnect })).toBeDisabled();
    expect(screen.getByText(T.reconnectNeedsCapture)).toBeInTheDocument();
  });

  it('캡처가 없어 조회가 실패로 멈추면 마감 뒤 확인 중이라고 하지 않고 새로고침을 안내한다', async () => {
    respondDetail = () => HttpResponse.json({ ...detail('INTERRUPTED'), reconnectDeadlineAt: '2020-01-01T00:00:00Z' });
    await ready();
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    await poll();
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.expiredStale)).toBeInTheDocument();
    expect(screen.queryByText(BROADCAST_DETAIL_TEXT.expired)).toBeNull();
  });

  it('마감이 지났으면 다시 연결을 끄고 ENDED로 단정하지 않는다', async () => {
    await interrupted();
    respondDetail = () => HttpResponse.json({ ...detail('INTERRUPTED'), reconnectDeadlineAt: '2020-01-01T00:00:00Z' });
    await poll();
    await waitFor(() => expect(button(T.reconnect)).toBeDisabled());
    expect(screen.queryByText(T.ended)).toBeNull();
    expect(screen.getByText(T.broadcastStatus('재연결 대기'))).toBeInTheDocument();
  });
});

// FE-T101: 송출 중단과 방송 종료(FE-D132)
describe('방송 종료', () => {
  async function confirmEnd(user: ReturnType<typeof userEvent.setup>) {
    await user.click(button(T.end));
    expect(screen.getByText(T.confirmEndBody)).toBeInTheDocument();
    await user.click(button(T.confirmEnd));
  }

  it('송출 중단 확인은 마감 전 다시 연결할 수 있다고 안내한다', async () => {
    const { user } = await publishing();
    await user.click(button(T.stop));
    expect(screen.getByText(T.confirmBody)).toBeInTheDocument();
    expect(T.confirmBody).toMatch(/다시 연결/);
  });

  it('LIVE 방송은 확인을 받은 뒤 종료하고, 연결·캡처를 정리하고 종료를 표시한다', async () => {
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await user.click(await screen.findByRole('button', { name: T.end }));
    await user.click(button(T.keep));
    expect(stopCalls).toBe(0);
    await confirmEnd(user);
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    expect(stopCalls).toBe(1);
    expect(close).toHaveBeenCalledTimes(1);
    expect(allEnded(stream)).toBe(true);
    expect(screen.queryByRole('button', { name: T.end })).toBeNull();
    expect(screen.queryByText(T.endedMediaUnconfirmed)).toBeNull();
  });

  it('종료가 확정된 뒤 늦게 온 상태 조회의 LIVE가 종료 표시를 덮지 않는다', async () => {
    const { user } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await confirmEnd(user);
    await screen.findByText(T.ended);
    await poll();
    expect(screen.getByText(T.ended)).toBeInTheDocument();
    expect(screen.getByText(T.broadcastStatus('방송 종료'))).toBeInTheDocument();
  });

  it('연결 정리를 확인하지 못한 종료를 안내한다', async () => {
    respondStop = () => HttpResponse.json({ broadcastId: 5, status: 'ENDED', mediaStopped: false });
    const { user } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await confirmEnd(user);
    expect(await screen.findByText(T.endedMediaUnconfirmed)).toBeInTheDocument();
  });

  it('종료 요청 중에는 송출을 유지하고 다시 보내지 않는다', async () => {
    const pending = deferred<Response>();
    respondStop = () => pending.promise;
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await confirmEnd(user);
    await waitFor(() => expect(stopCalls).toBe(1));
    expect(button(T.end)).toHaveAttribute('aria-disabled', 'true');
    await user.click(button(T.end));
    expect(dialog()).toBeNull();
    expect(close).not.toHaveBeenCalled();
    expect(allEnded(stream)).toBe(false);
    pending.resolve(HttpResponse.json({ broadcastId: 5, status: 'ENDED', mediaStopped: true }));
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    expect(stopCalls).toBe(1);
  });

  it('종료가 실패하면 송출을 유지하고 상태를 한 번 확인하며 다시 보내지 않는다', async () => {
    respondStop = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    const before = detailCalls;
    await confirmEnd(user);
    expect(await screen.findByText(T.endFailed)).toBeInTheDocument();
    await waitFor(() => expect(detailCalls).toBe(before + 1));
    expect(stopCalls).toBe(1);
    expect(allEnded(stream)).toBe(false);
    expect(button(T.end)).toBeEnabled();
  });

  it('종료 실패 안내는 송출이 유지된다고 단정하지 않고, 거부 이유가 있으면 함께 보인다', async () => {
    respondStop = () => problem(409, 'STREAM_NOT_STOPPABLE');
    const { user } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await confirmEnd(user);
    expect(await screen.findByText(/지금은 종료할 수 없는 방송입니다/)).toBeInTheDocument();
    expect(screen.getByText(new RegExp(T.endFailed))).toBeInTheDocument();
    expect(T.endFailed).not.toMatch(/송출은 유지/);
  });

  it('종료 실패 뒤 상태 확인마저 실패하면 종료로 단정하지 않는다', async () => {
    respondStop = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    const before = detailCalls;
    respondDetail = () => problem(500, 'COMMON_INTERNAL_ERROR');
    await confirmEnd(user);
    await waitFor(() => expect(detailCalls).toBe(before + 1));
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.staleWarning)).toBeInTheDocument();
    expect(screen.queryByText(T.ended)).toBeNull();
    expect(screen.getByText(T.broadcastStatus('방송 중'))).toBeInTheDocument();
    expect(allEnded(stream)).toBe(false);
  });

  it('종료가 실패했지만 상태 확인이 ENDED면 모두 정리한다', async () => {
    respondStop = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    await confirmEnd(user);
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    await released(stream);
    expect(stopCalls).toBe(1);
    // 확인된 ENDED가 앞선 종료 실패 안내를 대신한다
    expect(screen.queryByText(new RegExp(T.endFailed))).toBeNull();
  });

  it('종료 응답을 잃었을 때 진행 중이던 상태 조회가 실패해도 종료 확인 조회는 한 번 한다', async () => {
    respondStop = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await user.click(button(T.stop));
    await user.click(button(T.confirmStop));
    expect(allEnded(stream)).toBe(true);
    // 캡처가 없어 실패하면 자동 조회가 멈추는 상태에서, 종료 전에 시작한 조회가 종료 실패 뒤 실패한다
    const inFlight = deferred<Response>();
    respondDetail = () => inFlight.promise;
    const before = detailCalls;
    act(() => void document.dispatchEvent(new Event('visibilitychange')));
    await waitFor(() => expect(detailCalls).toBe(before + 1));
    await user.click(button(T.end));
    await user.click(button(T.confirmEnd));
    expect(await screen.findByText(new RegExp(T.endFailed))).toBeInTheDocument();
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    inFlight.resolve(problem(500, 'COMMON_INTERNAL_ERROR'));
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    expect(detailCalls).toBe(before + 2);
    expect(stopCalls).toBe(1);
  });

  it('종료 전에 시작한 조회가 성공해도 그 응답으로 종료 확인을 끝내지 않고 한 번 더 조회한다', async () => {
    respondStop = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    const inFlight = deferred<Response>();
    respondDetail = () => inFlight.promise;
    const before = detailCalls;
    act(() => void document.dispatchEvent(new Event('visibilitychange')));
    await waitFor(() => expect(detailCalls).toBe(before + 1));
    await user.click(button(T.end));
    await user.click(button(T.confirmEnd));
    expect(await screen.findByText(new RegExp(T.endFailed))).toBeInTheDocument();
    respondDetail = () => HttpResponse.json(detail('ENDED'));
    inFlight.resolve(HttpResponse.json(detail('LIVE')));
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    expect(detailCalls).toBe(before + 2);
  });

  it('종료가 실패했지만 상태 확인이 404면 모두 정리한다', async () => {
    respondStop = () => problem(500, 'COMMON_INTERNAL_ERROR');
    const { user, stream } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    respondDetail = () => problem(404, 'BROADCAST_NOT_FOUND');
    await confirmEnd(user);
    expect(await screen.findByText(BROADCAST_DETAIL_TEXT.notFound)).toBeInTheDocument();
    await released(stream);
  });

  it('재연결 중에 종료하면 재연결만 취소하고 늦은 재연결 응답으로 연결하지 않는다', async () => {
    const reconnecting = deferred<Response>();
    respondReconnect = () => reconnecting.promise;
    const { user } = await publishing();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    await user.click(await screen.findByRole('button', { name: T.reconnect }));
    await waitFor(() => expect(reconnectCalls).toBe(1));
    await confirmEnd(user);
    expect(await screen.findByText(T.ended)).toBeInTheDocument();
    reconnecting.resolve(HttpResponse.json(PREPARED, { status: 201 }));
    await act(() => reconnecting.promise);
    expect(publishMock).toHaveBeenCalledTimes(1);
  });

  it('종료 중에는 다시 연결을 보내지 않는다', async () => {
    const pending = deferred<Response>();
    respondStop = () => pending.promise;
    const { user } = await publishing();
    emit({ kind: 'failed', failure: { kind: 'connection-failed' } });
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    await screen.findByRole('button', { name: T.reconnect });
    await confirmEnd(user);
    await waitFor(() => expect(stopCalls).toBe(1));
    expect(button(T.reconnect)).toBeDisabled();
    expect(reconnectCalls).toBe(0);
  });

  it('종료 확인 중 화면 이동을 확인하다 취소하면 송출 중단 버튼으로 포커스를 돌린다', async () => {
    const { user } = await publishing();
    respondDetail = () => HttpResponse.json(detail('LIVE'));
    await poll();
    await user.click(await screen.findByRole('button', { name: T.end }));
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    await user.click(button(T.keep));
    expect(button(T.stop)).toHaveFocus();
  });

  it('화면을 떠나면 송출 중단으로 처리하고 종료 API를 보내지 않는다', async () => {
    const { user, router } = await publishing();
    await user.click(screen.getByRole('link', { name: LAYOUT_TEXT.myInfo }));
    await user.click(button(T.confirmLeave));
    await waitFor(() => expect(router.state.location.pathname).toBe('/app/me'));
    expect(stopCalls).toBe(0);
  });
});

// FE-T129: 녹화 불가 안내(FE-D245). 브라우저 지원 여부와 실제 송출 코덱의 조합마다 하나만 보이거나 보이지 않는다.
describe.each(['화면 방송', '카메라 방송'] as const)('녹화 불가 안내: %s', (mode) => {
  const BEFORE = '이 브라우저는 녹화에 필요한 영상 형식(H.264)을 지원하지 않아 여기서 송출하는 영상은 녹화할 수 없습니다. 실시간 방송은 할 수 있습니다.';
  const AFTER = '지금 송출하는 영상은 녹화할 수 없는 형식입니다. 실시간 방송은 계속됩니다.';
  const support = (...mimeTypes: string[]) => vi.stubGlobal('RTCRtpSender', { getCapabilities: () => ({ codecs: mimeTypes.map((mimeType) => ({ mimeType, clockRate: 90_000 })) }) });
  const sending = (mimeType: string) => act(() => (publishMock.mock.calls.at(-1)?.[0] as PublishOptions).onVideoCodec(mimeType));
  const POLICY = '방송은 자동으로 녹화되며, 녹화본은 처리 완료 후 누구나 볼 수 있는 다시보기로 공개됩니다. 상황에 따라 녹화되지 않거나 일부만 녹화될 수 있습니다.';
  /** 경고 영역에 보이는 녹화 불가 문구 전부. 자동 녹화·공개 안내(FE-D252)는 녹화 불가 문구가 없을 때만 경고 밖에 보인다. */
  const notices = () => {
    const texts = screen.queryAllByText(/녹화/);
    const warnings = texts.filter((element) => element.closest('[role="alert"]') !== null).map((element) => element.textContent);
    const others = texts.filter((element) => element.closest('[role="alert"]') === null).map((element) => element.textContent);
    expect(others).toEqual(warnings.length === 0 ? [POLICY] : []);
    return warnings;
  };
  let wake: ReturnType<typeof installFakeWakeLock>;
  beforeEach(() => {
    wake = installFakeWakeLock();
  });
  afterEach(() => wake.uninstall());

  async function captured() {
    if (mode === '화면 방송') return selected();
    const app = await ready();
    await app.user.click(screen.getByRole('radio', { name: T.modeCamera }));
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(cameraStream());
    await app.user.click(button(C.open));
    await screen.findByLabelText(C.preview);
    return app;
  }
  async function connected() {
    const app = await captured();
    await app.user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalled());
    emit({ kind: 'connected' });
    return app;
  }

  it('H264를 지원하지 않으면 시작 전에 알리고 송출은 막지 않는다', async () => {
    support('video/VP8');
    const { user } = await captured();
    expect(notices()).toEqual([BEFORE]);
    await user.click(button(T.start));
    await waitFor(() => expect(publishMock).toHaveBeenCalled());
  });

  it('카메라·화면을 고르기 전에도 자동 녹화와 공개를 안내한다', async () => {
    support('video/H264');
    const { user } = await ready();
    if (mode === '카메라 방송') await user.click(screen.getByRole('radio', { name: T.modeCamera }));
    expect(notices()).toEqual([]);
  });

  it('지원 여부를 모르면 알리지 않는다', async () => {
    support();
    await captured();
    expect(notices()).toEqual([]);
  });

  it('미지원 브라우저는 실제 코덱을 확인할 때까지 시작 전 안내를 두고, 확인하면 연결 후 안내로 바꾼다', async () => {
    support('video/VP8');
    await connected();
    expect(notices()).toEqual([BEFORE]);
    sending('video/VP8');
    expect(notices()).toEqual([AFTER]);
  });

  it('미지원으로 보였어도 실제로 H264를 보내면 안내를 모두 없앤다', async () => {
    support('video/VP8');
    await connected();
    sending('video/H264');
    expect(notices()).toEqual([]);
  });

  it('지원 브라우저는 실제 코덱이 H264가 아닐 때만 알린다', async () => {
    support('video/VP8', 'video/H264');
    await connected();
    expect(notices()).toEqual([]);
    sending('video/VP8');
    expect(notices()).toEqual([AFTER]);
  });

  it('재연결을 시작하면 이전 안내를 없애고 새 연결의 코덱으로 다시 판단한다', async () => {
    support('video/VP8', 'video/H264');
    const { user } = await connected();
    sending('video/VP8');
    emit({ kind: 'disconnected' });
    expect(notices()).toEqual([AFTER]);
    respondDetail = () => HttpResponse.json(detail('INTERRUPTED'));
    await poll();
    let answer!: (response: Response) => void;
    respondReconnect = () => new Promise((resolve) => (answer = resolve));
    await user.click(await screen.findByRole('button', { name: T.reconnect }));
    await waitFor(() => expect(reconnectCalls).toBe(1));
    expect(notices()).toEqual([]);
    answer(HttpResponse.json({ ...PREPARED, publishCredential: 'fresh' }, { status: 201 }));
    await waitFor(() => expect(publishMock).toHaveBeenCalledTimes(2));
    emit({ kind: 'connected' });
    expect(notices()).toEqual([]);
    sending('video/H264');
    expect(notices()).toEqual([]);
  });
});
