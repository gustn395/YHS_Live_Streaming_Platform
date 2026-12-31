import { mutationOptions, queryOptions, type QueryClient } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { classifyDeleteFailure } from './deleteOutcome';
import {
  deleteRecording,
  fetchBroadcastRecordings,
  fetchRecording,
  fetchRecordings,
  fetchRecordingStatus,
  type RecordingPage,
  type RecordingStatus,
} from './recordingApi';

/**
 * recording Query Key(RF-D023 (4)). 재생 URL은 여기 없다. 서명 URL은 캐시에 두지 않고 플레이어가 직접 관리한다(FE-D249 (9)).
 */
const recordingKeys = {
  lists: ['recording', 'list'] as const,
  list: (page: number) => ['recording', 'list', page] as const,
  broadcast: (broadcastId: number) => ['recording', 'broadcast', broadcastId] as const,
  detail: (id: number) => ['recording', 'detail', id] as const,
  /** 방송자에게만 보이는 상태라 인증 세대와 회원까지 나눈다(FE-D262). */
  status: (broadcastId: number, owner: RecordingOwner) => ['recording', 'status', broadcastId, owner.epoch, owner.memberId] as const,
  deletions: ['recording', 'delete'] as const,
  /** 한 회원이 한 인증 세대에 보낸 삭제 전부. 기록을 정리하는 기준이다. */
  deletionsBy: (member: RecordingOwner) => ['recording', 'delete', member.epoch, member.memberId] as const,
  /** 한 방송의 삭제. 표시와 중복 방지의 기준이다. */
  deletion: (broadcastId: number, owner: RecordingOwner) => ['recording', 'delete', owner.epoch, owner.memberId, broadcastId] as const,
};

/** 상태를 보거나 삭제를 보낸 회원. 로그인할 때마다 인증 세대가 바뀐다. */
export interface RecordingOwner {
  epoch: number;
  memberId: number;
}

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

/**
 * 방송자의 녹화 상태. 화면이 사라지거나 회원이 바뀌면 캐시를 바로 지운다(gcTime 0, FE-D262 (1)).
 * 삭제됨을 확인하면 공개 캐시도 함께 정리한다(FE-D261 (4)).
 */
export const recordingStatusQuery = (client: ApiClient, broadcastId: number, owner: RecordingOwner) =>
  queryOptions({
    queryKey: recordingKeys.status(broadcastId, owner),
    queryFn: async ({ signal, client: queryClient }): Promise<RecordingStatus | null> => {
      const status = await fetchRecordingStatus(client, broadcastId, signal);
      if (status?.status === 'DELETED' && !signal.aborted) dropPublicCaches(queryClient, broadcastId, status.recordingId);
      return status;
    },
    gcTime: 0,
  });

/**
 * 삭제된 다시보기를 공개 캐시에서 없앤다(FE-D261 (3)·(6)). 진행 중인 조회를 먼저 끊으므로 삭제 전에 시작한 응답이 되살리지 않는다.
 * 목록·상세는 비우고, 그것을 보고 있는 화면은 다시 조회한다.
 */
function dropPublicCaches(queryClient: QueryClient, broadcastId: number, recordingId: number) {
  const broadcast = recordingKeys.broadcast(broadcastId);
  void queryClient.cancelQueries({ queryKey: broadcast });
  queryClient.setQueryData<RecordingPage>(broadcast, { items: [], page: 0, size: 20, totalElements: 0, totalPages: 0 });
  void queryClient.resetQueries({ queryKey: recordingKeys.lists });
  void queryClient.resetQueries({ queryKey: recordingKeys.detail(recordingId) });
}

/**
 * 삭제가 성공했다. 방송자의 상태를 삭제됨으로 바꾸고 공개 캐시를 정리한다. 화면을 떠났으면 상태 캐시를 새로 만들지 않는다.
 * 돌아온 화면의 첫 조회를 끊었을 때는 받아 둔 상태가 없으므로 삭제됨만으로 채운다.
 */
function applyDeleted(queryClient: QueryClient, broadcastId: number, recordingId: number, owner: RecordingOwner) {
  const status = recordingKeys.status(broadcastId, owner);
  if (queryClient.getQueryState(status) !== undefined) {
    void queryClient.cancelQueries({ queryKey: status });
    queryClient.setQueryData<RecordingStatus | null>(status, { recordingId, broadcastId, status: 'DELETED', stopReason: null, holdReason: null, expiresAt: null });
  }
  dropPublicCaches(queryClient, broadcastId, recordingId);
}

/**
 * 다시보기 삭제. 화면을 떠나도 결과를 처리하고, 진행과 결과는 Mutation 캐시에 남아 돌아온 화면도 안다(FE-D261 (2)·(4)).
 * 결과를 모르면 상태를 다시 조회한다. 보고 있는 화면이 없으면 조회하지 않는다.
 */
export const deleteRecordingMutation = (client: ApiClient, broadcastId: number, owner: RecordingOwner) =>
  mutationOptions({
    mutationKey: recordingKeys.deletion(broadcastId, owner),
    mutationFn: (recordingId: number) => deleteRecording(client, recordingId),
    onSuccess: (_data, recordingId, _result, { client: queryClient }) => applyDeleted(queryClient, broadcastId, recordingId, owner),
    onError: (error, _recordingId, _result, { client: queryClient }) => {
      if (classifyDeleteFailure(error) !== 'unknown') return;
      const status = { queryKey: recordingKeys.status(broadcastId, owner) };
      // 재조회만으로는 받아 둔 값이 없는 첫 조회를 끊지 않는다. 삭제가 끝나기 전에 시작한 응답으로 판정하지 않게 먼저 끊는다
      void queryClient.cancelQueries(status);
      void queryClient.invalidateQueries(status);
    },
  });

/**
 * 더 알릴 필요가 없는 삭제 기록을 지운다. 지금 회원과 인증 세대의 진행 중이거나 결과를 모르는 삭제는 어느 방송의 것이든 남긴다.
 * 다른 방송을 보는 동안에도 끝나지 않았기 때문이다. member는 보고 있는 방송의 방송자가 아닐 수 있고, null이면 모두 지운다(FE-D262 (1)).
 */
export function forgetDeletions(queryClient: QueryClient, member: RecordingOwner | null) {
  const cache = queryClient.getMutationCache();
  const kept =
    member === null
      ? []
      : cache.findAll({
          mutationKey: recordingKeys.deletionsBy(member),
          predicate: ({ state }) => state.status === 'pending' || (state.status === 'error' && classifyDeleteFailure(state.error) === 'unknown'),
        });
  for (const mutation of cache.findAll({ mutationKey: recordingKeys.deletions })) {
    if (!kept.includes(mutation)) cache.remove(mutation);
  }
}
