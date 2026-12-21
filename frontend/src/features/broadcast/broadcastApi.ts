import { instantText as instant, isPositiveId, parsePageEnvelope } from '../../shared/api/responseGuards';
import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';
import { isApiError } from '../../shared/api/apiError';
import type { ListQuery } from './listQuery';

/** 공개 목록에 나오는 방송 상태(BC-D031). READY·ENDED는 나오지 않는다. */
const PUBLIC_STATUSES = ['LIVE', 'INTERRUPTED'] as const;
export type PublicBroadcastStatus = (typeof PUBLIC_STATUSES)[number];

/** 공개 목록 항목(PublicBroadcastResponse, BC-D033). 시각은 ISO-8601 문자열 그대로 둔다. */
export interface PublicBroadcast {
  id: number;
  ownerId: number;
  ownerNickname: string;
  title: string;
  status: PublicBroadcastStatus;
  startedAt: string;
  interruptedAt: string | null;
  reconnectDeadlineAt: string | null;
  endedAt: string | null;
  createdAt: string;
}

/** 공개 목록 한 페이지(PublicBroadcastPageResponse). page는 API 기준 0부터다. */
export interface PublicBroadcastPage {
  items: PublicBroadcast[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

const MAX_PAGE_SIZE = 100;
/** 검색어·페이지 규칙 위반(BC-D032·BC-D033). 화면은 입력 오류로 안내한다(FE-D096 (1)). */
const COMMON_INVALID_INPUT = 'COMMON_INVALID_INPUT';

const optionalInstant = (value: unknown, name: string): string | null => (value === null ? null : instant(value, name));
const isPublicStatus = (v: unknown): v is PublicBroadcastStatus =>
  typeof v === 'string' && (PUBLIC_STATUSES as readonly string[]).includes(v);

function parseItem(data: unknown): PublicBroadcast {
  if (typeof data !== 'object' || data === null) throw new Error('방송 항목 형식 오류');
  const { id, ownerId, ownerNickname, title, status, startedAt, interruptedAt, reconnectDeadlineAt, endedAt, createdAt } =
    data as Record<string, unknown>;
  if (!isPositiveId(id) || !isPositiveId(ownerId)) throw new Error('방송 ID 형식 오류');
  if (typeof ownerNickname !== 'string' || typeof title !== 'string') throw new Error('방송 문자열 형식 오류');
  if (!isPublicStatus(status)) throw new Error('공개 목록 status 형식 오류');
  return {
    id,
    ownerId,
    ownerNickname,
    title,
    status,
    startedAt: instant(startedAt, 'startedAt'),
    interruptedAt: optionalInstant(interruptedAt, 'interruptedAt'),
    reconnectDeadlineAt: optionalInstant(reconnectDeadlineAt, 'reconnectDeadlineAt'),
    endedAt: optionalInstant(endedAt, 'endedAt'),
    createdAt: instant(createdAt, 'createdAt'),
  };
}

/**
 * PublicBroadcastPageResponse 계약 검사. 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다(FE-D096 (4)).
 * 페이지 정보는 명백한 위반만 본다: 요청한 페이지와 다름, size 1~100 밖, 항목 수가 size 초과, totalPages ≠ ceil(totalElements / size).
 */
export function parsePublicBroadcastPage(data: unknown, status: number, expectedPage: number): PublicBroadcastPage {
  if (status !== 200) throw new Error('공개 목록 응답 상태 오류');
  const { items, ...page } = parsePageEnvelope(data, expectedPage, MAX_PAGE_SIZE, '공개 목록');
  return { items: items.map(parseItem), ...page };
}

/** 공개 목록 조회(BC-D031). 인증과 무관한 요청이라 `none` 범위다(FE-D096 (3)). 페이지 크기는 보내지 않는다(FE-D094 (1)). */
export function fetchPublicBroadcasts(client: ApiClient, query: ListQuery, signal?: AbortSignal): Promise<PublicBroadcastPage> {
  const apiPage = query.page - 1;
  return client.request(
    {
      method: 'get',
      path: '/v1/broadcasts',
      authScope: 'none',
      params: query.keyword === null ? { page: apiPage } : { page: apiPage, keyword: query.keyword },
      ...withSignal(signal),
    },
    (data, status) => parsePublicBroadcastPage(data, status, apiPage),
  );
}

/** 검색어·페이지를 서버가 거부한 400인지(FE-D096 (1)). */
export function isInvalidListInput(error: unknown): boolean {
  return isApiError(error) && error.failure.kind === 'http' && error.failure.status === 400 && error.failure.problem?.code === COMMON_INVALID_INPUT;
}

/** 방송 상태 4가지(BC-D026 상세 응답). */
const DETAIL_STATUSES = ['READY', 'LIVE', 'INTERRUPTED', 'ENDED'] as const;
export type BroadcastStatus = (typeof DETAIL_STATUSES)[number];

/** 방송 상세(BroadcastResponse, BC-D026). 시각은 ISO-8601 문자열 그대로 둔다. */
export type BroadcastDetail = ApiSchema<'BroadcastResponse'>;

const BROADCAST_NOT_FOUND = 'BROADCAST_NOT_FOUND';
const isDetailStatus = (v: unknown): v is BroadcastStatus => typeof v === 'string' && (DETAIL_STATUSES as readonly string[]).includes(v);

/**
 * BroadcastResponse 계약 검사(FE-D101 (5)). 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다.
 * 상태별 필수 시각은 Backend 불변식(BC-D022)을 따르되 화면이 쓰는 것만 본다: LIVE·INTERRUPTED·ENDED는 시작, INTERRUPTED는 중단·마감, ENDED는 종료.
 */
export function parseBroadcastDetail(data: unknown, status: number, expectedId: number): BroadcastDetail {
  if (status !== 200) throw new Error('방송 상세 응답 상태 오류');
  if (typeof data !== 'object' || data === null || Array.isArray(data)) throw new Error('방송 상세 응답 형식 오류');
  const { id, ownerId, ownerNickname, title, description, status: state, startedAt, interruptedAt, reconnectDeadlineAt, endedAt, createdAt } =
    data as Record<string, unknown>;
  if (id !== expectedId || !isPositiveId(ownerId)) throw new Error('방송 ID 형식 오류');
  if (typeof ownerNickname !== 'string' || typeof title !== 'string') throw new Error('방송 문자열 형식 오류');
  if (description !== null && typeof description !== 'string') throw new Error('설명 형식 오류');
  if (!isDetailStatus(state)) throw new Error('방송 상세 status 형식 오류');
  const detail: BroadcastDetail = {
    id,
    ownerId,
    ownerNickname,
    title,
    description,
    status: state,
    startedAt: optionalInstant(startedAt, 'startedAt'),
    interruptedAt: optionalInstant(interruptedAt, 'interruptedAt'),
    reconnectDeadlineAt: optionalInstant(reconnectDeadlineAt, 'reconnectDeadlineAt'),
    endedAt: optionalInstant(endedAt, 'endedAt'),
    createdAt: instant(createdAt, 'createdAt'),
  };
  const missing =
    (state !== 'READY' && detail.startedAt === null) ||
    (state === 'INTERRUPTED' && (detail.interruptedAt === null || detail.reconnectDeadlineAt === null)) ||
    (state === 'ENDED' && detail.endedAt === null);
  if (missing) throw new Error('상태별 필수 시각 없음');
  return detail;
}

/** 방송 상세 조회(BC-D026). 공개 API라 `none` 범위다(FE-D104 (3)). */
export function fetchBroadcastDetail(client: ApiClient, id: number, signal?: AbortSignal): Promise<BroadcastDetail> {
  return client.request(
    { method: 'get', path: `/v1/broadcasts/${id}`, authScope: 'none', ...withSignal(signal) },
    (data, status) => parseBroadcastDetail(data, status, id),
  );
}

/** 없는 방송·삭제된 방송의 404인지(BC-D026, FE-D104 (1)). */
export function isBroadcastNotFound(error: unknown): boolean {
  return isApiError(error) && error.failure.kind === 'http' && error.failure.status === 404 && error.failure.problem?.code === BROADCAST_NOT_FOUND;
}
