import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import type { ChatHistoryPage, ChatHistoryQuery, ChatMessage } from './chatApi';
import { startChatReplay, type ChatReplay, type ChatReplayAxis, type ChatReplayView } from './chatReplay';

// FE-T132: 영상 위치에 맞춘 채팅의 조회·보관·재시도(FE-D254~FE-D256). 서버는 CH-D080의 from·after 의미를 그대로 흉내 낸다.
const T0 = Date.UTC(2026, 11, 30, 1, 0, 0);
const SEC = 1_000;
const GAP = 100 * SEC;

/** 0~600초는 T0부터, 600~1200초는 100초 동안 끊긴 뒤부터다. */
const axis: ChatReplayAxis = {
  endAt: T0 + 1_200 * SEC + GAP,
  positionOf(instant) {
    const t = instant - T0;
    if (t < 600 * SEC) return Math.max(0, t);
    if (t < 600 * SEC + GAP) return 600 * SEC;
    return t < 1_200 * SEC + GAP ? t - GAP : null;
  },
  instantFrom: (position) => T0 + (position <= 600 * SEC ? position : position + GAP),
};

interface Request {
  query: ChatHistoryQuery;
  signal: AbortSignal;
  resolve: () => void;
  reject: (error: unknown) => void;
}

let history: ChatMessage[];
let requests: Request[];
let view: ChatReplayView;
let replay: ChatReplay;
/** 요청에 곧바로 답한다. 끄면 테스트가 직접 답한다. */
let auto: boolean;

/** 방송 시작 뒤 seconds초에 쓴 메시지. */
const message = (messageId: number, seconds: number, over: Partial<ChatMessage> = {}): ChatMessage => ({
  messageId,
  broadcastId: 10,
  senderId: 3,
  senderNickname: '시청자',
  messageType: 'TEXT',
  content: `채팅 ${messageId}`,
  donationAmount: null,
  createdAt: new Date(T0 + seconds * SEC).toISOString(),
  ...over,
});
/** 1번부터 count건. seconds는 순번(0부터)으로 시각을 정한다. */
const fill = (count: number, seconds: (index: number) => number) => Array.from({ length: count }, (_, i) => message(i + 1, seconds(i)));

function answer({ from, after, size = 30 }: ChatHistoryQuery): ChatHistoryPage {
  const first = from === undefined ? (after ?? 0) + 1 : (history.find((m) => Date.parse(m.createdAt) >= Date.parse(from))?.messageId ?? Number.POSITIVE_INFINITY);
  const rest = history.filter((m) => m.messageId >= first);
  const items = rest.slice(0, size);
  const hasNext = rest.length > size;
  return { items, hasNext, nextCursor: hasNext ? items.at(-1)!.messageId : null };
}

function start() {
  replay = startChatReplay({
    axis,
    random: () => 0.5,
    onChange: (next) => (view = next),
    fetchPage: (query, signal) =>
      new Promise((resolve, reject) => {
        const request = { query, signal, resolve: () => resolve(answer(query)), reject };
        requests.push(request);
        if (auto) request.resolve();
      }),
  });
}
const flush = () => vi.advanceTimersByTimeAsync(0);
const advance = (ms: number) => vi.advanceTimersByTimeAsync(ms);
const ids = () => view.messages.map(({ message: m }) => m.messageId);
const last = () => requests.at(-1)!;
const range = (from: number, to: number) => Array.from({ length: to - from + 1 }, (_, i) => from + i);
const http = (status: number, retryAfterSeconds?: number, code?: string): ApiFailure => ({
  kind: 'http',
  status,
  problem: code === undefined ? null : { code, fieldErrors: [] },
  ...(retryAfterSeconds === undefined ? {} : { retryAfterSeconds }),
});
async function fail(failure: ApiFailure) {
  last().reject(new ApiError(failure));
  await flush();
}
async function move(seconds: number, rate = 1) {
  replay.move(seconds * SEC, rate);
  await flush();
}
/** 탐색하고 연속 탐색을 기다리는 시간까지 지난다. */
async function seek(seconds: number, rate = 1) {
  replay.seek(seconds * SEC, rate);
  await advance(300);
}

