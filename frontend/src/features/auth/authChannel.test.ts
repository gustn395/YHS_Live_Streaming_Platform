import { describe, expect, it, vi } from 'vitest';
import { createFakeBroadcastChannelClass } from '../../test/fakeBroadcastChannel';
import { AUTH_CHANNEL_NAME, openAuthChannel, type AuthMessage } from './authChannel';

// FE-T048: 탭 간 인증 알림(FE-D051)
describe('authChannel', () => {
  it('다른 탭의 로그아웃·로그인·세션 상실 알림을 받는다', () => {
    const fake = createFakeBroadcastChannelClass();
    const received: AuthMessage[] = [];
    const tabA = openAuthChannel(() => undefined, { Channel: fake.Channel });
    const tabB = openAuthChannel((m) => received.push(m), { Channel: fake.Channel });
    tabA.post({ type: 'logout' });
    tabA.post({ type: 'login' });
    tabA.post({ type: 'session-lost', reason: 'accountDisabled' });
    expect(received).toEqual([{ type: 'logout' }, { type: 'login' }, { type: 'session-lost', reason: 'accountDisabled' }]);
    tabA.close();
    tabB.close();
  });

  it('자기 탭이 보낸 알림은 받지 않는다', () => {
    const fake = createFakeBroadcastChannelClass();
    const onMessage = vi.fn();
    const tab = openAuthChannel(onMessage, { Channel: fake.Channel });
    tab.post({ type: 'logout' });
    expect(onMessage).not.toHaveBeenCalled();
    tab.close();
  });

  it('알림에는 종류·id·보낸 탭 표지만 있고 Token·회원 정보가 없다', () => {
    const fake = createFakeBroadcastChannelClass();
    const tab = openAuthChannel(() => undefined, { Channel: fake.Channel });
    tab.post({ type: 'session-lost', reason: 'sessionLost' });
    const [envelope] = fake.posted as Record<string, unknown>[];
    expect(Object.keys(envelope ?? {}).sort()).toEqual(['id', 'reason', 'sender', 'type']);
    tab.close();
  });

  it('같은 id의 알림은 한 번만 처리한다', () => {
    const fake = createFakeBroadcastChannelClass();
    const onMessage = vi.fn();
    const tab = openAuthChannel(onMessage, { Channel: fake.Channel });
    const raw = { type: 'logout', id: 'x1', sender: 'other' };
    fake.deliverRaw(AUTH_CHANNEL_NAME, raw);
    fake.deliverRaw(AUTH_CHANNEL_NAME, raw);
    expect(onMessage).toHaveBeenCalledTimes(1);
    tab.close();
  });

  it('받은 알림을 다시 보내지 않는다(재전파 없음)', () => {
    const fake = createFakeBroadcastChannelClass();
    const tab = openAuthChannel(() => undefined, { Channel: fake.Channel });
    fake.deliverRaw(AUTH_CHANNEL_NAME, { type: 'login', id: 'x2', sender: 'other' });
    expect(fake.posted).toEqual([]);
    tab.close();
  });

  it.each<unknown>([
    null,
    'logout',
    { type: 'unknown', id: 'a', sender: 'o' },
    { type: 'logout' },
    { type: 'session-lost', id: 'a', sender: 'o', reason: 'reauthRequired' },
    { type: 'logout', id: 1, sender: 'o' },
  ])('형식이 맞지 않는 메시지는 무시한다: %j', (data) => {
    const fake = createFakeBroadcastChannelClass();
    const onMessage = vi.fn();
    const tab = openAuthChannel(onMessage, { Channel: fake.Channel });
    fake.deliverRaw(AUTH_CHANNEL_NAME, data);
    expect(onMessage).not.toHaveBeenCalled();
    tab.close();
  });

  it('close하면 채널을 닫고 더 받지 않는다(Provider 생명주기 정리)', () => {
    const fake = createFakeBroadcastChannelClass();
    const onMessage = vi.fn();
    const tab = openAuthChannel(onMessage, { Channel: fake.Channel });
    expect(fake.openCount()).toBe(1);
    tab.close();
    expect(fake.openCount()).toBe(0);
    expect(() => tab.post({ type: 'logout' })).not.toThrow();
  });

  it('BroadcastChannel이 없으면 아무것도 하지 않는다', () => {
    const tab = openAuthChannel(() => undefined, { Channel: undefined });
    expect(() => tab.post({ type: 'logout' })).not.toThrow();
    expect(() => tab.close()).not.toThrow();
  });
});
