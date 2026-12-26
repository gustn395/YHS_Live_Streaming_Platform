import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { DONATION_CHANNEL_NAME, publishDonationCompleted, subscribeDonationCompleted } from './donationSignal';

// FE-T117: 후원 완료 신호(FE-D227). 실제 두 창 사이의 전달은 수동으로 확인한다(FE-D230).
let fake: ReturnType<typeof createFakeBroadcastChannelClass>;

beforeEach(() => {
  fake = createFakeBroadcastChannelClass();
  vi.stubGlobal('BroadcastChannel', fake.Channel);
});
afterEach(() => vi.unstubAllGlobals());

const UNUSABLE = [
  ['채널이 없음', undefined],
  [
    '생성 실패',
    class {
      constructor() {
        throw new Error('SecurityError');
      }
    },
  ],
] as const;

describe('발행', () => {
  it('방송 ID만 보내고 채널을 닫는다', () => {
    publishDonationCompleted(5);
    expect(fake.posted).toEqual([{ broadcastId: 5 }]);
    expect(fake.openCount()).toBe(0);
  });

  it.each(UNUSABLE)('%s: 예외를 내지 않는다', (_name, Channel) => {
    vi.stubGlobal('BroadcastChannel', Channel);
    expect(() => publishDonationCompleted(5)).not.toThrow();
  });

  it('보내기에 실패해도 예외를 내지 않고 채널을 닫는다', () => {
    vi.spyOn(fake.Channel.prototype, 'postMessage').mockImplementation(() => {
      throw new Error('DataCloneError');
    });
    expect(() => publishDonationCompleted(5)).not.toThrow();
    expect(fake.openCount()).toBe(0);
  });
});

describe('구독', () => {
  it('같은 방송의 신호만 알리고, 끝내면 채널을 닫는다', () => {
    const onCompleted = vi.fn();
    const stop = subscribeDonationCompleted(5, onCompleted);
    publishDonationCompleted(6);
    expect(onCompleted).not.toHaveBeenCalled();
    publishDonationCompleted(5);
    expect(onCompleted).toHaveBeenCalledTimes(1);
    stop();
    expect(fake.openCount()).toBe(0);
    publishDonationCompleted(5);
    expect(onCompleted).toHaveBeenCalledTimes(1);
  });

  it.each([[null], [5], ['5'], [{}], [{ broadcastId: '5' }], [[5]]])('형식이 다른 신호 %j는 무시한다', (data) => {
    const onCompleted = vi.fn();
    const stop = subscribeDonationCompleted(5, onCompleted);
    fake.deliverRaw(DONATION_CHANNEL_NAME, data);
    expect(onCompleted).not.toHaveBeenCalled();
    stop();
  });

  it.each(UNUSABLE)('%s: 예외 없이 아무 일도 하지 않는다', (_name, Channel) => {
    vi.stubGlobal('BroadcastChannel', Channel);
    expect(() => subscribeDonationCompleted(5, vi.fn())()).not.toThrow();
  });
});