beforeEach(() => {
  vi.useFakeTimers({ now: T0 + 86_400 * SEC });
  history = [];
  requests = [];
  auto = true;
});
afterEach(() => {
  replay.dispose();
  vi.useRealTimers();
});

describe('표시 시점과 순서', () => {
  it('0초에서는 시각을 정하지 않고 처음부터 조회하고 그 위치에 도달한 채팅만 보인다', async () => {
    history = [message(1, -5), message(2, 3), message(3, 10)];
    start();
    await flush();
    expect(requests.map((r) => r.query)).toEqual([{ after: 0, size: 100 }]);
    expect(ids()).toEqual([1]);
    await move(2.999);
    expect(ids()).toEqual([1]);
    await move(3);
    expect(ids()).toEqual([1, 2]);
    expect(view.messages.map(({ positionMs }) => positionMs)).toEqual([0, 3_000]);
    await move(10);
    expect(ids()).toEqual([1, 2, 3]);
    expect(requests).toHaveLength(1);
  });

  it('방송 시작 기록보다 먼저 저장된 메시지도 0초에 보이고, 0초로 다시 탐색해도 같다', async () => {
    // 방송 시작 전에 저장된 후원(CH-D073 (4))과 시각이 뒤로 간 메시지. 0초에 놓이는 시각에는 하한이 없다
    history = [message(1, -3_600, { messageType: 'DONATION', donationAmount: 5_000 }), message(2, 0), message(3, -30), ...Array.from({ length: 900 }, (_, i) => message(4 + i, 1 + i / 2))];
    start();
    await flush();
    expect(ids()).toEqual([1, 2, 3]);
    await seek(400);
    requests = [];
    await seek(0);
    expect(requests[0]!.query).toEqual({ after: 0, size: 100 });
    expect(ids()).toEqual([1, 2, 3]);
  });

  it('무송출 구간의 채팅은 다음 구간 시작에 messageId 순서로 모이고 경계에서 빠지거나 겹치지 않는다', async () => {
    history = [message(1, 599.999), message(2, 600), message(3, 650), message(4, 640), message(5, 700), message(6, 700.001)];
    start();
    await seek(599);
    await move(599.999);
    expect(ids()).toEqual([1]);
    await move(600);
    expect(ids()).toEqual([1, 2, 3, 4, 5]);
    await move(600.001);
    expect(ids()).toEqual([1, 2, 3, 4, 5, 6]);
  });

  it('같은 시각의 메시지는 messageId 순서다', async () => {
    history = [message(1, 5), message(2, 5), message(3, 5)];
    start();
    await move(5);
    expect(ids()).toEqual([1, 2, 3]);
  });

  it('서버 시각이 뒤로 가 늦게 받은 메시지도 제 위치에 보인다', async () => {
    history = [message(1, 5), message(2, 20), message(3, 6)];
    start();
    await move(6);
    expect(ids()).toEqual([1, 3]);
    await move(20);
    expect(ids()).toEqual([1, 3, 2]);
  });
});

