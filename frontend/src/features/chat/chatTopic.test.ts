import { describe, expect, it } from 'vitest';
import { parseTopicEvent } from './chatTopic';

// FE-T104·FE-D144: Topic 봉투(CH-D018). 모르는 type·형식 오류·JSON 파싱 실패는 그 메시지만 버린다(null).
const DATA = {
  messageId: 1001,
  broadcastId: 10,
  senderId: 3,
  senderNickname: '시청자01',
  messageType: 'TEXT',
  content: '<b>안녕</b>',
  createdAt: '2026-11-17T01:00:00Z',
};
const body = (value: unknown) => JSON.stringify(value);

describe('parseTopicEvent', () => {
  it('CHAT_MESSAGE는 메시지로 읽는다(본문은 문자열 그대로)', () => {
    expect(parseTopicEvent(body({ type: 'CHAT_MESSAGE', data: DATA }), 10)).toEqual({ type: 'CHAT_MESSAGE', message: DATA });
  });

  it('MESSAGE_DELETED는 방송·메시지 ID로 읽는다', () => {
    expect(parseTopicEvent(body({ type: 'MESSAGE_DELETED', data: { broadcastId: 10, messageId: 1001 } }), 10)).toEqual({
      type: 'MESSAGE_DELETED',
      broadcastId: 10,
      messageId: 1001,
    });
  });

  it.each(['LIVE', 'INTERRUPTED', 'ENDED'])('BROADCAST_STATUS_CHANGED(%s)는 상태 값 없이 신호로만 읽는다', (status) => {
    const data = { broadcastId: 10, status, occurredAt: '2026-12-16T01:00:00Z' };
    expect(parseTopicEvent(body({ type: 'BROADCAST_STATUS_CHANGED', data }), 10)).toEqual({ type: 'BROADCAST_STATUS_CHANGED' });
  });

  it('BROADCAST_DELETED를 읽는다', () => {
    const data = { broadcastId: 10, occurredAt: '2026-12-16T01:00:00Z' };
    expect(parseTopicEvent(body({ type: 'BROADCAST_DELETED', data }), 10)).toEqual({ type: 'BROADCAST_DELETED' });
  });

  it.each<[string, string]>([
    ['다른 방송의 상태 알림', body({ type: 'BROADCAST_STATUS_CHANGED', data: { broadcastId: 11, status: 'ENDED', occurredAt: '2026-12-16T01:00:00Z' } })],
    ['다른 방송의 삭제 알림', body({ type: 'BROADCAST_DELETED', data: { broadcastId: 11, occurredAt: '2026-12-16T01:00:00Z' } })],
    ['data 없는 삭제 알림', body({ type: 'BROADCAST_DELETED' })],
    ['모르는 type', body({ type: 'BROADCAST_STATUS', data: { status: 'ENDED' } })],
    ['type 없음', body({ data: DATA })],
    ['JSON 파싱 실패', '{"type":'],
    ['봉투가 객체가 아님', body(['CHAT_MESSAGE'])],
    ['data 없음', body({ type: 'CHAT_MESSAGE' })],
    ['CHAT_MESSAGE data 형식 오류', body({ type: 'CHAT_MESSAGE', data: { ...DATA, messageId: '1001' } })],
    ['다른 방송의 CHAT_MESSAGE', body({ type: 'CHAT_MESSAGE', data: { ...DATA, broadcastId: 11 } })],
    ['MESSAGE_DELETED data 형식 오류', body({ type: 'MESSAGE_DELETED', data: { broadcastId: 10, messageId: 0 } })],
    ['다른 방송의 MESSAGE_DELETED', body({ type: 'MESSAGE_DELETED', data: { broadcastId: 11, messageId: 1 } })],
  ])('%s는 버린다', (_name, raw) => {
    expect(parseTopicEvent(raw, 10)).toBeNull();
  });
});
