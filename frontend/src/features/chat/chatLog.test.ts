import { describe, expect, it } from 'vitest';
import type { ChatHistoryPage, ChatMessage } from './chatApi';
import { addLiveMessage, CHAT_LOG_LIMIT, EMPTY_CHAT_LOG, mergeLatestPage, mergeOlderPage, trimChatLog, type ChatLog } from './chatLog';

// FE-T105: 메시지 순서·중복 제거·병합(FE-D148), 이전 기록(FE-D149), 보관 건수(FE-D150).
const message = (messageId: number, content = `메시지 ${messageId}`): ChatMessage => ({
  messageId,
  broadcastId: 7,
  senderId: 3,
  senderNickname: '시청자',
  messageType: 'TEXT',
  content,
  createdAt: '2026-12-15T01:02:03Z',
});
/** 서버처럼 내림차순 items를 준다. older면 더 오래된 기록이 남았다(nextCursor는 마지막 항목). */
const page = (ids: number[], older: boolean): ChatHistoryPage => {
  const sorted = [...ids].sort((a, b) => b - a);
  return { items: sorted.map((id) => message(id)), hasNext: older, nextCursor: older ? sorted.at(-1)! : null };
};
const range = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => from + i);
const ids = (log: ChatLog) => log.messages.map((m) => m.messageId);

describe('최신 페이지 병합 (FE-D148)', () => {
  it('내림차순 응답을 messageId 오름차순으로 놓고 커서를 받는다', () => {
    const log = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 12, 15], true));
    expect(ids(log)).toEqual([10, 12, 15]);
    expect(log.cursor).toBe(10);
  });

  it('늦은 응답은 먼저 받은 실시간 메시지를 덮어쓰거나 지우지 않는다', () => {
    const live = addLiveMessage(addLiveMessage(EMPTY_CHAT_LOG, message(15, '실시간')), message(16));
    const log = mergeLatestPage(live, page([10, 15], false));
    expect(ids(log)).toEqual([10, 15, 16]);
    expect(log.messages[1]!.content).toBe('실시간');
  });

  it('먼저 받은 기록과 겹치면 모두 유지하고 더 오래된 커서를 지킨다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20, 30], true));
    const log = mergeLatestPage(first, page([30, 40, 50], true));
    expect(ids(log)).toEqual([10, 20, 30, 40, 50]);
    expect(log.cursor).toBe(10);
  });

  it('ID가 크게 건너뛰어도 더 오래된 메시지가 없는 페이지면 누락으로 보지 않는다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, page([10], false));
    const log = mergeLatestPage(first, page([5_000, 9_000], false));
    expect(ids(log)).toEqual([10, 5_000, 9_000]);
    expect(log.cursor).toBeNull();
  });

  it('ID가 크게 건너뛰어도 페이지가 먼저 받은 기록에 닿으면 유지한다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], true));
    expect(ids(mergeLatestPage(first, page([20, 9_000], true)))).toEqual([10, 20, 9_000]);
  });

  it('이어짐을 보장할 수 없으면 먼저 받은 기록만 내리고 커서를 새 페이지로 바꾼다. 실시간 메시지는 남긴다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], false));
    const log = mergeLatestPage(addLiveMessage(first, message(90)), page([50, 60, 70], true));
    expect(ids(log)).toEqual([50, 60, 70, 90]);
    expect(log.cursor).toBe(50);
    // 빠진 구간과 내린 기록은 이전 기록 조회로 다시 채운다
    expect(ids(mergeOlderPage(log, 50, page([10, 20, 30, 40], false)))).toEqual([10, 20, 30, 40, 50, 60, 70, 90]);
  });

  it('기록을 교체해도 늦게 전파된(먼저 받은 기록보다 ID가 작은) 실시간 메시지는 남기고, 그 사이 기록은 새 커서로 다시 조회한다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], true));
    const log = mergeLatestPage(addLiveMessage(first, message(15, '늦은 전파')), page([50, 60], true));
    expect(ids(log)).toEqual([15, 50, 60]);
    // 남은 15가 아니라 새 페이지의 끝에서 이어야 16~49가 빠지지 않는다
    expect(log.cursor).toBe(50);
    const filled = mergeOlderPage(log, 50, page([10, 15, 20, 30, 40], false));
    expect(ids(filled)).toEqual([10, 15, 20, 30, 40, 50, 60]);
    expect(filled.messages[1]!.content).toBe('늦은 전파');
  });

  it.each([
    ['REST → STOMP', (log: ChatLog) => addLiveMessage(mergeLatestPage(log, page([10, 20], true)), message(10))],
    ['STOMP → REST', (log: ChatLog) => mergeLatestPage(addLiveMessage(log, message(10)), page([10, 20], true))],
  ])('같은 ID를 %s 순서로 양쪽에서 받아도 실시간 수신으로 본다', (_label, receive) => {
    expect(ids(mergeLatestPage(receive(EMPTY_CHAT_LOG), page([50, 60], true)))).toEqual([10, 50, 60]);
  });
});