describe('탐색', () => {
  it('받아 둔 범위 안이면 다시 조회하지 않고, 이전 위치의 채팅을 비운다', async () => {
    history = fill(40, (i) => i);
    start();
    await move(20);
    expect(ids()).toEqual(range(1, 21));
    await seek(30);
    expect(ids()).toEqual([31]);
    await seek(10);
    expect(ids()).toEqual([11]);
    await move(12);
    expect(ids()).toEqual([11, 12, 13]);
    expect(requests).toHaveLength(1);
  });

  it('받지 않은 위치면 바로 비우고 그 시각부터 조회한다', async () => {
    history = fill(2_000, (i) => i / 2);
    start();
    await move(1);
    expect(ids()).toEqual([1, 2, 3]);
    requests = [];
    replay.seek(500 * SEC, 1);
    expect(ids()).toEqual([]);
    expect(view.phase).toBe('loading');
    await advance(300);
    expect(requests[0]!.query.from).toBe(new Date(T0 + 500 * SEC).toISOString());
    expect(ids()).toEqual([1_001]);
  });

  it('구간 시작점으로 가면 끊긴 때부터 조회해 모인 채팅을 모두 보인다', async () => {
    history = [...fill(250, () => 300), message(251, 599), message(252, 620), message(253, 610), message(254, 701)];
    start();
    await flush();
    requests = [];
    await seek(600);
    expect(requests[0]!.query).toEqual({ from: new Date(T0 + 600 * SEC).toISOString(), size: 100 });
    expect(ids()).toEqual([252, 253]);
  });

  it('연속으로 탐색하면 마지막 위치만 조회한다', async () => {
    history = fill(2_000, (i) => i / 2);
    start();
    await flush();
    requests = [];
    for (const target of [300, 400, 500]) {
      replay.seek(target * SEC, 1);
      await advance(100);
    }
    expect(requests).toEqual([]);
    await advance(200);
    expect(requests[0]!.query.from).toBe(new Date(T0 + 500 * SEC).toISOString());
  });

  it('이전 위치의 응답이 나중에 와도 섞이지 않는다', async () => {
    history = fill(2_000, (i) => i / 2);
    auto = false;
    start();
    await seek(300);
    const old = last();
    await seek(500);
    expect(old.signal.aborted).toBe(true);
    old.resolve();
    requests[0]!.resolve();
    await flush();
    expect(view).toMatchObject({ messages: [], phase: 'loading' });
    last().resolve();
    await flush();
    expect(ids()).toEqual([1_001]);
  });

  it('영상 끝으로 가면 조회하지 않는다', async () => {
    history = fill(2_000, (i) => i / 2);
    start();
    await flush();
    requests = [];
    await seek(1_200);
    expect(requests).toEqual([]);
    expect(view).toMatchObject({ messages: [], phase: 'ready', empty: 'rest' });
  });
});

describe('미리 읽기', () => {
  it('재생 시간 60초분까지만 읽고 재생이 나아가면 이어서 읽는다', async () => {
    history = fill(1_000, (i) => i);
    start();
    await flush();
    expect(requests.map((r) => r.query.after)).toEqual([0]);
    await move(39);
    // 100번째(99초)까지 받았고 39초 + 60초가 그 위치에 닿았다
    expect(requests.map((r) => r.query.after)).toEqual([0, 100]);
    await move(50);
    expect(requests).toHaveLength(2);
  });

  it('배속을 바꾸면 미리 읽는 범위가 따라 바뀐다', async () => {
    history = fill(1_000, (i) => i);
    start();
    await flush();
    await move(10, 1);
    expect(requests).toHaveLength(1);
    await move(10, 2);
    expect(requests).toHaveLength(2);
    await move(10, 0.5);
    expect(requests).toHaveLength(2);
  });

  it('탐색 없이 위치가 조금 뒤로 와도 보이던 채팅을 거두지 않는다', async () => {
    history = [message(1, 9.9), message(2, 10)];
    start();
    await move(Number.POSITIVE_INFINITY);
    await move(9.95);
    expect(ids()).toEqual([1, 2]);
    await seek(9.95);
    expect(ids()).toEqual([]);
  });

  it('응답을 기다리는 동안 같은 구간을 다시 요청하지 않는다', async () => {
    history = fill(1_000, (i) => i / 10);
    auto = false;
    start();
    for (const position of [1, 2, 3]) await move(position);
    expect(requests).toHaveLength(1);
  });

  it('messageId가 겹치는 페이지를 받아도 한 번만 보인다', async () => {
    history = fill(150, () => 1);
    auto = false;
    start();
    last().resolve();
    await flush();
    history = [...history.slice(0, 100), message(100, 1), ...history.slice(100)];
    last().query.after = 98;
    last().resolve();
    await move(1);
    expect(ids()).toEqual(range(1, 150));
  });
});

