import { http, HttpResponse } from 'msw';
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { server } from '../../test/msw/server';
import { ownerStatus, problem, recording, recordingPage } from '../../test/recordingFixtures';
import { classifyDeleteFailure } from './deleteOutcome';
import {
  deleteRecording,
  fetchBroadcastRecordings,
  fetchPlaybackUrl,
  fetchRecording,
  fetchRecordings,
  fetchRecordingStatus,
  isRecordingMissing,
} from './recordingApi';

// FE-T130: 다시보기 API 계약(RC-D080~RC-D083). 응답 형식이 어긋나면 공통 Client가 invalid-response로 바꾼다.
const item = (over: Record<string, unknown> = {}) => recording(5, { broadcastId: 10, ...over });
const page = (items: unknown[], over: Record<string, unknown> = {}) => ({ ...recordingPage(items), ...over });
const client = createApiClient();

describe('다시보기 API', () => {
  it('목록은 화면 페이지(1부터)를 API 페이지(0부터)로 보내고 빠진 항목이 있는 페이지도 받는다', async () => {
    let query = '';
    server.use(
      http.get('*/api/v1/recordings', ({ request }) => {
        query = new URL(request.url).search;
        return HttpResponse.json(page([item()], { page: 1, totalElements: 45, totalPages: 3 }));
      }),
    );
    await expect(fetchRecordings(client, 2)).resolves.toMatchObject({ items: [{ id: 5, partial: false }], page: 1, totalPages: 3 });
    expect(query).toBe('?page=1');
  });

  it('방송별 조회는 다른 방송의 항목이 섞인 응답을 거부한다', async () => {
    server.use(http.get('*/api/v1/broadcasts/10/recordings', () => HttpResponse.json(page([item({ broadcastId: 11 })]))));
    await expect(fetchBroadcastRecordings(client, 10)).rejects.toMatchObject({ failure: { kind: 'invalid-response' } });
  });

  it.each([
    ['길이가 0', { durationMs: 0 }],
    ['일부 녹화 여부 없음', { partial: undefined }],
    ['만료 시각 형식 오류', { expiresAt: '내일' }],
    ['다른 녹화', { id: 6 }],
  ])('상세 계약 위반을 거부한다: %s', async (_name, over) => {
    server.use(http.get('*/api/v1/recordings/5', () => HttpResponse.json({ ...item(over), timeline: [] })));
    await expect(fetchRecording(client, 5)).rejects.toMatchObject({ failure: { kind: 'invalid-response' } });
  });

  it('상세의 타임라인을 읽는다', async () => {
    const timeline = [{ videoStartMs: 0, videoEndMs: 60_000, startedAt: '2026-12-30T01:00:02.500Z' }];
    server.use(http.get('*/api/v1/recordings/5', () => HttpResponse.json({ ...item(), timeline })));
    await expect(fetchRecording(client, 5)).resolves.toMatchObject({ id: 5, timeline: [{ videoStartMs: 0, videoEndMs: 60_000, startedAt: Date.UTC(2026, 11, 30, 1, 0, 2, 500) }] });
  });

  it.each([
    ['없음', undefined],
    ['빈 배열', []],
    ['형식 오류', [{ videoStartMs: 0 }]],
  ])('타임라인만 쓸 수 없으면 영상 정보는 그대로 쓴다: %s', async (_name, timeline) => {
    server.use(http.get('*/api/v1/recordings/5', () => HttpResponse.json({ ...item(), timeline })));
    await expect(fetchRecording(client, 5)).resolves.toMatchObject({ id: 5, durationMs: 3_665_000, timeline: null });
  });

  it('재생 URL과 만료 시각을 돌려준다', async () => {
    server.use(http.get('*/api/v1/recordings/5/playback', () => HttpResponse.json({ url: 'https://storage.test/a.mp4?sig=1', expiresAt: '2026-12-30T03:00:00Z' })));
    await expect(fetchPlaybackUrl(client, 5)).resolves.toEqual({ url: 'https://storage.test/a.mp4?sig=1', expiresAt: Date.UTC(2026, 11, 30, 3) });
  });

  it.each(['javascript:alert(1)', '/relative.mp4', ''])('http(s) 절대 주소가 아닌 재생 URL을 거부한다: %s', async (url) => {
    server.use(http.get('*/api/v1/recordings/5/playback', () => HttpResponse.json({ url, expiresAt: '2026-12-30T03:00:00Z' })));
    await expect(fetchPlaybackUrl(client, 5)).rejects.toMatchObject({ failure: { kind: 'invalid-response' } });
  });

  it.each([
    ['다시보기 없음', 404, 'RECORDING_NOT_FOUND', true],
    ['영상 파일 없음', 404, 'RECORDING_FILE_NOT_FOUND', true],
    ['다른 코드의 404', 404, 'COMMON_NOT_FOUND', false],
    ['코드는 같지만 404가 아님', 503, 'RECORDING_NOT_FOUND', false],
  ])('Backend가 볼 수 없음을 알린 404만 확정으로 본다: %s', async (_name, status, code, missing) => {
    server.use(http.get('*/api/v1/recordings/5/playback', () => problem(status, code)));
    expect(isRecordingMissing(await fetchPlaybackUrl(client, 5).catch((error: unknown) => error))).toBe(missing);
  });

  it('본문에 코드가 없는 404는 볼 수 없음으로 확정하지 않는다', async () => {
    server.use(http.get('*/api/v1/recordings/5/playback', () => new HttpResponse('Not Found', { status: 404 })));
    expect(isRecordingMissing(await fetchPlaybackUrl(client, 5).catch((error: unknown) => error))).toBe(false);
  });

});

