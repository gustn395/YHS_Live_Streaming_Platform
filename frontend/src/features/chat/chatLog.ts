import type { ChatHistoryPage, ChatMessage } from './chatApi';

/** 화면에 두는 최신 메시지 수(FE-D150). 과거 기록을 보는 동안에는 넘을 수 있다. */
export const CHAT_LOG_LIMIT = 500;

/** 채팅 패널이 들고 있는 메시지. 값은 바꾸지 않고 새로 만든다. */
export interface ChatLog {
  /** messageId 오름차순, 같은 ID는 하나(FE-D148 (3)). */
  messages: readonly ChatMessage[];
  /** 이전 기록 조회의 `before`(CH-D012). null이면 더 오래된 기록이 없거나 아직 조회하지 않았다(hasNext=false). */
  cursor: number | null;
  /** 최신 기록을 한 번이라도 받았다(빈 기록 포함). 아니면 커서를 모르므로 복구 대신 최신 기록부터 받는다(FE-D167 (2)). */
  loaded: boolean;
  /** 최신 페이지·복구 조회로 받은 가장 새로운 messageId. 다음 최신 페이지가 이어지는지 판단한다(FE-D148 (6)). */
  historyNewest: number | null;
  /**
   * 복구를 마친 연결이 끝날 때까지 본 가장 큰 messageId. 실시간 전달은 빠질 수 있어 여기까지 이어졌다는 뜻이 아니다. 마지막 페이지가 여기에
   * 닿으면 보던 기록을 내리지 않는다(FE-D224).
   */
  receivedUpTo: number | null;
  /** 실시간으로 받은 새 메시지 수. ID가 뒤바뀌어 도착해도 새 메시지가 왔음을 알 수 있다. */
  liveCount: number;
  /** `messages` 중 현재(끊겼으면 마지막) 연결에서 실시간으로 받은 것의 ID(기록으로도 받았을 수 있다). 기록을 내릴 때 남길 메시지를 고른다(FE-D148 (6)). */
  liveIds: ReadonlySet<number>;
  /** 삭제된 messageId. 목록에 없던 것도, 보관 제한으로 내려간 것도 패널이 떠 있는 동안 모두 둔다(FE-D160 (3)). */
  deletedIds: ReadonlySet<number>;
  /** 지금까지 알게 된 가장 큰 messageId(삭제 알림 포함). 삭제·제거로 작아지지 않는다(FE-D155 (2)). 기록도 실시간 메시지도 받지 않았으면 null이다. */
  maxSeen: number | null;
}

export const EMPTY_CHAT_LOG: ChatLog = {
  messages: [],
  cursor: null,
  loaded: false,
  historyNewest: null,
  receivedUpTo: null,
  liveCount: 0,
  liveIds: new Set(),
  deletedIds: new Set(),
  maxSeen: null,
};

/** 목록에 넣는 메시지. 후원 메시지는 CH-FE-06이 표시할 때까지 넣지 않는다(FE-D223 (1)). */
const isShown = (message: ChatMessage): boolean => message.messageType === 'TEXT';

const maxId = (items: readonly ChatMessage[], from = 0): number => items.reduce((max, m) => Math.max(max, m.messageId), from);

/** 받은 메시지를 반영한 maxSeen. 처음 생길 때는 그 전에 삭제 알림으로 안 ID도 넣는다. */
const seenWith = (log: ChatLog, items: readonly ChatMessage[]): number => maxId(items, log.maxSeen ?? Math.max(0, ...log.deletedIds));

/**
 * 이미 있는 메시지를 우선한다: 늦은 응답이 실시간 메시지를 덮어쓰지 않는다. 들어오는 메시지는 모두 여기서 삭제 ID와 후원
 * 메시지(아직 표시하지 않는다, FE-D223)로 거른다(FE-D160 (4)). 커서와 이어짐은 거르기 전 응답으로 정한다.
 */
function union(log: ChatLog, current: readonly ChatMessage[], incoming: readonly ChatMessage[]): ChatMessage[] {
  const known = new Set(current.map((m) => m.messageId));
  return [...current, ...incoming.filter((m) => isShown(m) && !known.has(m.messageId) && !log.deletedIds.has(m.messageId))].sort((a, b) => a.messageId - b.messageId);
}