describe('보관 상한', () => {
  it('표시 전 채팅은 1,000건까지만 두고, 재생해 자리가 나면 빠짐없이 이어서 읽는다', async () => {
    history = fill(1_600, (i) => 5 + i / 40);
    start();
    await flush();
    expect(requests).toHaveLength(10);
    const seen = new Set<number>();
    for (let position = 5; position <= 50; position += 0.25) {
      await move(position);
      for (const id of ids()) seen.add(id);
    }
    expect([...seen]).toEqual(range(1, 1_600));
    // 자리가 날 때마다 조금씩 요청하지 않는다
    expect(requests.length).toBeLessThanOrEqual(17);
  });

  it('남은 자리가 100건보다 적으면 그만큼만 요청해 상한을 넘기지 않는다', async () => {
    history = [...fill(30, () => 0), ...Array.from({ length: 1_500 }, (_, i) => message(31 + i, 20 + i / 100))];
    start();
    await flush();
    expect(requests.map((r) => r.query.size)).toEqual([...Array<number>(10).fill(100), 30]);
    await move(35);
    expect(ids().at(-1)).toBe(1_530);
  });

  it('한 위치에 1,000건이 넘게 모여도 멈추지 않고 끝까지 읽어 최신 500건을 보인다', async () => {
    history = [...Array.from({ length: 2_350 }, (_, i) => message(i + 1, 610 + i / 100)), message(2_351, 700.5)];
    start();
    await seek(560);
    expect(ids()).toEqual([]);
    expect(requests.at(-1)!.query.after).toBe(900);
    await move(600);
    expect(ids()).toEqual(range(1_851, 2_350));
    await move(600.5);
    expect(ids().at(-1)).toBe(2_351);
  });

  it('표시한 채팅은 최신 500건만 두고, 제거한 위치로 가면 다시 조회한다', async () => {
    history = fill(1_000, (i) => i / 10);
    start();
    for (let position = 0; position <= 80; position += 5) await move(position);
    expect(ids()).toEqual(range(302, 801));
    requests = [];
    await seek(40);
    expect(requests).toEqual([]);
    expect(ids()).toEqual([401]);
    await move(80);
    await seek(30);
    expect(requests[0]!.query.from).toBe(new Date(T0 + 30 * SEC).toISOString());
    expect(ids()).toEqual([301]);
  });

  it('뒤로 탐색해 표시 전 채팅이 상한을 넘으면 뒤쪽을 내려놓고, 나중에 다시 읽어 빠뜨리지 않는다', async () => {
    history = fill(1_900, (i) => i / 30);
    start();
    await flush();
    await move(16);
    await seek(1);
    await seek(0.1);
    const seen = new Set<number>();
    for (let position = 0.1; position <= 64; position += 0.1) {
      await move(position);
      for (const id of ids()) seen.add(id);
    }
    expect([...seen].at(-1)).toBe(1_900);
    expect(seen.size).toBe(1_900 - 3);
  });
});

