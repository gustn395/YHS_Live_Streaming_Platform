import { act } from '@testing-library/react';
import { createElement, type ReactNode } from 'react';
import { vi } from 'vitest';
import { AuthContext, type AuthContextValue } from '../features/auth/authContext';
import type { ChatHistoryPage, ChatMessage } from '../features/chat/chatApi';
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

export function createChatHarness() {
  const calls: HistoryCall[] = [];
  const csrf = { current: () => Promise.resolve('csrf-token') };
  const client = {
    attachAuthBridge: vi.fn(),
    obtainCsrfToken: () => csrf.current(),
    request: (options: { path: string; params?: { before?: number }; signal: AbortSignal }) =>
      new Promise((resolve, reject) => {
        calls.push({
          path: options.path,
          before: options.params?.before,
          signal: options.signal,
          resolve: (value) => act(async () => resolve(value)),
          reject: () => act(async () => reject(new Error('조회 실패'))),
        });
      }),
  } as unknown as ApiClient;
  const auth = { state: { status: 'unauthenticated', epoch: 0, reason: 'initial' } } as AuthContextValue;
  const socket = () => FakeWebSocket.instances.at(-1)!;
  return {
    calls,
    csrf,
    client,
    socket,
    wrapper: ({ children }: { children: ReactNode }) => createElement(AuthContext.Provider, { value: auth }, children),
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
    disconnect: () => act(async () => socket().serverClose(1006)),
  };
}