/** 실시간 메시지 한 건을 넣는다. 전파 순서는 저장 순서와 다를 수 있다(CH-D008 (7)). */
export function addLiveMessage(log: ChatLog, message: ChatMessage): ChatLog {
  if (log.liveIds.has(message.messageId)) return log;
  const maxSeen = seenWith(log, [message]);
  if (!isShown(message) || log.deletedIds.has(message.messageId)) return { ...log, maxSeen };
  const liveIds = new Set(log.liveIds).add(message.messageId);
  // 기록으로 이미 보인 메시지면 실시간으로 받았다는 것만 남긴다
  if (log.messages.some((m) => m.messageId === message.messageId)) return { ...log, liveIds };
  return { ...log, messages: union(log, log.messages, [message]), liveCount: log.liveCount + 1, liveIds, maxSeen };
}

/**
 * 전송 결과 확인 조회에서 찾은 내 메시지 한 건을 넣는다(FE-D155 (4)). 조회한 페이지를 합친 것이 아니므로 커서·조회 구간·실시간 기록은
 * 바꾸지 않는다.
 */
export function addConfirmedMessage(log: ChatLog, message: ChatMessage): ChatLog {
  if (log.messages.some((m) => m.messageId === message.messageId)) return log;
  return { ...log, messages: union(log, log.messages, [message]), maxSeen: seenWith(log, [message]) };
}

/**
 * 메시지를 지우고 그 ID를 기억한다(FE-D160). REST 성공과 삭제 알림이 모두 부르며 순서와 횟수에 관계없이 결과가 같다. 삭제된 메시지도
 * 이미 있던 메시지이므로 maxSeen에 넣는다. 아직 null이면 그대로 둔다: 오래된 메시지의 삭제만으로는 그 뒤 기록을 알 수 없다(FE-D155 (2)).
 */
export function removeMessage(log: ChatLog, messageId: number): ChatLog {
  if (log.deletedIds.has(messageId)) return log;
  return {
    ...log,
    messages: log.messages.filter((m) => m.messageId !== messageId),
    deletedIds: new Set(log.deletedIds).add(messageId),
    maxSeen: log.maxSeen === null ? null : Math.max(log.maxSeen, messageId),
  };
}

/**
 * 최신 페이지를 합친다. 더 오래된 기록이 남아 있는데(nextCursor = 페이지의 가장 오래된 ID) 그 페이지가 먼저 받은 기록에 닿지 않으면
 * 이어짐을 보장할 수 없으므로, 먼저 받은 기록을 내리고 커서를 새 페이지로 바꾼다. ID 간격은 보지 않는다(FE-D148 (6)). 실시간으로 받은 위치에만
 * 닿으면 기록은 두고 커서만 바꿔, 그 사이 놓친 메시지를 이전 기록으로 다시 조회할 수 있게 한다(FE-D224).
 * 커서와 이어짐은 삭제 ID로 거르기 전 응답으로 정한다(FE-D160 (5)).
 */
export function mergeLatestPage(log: ChatLog, page: ChatHistoryPage): ChatLog {
  const before = log.historyNewest;
  const historyNewest = page.items.reduce<number | null>((max, m) => Math.max(max ?? 0, m.messageId), before);
  const maxSeen = seenWith(log, page.items);
  if (before === null || page.nextCursor === null) {
    return { ...log, messages: union(log, log.messages, page.items), cursor: page.nextCursor, loaded: true, historyNewest, maxSeen };
  }
  if (page.nextCursor <= before) return { ...log, messages: union(log, log.messages, page.items), historyNewest, maxSeen };
  if (page.nextCursor <= (log.receivedUpTo ?? 0)) {
    return { ...log, messages: union(log, log.messages, page.items), cursor: page.nextCursor, historyNewest, maxSeen };
  }
  // 늦게 전파된 실시간 메시지는 ID가 before보다 작을 수 있어 ID 범위로 고르지 않는다. 커서는 새 페이지 값이라 그 사이 기록도 이어서 조회한다
  // 새 페이지보다 새로운 메시지(전송 결과 확인으로 넣은 것)도 남긴다. 새 커서로는 다시 조회되지 않는다
  const pageNewest = maxId(page.items);
  const live = log.messages.filter((m) => log.liveIds.has(m.messageId) || m.messageId > pageNewest);
  return { ...log, messages: union(log, live, page.items), cursor: page.nextCursor, historyNewest, maxSeen };
}

