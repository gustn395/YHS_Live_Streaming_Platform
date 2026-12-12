import { useCallback, useState } from 'react';
import { Navigate, useParams } from 'react-router';
import { principalMemberId } from '../../features/auth/memberAuthApi';
import { useAuth } from '../../features/auth/useAuth';
import { BROADCAST_DETAIL_TEXT } from '../../features/broadcast/broadcastText';
import { readBroadcastId } from '../../features/broadcast/detailId';
import { useBroadcastDetail } from '../../features/broadcast/useBroadcastDetail';
import { Studio } from '../../features/streaming/Studio';
import { STUDIO_TEXT } from '../../features/streaming/studioText';
import { apiClient } from '../apiClient';
import styles from './BroadcastListPage.module.css';

/**
 * 방송 스튜디오 `/app/broadcasts/:id/studio`(FE-D113, FE-D129). RequireAuth 아래에 둔다. 소유자·상태 확인은 안내용이고 최종 판정은
 * Backend의 송출 준비 API가 한다. 방송이 바뀌면 key로 새로 마운트해 이전 방송의 캡처와 연결을 남기지 않는다.
 */
export function StudioPage() {
  const { id: raw } = useParams();
  const result = readBroadcastId(raw);

  if (result.kind === 'normalize') return <Navigate replace to={`/app/broadcasts/${result.id}/studio`} />;
  return (
    <main className={styles.page}>
      <p>
        {/* 관리 화면은 JSP 문서라 router Link가 아니라 문서 이동이다(FE-D099) */}
        <a href="/manage/broadcasts">{STUDIO_TEXT.manage}</a>
      </p>
      {result.kind === 'valid' ? <StudioSection key={result.id} id={result.id} /> : <p role="alert">{BROADCAST_DETAIL_TEXT.notFound}</p>}
    </main>
  );
}

function StudioSection({ id }: { id: number }) {
  const { state } = useAuth();
  // 캡처하는 동안에는 탭이 가려지거나 조회가 실패해도 방송 종료를 알아야 한다(FE-D118).
  const [active, setActive] = useState(false);
  const { view, busy, refresh, checkStatus } = useBroadcastDetail(apiClient, id, { keepPolling: active });
  // 종료 실패 뒤 확인은 진행 중이던 조회가 실패해도 1회 한다(FE-D132 (4))
  const checkAfterEndFailure = useCallback(() => checkStatus({ keepOnFailure: true }), [checkStatus]);
  // READY·INTERRUPTED는 들어올 때만 확인한다(FE-D129). 송출을 시작해 LIVE가 되어도 화면을 닫지 않는다.
  const [entered, setEntered] = useState(false);
  const memberId = state.status === 'authenticated' ? principalMemberId(state.principal) : null;

  const retry = (
    <button type="button" aria-disabled={busy} onClick={() => !busy && refresh()}>
      {BROADCAST_DETAIL_TEXT.retry}
    </button>
  );

  switch (view.kind) {
    case 'loading':
      return <p role="status">{BROADCAST_DETAIL_TEXT.loading}</p>;
    case 'notFound':
      return <p role="alert">{BROADCAST_DETAIL_TEXT.notFound}</p>;
    case 'error':
      return (
        <div role="alert">
          <p>{BROADCAST_DETAIL_TEXT.loadError}</p>
          {retry}
        </div>
      );
    case 'loaded': {
      const { broadcast, stale } = view;
      const staleAlert = stale && (
        <div role="alert">
          <p>{BROADCAST_DETAIL_TEXT.staleWarning}</p>
          {retry}
        </div>
      );
      if (memberId === null || broadcast.ownerId !== memberId) return <p role="alert">{STUDIO_TEXT.notOwner}</p>;
      if (!entered) {
        // LIVE는 다른 화면의 송출이 끊겨 INTERRUPTED가 될 때까지 안내와 상태 조회만 한다
        if (broadcast.status === 'LIVE') {
          return (
            <>
              <p role="status">{STUDIO_TEXT.liveWaiting}</p>
              {staleAlert}
            </>
          );
        }
        if (broadcast.status !== 'READY' && broadcast.status !== 'INTERRUPTED') return <p role="alert">{STUDIO_TEXT.notReady}</p>;
        setEntered(true);
      }
      return (
        <>
          <h1>{broadcast.title}</h1>
          {staleAlert}
          <Studio client={apiClient} broadcast={broadcast} onActiveChange={setActive} autoRefresh={!stale || active} onCheckStatus={checkAfterEndFailure} />
        </>
      );
    }
  }
}
