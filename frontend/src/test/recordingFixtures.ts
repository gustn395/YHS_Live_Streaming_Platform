import { HttpResponse } from 'msw';

/** 다시보기 응답 본문(RecordingResponse). */
export const recording = (id: number, over: Record<string, unknown> = {}) => ({
  id,
  broadcastId: 100 + id,
  ownerId: 3,
  ownerNickname: `방송자${id}`,
  title: `지난 방송 ${id}`,
  startedAt: '2026-12-30T01:00:00Z',
  endedAt: '2026-12-30T02:01:05Z',
  expiresAt: '2099-01-29T02:01:05Z',
  durationMs: 3_665_000,
  partial: false,
  ...over,
});

export const recordingPage = (items: unknown[], page = 0, totalElements = items.length) => ({ items, page, size: 20, totalElements, totalPages: Math.ceil(totalElements / 20) });

export const problem = (status: number, code: string, headers: Record<string, string> = {}) =>
  HttpResponse.json({ status, code }, { status, headers: { 'Content-Type': 'application/problem+json', ...headers } });

/** 방송자가 보는 녹화 상태 본문(RecordingStatusResponse). */
export const ownerStatus = (over: Record<string, unknown> = {}) => ({
  recordingId: 9,
  broadcastId: 5,
  status: 'PUBLISHED',
  stopReason: null,
  holdReason: null,
  expiresAt: '2099-01-29T02:01:05Z',
  ...over,
});
