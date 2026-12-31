import { useMutation, useMutationState, useQuery, useQueryClient } from '@tanstack/react-query';
import type { ApiClient } from '../../shared/api/apiClient';
import { classifyDeleteFailure, type DeleteFailure } from './deleteOutcome';
import { deleteRecordingMutation, forgetDeletions, recordingStatusQuery, type RecordingOwner } from './recordingQueries';

type Refusal = Exclude<DeleteFailure, 'unknown' | 'canceled'>;

/** 다시 보내도 결과가 같은 거부. 상태를 다시 확인하기 전에는 삭제를 제공하지 않는다(FE-D261 (4)). */
const FINAL_REFUSALS: readonly (Refusal | null)[] = ['forbidden', 'unauthenticated'];

/**
 * 방송자의 녹화 상태와 삭제(FE-D260~FE-D262). 회원이나 인증 세대가 바뀌면 호출하는 쪽이 key로 새로 만든다.
 *
 * - 상태는 진입할 때 한 번 조회하고, 그 뒤에는 사용자가 다시 확인하거나 삭제 결과를 모를 때만 조회한다.
 * - 삭제는 한 번에 한 건이고 자동으로 다시 보내지 않는다. 진행과 결과는 Mutation 캐시에서 읽으므로 화면을 나갔다 돌아와도 이어진다.
 * - 결과를 모를 때의 재조회는 삭제 요청이 끝난 뒤에 시작한다. 그 전에 시작한 조회는 끊긴다.
 * - 결과를 모르는 삭제는 상태가 그대로여도 실패로 보지 않는다. 서버가 아직 처리하고 있을 수 있다.
 */
export function useOwnerRecording(client: ApiClient, broadcastId: number, owner: RecordingOwner) {
  const queryClient = useQueryClient();
  const query = useQuery({ ...recordingStatusQuery(client, broadcastId, owner), refetchOnMount: true });
  const deletion = deleteRecordingMutation(client, broadcastId, owner);
  const { mutate } = useMutation(deletion);
  const { mutationKey } = deletion;
  /** 이 방송자가 보낸 삭제들. 진행 중이면 'pending', 성공했으면 null이다. */
  const attempts = useMutationState({
    filters: { mutationKey, exact: true },
    select: ({ state }) => (state.status === 'error' ? classifyDeleteFailure(state.error) : state.status === 'pending' ? 'pending' : null),
  });
  const deleting = attempts.includes('pending');
  const latest = attempts.at(-1) ?? null;
  const refusal: Refusal | null = latest === 'pending' || latest === 'unknown' || latest === 'canceled' ? null : latest;

  const deleted = query.data?.status === 'DELETED';
  /** 지금 화면에 상태로 보일 값. 조회에 실패하면 이전 상태를 보이지 않는다. 삭제됨은 되돌아가지 않으므로 남긴다. */
  const recording = query.isError && !deleted ? undefined : query.data;
  const canDelete = recording != null && !deleted && !query.isFetching && !deleting && !FINAL_REFUSALS.includes(refusal);

  return {
    /** undefined는 모름, null은 녹화 없음이다. */
    recording,
    deleted,
    checking: query.isFetching,
    failed: query.isError && !deleted && !query.isFetching,
    deleting,
    /** 결과를 모르는 삭제가 남아 있다. */
    unsettled: attempts.includes('unknown') && !deleted && recording !== null,
    refusal: deleted ? null : refusal,
    canDelete,
    remove: () => {
      // 화면이 다시 그려지기 전의 두 번째 실행은 Mutation 캐시가 막는다
      if (canDelete && queryClient.isMutating({ mutationKey, exact: true }) === 0) mutate(recording.recordingId);
    },
    check: () => {
      forgetDeletions(queryClient, broadcastId, owner);
      void query.refetch();
    },
  };
}