describe('뒤로 탐색해 뒤쪽을 내려놓을 때', () => {
  /** 0.1초마다 한 건씩 1,400건. 45초까지 재생하면 451건을 표시했고 나머지 949건을 미리 받았다. */
  async function playTo45() {
    history = fill(1_400, (i) => i / 10);
    start();
    for (let position = 0; position <= 45; position += 5) await move(position, 2);
    expect(ids()).toEqual(range(1, 451));
  }
  async function playOn() {
    const seen = new Set<number>();
    for (let position = 0; position <= 140; position += 5) {
      await move(position, 2);
      for (const id of ids()) seen.add(id);
    }
    return [...seen];
  }

  it('끝까지 받아 둔 뒤였어도 내려놓은 채팅을 다시 읽는다', async () => {
    await playTo45();
    requests = [];
    await seek(0, 2);
    expect(requests).toEqual([]);
    expect(await playOn()).toEqual(range(1, 1_400));
    // 0초의 1번은 이미 표시했고, 표시 전 1,000건은 2번부터다
    expect(requests[0]!.query.after).toBe(1_001);
  });

  it('받는 중이던 뒤쪽 페이지는 취소해 사이의 채팅을 건너뛰지 않는다', async () => {
    history = fill(1_400, (i) => i / 10);
    start();
    for (let position = 0; position <= 35; position += 5) await move(position, 2);
    auto = false;
    await move(45, 2);
    const late = last();
    expect(late.query.after).toBeGreaterThan(1_000);
    auto = true;
    await seek(0, 2);
    expect(late.signal.aborted).toBe(true);
    late.resolve();
    await flush();
    expect(await playOn()).toEqual(range(1, 1_400));
  });

  describe('서버 시각이 뒤로 가 뒤쪽에 지금 보이는 채팅이 있으면', () => {
    /** 0.1초마다 count건 뒤에, 시각이 0초로 돌아간 extra건. 20초까지 재생해 모두 받는다. */
    async function playTo20(count: number, extra: number) {
      history = [...fill(count, (i) => i / 10), ...Array.from({ length: extra }, (_, i) => message(count + 1 + i, 0))];
      start();
      for (let position = 0; position <= 20; position += 5) await move(position, 2);
      expect(ids()).toHaveLength(201 + extra);
      requests = [];
    }
    /** 끝까지 재생하며 매번 겹치지 않는지 보고, 본 채팅을 messageId 순서로 돌려준다. */
    async function playToEnd(seconds: number) {
      const seen = new Set(ids());
      for (let position = 0; position <= seconds; position += 1) {
        await move(position, 2);
        expect(new Set(ids()).size).toBe(ids().length);
        expect(ids().length).toBeLessThanOrEqual(500);
        for (const id of ids()) seen.add(id);
      }
      return [...seen].sort((a, b) => a - b);
    }
    const afters = () => requests.map((r) => r.query.after);

    it('보이는 채팅은 두고 표시 전 채팅만 내려놓으며, 다시 읽어도 겹치거나 빠지지 않는다', async () => {
      await playTo20(1_150, 3);
      await seek(0, 2);
      expect(ids()).toEqual([1, 1_151, 1_152, 1_153]);
      expect(requests).toEqual([]);
      expect(await playToEnd(116)).toEqual(range(1, 1_153));
      expect(afters()[0]).toBe(1_001);
    });

    it('이미 있는 채팅만 담긴 페이지를 받아도 커서가 나아가 끝까지 읽고 멈춘다', async () => {
      await playTo20(1_050, 250);
      await seek(0, 2);
      expect(ids()).toEqual([1, ...range(1_051, 1_300)]);
      expect(await playToEnd(106)).toEqual(range(1, 1_300));
      const cursors = afters().map(Number);
      expect(cursors[0]).toBe(1_001);
      expect(cursors).toEqual([...new Set(cursors)].sort((a, b) => a - b));
      expect(cursors.some((cursor) => cursor > 1_050)).toBe(true);
    });

    it('자리가 거의 없을 때 이미 있는 채팅이 이어져도 몇 건씩 잘게 되풀이해 요청하지 않는다', async () => {
      await playTo20(1_100, 250);
      await seek(0, 2);
      expect(await playToEnd(111)).toEqual(range(1, 1_350));
      expect(requests.length).toBeLessThanOrEqual(8);
    });

    it('다시 읽은 뒤 또 뒤로 탐색해도 상한을 지키고 빠뜨리지 않는다', async () => {
      await playTo20(1_150, 200);
      await seek(0, 2);
      for (let position = 0; position <= 20; position += 5) await move(position, 2);
      await seek(0, 2);
      expect(ids()).toEqual([1, ...range(1_151, 1_350)]);
      expect(await playToEnd(116)).toEqual(range(1, 1_350));
    });
  });
});

