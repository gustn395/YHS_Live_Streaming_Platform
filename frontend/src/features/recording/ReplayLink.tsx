import { useQuery, useQueryClient } from '@tanstack/react-query';
import { useEffect, useId } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { principalMemberId, useAuth } from '../auth';
import { OwnerRecordingPanel } from './OwnerRecordingPanel';
import { broadcastRecordingsQuery, forgetDeletions } from './recordingQueries';
import { REPLAY_LINK_TEXT } from './recordingText';
import { ReplayAnchor } from './ReplayAnchor';

/**
 * 종료된 방송 상세의 다시보기 진입점(FE-D247 (2)~(4)). ENDED일 때만 둔다. 나타날 때 한 번 조회하고 그 뒤에는 사용자가 다시 확인한다.
 * 방송자에게는 녹화 관리를 함께 보인다(FE-D258). 실패는 방송 없음을 포함해 이 영역 안에서만 알린다.
 */
export function ReplayLink({ client, broadcastId, ownerId }: { client: ApiClient; broadcastId: number; ownerId: number }) {
  const headingId = useId();
  const { state } = useAuth();
  const links = useQuery({ ...broadcastRecordingsQuery(client, broadcastId), refetchOnMount: true });
  const { data, isError, isFetching, refetch } = links;
  const recording = data?.items[0];
  const text = isFetching ? REPLAY_LINK_TEXT.loading : isError ? REPLAY_LINK_TEXT.error : REPLAY_LINK_TEXT.empty;
  const memberId = state.status === 'authenticated' ? principalMemberId(state.principal) : null;
  const isOwner = memberId === ownerId;
  const { epoch } = state;
  const queryClient = useQueryClient();
  // 들어올 때와 회원·인증 세대가 바뀔 때 이전 삭제 기록을 지운다(FE-D262). 방송자가 아닌 방송에서도 이 회원의 끝나지 않은 삭제는 남긴다
  useEffect(() => forgetDeletions(queryClient, memberId === null ? null : { epoch, memberId }), [queryClient, broadcastId, epoch, memberId]);
  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{REPLAY_LINK_TEXT.heading}</h2>
      {isOwner ? (
        <OwnerRecordingPanel
          key={`${broadcastId}:${epoch}:${ownerId}`}
          client={client}
          broadcastId={broadcastId}
          owner={{ epoch, memberId: ownerId }}
          links={links}
        />
      ) : recording !== undefined ? (
        <ReplayAnchor id={recording.id} />
      ) : (
        <>
          <p role="status">{text}</p>
          <button type="button" className={formStyles.secondary} aria-disabled={isFetching} onClick={() => !isFetching && void refetch()}>
            {REPLAY_LINK_TEXT.check}
          </button>
        </>
      )}
    </section>
  );
}
