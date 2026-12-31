import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import type { ApiSchema } from '../../shared/api/contract';
import { withSignal } from '../../shared/api/requestOptions';
import { instantText, isPositiveId, parsePageEnvelope } from '../../shared/api/responseGuards';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { parseTimeline, type TimelineSection } from './replayTimeline';

/** 공개된 다시보기(RecordingResponse, RC-D080~RC-D082). 시각은 ISO-8601 문자열 그대로 둔다. */
export type Recording = ApiSchema<'RecordingResponse'>;

/** 다시보기 상세. timeline이 null이면 채팅을 영상에 맞출 수 없다. 영상은 그대로 재생한다. */
export type RecordingDetail = Recording & { timeline: TimelineSection[] | null };

/** 다시보기 목록 한 페이지. page는 API 기준 0부터다. 조회 뒤 빠진 항목이 있어 items가 비어도 뒤 페이지가 있을 수 있다. */
export type RecordingPage = Omit<ApiSchema<'RecordingPageResponse'>, 'items'> & { items: Recording[] };

/** 영상의 서명 URL과 만료 시각(ms). 캐시·저장소·로그에 두지 않는다(FE-D249 (9)). */
export interface PlaybackUrl {
  url: string;
  expiresAt: number;
}

/** 방송자가 보는 녹화 상태(RC-D083 (2), RC-D075). 응답에 새 필드가 생겨도 여기 적은 것만 읽는다. */
export type RecordingStatus = ApiSchema<'RecordingStatusResponse'>;

const MAX_PAGE_SIZE = 100;

function parseRecording(data: unknown): Recording {
  if (typeof data !== 'object' || data === null || Array.isArray(data)) throw new Error('다시보기 형식 오류');
  const { id, broadcastId, ownerId, ownerNickname, title, startedAt, endedAt, expiresAt, durationMs, partial } = data as Record<string, unknown>;
  if (!isPositiveId(id) || !isPositiveId(broadcastId) || !isPositiveId(ownerId)) throw new Error('다시보기 ID 형식 오류');
  if (typeof ownerNickname !== 'string' || typeof title !== 'string') throw new Error('다시보기 문자열 형식 오류');
  if (!isPositiveId(durationMs)) throw new Error('영상 길이 형식 오류');
  if (typeof partial !== 'boolean') throw new Error('일부 녹화 여부 형식 오류');
  return {
    id,
    broadcastId,
    ownerId,
    ownerNickname,
    title,
    startedAt: instantText(startedAt, 'startedAt'),
    endedAt: instantText(endedAt, 'endedAt'),
    expiresAt: instantText(expiresAt, 'expiresAt'),
    durationMs,
    partial,
  };
}

function parsePage(data: unknown, status: number, expectedPage: number): RecordingPage {
  if (status !== 200) throw new Error('다시보기 목록 응답 상태 오류');
  const { items, ...page } = parsePageEnvelope(data, expectedPage, MAX_PAGE_SIZE, '다시보기 목록');
  return { items: items.map(parseRecording), ...page };
}