describe('끝 판단', () => {
  const END = 1_300;
  it('마지막 구간이 끝난 뒤의 채팅은 보이지 않고, 10초를 넘긴 메시지를 만나면 더 읽지 않는다', async () => {
    history = [message(1, END - 1), ...Array.from({ length: 300 }, (_, i) => message(2 + i, END + i))];
    start();
    await seek(1_190);
    requests = [];
    await move(1_200);
    expect(ids()).toEqual([1]);
    expect(requests).toEqual([]);
    expect(view.phase).toBe('ready');
  });

  it('10초 안에서 시각이 뒤로 간 메시지는 찾아서 보인다', async () => {
    history = [...Array.from({ length: 120 }, (_, i) => message(1 + i, END + 9)), message(121, END - 1)];
    start();
    await seek(1_190);
    await move(1_200);
    expect(ids()).toEqual([121]);
  });
});

describe('빈 상태', () => {
  it.each([
    ['채팅이 하나도 없음', [], 0, 'none'],
    ['이 뒤에 나올 채팅이 있음', [message(1, 30)], 0, 'later'],
    ['이 뒤에는 없음', [message(1, 1)], 30, 'rest'],
  ] as const)('%s', async (_name, items, position, empty) => {
    history = [...items];
    start();
    await flush();
    if (position > 0) await seek(position);
    expect(view).toMatchObject({ messages: [], phase: 'ready', empty });
  });
});

