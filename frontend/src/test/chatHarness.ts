import { act } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { MemoryRouter } from 'react-router';
import { vi } from 'vitest';
import { AuthContext, type AuthContextValue } from '../features/auth/authContext';
import type { AuthState } from '../features/auth/authState';
import type { ChatHistoryPage, ChatMessage } from '../features/chat/chatApi';
import { MemberProfileContext, type MemberProfileContextValue } from '../features/profile/memberProfileContext';
import type { ApiClient } from '../shared/api/apiClient';
import { FakeWebSocket, stompFrame } from './fakeStompSocket';

/** 채팅 Hook·패널 테스트의 준비(방송 7). 실제 연결 코드를 가짜 WebSocket 위에서 돌리고, 기록 조회의 응답 시점은 테스트가 정한다. */
export const chatMessage = (messageId: number, over: Partial<ChatMessage> = {}): ChatMessage => ({
  messageId,
  broadcastId: 7,
  senderId: 3,
  senderNickname: '시청자',
  messageType: 'TEXT',
  content: `메시지 ${messageId}`,
  donationAmount: null,
  createdAt: '2026-12-15T01:02:03Z',
  ...over,
});

/** 본문 없는 후원 메시지(CH-D072). 회원 ID는 null이다(CH-D077). */
export const donationMessage = (messageId: number, over: Partial<ChatMessage> = {}): ChatMessage =>
  chatMessage(messageId, { senderId: null, messageType: 'DONATION', content: null, donationAmount: 5000, ...over });

/** 내림차순 ID로 만든 기록 페이지. older면 더 오래된 기록이 남았다. */
export const historyPage = (ids: number[], older = false): ChatHistoryPage => ({
  items: ids.map((id) => chatMessage(id)),
  hasNext: older,
  nextCursor: older ? ids.at(-1)! : null,
});

/** after 조회의 오름차순 페이지. more면 뒤에 더 있다. */
export const recoveredPage = (ids: number[], more = false): ChatHistoryPage => ({
  items: ids.map((id) => chatMessage(id)),
  hasNext: more,
  nextCursor: more ? ids.at(-1)! : null,
});

export interface HistoryCall {
  path: string;
  before: number | undefined;
  after: number | undefined;
  signal: AbortSignal;
  resolve: (value: ChatHistoryPage) => Promise<void>;
  reject: () => Promise<void>;
}

export interface CountCall {
  path: string;
  signal: AbortSignal;
  resolve: (connectionCount: number | null) => Promise<void>;
  reject: (error?: Error) => Promise<void>;
}

export interface DeleteCall {
  path: string;
  resolve: () => Promise<void>;
  reject: (error: Error) => Promise<void>;
}

/** 로그인한 회원(기본 3)의 인증 상태. */
export const memberAuth = (memberId = 3, epoch = 1): AuthState<unknown> => ({ status: 'authenticated', epoch, principal: { memberId, role: 'USER' } });

