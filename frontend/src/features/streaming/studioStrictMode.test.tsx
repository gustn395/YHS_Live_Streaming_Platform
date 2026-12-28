import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { type ReactElement, StrictMode } from 'react';
import { createMemoryRouter, RouterProvider } from 'react-router';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { cameraStream, FakeAudioContext, type FakeMediaStream, installFakeMedia, installFakeWakeLock, screenStream } from '../../test/fakeMedia';
import type { BroadcastDetail } from '../broadcast';
import { CameraStudio } from './CameraStudio';
import { PcStudio } from './PcStudio';
import { CAMERA_TEXT, STUDIO_TEXT } from './studioText';

// RF-F47(RF-D026 (3)): StrictMode는 useState 초기화 함수를 두 번 부르고 한쪽 결과를 버리며, effect를 정리했다가 다시 실행한다.
// 버려진 스튜디오 세션은 외부 자원을 얻지 않고, 정리 뒤 다시 쓰는 세션은 정상 동작한 다음 화면을 떠날 때 자원을 모두 푼다.
const created = vi.hoisted(() => ({ pc: 0, camera: 0 }));
vi.mock('./mediaConnection', async (importOriginal) => ({ ...(await importOriginal<typeof import('./mediaConnection')>()), startPublish: vi.fn() }));
vi.mock('./studioSession', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./studioSession')>();
  return {
    ...actual,
    createStudioSession: (options: Parameters<typeof actual.createStudioSession>[0]) => {
      created.pc += 1;
      return actual.createStudioSession(options);
    },
  };
});
vi.mock('./cameraStudioSession', async (importOriginal) => {
  const actual = await importOriginal<typeof import('./cameraStudioSession')>();
  return {
    ...actual,
    createCameraStudioSession: (options: Parameters<typeof actual.createCameraStudioSession>[0]) => {
      created.camera += 1;
      return actual.createCameraStudioSession(options);
    },
  };
});

const request = vi.fn();
const client = { request } as unknown as ApiClient;
const broadcast: BroadcastDetail = {
  id: 5,
  ownerId: 7,
  ownerNickname: '테스터',
  title: '내 방송 5',
  description: null,
  status: 'READY',
  startedAt: null,
  interruptedAt: null,
  reconnectDeadlineAt: null,
  endedAt: null,
  createdAt: '2026-12-11T10:00:00Z',
};
const onActiveChange = () => {};
const onEnd = () => {};
const props = { client, broadcast, onActiveChange, autoRefresh: true, ending: { kind: 'idle' } as const, onEnd };
const released = (stream: FakeMediaStream) => stream.tracks.every((t) => t.readyState === 'ended' && t.listenerCount() === 0);

/** 스튜디오는 화면 이탈 확인(useBlocker) 때문에 data router 안에서만 그려진다. */
const renderStrict = (element: ReactElement) =>
  render(
    <StrictMode>
      <RouterProvider router={createMemoryRouter([{ path: '/', element }])} />
    </StrictMode>,
  );

let media: ReturnType<typeof installFakeMedia>;
let wake: ReturnType<typeof installFakeWakeLock>;

beforeEach(() => {
  media = installFakeMedia();
  wake = installFakeWakeLock();
  created.pc = 0;
  created.camera = 0;
  request.mockReset();
});
afterEach(() => {
  media.uninstall();
  wake.uninstall();
  vi.unstubAllGlobals();
});

describe('StrictMode의 스튜디오 세션', () => {
  it('PC: 버려진 세션은 자원을 얻지 않고, 다시 쓴 세션은 화면을 떠날 때 모두 푼다', async () => {
    const { unmount } = renderStrict(<PcStudio {...props} />);
    // React 개발 모드의 StrictMode는 초기화 함수를 두 번 부른다. 바뀌면 이 테스트의 전제를 다시 본다.
    expect(created.pc).toBe(2);
    expect(media.mediaDevices.getDisplayMedia).not.toHaveBeenCalled();
    expect(media.mediaDevices.getUserMedia).not.toHaveBeenCalled();
    expect(FakeAudioContext.all).toHaveLength(0);
    expect(request).not.toHaveBeenCalled();

    // effect 정리(release) 뒤 다시 실행된 세션으로 화면을 고른다
    const chosen = screenStream(true);
    media.mediaDevices.getDisplayMedia.mockResolvedValueOnce(chosen);
    await userEvent.click(screen.getByRole('button', { name: STUDIO_TEXT.selectScreen }));
    await screen.findByText(STUDIO_TEXT.previewMuted);
    expect(FakeAudioContext.all).toHaveLength(1);

    unmount();
    expect(released(chosen)).toBe(true);
    expect(FakeAudioContext.all[0]?.state).toBe('closed');
  });

  it('카메라: 버려진 세션은 자원을 얻지 않고, 다시 쓴 세션은 화면을 떠날 때 모두 푼다', async () => {
    const chosen = cameraStream();
    media.mediaDevices.getUserMedia.mockResolvedValueOnce(chosen);
    const { unmount } = renderStrict(<CameraStudio {...props} />);
    expect(created.camera).toBe(2);
    expect(media.mediaDevices.getUserMedia).not.toHaveBeenCalled();
    expect(FakeAudioContext.all).toHaveLength(0);
    expect(wake.request).not.toHaveBeenCalled();
    expect(request).not.toHaveBeenCalled();

    await userEvent.click(screen.getByRole('button', { name: CAMERA_TEXT.open }));
    await screen.findByRole('button', { name: CAMERA_TEXT.switch });
    expect(media.mediaDevices.getUserMedia).toHaveBeenCalledTimes(1);

    unmount();
    expect(released(chosen)).toBe(true);
    expect(wake.request).not.toHaveBeenCalled();
  });
});