describe('실시간 메시지 (FE-D148)', () => {
  it('같은 messageId는 한 번만 두고 log를 그대로 돌려준다', () => {
    const log = addLiveMessage(EMPTY_CHAT_LOG, message(5));
    expect(addLiveMessage(log, message(5, '다시'))).toBe(log);
  });

  it('기록으로 이미 보인 메시지가 실시간으로 다시 오면 목록도 새 메시지 수도 바뀌지 않는다', () => {
    const log = mergeLatestPage(EMPTY_CHAT_LOG, page([5], false));
    const again = addLiveMessage(log, message(5, '다시'));
    expect(again.messages).toBe(log.messages);
    expect(again.liveCount).toBe(0);
  });

  it('전파 순서가 뒤바뀌어도 messageId 순서로 놓는다', () => {
    const log = [7, 5, 6].reduce((acc, id) => addLiveMessage(acc, message(id)), EMPTY_CHAT_LOG);
    expect(ids(log)).toEqual([5, 6, 7]);
  });
});

describe('이전 기록 (FE-D149)', () => {
  it('더 오래된 메시지를 앞에 붙이고 커서를 갱신한다', () => {
    const log = mergeOlderPage(mergeLatestPage(EMPTY_CHAT_LOG, page([10, 11], true)), 10, page([8, 9], true));
    expect(ids(log)).toEqual([8, 9, 10, 11]);
    expect(log.cursor).toBe(8);
    expect(mergeOlderPage(log, 8, page([], false)).cursor).toBeNull();
  });

  it('요청한 뒤 커서가 바뀌었으면 응답을 반영하지 않는다', () => {
    const log = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 11], true));
    expect(mergeOlderPage(log, 99, page([8, 9], true))).toBe(log);
  });
});

describe('보관 건수 (FE-D150)', () => {
  it('500건까지는 그대로 둔다', () => {
    const log = mergeLatestPage(EMPTY_CHAT_LOG, page(range(1, CHAT_LOG_LIMIT), false));
    expect(CHAT_LOG_LIMIT).toBe(500);
    expect(trimChatLog(log)).toBe(log);
  });

  it('넘으면 오래된 것부터 지우고 남은 가장 오래된 ID를 커서로 해 지운 기록을 다시 조회할 수 있다', () => {
    const full = mergeLatestPage(EMPTY_CHAT_LOG, page(range(1, 503), false));
    expect(full.cursor).toBeNull();
    const log = trimChatLog(full);
    expect(log.messages).toHaveLength(500);
    expect(log.cursor).toBe(4);
    const again = mergeOlderPage(log, 4, page([1, 2, 3], false));
    expect(ids(again)).toEqual(range(1, 503));
    expect(again.cursor).toBeNull();
  });

  it('커서보다 오래된 실시간 메시지가 남아도 커서를 뒤로 물리지 않아 중간이 비지 않는다', () => {
    const latest = mergeLatestPage(EMPTY_CHAT_LOG, page(range(101, 599), true));
    const log = trimChatLog([50, 60].reduce((acc, id) => addLiveMessage(acc, message(id)), latest));
    expect(ids(log).slice(0, 2)).toEqual([60, 101]);
    expect(log.cursor).toBe(101);
  });

  it('제거한 메시지의 실시간 수신 표시도 지운다. 기록으로 다시 불러오면 기록으로 본다', () => {
    const full = range(1, 502).reduce((acc, id) => addLiveMessage(acc, message(id)), EMPTY_CHAT_LOG);
    const log = trimChatLog(full);
    expect([...log.liveIds]).toEqual(range(3, 502));
    expect(mergeOlderPage(log, 3, page([1, 2], false)).liveIds.has(1)).toBe(false);
  });
});
