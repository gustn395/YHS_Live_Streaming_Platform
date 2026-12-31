import { RetryableError } from '../../shared/ui/RetryableError';
import { Link, Navigate, useLocation, useParams } from 'react-router';
import { BroadcastDetailBody } from '../../features/broadcast/BroadcastDetailBody';
import { BROADCAST_DETAIL_TEXT } from '../../features/broadcast/broadcastText';
import { readBroadcastId } from '../../features/broadcast/detailId';
import { listPathFromState } from '../../features/broadcast/listQuery';
import { useBroadcastDetail } from '../../features/broadcast/useBroadcastDetail';
import { ChatPanel } from '../../features/chat/ChatPanel';
import { CommentSection } from '../../features/comment/CommentSection';
import { DonationEntryLink } from '../../features/donation/DonationEntryLink';
import { DonationSection } from '../../features/donation/DonationSection';
import { MemberProfileProvider } from '../../features/profile/MemberProfileProvider';
import { ReplayLink } from '../../features/recording/ReplayLink';
import { ViewerCount } from '../../features/streaming/ViewerCount';
import { WatchPlayer } from '../../features/streaming/WatchPlayer';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';
import { loginPath } from './loginFlowState';

/**
 * 공개 방송 상세(FE-D101~FE-D104). 인증 초기화를 기다리지 않는 공개 경로다. 요청할 수 없는 id는 조회하지 않고 찾을 수 없음을 보이며,
 * 앞자리 0은 replace로 표준 표기에 맞춘다. 방송이 바뀌면 key로 새로 마운트해 이전 방송의 타이머·요청·늦은 응답을 남기지 않는다.
 */
export function BroadcastDetailPage() {
  const { id: raw } = useParams();
  const location = useLocation();
  const result = readBroadcastId(raw);

  if (result.kind === 'normalize') return <Navigate replace to={`/broadcasts/${result.id}`} state={location.state as unknown} />;

  return (
    <main className={styles.page}>
      <p>
        <Link to={listPathFromState(location.state)}>{BROADCAST_DETAIL_TEXT.backToList}</Link>
      </p>
      {result.kind === 'valid' ? <DetailSection key={result.id} id={result.id} /> : <p role="alert">{BROADCAST_DETAIL_TEXT.notFound}</p>}
    </main>
  );
}

/** 조회 중에는 요청을 겹치지 않는다. disabled 대신 aria-disabled로 눌렀던 버튼의 포커스를 지킨다(FE-D098 (1)과 같은 방식). */
function RequestButton({ busy, onClick, children }: { busy: boolean; onClick: () => void; children: string }) {
  return (
    <button type="button" className={formStyles.secondary} aria-disabled={busy} onClick={() => !busy && onClick()}>
      {children}
    </button>
  );
}

function DetailSection({ id }: { id: number }) {
  const { pathname, search, hash } = useLocation();
  const loginHref = loginPath(pathname + search + hash);
  const { view, busy, changedStatus, refresh, checking, checkStatus, confirmDeleted } = useBroadcastDetail(apiClient, id);
  const statusText =
    view.kind === 'loading'
      ? BROADCAST_DETAIL_TEXT.loading
      : changedStatus !== null
        ? BROADCAST_DETAIL_TEXT.statusChanged(BROADCAST_DETAIL_TEXT.status[changedStatus])
        : '';
  return (
    <>
      {/* live region은 미리 DOM에 두고 문구만 바꾼다. 첫 조회 중 안내와, polling으로 상태가 바뀌었을 때만 안내한다(같은 상태·남은 시간 숫자는 넣지 않음) */}
      <p role="status">{statusText}</p>
      {view.kind === 'notFound' && <p role="alert">{BROADCAST_DETAIL_TEXT.notFound}</p>}
      {view.kind === 'error' && (
        <RetryableError
          message={BROADCAST_DETAIL_TEXT.loadError}
          retryLabel={BROADCAST_DETAIL_TEXT.retry}
          onRetry={refresh}
          className={formStyles.secondary}
          busy={busy}
        />
      )}
      {view.kind === 'loaded' && (
        <article>
          <div className={styles.header}>
            <h1>{view.broadcast.title}</h1>
            <RequestButton busy={busy} onClick={refresh}>
              {BROADCAST_DETAIL_TEXT.refresh}
            </RequestButton>
          </div>
          {view.stale && (
            <RetryableError
              message={BROADCAST_DETAIL_TEXT.staleWarning}
              retryLabel={BROADCAST_DETAIL_TEXT.retry}
              onRetry={refresh}
              className={formStyles.secondary}
              busy={busy}
            />
          )}
          <WatchPlayer client={apiClient} broadcastId={id} status={view.broadcast.status} checking={checking} onConnectionLost={checkStatus} />
          {/* 다시보기는 진입점만 둔다. 종료된 방송에서만 조회하고 실패는 그 영역 안에 남는다(FE-D247). 방송자에게는 녹화 관리도 보인다(FE-D258) */}
          {view.broadcast.status === 'ENDED' && <ReplayLink client={apiClient} broadcastId={id} ownerId={view.broadcast.ownerId} />}
          {/* 시청자 수는 상세 갱신과 따로 조회한다. stale이어도 마지막 상태가 LIVE·INTERRUPTED면 계속한다(FE-D134 (4)) */}
          <ViewerCount client={apiClient} broadcastId={id} status={view.broadcast.status} />
          <DonationEntryLink broadcastId={id} ownerId={view.broadcast.ownerId} status={view.broadcast.status} />
          {/* ENDED가 아니면 구독하고 상세 갱신과 무관하게 연결을 유지한다(FE-D147, FE-D163). 채팅은 상태를 다시 볼 때만 알린다(FE-D162) */}
          {/* 로그인 상태면 이 Provider가 회원을 확인한 뒤 채팅이 연결한다(FE-D159). 실패 처리와 인증 종료도 이 Provider의 것을 그대로 쓴다 */}
          <MemberProfileProvider client={apiClient}>
            <ChatPanel
              client={apiClient}
              broadcastId={id}
              ownerId={view.broadcast.ownerId}
              status={view.broadcast.status}
              loginHref={loginHref}
              onStatusSignal={() => checkStatus({ keepOnFailure: true })}
              onBroadcastDeleted={confirmDeleted}
            />
          </MemberProfileProvider>
          <BroadcastDetailBody broadcast={view.broadcast} autoRefresh={!view.stale} />
          {/* 후원 내역도 방송 없음을 알리기만 한다(FE-D228). 상세 갱신과 따로 조회한다(FE-D226) */}
          <DonationSection client={apiClient} broadcastId={id} status={view.broadcast.status} onBroadcastNotFound={confirmDeleted} />
          {/* 댓글은 방송 없음을 알리기만 한다. 방송 삭제로 확정해 화면 전체를 끝내는 것은 이 화면이다(FE-D178) */}
          <CommentSection client={apiClient} broadcastId={id} loginHref={loginHref} onBroadcastNotFound={confirmDeleted} />
        </article>
      )}
    </>
  );
}
