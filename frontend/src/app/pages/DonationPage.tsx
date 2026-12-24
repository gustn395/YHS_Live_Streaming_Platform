import { useQuery } from '@tanstack/react-query';
import { Navigate, useParams } from 'react-router';
import { principalMemberId } from '../../features/auth/memberAuthApi';
import { useAuth } from '../../features/auth/useAuth';
import { isBroadcastNotFound } from '../../features/broadcast/broadcastApi';
import { broadcastDetailQuery, isDetailNotFound } from '../../features/broadcast/broadcastQueries';
import { readBroadcastId } from '../../features/broadcast/detailId';
import { TOSS_CLIENT_KEY } from '../../features/donation/donationConfig';
import { DonationScreen } from '../../features/donation/DonationScreen';
import { DONATION_TEXT } from '../../features/donation/donationText';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { RetryableError } from '../../shared/ui/RetryableError';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';
import { donationSubject, useDonationFlow } from './donationFlowState';

/** 후원 화면 `/app/broadcasts/:id/donation`(FE-D206). RequireAuth 아래에 둔다. 작은 창이라 공통 Header를 두지 않는다. */
export function DonationPage() {
  const { id: raw } = useParams();
  const { state } = useAuth();
  const result = readBroadcastId(raw);
  const memberId = state.status === 'authenticated' ? principalMemberId(state.principal) : null;

  if (result.kind === 'normalize') return <Navigate replace to={`/app/broadcasts/${result.id}/donation`} />;
  return (
    <main className={styles.page}>
      <h1>{DONATION_TEXT.title}</h1>
      {TOSS_CLIENT_KEY === null ? (
        <p role="alert">{DONATION_TEXT.disabled}</p>
      ) : result.kind === 'invalid' || memberId === null ? (
        <p role="alert">{DONATION_TEXT.broadcastNotFound}</p>
      ) : (
        // 회원이나 인증 세대가 바뀌면 새로 마운트해 주문과 키를 버린다(FE-D208 (4))
        <DonationSection key={`${result.id}:${donationSubject(state.epoch, memberId)}`} id={result.id} epoch={state.epoch} memberId={memberId} clientKey={TOSS_CLIENT_KEY} />
      )}
    </main>
  );
}

/**
 * 들어올 때 방송 상태와 본인 방송 여부를 한 번 확인한다(FE-D207 (2)). 안내용이고 최종 판정은 주문 생성이다. 결제 중에 화면이 바뀌지
 * 않도록 반복해서 조회하지 않는다.
 */
function DonationSection({ id, epoch, memberId, clientKey }: { id: number; epoch: number; memberId: number; clientKey: string }) {
  const { reportSessionEnd } = useAuth();
  const { carried } = useDonationFlow();
  const { data, error, isFetchedAfterMount, isFetching, refetch } = useQuery({ ...broadcastDetailQuery(apiClient, id), refetchOnMount: 'always' });
  const failure = (message: string, retryLabel: string) => (
    <RetryableError message={message} retryLabel={retryLabel} onRetry={() => void refetch()} className={formStyles.secondary} busy={isFetching} />
  );

  if (!isFetchedAfterMount) return <p role="status">{DONATION_TEXT.loading}</p>;
  if (isBroadcastNotFound(error) || (error === null && isDetailNotFound(data))) return <p role="alert">{DONATION_TEXT.broadcastNotFound}</p>;
  if (error !== null || data === undefined || isDetailNotFound(data)) return failure(DONATION_TEXT.loadError, DONATION_TEXT.retry);
  if (data.ownerId === memberId) return <p role="alert">{DONATION_TEXT.failure.self}</p>;
  if (data.status !== 'LIVE') return failure(DONATION_TEXT.failure.notLive, DONATION_TEXT.recheck);
  return (
    <>
      <p>{data.title}</p>
      <DonationScreen
        client={apiClient}
        clientKey={clientKey}
        broadcastId={id}
        memberId={memberId}
        draft={carried !== null && carried.subject === donationSubject(epoch, memberId) && carried.broadcastId === id ? carried : null}
        onMemberMismatch={() => reportSessionEnd(epoch, 'reauthRequired')}
      />
    </>
  );
}
