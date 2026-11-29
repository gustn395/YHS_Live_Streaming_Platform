export const AUTH_CHANNEL_NAME = 'yhs-auth';

/**
 * 탭 간 인증 알림(FE-D051). 종류와 세션 상실 사유만 싣는다. Token·회원 정보는 싣지 않고, 받은 탭은 내용을 믿지 않고
 * 필요하면 서버(`/me`)로 확인한다. 세션 상실 알림은 서버가 인증 쿠키를 지운 것이 확정된 응답에서만 보낸다.
 */
export type AuthMessage =
  | { type: 'logout' }
  | { type: 'login' }
  | { type: 'session-lost'; reason: 'sessionLost' | 'accountDisabled' };

export interface AuthChannelHandle {
  post(message: AuthMessage): void;
  close(): void;
}

interface Options {
  Channel?: typeof BroadcastChannel | undefined;
  /** 테스트에서 id를 정할 때만 쓴다. */
  newId?: () => string;
}

const SEEN_LIMIT = 100;

function randomId(): string {
  return typeof crypto !== 'undefined' && 'randomUUID' in crypto ? crypto.randomUUID() : `${Date.now()}-${Math.random()}`;
}

function parseMessage(data: unknown): (AuthMessage & { id: string; sender: string }) | null {
  if (typeof data !== 'object' || data === null) return null;
  const { type, id, sender, reason } = data as Record<string, unknown>;
  if (typeof id !== 'string' || typeof sender !== 'string') return null;
  if (type === 'logout' || type === 'login') return { type, id, sender };
  if (type === 'session-lost' && (reason === 'sessionLost' || reason === 'accountDisabled')) return { type, reason, id, sender };
  return null;
}

/**
 * 채널을 연다. 자기 탭이 보낸 알림은 받지 않고, 같은 id는 한 번만 처리하며, 받은 알림을 다시 보내지 않는다.
 * BroadcastChannel이 없으면 아무것도 하지 않는다(다음 401·재활성화 확인으로 맞춘다, FE-D051 (3)).
 */
export function openAuthChannel(onMessage: (message: AuthMessage) => void, options: Options = {}): AuthChannelHandle {
  const Channel = 'Channel' in options ? options.Channel : globalThis.BroadcastChannel;
  const newId = options.newId ?? randomId;
  if (Channel === undefined) return { post: () => undefined, close: () => undefined };

  const self = newId();
  const seen: string[] = [];
  let channel: BroadcastChannel | null = new Channel(AUTH_CHANNEL_NAME);

  const listener = (event: MessageEvent) => {
    const message = parseMessage(event.data);
    if (message === null || message.sender === self || seen.includes(message.id)) return;
    seen.push(message.id);
    if (seen.length > SEEN_LIMIT) seen.shift();
    onMessage(message.type === 'session-lost' ? { type: message.type, reason: message.reason } : { type: message.type });
  };
  channel.addEventListener('message', listener);

  return {
    post(message) {
      if (channel === null) return;
      try {
        channel.postMessage({ ...message, id: newId(), sender: self });
      } catch {
        // 닫힌 채널 등. 알림은 보조 수단이라 실패해도 인증 흐름을 막지 않는다.
      }
    },
    close() {
      if (channel === null) return;
      channel.removeEventListener('message', listener);
      channel.close();
      channel = null;
    },
  };
}
