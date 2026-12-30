import { queryOptions } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { fetchBroadcastRecordings, fetchRecording, fetchRecordings, type RecordingPage } from './recordingApi';

/**
 * recording Query Key(RF-D023 (4)). 재생 URL은 여기 없다. 서명 URL은 캐시에 두지 않고 플레이어가 직접 관리한다(FE-D249 (9)).
 */
const recordingKeys = {
  list: (page: number) => ['recording', 'list', page] as const,
  broadcast: (broadcastId: number) => ['recording', 'broadcast', broadcastId] as const,
  detail: (id: number) => ['recording', 'detail', id] as const,
};

/** 목록 캐시 값. 조회 중에 이전 페이지를 보일 때 표시 기준으로 쓰게 요청한 페이지(1부터)를 함께 둔다. */
export interface ListResult {
  page: number;
  data: RecordingPage;
}

export const recordingListQuery = (client: ApiClient, page: number) =>
  queryOptions({
    queryKey: recordingKeys.list(page),
    queryFn: async ({ signal }): Promise<ListResult> => ({ page, data: await fetchRecordings(client, page, signal) }),
  });

export const broadcastRecordingsQuery = (client: ApiClient, broadcastId: number) =>
  queryOptions({ queryKey: recordingKeys.broadcast(broadcastId), queryFn: ({ signal }) => fetchBroadcastRecordings(client, broadcastId, signal) });

export const recordingDetailQuery = (client: ApiClient, id: number) =>
  queryOptions({ queryKey: recordingKeys.detail(id), queryFn: ({ signal }) => fetchRecording(client, id, signal) });
