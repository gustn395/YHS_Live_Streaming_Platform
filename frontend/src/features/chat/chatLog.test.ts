import { describe, expect, it } from 'vitest';
import type { ChatHistoryPage, ChatMessage } from './chatApi';
import {
  addConfirmedMessage,
  addLiveMessage,
  applyRecoveredPage,
  CHAT_LOG_LIMIT,
  EMPTY_CHAT_LOG,
  endLiveSession,
  mergeLatestPage,
  mergeOlderPage,
  rebuildFromLatest,
  removeMessage,
  startLiveSession,
  trimChatLog,
  type ChatLog,
} from './chatLog';

// FE-T106: 삭제·전송 기준·결과 확인(FE-D155·FE-D160). FE-T105: 메시지 순서·중복 제거·병합(FE-D148), 이전 기록(FE-D149), 보관 건수(FE-D150).
const message = (messageId: number, content = `메시지 ${messageId}`): ChatMessage => ({
  messageId,
  broadcastId: 7,
  senderId: 3,
  senderNickname: '시청자',
  messageType: 'TEXT',
  content,
  donationAmount: null,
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

describe('삭제 (FE-D160)', () => {
  it('삭제한 메시지를 목록에서 없애고, 늦은 실시간 메시지와 모든 기록 응답에서 다시 넣지 않는다', () => {
    const first = removeMessage(mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20, 30], true)), 20);
    expect(ids(first)).toEqual([10, 30]);
    expect(ids(addLiveMessage(first, message(20)))).toEqual([10, 30]);
    expect(ids(mergeLatestPage(first, page([20, 30], true)))).toEqual([10, 30]);
    expect(ids(addConfirmedMessage(first, message(20)))).toEqual([10, 30]);
    expect(ids(mergeOlderPage(removeMessage(first, 5), 10, page([4, 5], false)))).toEqual([4, 10, 30]);
  });

  it('목록에 없는 메시지의 삭제도 기억하고, 두 번 지워도 같다', () => {
    const log = removeMessage(EMPTY_CHAT_LOG, 7);
    expect(ids(addLiveMessage(log, message(7)))).toEqual([]);
    expect(removeMessage(log, 7)).toBe(log);
  });

  it('보관 제한으로 목록이 잘려도 삭제 ID를 잊지 않는다', () => {
    let log = removeMessage(EMPTY_CHAT_LOG, 1);
    for (const id of range(2, CHAT_LOG_LIMIT + 10)) log = addLiveMessage(log, message(id));
    expect(ids(addLiveMessage(trimChatLog(log), message(1)))).not.toContain(1);
  });

  it('거른 뒤 표시할 메시지가 0건이어도 커서는 서버 응답을 따른다', () => {
    const deleted = [30, 20].reduce(removeMessage, EMPTY_CHAT_LOG);
    const latest = mergeLatestPage(deleted, page([20, 30], true));
    expect(ids(latest)).toEqual([]);
    expect(latest.cursor).toBe(20);
    const older = mergeOlderPage([10, 11].reduce(removeMessage, latest), 20, page([10, 11], true));
    expect(ids(older)).toEqual([]);
    expect(older.cursor).toBe(10);
  });

  it('삭제 ID로 걸러도 다음 최신 페이지가 이어지는지는 거르기 전 응답으로 판단한다', () => {
    const first = mergeLatestPage(removeMessage(EMPTY_CHAT_LOG, 30), page([10, 20, 30], true));
    const log = mergeLatestPage(first, page([30, 40], true));
    expect(ids(log)).toEqual([10, 20, 40]);
    expect(log.cursor).toBe(10);
  });
});

describe('전송 기준이 되는 최대 messageId (FE-D155 (2))', () => {
  it('조회 전에는 없고, 빈 기록을 받으면 0이다', () => {
    expect(EMPTY_CHAT_LOG.maxSeen).toBeNull();
    expect(mergeLatestPage(EMPTY_CHAT_LOG, page([], false)).maxSeen).toBe(0);
  });

  it('삭제·보관 제한·늦은 메시지로 작아지지 않는다', () => {
    let log = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 900], false));
    log = removeMessage(log, 900);
    expect(log.maxSeen).toBe(900);
    log = addLiveMessage(log, message(20));
    expect(log.maxSeen).toBe(900);
    for (const id of range(21, 21 + CHAT_LOG_LIMIT)) log = addLiveMessage(log, message(id));
    expect(trimChatLog(log).maxSeen).toBe(900);
  });

  it('삭제돼 보이지 않는 메시지도 이미 아는 메시지다', () => {
    const log = removeMessage(mergeLatestPage(EMPTY_CHAT_LOG, page([10], false)), 50);
    expect(addLiveMessage(log, message(50)).maxSeen).toBe(50);
    expect(mergeLatestPage(log, page([10, 50], false)).maxSeen).toBe(50);
  });
});