export function createChatHarness(initial: { auth?: AuthState<unknown>; profile?: MemberProfileContextValue['status'] } = {}) {
  const calls: HistoryCall[] = [];
  const deletes: DeleteCall[] = [];
  /** 접속자 수 조회. 기록 조회(calls)와 섞지 않는다. */
  const counts: CountCall[] = [];
  const csrf = { current: () => Promise.resolve('csrf-token') };
  const client = {
    attachAuthBridge: vi.fn(),
    obtainCsrfToken: () => csrf.current(),
    request: (options: { method: string; path: string; params?: { before?: number; after?: number }; signal: AbortSignal }) =>
      new Promise((resolve, reject) => {
        if (options.method === 'delete') {
          deletes.push({ path: options.path, resolve: () => act(async () => resolve(undefined)), reject: (error) => act(async () => reject(error)) });
          return;
        }
        if (options.path.endsWith('/chats/connections')) {
          counts.push({
            path: options.path,
            signal: options.signal,
            resolve: (connectionCount) => act(async () => resolve(connectionCount)),
            reject: (error = new Error('접속자 수 조회 실패')) => act(async () => reject(error)),
          });
          return;
        }
        calls.push({
          path: options.path,
          before: options.params?.before,
          after: options.params?.after,
          signal: options.signal,
          resolve: (value) => act(async () => resolve(value)),
          reject: () => act(async () => reject(new Error('조회 실패'))),
        });
      }),
  } as unknown as ApiClient;
  /** 바꾼 뒤 rerender하면 반영된다. */
  const auth: { state: AuthState<unknown>; profile: MemberProfileContextValue['status'] } = {
    state: initial.auth ?? { status: 'unauthenticated', epoch: 0, reason: 'initial' },
    profile: initial.profile ?? 'ready',
  };
  /** 회원 재확인 요청 수. 요청하면 실제 Provider처럼 loading이 되고, settleProfile로 끝낸다. */
  const profileChecks = { count: 0 };
  const notify: { rerender: () => void } = { rerender: () => undefined };
  let profileValue = {} as MemberProfileContextValue;
  const retry = () => {
    profileChecks.count += 1;
    auth.profile = 'loading';
    profileValue = { status: 'loading', retry } as MemberProfileContextValue;
    notify.rerender();
  };
  /** 실제 Provider처럼 상태가 바뀔 때만 값의 신원이 바뀐다. */
  const currentProfile = () => {
    if (profileValue.status !== auth.profile) profileValue = { status: auth.profile, retry } as MemberProfileContextValue;
    return profileValue;
  };
  const socket = () => FakeWebSocket.instances.at(-1)!;
  const frames = (command: string) => socket().sent.filter((frame) => frame.startsWith(`${command}\n`));
  /** 그 Destination의 구독으로 MESSAGE를 보낸다. */
  const push = (destination: string, body: unknown) =>
    act(async () => {
      const subscription = /id:(.*)/.exec(frames('SUBSCRIBE').find((frame) => frame.includes(`destination:${destination}`))!)![1]!;
      socket().receive(stompFrame('MESSAGE', { subscription, 'message-id': 'm', destination }, JSON.stringify(body)));
    });
  return {
    auth,
    calls,
    deletes,
    counts,
    csrf,
    profileChecks,
    /** 회원 재확인이 화면을 다시 그리게 한다. render·renderHook의 rerender를 넘긴다. */
    onProfileChange: (rerender: () => void) => {
      notify.rerender = rerender;
    },
    /** 진행 중인 회원 확인을 끝낸다. */
    settleProfile: (status: 'ready' | 'error') =>
      act(async () => {
        auth.profile = status;
        notify.rerender();
      }),
    client,
    socket,
    wrapper: ({ children }: { children: ReactNode }) => createElement(
        MemoryRouter,
        null,
        createElement(
          AuthContext.Provider,
          { value: { state: auth.state } as AuthContextValue },
          createElement(MemberProfileContext.Provider, { value: currentProfile() }, children),
        ),
      ),
    /** CONNECTED와 구독 확인(RECEIPT)까지 받는다. */
    connect: () =>
      act(async () => {
        socket().open();
        socket().receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
        socket().confirmSubscription();
      }),
    status: (status: string) =>
      push('/topic/chat/7', { type: 'BROADCAST_STATUS_CHANGED', data: { broadcastId: 7, status, occurredAt: '2026-12-16T01:00:00Z' } }),
    broadcastDeleted: () => push('/topic/chat/7', { type: 'BROADCAST_DELETED', data: { broadcastId: 7, occurredAt: '2026-12-16T01:00:00Z' } }),
    stompError: (code: string) => act(async () => socket().receive(stompFrame('ERROR', { message: code }))),
    live: (messageId: number, over: Partial<ChatMessage> = {}) =>
      act(async () => {
        const body = JSON.stringify({ type: 'CHAT_MESSAGE', data: chatMessage(messageId, over) });
        socket().receive(
          stompFrame('MESSAGE', { subscription: socket().headersOf('SUBSCRIBE').id!, 'message-id': `m-${messageId}`, destination: '/topic/chat/7' }, body),
        );
      }),
    /** 화면이 SEND로 보낸 본문(보낸 순서). */
    sent: () => frames('SEND').map((frame) => JSON.parse(frame.split('\n\n')[1]!.replace('\0', '')) as { clientMessageId: string; content: string }),
    sendError: (code: string, clientMessageId: string | null) => push('/user/queue/errors', { code, clientMessageId }),
    deleted: (messageId: number) => push('/topic/chat/7', { type: 'MESSAGE_DELETED', data: { broadcastId: 7, messageId } }),
    disconnect: () => act(async () => socket().serverClose(1006)),
  };
}