describe('조회 실패', () => {
  beforeEach(() => {
    history = fill(1_000, (i) => i);
    auto = false;
  });

  it.each<[string, ApiFailure]>([
    ['네트워크 오류', { kind: 'network' }],
    ['시간 초과', { kind: 'timeout' }],
    ...[429, 500, 502, 503, 504].map((status): [string, ApiFailure] => [String(status), http(status)]),
  ])('%s는 2초, 5초 뒤 두 번만 자동으로 다시 시도하고 버튼을 기다린다', async (_name, failure) => {
    start();
    await fail(failure);
    expect(view.phase).toBe('loading');
    await advance(1_999);
    expect(requests).toHaveLength(1);
    await advance(1);
    expect(requests).toHaveLength(2);
    await fail(failure);
    await advance(4_999);
    expect(requests).toHaveLength(2);
    await advance(1);
    expect(requests).toHaveLength(3);
    await fail(failure);
    expect(view).toMatchObject({ phase: 'failed', retryAt: null });
    await move(5);
    await advance(600_000);
    expect(requests).toHaveLength(3);
    replay.retry();
    expect(requests).toHaveLength(4);
    last().resolve();
    await flush();
    expect(view.phase).toBe('ready');
    expect(ids()).toEqual(range(1, 6));
  });

  it.each<[string, ApiFailure]>([
    ['400', http(400)],
    ['501', http(501)],
    ['응답 형식 오류', { kind: 'invalid-response', status: 200 }],
  ])('%s는 자동으로 다시 시도하지 않는다', async (_name, failure) => {
    start();
    await fail(failure);
    expect(view.phase).toBe('failed');
    await advance(600_000);
    expect(requests).toHaveLength(1);
  });

  it('간격을 무작위로 흩는다', async () => {
    start();
    replay.dispose();
    requests = [];
    replay = startChatReplay({ axis, random: () => 0, onChange: (next) => (view = next), fetchPage: (query, signal) => new Promise((_, reject) => requests.push({ query, signal, resolve: () => {}, reject })) });
    await fail(http(503));
    await advance(1_600);
    expect(requests).toHaveLength(2);
  });

  it('실패해도 보이던 채팅을 두고, 성공하면 횟수를 처음부터 센다', async () => {
    start();
    last().resolve();
    await move(45);
    for (const wait of [2_000, 5_000]) {
      await fail(http(503));
      await advance(wait);
    }
    last().resolve();
    await flush();
    expect(ids()).toEqual(range(1, 46));
    await move(145);
    await fail(http(503));
    // 지금 위치의 채팅은 이미 받아 두었다
    expect(view.phase).toBe('ready');
    await advance(2_000);
    expect(last().query.after).toBe(200);
    expect(requests).toHaveLength(6);
  });

  it('Retry-After를 지키고, 30초보다 길면 버튼도 그때까지 막는다', async () => {
    start();
    await fail(http(503, 20));
    await advance(19_999);
    expect(requests).toHaveLength(1);
    await advance(1);
    expect(requests).toHaveLength(2);
    await fail(http(503, 60));
    expect(view).toMatchObject({ phase: 'failed', retryAt: Date.now() + 60_000 });
    replay.retry();
    await seek(500);
    expect(requests).toHaveLength(2);
    expect(view).toMatchObject({ phase: 'failed', messages: [] });
    await advance(60_000);
    replay.retry();
    expect(last().query.from).toBe(new Date(T0 + 500 * SEC).toISOString());
  });

  it.each([
    ['자동 재시도', undefined, 2_000],
    ['Retry-After', 10, 10_000],
  ])('%s를 기다리는 동안 여러 번 탐색해도 끝난 뒤 마지막 위치만 한 번 조회한다', async (_name, retryAfter, wait) => {
    start();
    await fail(http(503, retryAfter));
    await seek(300);
    await seek(400);
    await seek(500);
    expect(requests).toHaveLength(1);
    await advance(wait - 900);
    expect(requests).toHaveLength(2);
    expect(last().query.from).toBe(new Date(T0 + 500 * SEC).toISOString());
  });

  it('자동 재시도를 다 쓴 뒤 탐색하면 한 번만 조회하고, Retry-After가 남았으면 그 뒤에 보낸다', async () => {
    start();
    await fail(http(503));
    await advance(2_000);
    await fail(http(503));
    await advance(5_000);
    await fail(http(503, 10));
    expect(view.phase).toBe('failed');
    await seek(500);
    expect(requests).toHaveLength(3);
    await advance(9_700);
    expect(requests).toHaveLength(4);
    await fail(http(503));
    expect(view.phase).toBe('failed');
    await advance(600_000);
    expect(requests).toHaveLength(4);
  });

  it('취소는 실패로 세지 않는다', async () => {
    start();
    await fail({ kind: 'canceled' });
    expect(view.phase).toBe('loading');
    await advance(300);
    expect(requests).toHaveLength(2);
    await fail(http(503));
    await advance(2_000);
    await fail(http(503));
    await advance(5_000);
    expect(requests).toHaveLength(4);
  });

  it('탐색으로 취소한 요청의 오류는 무시한다', async () => {
    start();
    await seek(500);
    requests[0]!.reject(new ApiError({ kind: 'canceled' }));
    await flush();
    expect(requests).toHaveLength(2);
    expect(view.phase).toBe('loading');
  });

  it('방송이 없으면 다시 시도하지 않고 멈춘다', async () => {
    start();
    await fail(http(404, undefined, 'BROADCAST_NOT_FOUND'));
    expect(view.phase).toBe('gone');
    replay.retry();
    await seek(500);
    expect(requests).toHaveLength(1);
  });

  it('방송이 없어 멈춘 뒤에도 탐색하면 이전 위치의 채팅을 비운다', async () => {
    start();
    last().resolve();
    await move(45);
    await fail(http(404, undefined, 'BROADCAST_NOT_FOUND'));
    expect(ids()).toEqual(range(1, 46));
    await seek(10);
    expect(ids()).toEqual([11]);
    await seek(500);
    expect(view).toMatchObject({ messages: [], phase: 'gone' });
    expect(requests).toHaveLength(2);
  });

  it('커서가 나아가지 않는 응답은 되풀이해 요청하지 않는다', async () => {
    start();
    last().resolve();
    await move(60);
    last().query.after = 0;
    history = history.slice(0, 101);
    last().resolve();
    await flush();
    expect(view.phase).toBe('failed');
  });

  it('화면을 떠나면 요청과 예약을 정리하고 더 알리지 않는다', async () => {
    start();
    const before = view;
    replay.dispose();
    expect(last().signal.aborted).toBe(true);
    last().resolve();
    await advance(600_000);
    expect(view).toBe(before);

    start();
    await fail(http(503));
    replay.dispose();
    await advance(600_000);
    expect(requests).toHaveLength(2);
  });
});
