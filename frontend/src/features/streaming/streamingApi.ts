import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import type { BroadcastStatus } from '../broadcast/broadcastApi';

/** 송출 준비 결과(StreamStartResponse, ST-D020). publishCredential은 1회용 원문이므로 저장하거나 로그에 남기지 않는다. */
export interface PreparedStream {
  broadcastId: number;
  streamSessionId: string;
  publishUrl: string;
  publishCredential: string;
  /** ISO-8601 문자열 그대로 둔다. */
  credentialExpiresAt: string;
}

/** 재생 정보(StreamPlaybackResponse, ST-D031). playbackUrl은 LIVE·INTERRUPTED일 때만 있고, 있어도 재생 가능을 보장하지 않는다. */
export interface StreamPlayback {
  broadcastId: number;
  status: BroadcastStatus;
  playbackUrl: string | null;
}

/** 송출 상태(StreamStatusResponse, ST-D032). 두 값은 일시적으로 어긋날 수 있고, 실제 연결 여부를 보장하지 않는다. */
export interface StreamStatus {
  broadcastId: number;
  status: BroadcastStatus;
  publishConfirmed: boolean;
}

/** 방송 종료 결과(StreamStopResponse, ST-D036). mediaStopped=false는 송출 연결 차단을 확인하지 못했다는 뜻이지 방송이 끝나지 않았다는 뜻이 아니다. */
export interface StoppedBroadcast {
  broadcastId: number;
  status: 'ENDED';
  mediaStopped: boolean;
}

/** 시청자 수(ViewerCountResponse, ST-D047). 사람 수가 아니라 시청 연결 수이고(ST-D045), null은 집계 불가다(0과 다름). */
export interface ViewerCountResponse {
  broadcastId: number;
  viewerCount: number | null;
}

/** 상태가 빠지면 컴파일되지 않는다. */
const STATUSES: Record<BroadcastStatus, true> = { READY: true, LIVE: true, INTERRUPTED: true, ENDED: true };
const UUID = /^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/;
/** base64url(ST-D014). 헤더 값으로 쓰므로 다른 문자를 받지 않는다. */
const CREDENTIAL = /^[A-Za-z0-9_-]+$/;

/** 이 방송의 응답인지 확인하고 필드를 돌려준다. 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다. */
function fieldsOf(data: unknown, status: number, expectedStatus: number, broadcastId: number): Record<string, unknown> {
  if (status !== expectedStatus || typeof data !== 'object' || data === null) throw new Error('Streaming 응답 형식 오류');
  const fields = data as Record<string, unknown>;
  if (fields.broadcastId !== broadcastId) throw new Error('방송 ID 불일치');
  return fields;
}

function broadcastStatus(value: unknown): BroadcastStatus {
  if (typeof value !== 'string' || !Object.hasOwn(STATUSES, value)) throw new Error('방송 상태 형식 오류');
  return value as BroadcastStatus;
}

function parsePrepared(data: unknown, status: number, broadcastId: number): PreparedStream {
  const { streamSessionId, publishUrl, publishCredential, credentialExpiresAt } = fieldsOf(data, status, 201, broadcastId);
  if (typeof streamSessionId !== 'string' || !UUID.test(streamSessionId)) throw new Error('세션 ID 형식 오류');
  if (typeof publishUrl !== 'string') throw new Error('송출 주소 형식 오류');
  if (typeof publishCredential !== 'string' || !CREDENTIAL.test(publishCredential)) throw new Error('자격증명 형식 오류');
  parseIsoInstant(credentialExpiresAt, 'credentialExpiresAt');
  return { broadcastId, streamSessionId, publishUrl, publishCredential, credentialExpiresAt: credentialExpiresAt as string };
}

function parsePlayback(data: unknown, status: number, broadcastId: number): StreamPlayback {
  const { status: state, playbackUrl } = fieldsOf(data, status, 200, broadcastId);
  const current = broadcastStatus(state);
  if (playbackUrl !== null && typeof playbackUrl !== 'string') throw new Error('재생 주소 형식 오류');
  const viewable = current === 'LIVE' || current === 'INTERRUPTED';
  if (viewable !== (playbackUrl !== null)) throw new Error('상태와 재생 주소 불일치');
  return { broadcastId, status: current, playbackUrl };
}

function parseStatus(data: unknown, status: number, broadcastId: number): StreamStatus {
  const { status: state, publishConfirmed } = fieldsOf(data, status, 200, broadcastId);
  if (typeof publishConfirmed !== 'boolean') throw new Error('publishConfirmed 형식 오류');
  return { broadcastId, status: broadcastStatus(state), publishConfirmed };
}

