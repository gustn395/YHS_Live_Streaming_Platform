import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import { deferred } from '../../test/fakeMedia';
import { createBroadcastEnding, type EndingState } from './broadcastEnding';
import type { StoppedBroadcast } from './streamingApi';

// FE-T101 (2)~(4): 방송 종료 요청(FE-D132). 캡처·연결 정리는 스튜디오가 이 상태를 보고 한다.
const request = vi.fn<(options: { method: string; path: string }) => Promise<StoppedBroadcast>>();
const client = { request } as unknown as ApiClient;
const STOPPED: StoppedBroadcast = { broadcastId: 5, status: 'ENDED', mediaStopped: true };

function setup() {
  const ending = createBroadcastEnding({ client, broadcastId: 5 });
  const states: EndingState[] = [];
  ending.subscribe(() => states.push(ending.getState()));
  return { ending, states };
}

beforeEach(() => {
  request.mockReset();
  request.mockResolvedValue(STOPPED);
});

describe('방송 종료', () => {
  it('종료 API를 보내고 결과를 알린다', async () => {
    const { ending, states } = setup();
    expect(ending.getState()).toEqual({ kind: 'idle' });
    await ending.end();
    expect(request.mock.calls[0]?.[0]).toMatchObject({ method: 'post', path: '/v1/broadcasts/5/stop' });
    expect(states).toEqual([{ kind: 'ending' }, { kind: 'ended', mediaStopped: true }]);
  });

  it('정리를 확인하지 못한 결과도 종료다', async () => {
    request.mockResolvedValueOnce({ ...STOPPED, mediaStopped: false });
    const { ending } = setup();
    await ending.end();
    expect(ending.getState()).toEqual({ kind: 'ended', mediaStopped: false });
  });

  it('종료 중에 다시 눌러도 요청은 하나다', async () => {
    const pending = deferred<StoppedBroadcast>();
    request.mockReturnValueOnce(pending.promise);
    const { ending } = setup();
    const first = ending.end();
    await ending.end();
    pending.resolve(STOPPED);
    await first;
    expect(request).toHaveBeenCalledTimes(1);
  });

  it('종료한 뒤에는 다시 보내지 않는다', async () => {
    const { ending } = setup();
    await ending.end();
    await ending.end();
    expect(request).toHaveBeenCalledTimes(1);
  });

  it('실패하면 알리기만 하고 자동으로 다시 보내지 않으며, 사용자가 다시 누르면 보낸다', async () => {
    const error = new Error('응답 없음');
    request.mockRejectedValueOnce(error);
    const { ending, states } = setup();
    await ending.end();
    expect(states.at(-1)).toEqual({ kind: 'failed', error });
    expect(request).toHaveBeenCalledTimes(1);
    await ending.end();
    expect(request).toHaveBeenCalledTimes(2);
    expect(ending.getState()).toEqual({ kind: 'ended', mediaStopped: true });
  });
});