/** 새 연결을 연다. 이전 연결에서 받은 메시지는 더 이상 "현재 연결의 실시간 메시지"가 아니다(FE-D167 (4)). */
export function startLiveSession(log: ChatLog): ChatLog {
  return log.liveIds.size === 0 ? log : { ...log, liveIds: new Set() };
}

/** 복구를 마친 연결이 끝났다. 어디까지 받았는지만 남기고, 조회로 확인한 위치(historyNewest)는 올리지 않는다(FE-D224). */
export function endLiveSession(log: ChatLog): ChatLog {
  return { ...log, receivedUpTo: log.maxSeen };
}

/**
 * 복구 조회(`after` 초과, 오름차순) 한 페이지를 합친다(FE-D167 (3), CH-D042). 확인한 구간은 뒤에 더 있으면 nextCursor까지, 아니면 끝까지다.
 * candidates(복구를 시작할 때 있던 ID) 중 그 구간에 있는데 응답에 없는 메시지는 삭제된 것이다. 이전 기록의 커서는 바꾸지 않는다.
 */
export function applyRecoveredPage(log: ChatLog, after: number, page: ChatHistoryPage, candidates: ReadonlySet<number>): ChatLog {
  const upTo = page.nextCursor ?? Infinity;
  const found = new Set(page.items.map((m) => m.messageId));
  const deleted = (id: number) => candidates.has(id) && id > after && id <= upTo && !found.has(id);
  // 복구 중에 보관 제한으로 목록에서 내려간 메시지도 삭제로 판정되면 기억한다
  const deletedIds = new Set([...log.deletedIds, ...[...candidates].filter(deleted)]);
  const kept = log.messages.filter((m) => !deleted(m.messageId));
  return {
    ...log,
    messages: union({ ...log, deletedIds }, kept, page.items),
    deletedIds,
    historyNewest: maxId(page.items, log.historyNewest ?? 0),
    maxSeen: seenWith(log, page.items),
  };
}

/**
 * 최신 페이지로 다시 구성한다(FE-D167 (2)·(4)). 복구하지 못한 구간이 이어진 것처럼 보이지 않게 이전 연결의 메시지는 내리고, 현재 연결의
 * 실시간 메시지만 남긴다. 커서는 새 페이지 값이라 내린 기록은 "이전 채팅 보기"로 다시 조회할 수 있다.
 */
export function rebuildFromLatest(log: ChatLog, page: ChatHistoryPage): ChatLog {
  const live = log.messages.filter((m) => log.liveIds.has(m.messageId));
  return {
    ...log,
    messages: union(log, live, page.items),
    cursor: page.nextCursor,
    loaded: true,
    historyNewest: page.items.length === 0 ? null : maxId(page.items),
    maxSeen: seenWith(log, page.items),
  };
}

/** 이전 기록을 합친다. 요청한 뒤 커서가 바뀌었으면(제거·교체) 이어지지 않으므로 버린다(FE-D148 (7)). */
export function mergeOlderPage(log: ChatLog, before: number, page: ChatHistoryPage): ChatLog {
  if (log.cursor !== before) return log;
  return { ...log, messages: union(log, log.messages, page.items), cursor: page.nextCursor, maxSeen: seenWith(log, page.items) };
}

/** 오래된 것부터 제거해 보관 제한을 적용하고, 제거한 기록을 다시 조회할 수 있게 커서를 맞춘다(FE-D150). */
export function trimChatLog(log: ChatLog): ChatLog {
  if (log.messages.length <= CHAT_LOG_LIMIT) return log;
  const messages = log.messages.slice(-CHAT_LOG_LIMIT);
  const liveIds = new Set(messages.map((m) => m.messageId).filter((id) => log.liveIds.has(id)));
  // 커서보다 오래된 실시간 메시지(늦은 전파)가 맨 앞에 남으면 그 사이 기록이 빠지지 않게 기존 커서를 지킨다
  return { ...log, messages, liveIds, cursor: Math.max(log.cursor ?? 0, messages[0]!.messageId) };
}