function parseStopped(data: unknown, status: number, broadcastId: number): StoppedBroadcast {
  const { status: state, mediaStopped } = fieldsOf(data, status, 200, broadcastId);
  if (state !== 'ENDED') throw new Error('종료 응답 상태 오류');
  if (typeof mediaStopped !== 'boolean') throw new Error('mediaStopped 형식 오류');
  return { broadcastId, status: 'ENDED', mediaStopped };
}

function parseViewerCount(data: unknown, status: number, broadcastId: number): ViewerCountResponse {
  const { viewerCount } = fieldsOf(data, status, 200, broadcastId);
  if (viewerCount !== null && !(Number.isSafeInteger(viewerCount) && (viewerCount as number) >= 0)) throw new Error('viewerCount 형식 오류');
  return { broadcastId, viewerCount: viewerCount as number | null };
}

const withSignal = (signal: AbortSignal | undefined) => (signal === undefined ? {} : { signal });

/** 송출 준비(ST-D020). 소유자만 쓰는 session 범위 요청이고, 상태를 바꾸므로 자동으로 다시 보내지 않는다(FE-D047). */
export function prepareStream(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<PreparedStream> {
  return client.request(
    { method: 'post', path: `/v1/broadcasts/${broadcastId}/start`, authScope: 'session', ...withSignal(signal) },
    (data, status) => parsePrepared(data, status, broadcastId),
  );
}

/** 재연결(ST-D035). 성공 응답은 송출 준비와 같은 새 1회용 자격증명이다. 상태를 바꾸므로 자동으로 다시 보내지 않는다(FE-D047, FE-D130). */
export function reconnectStream(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<PreparedStream> {
  return client.request(
    { method: 'post', path: `/v1/broadcasts/${broadcastId}/reconnect`, authScope: 'session', ...withSignal(signal) },
    (data, status) => parsePrepared(data, status, broadcastId),
  );
}

/** 방송 종료(ST-D036). 실패해도 자동으로 다시 보내지 않는다(FE-D132 (4)). */
export function stopBroadcast(client: ApiClient, broadcastId: number): Promise<StoppedBroadcast> {
  return client.request({ method: 'post', path: `/v1/broadcasts/${broadcastId}/stop`, authScope: 'session' }, (data, status) =>
    parseStopped(data, status, broadcastId),
  );
}

/** 재생 정보(ST-D031). 공개 API라 none 범위다. */
export function fetchStreamPlayback(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<StreamPlayback> {
  return client.request(
    { method: 'get', path: `/v1/broadcasts/${broadcastId}/stream`, authScope: 'none', ...withSignal(signal) },
    (data, status) => parsePlayback(data, status, broadcastId),
  );
}

/** 송출 상태(ST-D032). 공개 API라 none 범위다. */
export function fetchStreamStatus(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<StreamStatus> {
  return client.request(
    { method: 'get', path: `/v1/broadcasts/${broadcastId}/stream/status`, authScope: 'none', ...withSignal(signal) },
    (data, status) => parseStatus(data, status, broadcastId),
  );
}

/** 시청자 수(ST-D047). 공개 API라 none 범위다. 형식 검증은 FE-D135 (4). */
export function fetchViewerCount(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<ViewerCountResponse> {
  return client.request(
    { method: 'get', path: `/v1/broadcasts/${broadcastId}/viewers`, authScope: 'none', ...withSignal(signal) },
    (data, status) => parseViewerCount(data, status, broadcastId),
  );
}

/** Streaming API의 업무 오류(ST-D023·ST-D035·ST-D036·ST-D043)와 HTTP 상태. 401·403은 공통 규칙(FE-D010)을 따른다. */
const STREAM_ERROR_STATUS = {
  BROADCAST_NOT_FOUND: 404,
  STREAM_NOT_STARTABLE: 409,
  STREAM_SESSION_IN_USE: 409,
  STREAM_SESSION_CONFLICT: 409,
  STREAM_NOT_RECONNECTABLE: 409,
  STREAM_RECONNECT_EXPIRED: 409,
  STREAM_NOT_STOPPABLE: 409,
  MEDIA_SERVER_UNAVAILABLE: 503,
} as const;
export type StreamErrorCode = keyof typeof STREAM_ERROR_STATUS;

/** Streaming API의 업무 오류 코드. 해당하지 않으면 null이다. */
export function streamErrorCode(error: unknown): StreamErrorCode | null {
  if (!isApiError(error) || error.failure.kind !== 'http') return null;
  const { status, problem } = error.failure;
  const codes = Object.keys(STREAM_ERROR_STATUS) as StreamErrorCode[];
  return codes.find((code) => code === problem?.code && STREAM_ERROR_STATUS[code] === status) ?? null;
}