// FE-T131: 방송자의 녹화 상태와 삭제(RC-D069·RC-D075·RC-D083). 인증 확인은 성공하는 것으로 두고 공통 Client의 실제 복구 경로를 지난다.
describe('방송자 API', () => {
  const recoverSession = vi.fn(async () => 'usable' as const);
  const session = createApiClient();
  session.attachAuthBridge({ currentEpoch: () => 1, sessionSignal: () => new AbortController().signal, recoverSession });
  const STATUS = '*/api/v1/broadcasts/5/recording/status';
  const DELETE = '*/api/v1/recordings/9';

  beforeEach(() => {
    document.cookie = 'XSRF-TOKEN=test-token; path=/';
    recoverSession.mockClear();
  });

  it('상태를 읽는다', async () => {
    server.use(http.get(STATUS, () => HttpResponse.json(ownerStatus({ stopReason: 'DURATION_LIMIT' }))));
    await expect(fetchRecordingStatus(session, 5)).resolves.toEqual(ownerStatus({ stopReason: 'DURATION_LIMIT' }));
  });

  it('녹화 없음은 404 RECORDING_NOT_FOUND일 때만 null이다', async () => {
    server.use(http.get(STATUS, () => problem(404, 'RECORDING_NOT_FOUND')));
    await expect(fetchRecordingStatus(session, 5)).resolves.toBeNull();
  });

  it.each([
    ['방송 없음', () => problem(404, 'BROADCAST_NOT_FOUND')],
    ['코드가 다른 404', () => problem(404, 'COMMON_NOT_FOUND')],
    ['코드가 없는 404', () => new HttpResponse('<html></html>', { status: 404, headers: { 'Content-Type': 'text/html' } })],
    ['서버 오류', () => problem(500, 'COMMON_INTERNAL_ERROR')],
  ])('그 밖의 실패는 녹화 없음으로 보지 않는다: %s', async (_name, response) => {
    server.use(http.get(STATUS, response));
    await expect(fetchRecordingStatus(session, 5)).rejects.toMatchObject({ failure: { kind: 'http' } });
  });

  it.each([
    ['모르는 상태', { status: 'UPLOADING' }],
    ['모르는 중지 이유', { stopReason: 'FFMPEG' }],
    ['모르는 보류 이유', { status: 'WITHHELD', holdReason: 'PATH' }],
    ['만료 시각 형식 오류', { expiresAt: '내일' }],
    ['녹화 ID 없음', { recordingId: undefined }],
    ['다른 방송', { broadcastId: 6 }],
  ])('상태 계약 위반을 거부한다: %s', async (_name, over) => {
    server.use(http.get(STATUS, () => HttpResponse.json(ownerStatus(over))));
    await expect(fetchRecordingStatus(session, 5)).rejects.toMatchObject({ failure: { kind: 'invalid-response' } });
  });

  it('삭제는 CSRF 토큰과 함께 보내고 204만 성공으로 본다', async () => {
    let token: string | null = null;
    server.use(
      http.delete(DELETE, ({ request }) => {
        token = request.headers.get('X-XSRF-TOKEN');
        return new HttpResponse(null, { status: 204 });
      }),
    );
    await expect(deleteRecording(session, 9)).resolves.toBeUndefined();
    expect(token).toBe('test-token');
    server.use(http.delete(DELETE, () => HttpResponse.json({}, { status: 200 })));
    await expect(deleteRecording(session, 9)).rejects.toMatchObject({ failure: { kind: 'invalid-response' } });
  });

  it('인증이 갱신돼도 삭제를 자동으로 다시 보내지 않는다. 상태 조회는 한 번 다시 보낸다', async () => {
    let deletes = 0;
    let reads = 0;
    server.use(
      http.delete(DELETE, () => {
        deletes += 1;
        return deletes === 1 ? problem(401, 'AUTH_UNAUTHENTICATED') : new HttpResponse(null, { status: 204 });
      }),
      http.get(STATUS, () => {
        reads += 1;
        return reads === 1 ? problem(401, 'AUTH_UNAUTHENTICATED') : HttpResponse.json(ownerStatus());
      }),
    );
    const error: unknown = await deleteRecording(session, 9).catch((reason: unknown) => reason);
    expect(error).toMatchObject({ failure: { kind: 'session-renewed' } });
    expect(classifyDeleteFailure(error)).toBe('renewed');
    expect(recoverSession).toHaveBeenCalledTimes(1);
    expect(deletes).toBe(1);
    await fetchRecordingStatus(session, 5);
    expect(reads).toBe(2);
  });

  const status = (code: number, problemCode?: string): ApiFailure => ({ kind: 'http', status: code, problem: problemCode === undefined ? null : { code: problemCode, fieldErrors: [] } });
  it.each<[string, ApiFailure, boolean, string]>([
    ['방송이 끝나지 않음', status(409, 'RECORDING_DELETE_NOT_ALLOWED'), false, 'notAllowed'],
    ['권한 없음', status(403, 'AUTH_ACCESS_DENIED'), false, 'forbidden'],
    ['인증 없음', status(401, 'AUTH_UNAUTHENTICATED'), false, 'unauthenticated'],
    ['CSRF 거부', status(403, 'AUTH_CSRF_INVALID'), false, 'notDeleted'],
    ['세션 저장소 장애', status(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), false, 'notDeleted'],
    ['계약에 없는 400', status(400, 'COMMON_BAD_REQUEST'), false, 'unknown'],
    ['보내기 전 실패', { kind: 'network' }, true, 'notDeleted'],
    ['쿠키 차단', { kind: 'csrf-unavailable' }, true, 'cookieBlocked'],
    ['취소', { kind: 'canceled' }, false, 'canceled'],
    // 상태 코드만 같고 계약에 없는 응답은 삭제되지 않았다고 볼 수 없다
    ['코드가 없는 503', status(503), false, 'unknown'],
    ['코드가 다른 503', status(503, 'RECORDING_STORAGE_UNAVAILABLE'), false, 'unknown'],
    ['코드가 없는 401', status(401), false, 'unknown'],
    ['코드가 없는 403', status(403), false, 'unknown'],
    ['코드가 없는 409', status(409), false, 'unknown'],
    ['이미 없는 녹화', status(404, 'RECORDING_NOT_FOUND'), false, 'unknown'],
    ['코드가 없는 404', status(404), false, 'unknown'],
    ['서버 오류', status(500, 'COMMON_INTERNAL_ERROR'), false, 'unknown'],
    ['시간 초과', { kind: 'timeout' }, false, 'unknown'],
    ['연결 끊김', { kind: 'network' }, false, 'unknown'],
    ['성공 응답 형식 오류', { kind: 'invalid-response', status: 200 }, false, 'unknown'],
  ])('삭제 실패를 나눈다: %s', (_name, failure, beforeSend, expected) => {
    expect(classifyDeleteFailure(new ApiError(failure, { beforeSend }))).toBe(expected);
  });
});
