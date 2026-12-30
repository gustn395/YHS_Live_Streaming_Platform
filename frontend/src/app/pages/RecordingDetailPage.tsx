import { useQuery } from '@tanstack/react-query';
import { Link, Navigate, useLocation, useParams } from 'react-router';
import { isRecordingMissing } from '../../features/recording/recordingApi';
import { RecordingInfo } from '../../features/recording/RecordingInfo';
import { listPathFromState, readRecordingId } from '../../features/recording/recordingPaths';
import { recordingDetailQuery } from '../../features/recording/recordingQueries';
import { RECORDING_TEXT } from '../../features/recording/recordingText';
import { ReplayPlayer } from '../../features/recording/ReplayPlayer';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';

/** 공개 다시보기 상세(FE-D247, FE-D248). 인증 초기화를 기다리지 않는다. 다른 다시보기로 바뀌면 key로 새로 마운트한다. */
export function RecordingDetailPage() {
  const { id: raw } = useParams();
  const location = useLocation();
  const result = readRecordingId(raw);
  if (result.kind === 'normalize') return <Navigate replace to={`/recordings/${result.id}`} state={location.state as unknown} />;
  return (
    <main className={styles.page}>
      <p>
        <Link to={listPathFromState(location.state)}>{RECORDING_TEXT.backToList}</Link>
      </p>
      {result.kind === 'valid' ? <DetailSection key={result.id} id={result.id} /> : <p role="alert">{RECORDING_TEXT.notFound}</p>}
    </main>
  );
}

function DetailSection({ id }: { id: number }) {
  const { data, error, isFetching, refetch } = useQuery({ ...recordingDetailQuery(apiClient, id), refetchOnMount: true });
  if (isRecordingMissing(error)) return <p role="alert">{RECORDING_TEXT.notFound}</p>;
  // 다시 들어와 새로 조회하다 실패해도 받아 둔 정보로 계속 본다. 볼 수 있는지는 재생 URL 발급이 다시 판단한다
  if (data === undefined) {
    return (
      <>
        <p role="status">{isFetching ? RECORDING_TEXT.detailLoading : ''}</p>
        {error !== null && (
          <RetryableError message={RECORDING_TEXT.detailError} retryLabel={RECORDING_TEXT.retry} onRetry={() => void refetch()} className={formStyles.secondary} busy={isFetching} />
        )}
      </>
    );
  }
  return (
    <article>
      <div className={styles.header}>
        <h1>{data.title}</h1>
      </div>
      <ReplayPlayer client={apiClient} recording={data} />
      <RecordingInfo recording={data} />
    </article>
  );
}