function parsePlaybackUrl(data: unknown, status: number): PlaybackUrl {
  if (status !== 200 || typeof data !== 'object' || data === null) throw new Error('재생 URL 응답 형식 오류');
  const { url, expiresAt } = data as Record<string, unknown>;
  // 주소 자체는 오류 문구에 넣지 않는다(FE-D249 (9))
  if (typeof url !== 'string' || !/^https?:\/\//.test(url) || !URL.canParse(url)) throw new Error('재생 URL 형식 오류');
  return { url, expiresAt: parseIsoInstant(expiresAt, 'expiresAt') };
}

/** 다시보기 목록(RC-D080). page는 화면·URL 기준 1부터다. 공개 조회라 인증과 무관하다. */
export function fetchRecordings(client: ApiClient, page: number, signal?: AbortSignal): Promise<RecordingPage> {
  const apiPage = page - 1;
  return client.request({ method: 'get', path: '/v1/recordings', authScope: 'none', params: { page: apiPage }, ...withSignal(signal) }, (data, status) =>
    parsePage(data, status, apiPage),
  );
}

/** 그 방송의 공개된 다시보기(RC-D081). 방송마다 최대 하나라 첫 페이지만 읽는다. */
export function fetchBroadcastRecordings(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<RecordingPage> {
  return client.request({ method: 'get', path: `/v1/broadcasts/${broadcastId}/recordings`, authScope: 'none', ...withSignal(signal) }, (data, status) => {
    const page = parsePage(data, status, 0);
    if (page.items.some((item) => item.broadcastId !== broadcastId)) throw new Error('다른 방송의 다시보기');
    return page;
  });
}

/** 다시보기 상세(RC-D083). 타임라인만 쓸 수 없는 응답은 거부하지 않는다. */
export function fetchRecording(client: ApiClient, id: number, signal?: AbortSignal): Promise<RecordingDetail> {
  return client.request({ method: 'get', path: `/v1/recordings/${id}`, authScope: 'none', ...withSignal(signal) }, (data, status) => {
    const recording = parseRecording(data);
    if (status !== 200 || recording.id !== id) throw new Error('다시보기 상세 응답 불일치');
    return { ...recording, timeline: parseTimeline((data as Record<string, unknown>).timeline) };
  });
}

/** 재생 URL 발급(RC-D083). */
export function fetchPlaybackUrl(client: ApiClient, id: number, signal?: AbortSignal): Promise<PlaybackUrl> {
  return client.request({ method: 'get', path: `/v1/recordings/${id}/playback`, authScope: 'none', ...withSignal(signal) }, parsePlaybackUrl);
}

const hasProblem = (error: unknown, status: number, code: string): boolean =>
  isApiError(error) && error.failure.kind === 'http' && error.failure.status === status && error.failure.problem?.code === code;

/** Backend가 볼 수 없음을 알리는 코드. */
const MISSING_CODES = ['RECORDING_NOT_FOUND', 'RECORDING_FILE_NOT_FOUND'];

/** 볼 수 없음이 확정된 404인지. 없음·비공개·만료를 구분하지 않는다(RC-D008 (7)). 이 코드가 없는 404는 Backend의 판정이 아니라서 일반 실패로 본다. */
export const isRecordingMissing = (error: unknown): boolean => MISSING_CODES.some((code) => hasProblem(error, 404, code));

type Values<K extends keyof RecordingStatus> = Readonly<Record<NonNullable<RecordingStatus[K]> & string, true>>;
const STATUSES: Values<'status'> = {
  RECORDING: true,
  PROCESSING: true,
  PUBLISHED: true,
  EXPIRED: true,
  WITHHELD: true,
  UNAVAILABLE: true,
  FAILED: true,
  DELETED: true,
};
const STOP_REASONS: Values<'stopReason'> = {
  DURATION_LIMIT: true,
  SIZE_LIMIT: true,
  DISK_LOW: true,
  DISK_UNKNOWN: true,
  UNSUPPORTED_CODEC: true,
  STORAGE_LIMIT: true,
};
const HOLD_REASONS: Values<'holdReason'> = { LOST: true, UNDETERMINED: true, UNSUPPORTED_TRACKS: true, BOUNDARY_UNKNOWN: true };

const isOneOf = <T extends string>(values: Readonly<Record<T, true>>, value: unknown): value is T => typeof value === 'string' && Object.hasOwn(values, value);

function parseStatus(data: unknown, httpStatus: number, expectedBroadcastId: number): RecordingStatus {
  if (httpStatus !== 200 || typeof data !== 'object' || data === null) throw new Error('녹화 상태 응답 형식 오류');
  const { recordingId, broadcastId, status, stopReason, holdReason, expiresAt } = data as Record<string, unknown>;
  if (!isPositiveId(recordingId) || broadcastId !== expectedBroadcastId) throw new Error('녹화 상태 ID 오류');
  if (!isOneOf(STATUSES, status)) throw new Error('녹화 상태 값 오류');
  if (stopReason !== null && !isOneOf(STOP_REASONS, stopReason)) throw new Error('녹화 중지 이유 값 오류');
  if (holdReason !== null && !isOneOf(HOLD_REASONS, holdReason)) throw new Error('공개 보류 이유 값 오류');
  return {
    recordingId,
    broadcastId: expectedBroadcastId,
    status,
    stopReason,
    holdReason,
    expiresAt: expiresAt === null ? null : instantText(expiresAt, 'expiresAt'),
  };
}

/** 방송자의 녹화 상태. 녹화 없음이 확정된 404(RECORDING_NOT_FOUND)만 null이고, 그 밖의 404는 실패다(FE-D260 (4)). */
export async function fetchRecordingStatus(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<RecordingStatus | null> {
  try {
    return await client.request({ method: 'get', path: `/v1/broadcasts/${broadcastId}/recording/status`, authScope: 'session', ...withSignal(signal) }, (data, status) =>
      parseStatus(data, status, broadcastId),
    );
  } catch (error) {
    if (hasProblem(error, 404, 'RECORDING_NOT_FOUND')) return null;
    throw error;
  }
}

/** 다시보기 삭제(RC-D069). 되돌릴 수 없다. 공통 Client는 인증을 갱신해도 상태 변경 요청을 다시 보내지 않는다(FE-D047). */
export function deleteRecording(client: ApiClient, id: number): Promise<void> {
  return client.request({ method: 'delete', path: `/v1/recordings/${id}`, authScope: 'session' }, (_data, status) => {
    if (status !== 204) throw new Error('다시보기 삭제 응답 상태 오류');
  });
}
