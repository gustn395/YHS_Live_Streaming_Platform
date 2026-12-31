import { isApiError } from '../../shared/api/apiError';
import { waitUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { isBroadcastNotFound } from '../broadcast';
import type { ChatHistoryPage, ChatHistoryQuery, ChatMessage } from './chatApi';

/** 영상 위치(ms)와 실제 시각(ms)의 변환. 녹화가 아니라 화면이 넘겨준다(FE-D253 (4)). */
export interface ChatReplayAxis {
  /** 그때 쓴 채팅을 보일 위치. 뒤따르는 영상이 없으면 null이다. */
  positionOf: (instant: number) => number | null;
  /** 그 위치에 놓이는 가장 이른 실제 시각. 0초에는 하한이 없어 조회에 쓰지 않는다. */
  instantFrom: (positionMs: number) => number;
  /** 마지막 영상 구간이 끝난 실제 시각. */
  endAt: number;
}

export interface ChatReplayLine {
  message: ChatMessage;
  positionMs: number;
}

export interface ChatReplayView {
  /** 지금 위치까지 보일 채팅. 영상 위치 순서이고, 같은 위치면 messageId 순서다. */
  messages: readonly ChatReplayLine[];
  /** loading은 지금 위치의 채팅을 아직 받지 못했다(자동 재시도 대기 포함). failed는 다시 시도를 기다린다. gone은 방송이 없다. */
  phase: 'loading' | 'ready' | 'failed' | 'gone';
  /** 이 시각(ms) 전에는 다시 시도할 수 없다. */
  retryAt: number | null;
  /** 보일 채팅이 없을 때의 뜻: 뒤에 나올 수 있음, 이 위치 뒤에는 없음, 처음부터 하나도 없음. */
  empty: 'later' | 'rest' | 'none';
}

export interface ChatReplayOptions {
  axis: ChatReplayAxis;
  fetchPage: (query: ChatHistoryQuery, signal: AbortSignal) => Promise<ChatHistoryPage>;
  onChange: (view: ChatReplayView) => void;
  /** 재시도 간격을 흩는 0 이상 1 미만의 값. */
  random?: () => number;
}

export interface ChatReplay {
  /** 재생이 나아갔거나 배속이 바뀌었다. */
  move: (positionMs: number, rate: number) => void;
  /** 사용자가 탐색했다. */
  seek: (positionMs: number, rate: number) => void;
  retry: () => void;
  dispose: () => void;
}

/** 한 번에 읽는 최대 건수(CH-D012 (2)의 상한)와 미리 읽는 재생 시간(FE-D255 (1)). */
const PAGE_SIZE = 100;
const LOOKAHEAD_MS = 60_000;
/** 표시한 채팅은 넘으면 오래된 것부터 제거하고, 표시 전 채팅은 닿으면 읽기를 멈춘다(FE-D255 (3)·(4)). */
const SHOWN_LIMIT = 500;
const PENDING_LIMIT = 1_000;
/** 종료 시각을 이만큼 넘긴 메시지를 만나면 더 읽지 않는다. 표시 여부와는 관계없다(FE-D255 (5)). */
const END_SLACK_MS = 10_000;
/** 연속 탐색에서 마지막 위치만 조회하려고 기다리는 시간. */
const SEEK_QUIET_MS = 300;
/** 자동 재시도의 간격과 흩는 폭(±20%), 자동으로 기다리는 최대 시간(FE-D256 (1)·(2)). */
const RETRY_DELAYS_MS = [2_000, 5_000];
const RETRY_JITTER = 0.2;
const MAX_AUTO_WAIT_MS = 30_000;
const RETRYABLE_STATUSES: readonly number[] = [429, 500, 502, 503, 504];

interface Entry extends ChatReplayLine {
  id: number;
}

/** 이어서 읽은 한 범위. 탐색이 범위를 벗어나면 버리고 새로 만든다. */
interface Loaded {
  /** 이 위치부터는 빠짐없이 있다. 오래된 채팅을 제거하면 그 뒤로 옮긴다. */
  from: number;
  /** 0초부터 읽기 시작했는지. 하나도 없을 때 방송 전체에 없는 것인지 가른다. */
  whole: boolean;
  /** messageId 순서. */
  entries: Entry[];
  /** 다음 조회의 after. 여기까지는 entries에 넣었거나 보일 위치가 없는 메시지다. 내려놓은 뒤에는 이보다 뒤의 채팅도 entries에 있을 수 있다. */
  cursor: number;
  /** 이 위치 앞까지 읽었다. */
  coveredTo: number;
  done: boolean;
}

/** 예약했거나 응답을 기다리는 조회 하나. */
interface Job {
  sent: boolean;
  /** 예약이면 보낼 시각. */
  at: number;
  cancel: () => void;
}

const byPosition = (a: Entry, b: Entry) => a.positionMs - b.positionMs || a.id - b.id;

function isRetryable(error: unknown): boolean {
  if (!isApiError(error)) return false;
  const { failure } = error;
  return failure.kind === 'network' || failure.kind === 'timeout' || (failure.kind === 'http' && RETRYABLE_STATUSES.includes(failure.status));
}

/**
 * 영상 위치를 따라가는 채팅의 조회·보관·재시도(FE-D254~FE-D256). 다른 다시보기로 바뀌면 dispose하고 새로 시작한다.
 *
 * - 조회는 `job` 하나뿐이고 모두 `pump`를 거친다. 탐색은 목표만 바꾸므로, 재시도를 기다리는 동안 여러 번 탐색해도 대기가 끝난 뒤 마지막 위치만 조회한다.
 * - 조회와 커서는 messageId, 표시는 영상 위치가 기준이다. 서버 시각이 뒤로 가면 둘의 순서가 다를 수 있다(CH-D080 (4)).
 * - 받은 페이지를 모두 넣은 뒤에만 커서를 옮기고, 넣은 채팅을 내려놓으면 커서도 되돌린다.
 */
export function startChatReplay({ axis, fetchPage, onChange, random = Math.random }: ChatReplayOptions): ChatReplay {
  const lastPosition = axis.positionOf(axis.endAt - 1) ?? 0;
  /** 탐색한 위치. 이보다 앞의 채팅은 보이지 않는다(FE-D254 (4)). */
  let floor = 0;
  let position = 0;
  let rate = 1;
  let loaded: Loaded | null = null;
  let job: Job | null = null;
  /** 표시 전 채팅이 상한에 닿았거나 이미 있는 채팅만 받았다. 한 페이지만큼 자리가 날 때까지 읽지 않아 조금씩 되풀이해 요청하지 않는다. */
  let full = false;
  /** 재시도 대기(자동 간격 또는 Retry-After)와 연속 탐색 대기가 끝나는 시각. */
  let notBefore = 0;
  let quietUntil = 0;
  let attempts = 0;
  let halted: 'failed' | 'gone' | null = null;
  /** 멈출 때 남아 있던 대기가 끝나는 시각. 지난 뒤에도 바꾸지 않아 화면이 같은 버튼을 유지한다. */
  let retryAt: number | null = null;
  let disposed = false;
  let view: ChatReplayView | null = null;

  const pendingCount = () => loaded?.entries.reduce((count, entry) => count + (entry.positionMs > position ? 1 : 0), 0) ?? 0;
  const halt = (reason: 'failed' | 'gone') => {
    halted = reason;
    retryAt = reason === 'failed' && notBefore > Date.now() ? notBefore : null;
  };
  const cancelJob = () => {
    job?.cancel();
    job = null;
  };

  /** 상한을 지킨다. */
  function trim() {
    if (loaded === null) return;
    const shown = loaded.entries.filter((entry) => entry.positionMs <= position).sort(byPosition);
    if (shown.length > SHOWN_LIMIT) {
      const removed = shown.slice(0, shown.length - SHOWN_LIMIT);
      const ids = new Set(removed.map(({ id }) => id));
      loaded.entries = loaded.entries.filter(({ id }) => !ids.has(id));
      // 같은 위치의 채팅이 일부만 남았을 수 있어 그 위치도 다시 읽을 대상이다
      loaded.from = Math.max(loaded.from, removed.at(-1)!.positionMs + 1);
    }
    if (pendingCount() <= PENDING_LIMIT) return;
    // 뒤로 탐색하면 표시했던 채팅이 표시 전으로 돌아가 상한을 넘을 수 있다. 뒤쪽을 내려놓고 그 자리부터 다시 읽는다.
    // 서버 시각이 뒤로 갔으면 뒤쪽에도 이미 도달한 채팅이 있다. 보이던 것이 사라지지 않게 남긴다
    let pending = 0;
    const cut = loaded.entries.findIndex((entry) => entry.positionMs > position && (pending += 1) === PENDING_LIMIT);
    loaded.cursor = loaded.entries[cut]!.id;
    loaded.entries = loaded.entries.filter((entry, index) => index <= cut || entry.positionMs <= position);
    loaded.coveredTo = loaded.entries.reduce((max, entry) => Math.max(max, entry.positionMs), loaded.from);
    loaded.done = false;
    if (job?.sent === true) cancelJob();
  }

  function wants(): boolean {
    if (loaded === null) return true;
    if (loaded.done) return false;
    const room = PENDING_LIMIT - pendingCount();
    if (room <= 0) full = true;
    else if (room >= PAGE_SIZE) full = false;
    return !full && loaded.coveredTo <= position + LOOKAHEAD_MS * rate;
  }

  /** 필요한 조회를 보내거나 예약한다. */
  function pump() {
    if (disposed || halted !== null || job?.sent === true) return;
    if (!wants()) return cancelJob();
    const now = Date.now();
    if (notBefore - now > MAX_AUTO_WAIT_MS) {
      cancelJob();
      return halt('failed');
    }
    const at = Math.max(notBefore, quietUntil);
    if (at <= now) return send();
    if (job?.at === at) return;
    cancelJob();
    const mine: Job = { sent: false, at, cancel: () => {} };
    job = mine;
    mine.cancel = waitUntil(at, () => {
      if (job !== mine) return;
      job = null;
      pump();
      update();
    });
  }

  function send() {
    cancelJob();
    const abort = new AbortController();
    const mine: Job = { sent: true, at: 0, cancel: () => abort.abort() };
    job = mine;
    const target = floor;
    const size = Math.min(PAGE_SIZE, PENDING_LIMIT - pendingCount());
    // 0초에는 방송 시작 전에 저장된 메시지도 놓이므로 시각을 정하지 않고 처음(after=0, CH-D040 (1))부터 읽는다
    const after = loaded?.cursor ?? (target <= 0 ? 0 : null);
    const query: ChatHistoryQuery = after === null ? { from: new Date(axis.instantFrom(target)).toISOString(), size } : { after, size };
    fetchPage(query, abort.signal)
      .then((page) => {
        if (job !== mine) return;
        receive(page, target);
        job = null;
        attempts = 0;
        notBefore = 0;
      })
      .catch((error: unknown) => {
        if (job !== mine) return;
        job = null;
        onFailure(error);
      })
      .finally(() => {
        if (disposed || job !== null) return;
        pump();
        update();
      });
  }

  function receive({ items, hasNext, nextCursor }: ChatHistoryPage, target: number) {
    const next: Loaded = loaded ?? { from: target, whole: target <= 0, entries: [], cursor: 0, coveredTo: target, done: false };
    if (hasNext && (nextCursor === null || nextCursor <= next.cursor)) throw new Error('채팅 기록의 커서가 나아가지 않음');
    const kept = new Set(next.entries.map(({ id }) => id));
    let past = false;
    for (const message of items) {
      if (message.messageId <= next.cursor) continue;
      const instant = parseIsoInstant(message.createdAt, 'createdAt');
      const positionMs = axis.positionOf(instant);
      if (positionMs !== null) {
        if (!kept.has(message.messageId)) next.entries.push({ id: message.messageId, message, positionMs });
      }
      // 종료 뒤의 메시지는 보이지 않는다. 10초 안이면 그 뒤에 시각이 뒤로 간 유효한 메시지가 있을 수 있어 계속 읽는다
      else if (instant > axis.endAt + END_SLACK_MS) past = true;
      next.coveredTo = Math.max(next.coveredTo, positionMs ?? lastPosition);
    }
    next.cursor = nextCursor ?? items.at(-1)?.messageId ?? next.cursor;
    next.done = !hasNext || past;
    // 이미 있는 채팅뿐이면 자리가 줄지 않는다. 남은 자리만큼씩 잘게 되풀이하지 않고 한 페이지만큼 자리가 난 뒤에 잇는다
    if (items.length > 0 && items.every(({ messageId }) => kept.has(messageId))) full = true;
    next.entries.sort((a, b) => a.id - b.id);
    loaded = next;
    trim();
  }

  function onFailure(error: unknown) {
    const failure = isApiError(error) ? error.failure : null;
    // 의도적인 취소는 실패가 아니다. 횟수를 쓰지 않고 다시 보낸다
    if (failure?.kind === 'canceled') {
      quietUntil = Date.now() + SEEK_QUIET_MS;
      return;
    }
    if (isBroadcastNotFound(error)) return halt('gone');
    const retryAfter = failure?.kind === 'http' ? failure.retryAfterSeconds : undefined;
    if (retryAfter !== undefined) notBefore = Date.now() + retryAfter * 1000;
    const delay = RETRY_DELAYS_MS[attempts];
    if (delay === undefined || !isRetryable(error)) return halt('failed');
    attempts += 1;
    if (retryAfter === undefined) notBefore = Date.now() + delay * (1 - RETRY_JITTER + 2 * RETRY_JITTER * random());
  }

  function update() {
    if (disposed) return;
    const messages = (loaded?.entries ?? []).filter(({ positionMs }) => positionMs >= floor && positionMs <= position).sort(byPosition);
    const starved = loaded === null || (!loaded.done && loaded.coveredTo <= position);
    const next: ChatReplayView = {
      messages,
      phase: halted ?? (starved ? 'loading' : 'ready'),
      retryAt: halted === null ? null : retryAt,
      empty: loaded === null || !loaded.done || pendingCount() > 0 ? 'later' : loaded.whole && loaded.entries.length === 0 ? 'none' : 'rest',
    };
    if (
      view !== null &&
      view.phase === next.phase &&
      view.retryAt === next.retryAt &&
      view.empty === next.empty &&
      view.messages.length === messages.length &&
      view.messages.every((line, index) => line === messages[index])
    ) {
      return;
    }
    view = next;
    onChange(next);
  }

  const settle = () => {
    trim();
    pump();
    update();
  };
  settle();

  return {
    move(positionMs, nextRate) {
      if (disposed) return;
      // 뒤로 가는 것은 탐색뿐이다. URL 교체로 되돌린 위치 등이 조금 앞서도 보이던 채팅을 거두지 않는다
      position = Math.max(position, positionMs);
      rate = nextRate;
      settle();
    },
    seek(positionMs, nextRate) {
      if (disposed) return;
      floor = positionMs;
      position = positionMs;
      rate = nextRate;
      if (loaded === null || positionMs < loaded.from || (!loaded.done && positionMs > loaded.coveredTo)) {
        cancelJob();
        // 뒤따르는 영상이 없는 위치에는 보일 채팅이 없다
        const atEnd = axis.positionOf(axis.instantFrom(positionMs)) === null;
        loaded = atEnd ? { from: positionMs, whole: false, entries: [], cursor: 0, coveredTo: positionMs, done: true } : null;
        quietUntil = Date.now() + SEEK_QUIET_MS;
      }
      if (halted !== 'gone') halted = null;
      settle();
    },
    retry() {
      if (disposed || halted !== 'failed') return;
      halted = null;
      settle();
    },
    dispose() {
      disposed = true;
      cancelJob();
    },
  };
}
