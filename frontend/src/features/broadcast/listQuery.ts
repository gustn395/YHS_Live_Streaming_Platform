import { checkKeyword } from './keywordRule';

/** 목록 조회 조건. page는 화면·URL 기준 1부터다(FE-D094 (1)). */
export interface ListQuery {
  keyword: string | null;
  page: number;
}

/** 페이지 크기는 API 기본값을 쓴다(BC-D033). URL에 두지 않는다. */
const PAGE_SIZE = 20;
/** Backend는 (page−1)×size가 Integer.MAX_VALUE를 넘으면 400이다(BC-D033). 그 안의 가장 큰 URL page. */
export const MAX_PAGE = Math.floor(2_147_483_647 / PAGE_SIZE) + 1;

/** 10진 숫자만. 앞자리 0은 같은 숫자의 다른 표기로 읽는다(FE-D098 (2): `02` → 2). */
const PAGE_PATTERN = /^[0-9]+$/;

function readPage(raw: string | null): number | null {
  if (raw === null) return 1;
  if (!PAGE_PATTERN.test(raw)) return null;
  const page = Number(raw);
  return Number.isSafeInteger(page) && page >= 1 && page <= MAX_PAGE ? page : null;
}

const sameValues = (actual: string[], expected: string[]) => actual.length === expected.length && actual.every((v, i) => v === expected[i]);

/** 쿼리에서 뺄 수 있는 기본값(1페이지·검색어 없음)은 쓰지 않는다. */
export function toSearchParams({ keyword, page }: ListQuery): URLSearchParams {
  const params = new URLSearchParams();
  if (keyword !== null) params.set('keyword', keyword);
  if (page !== 1) params.set('page', String(page));
  return params;
}

/**
 * URL 쿼리를 조회 조건으로 읽는다(값은 첫 번째 것). 정수가 아니거나 범위를 벗어난 page는 1, 규칙을 어긴 keyword는 해제, 앞뒤 공백은
 * strip한다(FE-D096 (2)). page·keyword가 표준 표기(1페이지·검색 없음은 생략, 하나만, 앞자리 0 없음)와 다르면 replace 이동에 쓸 쿼리를
 * normalized로 돌려준다(FE-D098 (2)). 그 밖의 쿼리는 그대로 둔다.
 */
export function readListQuery(params: URLSearchParams): { query: ListQuery; normalized: URLSearchParams | null } {
  const rawKeyword = params.get('keyword');
  const check = rawKeyword === null ? null : checkKeyword(rawKeyword);
  const keyword = check?.type === 'valid' ? check.keyword : null;
  const query = { keyword, page: readPage(params.get('page')) ?? 1 };

  const canonical = toSearchParams(query);
  const changed = (['keyword', 'page'] as const).some((name) => !sameValues(params.getAll(name), canonical.getAll(name)));
  if (!changed) return { query, normalized: null };
  const normalized = new URLSearchParams(params);
  for (const name of ['keyword', 'page'] as const) {
    const value = canonical.get(name);
    if (value === null) normalized.delete(name);
    else normalized.set(name, value);
  }
  return { query, normalized };
}

/** 목록에서 상세로 넘기는 history state(FE-D101 (3)). 상세의 `목록으로`가 이 검색 조건으로 돌아온다. */
export interface ListReturnState {
  /** `?keyword=…&page=N`, 기본 조건이면 빈 값. */
  listSearch: string;
}

export function toListReturnState(query: ListQuery): ListReturnState {
  const search = toSearchParams(query).toString();
  return { listSearch: search === '' ? '' : `?${search}` };
}

/** history state의 목록 복귀 경로. 직접 들어왔거나 모양이 다르면 `/broadcasts`. 받은 쿼리는 목록 화면이 다시 정규화한다. */
export function listPathFromState(state: unknown): string {
  const search = typeof state === 'object' && state !== null ? (state as Partial<Record<keyof ListReturnState, unknown>>).listSearch : undefined;
  return typeof search === 'string' && search.startsWith('?') ? `/broadcasts${search}` : '/broadcasts';
}