describe('삭제 알림과 전송 기준 (FE-D155 (2))', () => {
  it('알림으로만 안 더 큰 ID도 기준에 넣되 커서·조회 구간·메시지는 바꾸지 않는다', () => {
    const before = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], true));
    expect(removeMessage(before, 50)).toEqual({ ...before, deletedIds: new Set([50]), maxSeen: 50 });
    expect(removeMessage(before, 5).maxSeen).toBe(20);
  });

  it('기록도 실시간 메시지도 받기 전이면 기준을 만들지 않는다', () => {
    expect(removeMessage(EMPTY_CHAT_LOG, 5).maxSeen).toBeNull();
  });

  it('기준이 처음 생길 때 그 전에 삭제 알림으로 안 ID도 넣는다', () => {
    const deleted = removeMessage(EMPTY_CHAT_LOG, 50);
    const log = mergeLatestPage(deleted, page([10, 20], true));
    expect(log).toMatchObject({ maxSeen: 50, cursor: 10, historyNewest: 20 });
    expect(addLiveMessage(deleted, message(30)).maxSeen).toBe(50);
  });
});

describe('결과 확인 조회에서 찾은 메시지 (FE-D155 (4))', () => {
  it('그 메시지만 넣고 커서·조회 구간·실시간 기록을 바꾸지 않는다', () => {
    const before = addLiveMessage(mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], true)), message(25));
    const log = addConfirmedMessage(before, message(40));
    expect(ids(log)).toEqual([10, 20, 25, 40]);
    expect(log).toEqual({ ...before, messages: log.messages, maxSeen: 40 });
  });

  it('그 메시지보다 먼저 읽힌 최신 페이지가 늦게 와서 목록을 교체해도 남는다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], true));
    const log = mergeLatestPage(addConfirmedMessage(first, message(90)), page([50, 60], true));
    expect(ids(log)).toEqual([50, 60, 90]);
    expect(log.cursor).toBe(50);
  });

  it('이미 있는 메시지면 목록을 그대로 둔다', () => {
    const before = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 20], true));
    expect(addConfirmedMessage(before, message(20))).toBe(before);
  });
});

