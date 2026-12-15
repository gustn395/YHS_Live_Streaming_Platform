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
  createdAt: '2026-12-15T01:02:03Z',
  ...over,
});

/** 내림차순 ID로 만든 기록 페이지. older면 더 오래된 기록이 남았다. */
export const historyPage = (ids: number[], older = false): ChatHistoryPage => ({
  items: ids.map((id) => chatMessage(id)),
  hasNext: older,
  nextCursor: older ? ids.at(-1)! : null,
});

export interface HistoryCall {
  path: string;
  before: number | undefined;
  signal: AbortSignal;
  resolve: (value: ChatHistoryPage) => Promise<void>;
  reject: () => Promise<void>;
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
  const csrf = { current: () => Promise.resolve('csrf-token') };
  const client = {
    attachAuthBridge: vi.fn(),
    obtainCsrfToken: () => csrf.current(),
    request: (options: { method: string; path: string; params?: { before?: number }; signal: AbortSignal }) =>
      new Promise((resolve, reject) => {
        if (options.method === 'delete') {
          deletes.push({ path: options.path, resolve: () => act(async () => resolve(undefined)), reject: (error) => act(async () => reject(error)) });
          return;
        }
        calls.push({
          path: options.path,
          before: options.params?.before,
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
    csrf,
    client,
    socket,
    wrapper: ({ children }: { children: ReactNode }) => createElement(
        MemoryRouter,
        null,
        createElement(
          AuthContext.Provider,
          { value: { state: auth.state } as AuthContextValue },
          createElement(MemberProfileContext.Provider, { value: { status: auth.profile } as MemberProfileContextValue }, children),
        ),
      ),
    /** CONNECTED까지 받아 구독한다. */
    connect: () =>
      act(async () => {
        socket().open();
        socket().receive(stompFrame('CONNECTED', { version: '1.2', 'heart-beat': '0,0' }));
      }),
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
