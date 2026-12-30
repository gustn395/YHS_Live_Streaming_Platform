import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createApiClient } from '../../shared/api/apiClient';
import { server } from '../../test/msw/server';
import { problem, recording, recordingPage } from '../../test/recordingFixtures';
import { fetchBroadcastRecordings, fetchPlaybackUrl, fetchRecording, fetchRecordings, isRecordingMissing } from './recordingApi';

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
