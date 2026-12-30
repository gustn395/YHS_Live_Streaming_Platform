import { useQuery } from '@tanstack/react-query';
import { useId } from 'react';
import { Link } from 'react-router';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { broadcastRecordingsQuery } from './recordingQueries';
import { REPLAY_LINK_TEXT } from './recordingText';

/**
 * 종료된 방송 상세의 다시보기 진입점(FE-D247 (2)~(4)). ENDED일 때만 둔다. 나타날 때 한 번 조회하고 그 뒤에는 사용자가 다시 확인한다.
 * 실패는 방송 없음을 포함해 이 영역 안에서만 알린다.
 */
export function ReplayLink({ client, broadcastId }: { client: ApiClient; broadcastId: number }) {
  const headingId = useId();
  const { data, isError, isFetching, refetch } = useQuery({ ...broadcastRecordingsQuery(client, broadcastId), refetchOnMount: true });
  const recording = data?.items[0];
  const text = isFetching ? REPLAY_LINK_TEXT.loading : isError ? REPLAY_LINK_TEXT.error : REPLAY_LINK_TEXT.empty;
  return (
    <section aria-labelledby={headingId}>
      <h2 id={headingId}>{REPLAY_LINK_TEXT.heading}</h2>
      {recording !== undefined ? (
        <p>
          <Link to={`/recordings/${recording.id}`}>{REPLAY_LINK_TEXT.link}</Link>
        </p>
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
