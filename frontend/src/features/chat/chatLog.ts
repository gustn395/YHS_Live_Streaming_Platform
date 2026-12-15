import type { ChatHistoryPage, ChatMessage } from './chatApi';

/** 화면에 두는 최신 메시지 수(FE-D150). 과거 기록을 보는 동안에는 넘을 수 있다. */
export const CHAT_LOG_LIMIT = 500;

/** 채팅 패널이 들고 있는 메시지. 값은 바꾸지 않고 새로 만든다. */
export interface ChatLog {
  /** messageId 오름차순, 같은 ID는 하나(FE-D148 (3)). */
  messages: readonly ChatMessage[];
  /** 이전 기록 조회의 `before`(CH-D012). null이면 더 오래된 기록이 없거나 아직 조회하지 않았다(hasNext=false). */
  cursor: number | null;
  /** 최신 페이지 조회로 받은 가장 새로운 messageId. 다음 최신 페이지가 이어지는지 판단한다(FE-D148 (6)). */
  historyNewest: number | null;
  /** 실시간으로 받은 새 메시지 수. ID가 뒤바뀌어 도착해도 새 메시지가 왔음을 알 수 있다. */
  liveCount: number;
  /** `messages` 중 실시간으로 받은 것의 ID(기록으로도 받았을 수 있다). 기록을 내릴 때 남길 메시지를 고른다(FE-D148 (6)). */
  liveIds: ReadonlySet<number>;
}

export const EMPTY_CHAT_LOG: ChatLog = { messages: [], cursor: null, historyNewest: null, liveCount: 0, liveIds: new Set() };

/** 이미 있는 메시지를 우선한다: 늦은 응답이 실시간 메시지를 덮어쓰지 않는다. */
function union(current: readonly ChatMessage[], incoming: readonly ChatMessage[]): ChatMessage[] {
  const known = new Set(current.map((m) => m.messageId));
  return [...current, ...incoming.filter((m) => !known.has(m.messageId))].sort((a, b) => a.messageId - b.messageId);
}

/** 실시간 메시지 한 건을 넣는다. 전파 순서는 저장 순서와 다를 수 있다(CH-D008 (7)). */
export function addLiveMessage(log: ChatLog, message: ChatMessage): ChatLog {
  if (log.liveIds.has(message.messageId)) return log;
  const liveIds = new Set(log.liveIds).add(message.messageId);
  // 기록으로 이미 보인 메시지면 실시간으로 받았다는 것만 남긴다
  if (log.messages.some((m) => m.messageId === message.messageId)) return { ...log, liveIds };
  return { ...log, messages: union(log.messages, [message]), liveCount: log.liveCount + 1, liveIds };
}

/**
 * 최신 페이지를 합친다. 더 오래된 기록이 남아 있는데(nextCursor = 페이지의 가장 오래된 ID) 그 페이지가 먼저 받은 기록에 닿지 않으면
 * 이어짐을 보장할 수 없으므로, 먼저 받은 기록을 내리고 커서를 새 페이지로 바꾼다. ID 간격은 보지 않는다(FE-D148 (6)).
 */
export function mergeLatestPage(log: ChatLog, page: ChatHistoryPage): ChatLog {
  const before = log.historyNewest;
  const historyNewest = page.items.reduce<number | null>((max, m) => Math.max(max ?? 0, m.messageId), before);
  if (before === null || page.nextCursor === null) {
    return { ...log, messages: union(log.messages, page.items), cursor: page.nextCursor, historyNewest };
  }
  if (page.nextCursor <= before) return { ...log, messages: union(log.messages, page.items), historyNewest };
  // 늦게 전파된 실시간 메시지는 ID가 before보다 작을 수 있어 ID 범위로 고르지 않는다. 커서는 새 페이지 값이라 그 사이 기록도 이어서 조회한다
  const live = log.messages.filter((m) => log.liveIds.has(m.messageId));
  return { ...log, messages: union(live, page.items), cursor: page.nextCursor, historyNewest };
}

/** 이전 기록을 합친다. 요청한 뒤 커서가 바뀌었으면(제거·교체) 이어지지 않으므로 버린다(FE-D148 (7)). */
export function mergeOlderPage(log: ChatLog, before: number, page: ChatHistoryPage): ChatLog {
  if (log.cursor !== before) return log;
  return { ...log, messages: union(log.messages, page.items), cursor: page.nextCursor };
}

/** 오래된 것부터 제거해 보관 제한을 적용하고, 제거한 기록을 다시 조회할 수 있게 커서를 맞춘다(FE-D150). */
export function trimChatLog(log: ChatLog): ChatLog {
  if (log.messages.length <= CHAT_LOG_LIMIT) return log;
  const messages = log.messages.slice(-CHAT_LOG_LIMIT);
  const liveIds = new Set(messages.map((m) => m.messageId).filter((id) => log.liveIds.has(id)));
  // 커서보다 오래된 실시간 메시지(늦은 전파)가 맨 앞에 남으면 그 사이 기록이 빠지지 않게 기존 커서를 지킨다
  return { ...log, messages, liveIds, cursor: Math.max(log.cursor ?? 0, messages[0]!.messageId) };
}