describe('누락 복구 (FE-D167)', () => {
  /** after 조회처럼 오름차순이다. more면 뒤에 더 있다. */
  const after = (found: number[], more: boolean): ChatHistoryPage => ({ items: found.map((id) => message(id)), hasNext: more, nextCursor: more ? found.at(-1)! : null });
  const base = () => mergeLatestPage(EMPTY_CHAT_LOG, page([10, 11, 12, 13], true));
  const at = (log: ChatLog) => new Set(ids(log));

  it('새 메시지를 더하고, 확인한 구간에 없는 메시지를 지운다. 커서는 그대로다', () => {
    const log = applyRecoveredPage(base(), 9, after([10, 12, 13, 20], false), at(base()));
    expect(ids(log)).toEqual([10, 12, 13, 20]);
    expect(log.cursor).toBe(10);
    expect(log.maxSeen).toBe(20);
  });

  it('뒤에 더 있으면 받은 마지막 ID까지만 확인한 구간으로 본다', () => {
    const log = applyRecoveredPage(base(), 9, after([10, 12], true), at(base()));
    expect(ids(log)).toEqual([10, 12, 13]);
  });

  it('요청한 after 이하의 메시지는 지우지 않는다', () => {
    const log = applyRecoveredPage(base(), 12, after([], false), at(base()));
    expect(ids(log)).toEqual([10, 11, 12]);
  });

  it('복구를 시작한 뒤 더해진 메시지는 응답에 없어도 지우지 않지만, 삭제 알림을 받으면 지운다', () => {
    const started = base();
    const live = addLiveMessage(started, message(30));
    const log = applyRecoveredPage(live, 9, after([10, 11, 12, 13], false), at(started));
    expect(ids(log)).toEqual([10, 11, 12, 13, 30]);
    expect(log.deletedIds.size).toBe(0);
    expect(ids(removeMessage(log, 30))).toEqual([10, 11, 12, 13]);
  });

  it('복구 중에 보관 제한으로 내려간 메시지도 확인한 구간에 없으면 삭제로 기억한다', () => {
    const started = base();
    let log: ChatLog = started;
    for (let id = 100; id < 100 + CHAT_LOG_LIMIT; id++) log = addLiveMessage(log, message(id));
    log = trimChatLog(log);
    expect(ids(log)[0]).toBe(100);
    // 12까지만 확인했다: 응답에 있는 10·12와 구간 밖의 13은 삭제가 아니다
    log = applyRecoveredPage(log, 9, after([10, 12], true), at(started));
    expect([...log.deletedIds]).toEqual([11]);
    expect(ids(addLiveMessage(log, message(11)))).not.toContain(11);
  });

  it('지운 메시지는 늦은 실시간 메시지로 다시 보이지 않는다', () => {
    const log = applyRecoveredPage(base(), 9, after([10, 12, 13], false), at(base()));
    expect(ids(addLiveMessage(log, message(11)))).toEqual([10, 12, 13]);
  });

  it('삭제 알림을 받은 메시지는 복구 응답에 있어도 다시 넣지 않는다', () => {
    const log = applyRecoveredPage(removeMessage(base(), 12), 9, after([10, 11, 12, 13], false), at(base()));
    expect(ids(log)).toEqual([10, 11, 13]);
  });

  it('복구로 이어진 기록은 다음 최신 페이지와도 이어진다', () => {
    const recovered = applyRecoveredPage(base(), 9, after([10, 11, 12, 13, 40], false), at(base()));
    const log = mergeLatestPage(recovered, page([35, 40, 41], true));
    expect(ids(log)).toContain(10);
  });

  it('다시 구성하면 이전 연결의 메시지를 내리고 현재 연결의 실시간 메시지·삭제 ID·기준을 지킨다', () => {
    let log = addLiveMessage(base(), message(14));
    log = startLiveSession(log);
    log = addLiveMessage(log, message(500));
    log = removeMessage(log, 480);
    log = rebuildFromLatest(log, page([470, 480, 490], true));
    expect(ids(log)).toEqual([470, 490, 500]);
    expect(log.cursor).toBe(470);
    expect(log.maxSeen).toBe(500);
  });

  it('다시 구성한 페이지보다 새로운 이전 연결의 메시지도 내린다', () => {
    const log = rebuildFromLatest(startLiveSession(addLiveMessage(base(), message(600))), page([470, 490], false));
    expect(ids(log)).toEqual([470, 490]);
    expect(log.cursor).toBeNull();
  });

  it('최신 기록을 받은 적이 있는지 안다. 빈 기록도 받은 것이다', () => {
    expect(addLiveMessage(EMPTY_CHAT_LOG, message(1)).loaded).toBe(false);
    expect(mergeLatestPage(EMPTY_CHAT_LOG, page([], false)).loaded).toBe(true);
  });
});

