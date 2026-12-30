/** 다시보기 화면의 주소와 표시 형식(FE-D247, FE-D248). */
const PAGE_SIZE = 20;
/** Backend는 page×size가 Integer.MAX_VALUE를 넘으면 400이다. 그 안의 가장 큰 URL page. */
const MAX_PAGE = Math.floor(2_147_483_647 / PAGE_SIZE) + 1;

/** 10진 숫자만 1 이상 max 이하의 정수로 읽는다. 앞자리 0은 같은 숫자다. */
function readNumber(raw: string | null | undefined, max: number): number | null {
  if (raw === null || raw === undefined || !/^[0-9]+$/.test(raw)) return null;
  const value = Number(raw);
  return value >= 1 && value <= max ? value : null;
}

/** URL의 page(1부터)를 읽는다. 표준 표기(1페이지는 생략, 하나만, 앞자리 0 없음)가 아니면 replace에 쓸 쿼리를 normalized로 돌려준다. */
export function readListPage(params: URLSearchParams): { page: number; normalized: URLSearchParams | null } {
  const raw = params.getAll('page');
  const page = readNumber(raw[0], MAX_PAGE) ?? 1;
  const canonical = page === 1 ? [] : [String(page)];
  if (raw.length === canonical.length && raw[0] === canonical[0]) return { page, normalized: null };
  const normalized = new URLSearchParams(params);
  normalized.delete('page');
  if (page !== 1) normalized.set('page', String(page));
  return { page, normalized };
}

export const listPath = (page: number): string => (page === 1 ? '/recordings' : `/recordings?page=${page}`);

/** 목록에서 상세로 넘기는 history state. 상세의 `목록으로`가 보던 페이지로 돌아온다. */
export interface ListReturnState {
  recordingPage: number;
}

export const toListReturnState = (page: number): ListReturnState => ({ recordingPage: page });

/** history state의 목록 복귀 경로. 직접 들어왔거나 모양이 다르면 첫 페이지다. */
export function listPathFromState(state: unknown): string {
  const page = typeof state === 'object' && state !== null ? (state as Partial<Record<keyof ListReturnState, unknown>>).recordingPage : undefined;
  return listPath(typeof page === 'number' && Number.isSafeInteger(page) && page > 1 ? page : 1);
}

export type RecordingIdResult = { kind: 'valid' | 'normalize'; id: number } | { kind: 'invalid' };

/** 상세 경로의 녹화 ID. JS가 정확히 다룰 수 없는 값은 요청하지 않는다(FE-D101 (2)와 같은 규칙). */
export function readRecordingId(raw: string | undefined): RecordingIdResult {
  const id = readNumber(raw, Number.MAX_SAFE_INTEGER);
  if (id === null) return { kind: 'invalid' };
  return { kind: String(id) === raw ? 'valid' : 'normalize', id };
}

/** 영상 길이를 `분:초` 또는 `시:분:초`로 보인다. 1초 미만은 버린다. */
export function formatDuration(ms: number): string {
  const total = Math.floor(ms / 1000);
  const pad = (value: number) => String(value).padStart(2, '0');
  const [hours, minutes, seconds] = [Math.floor(total / 3600), Math.floor(total / 60) % 60, total % 60];
  return hours > 0 ? `${hours}:${pad(minutes)}:${pad(seconds)}` : `${minutes}:${pad(seconds)}`;
}
