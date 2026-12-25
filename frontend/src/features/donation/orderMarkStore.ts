import { isDonationOrderId } from './donationApi';
import { hasOrderMark, NO_MARKS, parseOrderMarks, type OrderMarks } from './paymentReturn';

/**
 * 주문 표시의 탭별 보관(sessionStorage, FE-D220). 로그인하러 나가면 history.state를 잃고, Google 로그인은 앱까지 다시 로드한다.
 * 화면 동작을 제한할 때만 쓴다. 조작되거나 사라질 수 있어 주문 상태나 결제 여부의 근거로 쓰지 않는다. paymentKey는 넣지 않는다.
 * 저장소를 쓸 수 없으면 표시가 없는 것으로 보고 history.state만으로 동작한다.
 */
export const ORDER_MARKS_KEY = 'yhs.donation.orderMarks';

interface Entry extends OrderMarks {
  /** 표시를 남긴 회원. 로그인을 확인하기 전이었으면 null이고, 처음 확인한 회원의 것이 된다. */
  memberId: number | null;
}
type Entries = Map<string, Entry>;

const keyOf = (orderId: string) => orderId.toLowerCase();

function parseEntry(value: unknown): Entry | null {
  if (typeof value !== 'object' || value === null) return null;
  const { memberId } = value as { memberId?: unknown };
  const marks = parseOrderMarks(value);
  return marks !== null && (memberId === null || typeof memberId === 'number') ? { memberId, ...marks } : null;
}

function read(): Entries {
  const entries: Entries = new Map();
  try {
    const parsed: unknown = JSON.parse(window.sessionStorage.getItem(ORDER_MARKS_KEY) ?? '{}');
    if (typeof parsed !== 'object' || parsed === null) return entries;
    for (const [orderId, value] of Object.entries(parsed)) {
      const entry = parseEntry(value);
      if (isDonationOrderId(orderId) && entry !== null) entries.set(keyOf(orderId), entry);
    }
  } catch {
    // 저장소를 쓸 수 없거나 값이 깨졌다
  }
  return entries;
}

function write(entries: Entries) {
  try {
    if (entries.size === 0) window.sessionStorage.removeItem(ORDER_MARKS_KEY);
    else window.sessionStorage.setItem(ORDER_MARKS_KEY, JSON.stringify(Object.fromEntries(entries)));
  } catch {
    // history.state의 표시만 남는다
  }
}

/** 다른 회원의 표시를 버리고, 주인 없는 표시를 이 회원의 것으로 한다. */
const ownedBy = (memberId: number, entries: Entries): Entries =>
  new Map([...entries].filter(([, entry]) => entry.memberId === null || entry.memberId === memberId).map(([id, entry]) => [id, { ...entry, memberId }]));

export function loadOrderMarks(orderId: string, memberId: number): OrderMarks {
  const { accepted, mismatch } = ownedBy(memberId, read()).get(keyOf(orderId)) ?? NO_MARKS;
  return { accepted, mismatch };
}

/**
 * 넘긴 표시만 바꾸고 나머지는 둔다. 남은 표시가 없으면 그 주문을 지운다. 로그인을 확인하기 전(null)에 저장하면 그 주문의 표시는 처음 확인한
 * 회원의 것이 된다.
 */
export function saveOrderMarks(orderId: string, memberId: number | null, change: Partial<OrderMarks>): void {
  const entries = memberId === null ? read() : ownedBy(memberId, read());
  const entry: Entry = { ...NO_MARKS, ...entries.get(keyOf(orderId)), ...change, memberId };
  if (hasOrderMark(entry)) entries.set(keyOf(orderId), entry);
  else entries.delete(keyOf(orderId));
  write(entries);
}

/** 로그인한 회원을 확인했다. 이전 회원의 표시를 지운다. */
export function keepOrderMarksOf(memberId: number): void {
  const entries = read();
  if (entries.size > 0) write(ownedBy(memberId, entries));
}