// FE-T110·FE-T127: 후원 메시지는 TEXT와 같은 규칙으로 목록에 넣고(FE-D231 (4)), 커서와 이어짐은 서버 응답을 따른다(FE-D223 (2)).
describe('후원 메시지가 섞인 기록 (FE-D231)', () => {
  const donation = (messageId: number): ChatMessage => ({ ...message(messageId), senderId: null, messageType: 'DONATION', content: null, donationAmount: 5000 });
  const mixed = (texts: number[], donations: number[], older: boolean): ChatHistoryPage => {
    const all = [...texts, ...donations].sort((a, b) => b - a);
    return { ...page(all, older), items: all.map((id) => (donations.includes(id) ? donation(id) : message(id))) };
  };

  it('섞인 페이지에서 TEXT와 후원 메시지를 순서대로 두고 커서는 가장 오래된 후원 메시지를 따른다', () => {
    const log = mergeLatestPage(EMPTY_CHAT_LOG, mixed([12, 15], [10, 13], true));
    expect(ids(log)).toEqual([10, 12, 13, 15]);
    expect(log.cursor).toBe(10);
  });

  it('후원 메시지만 있는 페이지도 커서를 옮겨 그 뒤의 TEXT를 이어서 받는다', () => {
    let log = mergeLatestPage(EMPTY_CHAT_LOG, mixed([], [20, 21], true));
    expect(ids(log)).toEqual([20, 21]);
    expect(log.cursor).toBe(20);
    log = mergeOlderPage(log, 20, mixed([], [18, 19], true));
    expect(log.cursor).toBe(18);
    log = mergeOlderPage(log, 18, page([16, 17], false));
    expect(ids(log)).toEqual(range(16, 21));
    expect(log.cursor).toBeNull();
  });

  it('실시간 후원 메시지도 목록·새 메시지 수·실시간 표시에 들어간다', () => {
    const before = addLiveMessage(EMPTY_CHAT_LOG, message(1));
    const log = addLiveMessage(before, donation(2));
    expect(ids(log)).toEqual([1, 2]);
    expect(log.liveCount).toBe(2);
    expect([...log.liveIds]).toEqual([1, 2]);
  });

  it('같은 후원 메시지를 실시간·최신 기록·이전 기록·복구로 겹쳐 받아도 한 번만 둔다', () => {
    let log = addLiveMessage(addLiveMessage(EMPTY_CHAT_LOG, donation(12)), donation(12));
    log = mergeLatestPage(log, mixed([11], [12], true));
    log = mergeOlderPage(log, 11, mixed([10], [9, 12], false));
    log = applyRecoveredPage(log, 8, mixed([10, 11], [9, 12], false), new Set(ids(log)));
    expect(ids(log)).toEqual([9, 10, 11, 12]);
    expect(log.liveCount).toBe(1);
  });

  it('지운 후원 메시지는 늦은 실시간·기록 응답으로 다시 넣지 않는다', () => {
    let log = removeMessage(mergeLatestPage(EMPTY_CHAT_LOG, mixed([10], [11], false)), 11);
    log = addLiveMessage(log, donation(11));
    log = mergeLatestPage(log, mixed([10], [11], false));
    expect(ids(log)).toEqual([10]);
  });

  it('복구한 구간에 없는 후원 메시지는 삭제된 것으로 보고 내린다', () => {
    const base = mergeLatestPage(EMPTY_CHAT_LOG, mixed([10], [11], false));
    const log = applyRecoveredPage(base, 9, page([10], false), new Set([10, 11]));
    expect(ids(log)).toEqual([10]);
    expect([...log.deletedIds]).toEqual([11]);
  });

  it('후원 메시지도 보관 건수에 세고, 오래된 것부터 지운 뒤 다시 조회할 수 있게 커서를 맞춘다', () => {
    let log = mergeLatestPage(EMPTY_CHAT_LOG, mixed([], [1, 2], false));
    for (const id of range(3, CHAT_LOG_LIMIT + 1)) log = addLiveMessage(log, id % 2 === 0 ? donation(id) : message(id));
    log = trimChatLog(log);
    expect(ids(log)).toEqual(range(2, CHAT_LOG_LIMIT + 1));
    expect(log.cursor).toBe(2);
  });

  it('후원 메시지만 있는 최신 페이지도 먼저 받은 기록과 이어지는지 판단한다', () => {
    const first = mergeLatestPage(EMPTY_CHAT_LOG, mixed([10], [12], false));
    const log = mergeLatestPage(first, mixed([], [12, 13], true));
    expect(ids(log)).toEqual([10, 12, 13]);
  });

  it('실시간 후원 메시지가 이어진 뒤 연결이 끝나도 먼저 받은 기록을 내리지 않는다', () => {
    let log = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 11], true));
    for (const id of range(12, 45)) log = addLiveMessage(log, donation(id));
    log = mergeLatestPage(endLiveSession(log), mixed([], range(16, 45), true));
    expect(ids(log)).toEqual(range(10, 45));
    expect(log.cursor).toBe(16);
  });

  // 1~5를 확인한 연결에서 6(TEXT)의 실시간 전달이 빠지고, 그 뒤 받은 것만으로 6까지 이어졌다고 보면 안 된다
  const confirmed = () => startLiveSession(rebuildFromLatest(EMPTY_CHAT_LOG, page(range(1, 5), false)));
  it.each([
    { name: 'TEXT 7', receive: (log: ChatLog) => addLiveMessage(log, message(7)), last: page(range(7, 36), true), cursor: 7, kept: [1, 2, 3, 4, 5, ...range(7, 36)] },
    { name: 'DONATION 7', receive: (log: ChatLog) => addLiveMessage(log, donation(7)), last: mixed(range(8, 36), [7], true), cursor: 7, kept: [1, 2, 3, 4, 5, ...range(7, 36)] },
    { name: '10의 삭제 알림', receive: (log: ChatLog) => removeMessage(log, 10), last: page([8, 9, ...range(11, 38)], true), cursor: 8, kept: [1, 2, 3, 4, 5, 8, 9, ...range(11, 38)] },
    {
      name: 'DONATION 7·8의 삭제 알림·TEXT 9',
      receive: (log: ChatLog) => addLiveMessage(removeMessage(addLiveMessage(log, donation(7)), 8), message(9)),
      last: page(range(9, 38), true),
      cursor: 9,
      kept: [1, 2, 3, 4, 5, 7, ...range(9, 38)],
    },
  ])('TEXT 6을 놓치고 다른 것만 받은 연결이 끝나면($name) 보던 기록을 두고 새 페이지부터 이전 기록을 이어 받는다', ({ receive, last, cursor, kept }) => {
    const ended = mergeLatestPage(endLiveSession(receive(confirmed())), last);
    expect(ids(ended)).toEqual(kept);
    expect(ended.cursor).toBe(cursor);

    const missed = cursor > 7 ? [7] : [];
    const older = mergeOlderPage(ended, cursor, mixed(range(1, 6), missed, false));
    expect(ids(older)).toEqual([...new Set([...range(1, 6), ...missed, ...kept.slice(5)])]);
    expect(older.cursor).toBeNull();
  });

  it('이미 있는 메시지뿐이거나 후원 메시지뿐인 페이지도 커서를 옮겨 놓친 후원 메시지와 TEXT에 닿는다', () => {
    let log = confirmed();
    for (const id of range(20, 40)) log = addLiveMessage(log, message(id));
    log = mergeLatestPage(endLiveSession(log), page(range(36, 40), true));
    expect(log.cursor).toBe(36);
    const shown = ids(log);
    log = mergeOlderPage(log, 36, page(range(20, 35), true));
    expect(ids(log)).toEqual(shown);
    expect(log.cursor).toBe(20);
    log = mergeOlderPage(log, 20, mixed([], range(7, 19), true));
    expect(ids(log)).toEqual([...range(1, 5), ...range(7, 40)]);
    expect(log.cursor).toBe(7);
    log = mergeOlderPage(log, 7, page(range(1, 6), false));
    expect(ids(log)).toEqual(range(1, 40));
    expect(log.cursor).toBeNull();
  });

  it('마지막 페이지가 조회로 확인한 위치에 닿으면 더 오래된 커서를 지킨다', () => {
    const log = mergeLatestPage(endLiveSession(addLiveMessage(mergeLatestPage(EMPTY_CHAT_LOG, page([10, 11], true)), message(12))), page([11, 12], true));
    expect(ids(log)).toEqual([10, 11, 12]);
    expect(log.cursor).toBe(10);
  });

  it('실시간으로 받은 위치에도 닿지 않는 페이지면 먼저 받은 기록을 내린다', () => {
    const received = endLiveSession(addLiveMessage(confirmed(), donation(7)));
    const log = mergeLatestPage(startLiveSession(received), page(range(50, 79), true));
    expect(ids(log)).toEqual(range(50, 79));
    expect(log.cursor).toBe(50);
  });

  it('복구와 재구성에서도 함께 넣고, 화면에 있던 TEXT를 삭제로 잘못 판정하지 않는다', () => {
    const base = mergeLatestPage(EMPTY_CHAT_LOG, page([10, 11], false));
    const recovered = applyRecoveredPage(base, 9, mixed([10, 11, 14], [12, 13], false), new Set([10, 11]));
    expect(ids(recovered)).toEqual(range(10, 14));
    expect(recovered.deletedIds.size).toBe(0);
    expect(ids(rebuildFromLatest(base, mixed([14], [15], false)))).toEqual([14, 15]);
  });
});
