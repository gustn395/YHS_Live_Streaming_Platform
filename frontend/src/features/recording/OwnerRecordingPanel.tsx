import type { UseQueryResult } from '@tanstack/react-query';
import { useId, useRef, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { BROADCAST_TIME_FORMAT } from '../broadcast';
import type { RecordingPage } from './recordingApi';
import type { RecordingOwner } from './recordingQueries';
import { OWNER_TEXT, REPLAY_LINK_TEXT } from './recordingText';
import styles from './Recording.module.css';
import { ReplayAnchor } from './ReplayAnchor';
import { useOwnerRecording } from './useOwnerRecording';

const focusOnMount = (element: HTMLElement | null) => element?.focus();

/** 방송자의 녹화 관리(FE-D258~FE-D262). 최종 상태와 중지 이유를 따로 보이고, 공개 링크는 상태와 어긋나지 않을 때만 보인다. */
export function OwnerRecordingPanel({
  client,
  broadcastId,
  owner,
  links,
}: {
  client: ApiClient;
  broadcastId: number;
  owner: RecordingOwner;
  links: UseQueryResult<RecordingPage>;
}) {
  const view = useOwnerRecording(client, broadcastId, owner);
  const { recording, unsettled } = view;
  const [confirming, setConfirming] = useState(false);
  const questionId = useId();
  const deleteRef = useRef<HTMLButtonElement>(null);
  const checkRef = useRef<HTMLButtonElement>(null);
  const busy = view.checking || links.isFetching || view.deleting;

  // 상태를 조회하지 못했으면 공개 조회 결과를 따른다. 그 조회도 실패했으면 이전 링크를 보이지 않는다(FE-D260 (3))
  const published = recording?.status === 'PUBLISHED';
  const usesLink = published || (view.failed && !links.isError);
  const link = usesLink ? links.data?.items[0] : undefined;
  const linkText = links.isError ? REPLAY_LINK_TEXT.error : published ? OWNER_TEXT.linkMissing : REPLAY_LINK_TEXT.empty;
  const showLinkText = !links.isFetching && !view.deleted && (links.isError || (usesLink && link === undefined));

  const check = () => {
    if (busy) return;
    setConfirming(false);
    view.check();
    void links.refetch();
  };
  const confirm = () => {
    setConfirming(false);
    checkRef.current?.focus();
    view.remove();
  };
  const cancel = () => {
    setConfirming(false);
    deleteRef.current?.focus();
  };

  return (
    <div className={styles.owner}>
      <div role="status">
        {recording != null && <p>{OWNER_TEXT.status[recording.status]}</p>}
        {recording === null && <p>{OWNER_TEXT.none}</p>}
        {recording?.stopReason != null && !view.deleted && <p>{OWNER_TEXT.stopReason[recording.stopReason]}</p>}
        {recording?.holdReason != null && <p>{OWNER_TEXT.holdReason[recording.holdReason]}</p>}
        {view.checking && <p>{OWNER_TEXT.loading}</p>}
        {view.deleting && <p>{OWNER_TEXT.deleting}</p>}
        {view.failed && <p>{OWNER_TEXT.error}</p>}
        {unsettled && !view.checking && !view.deleting && <p>{view.failed ? OWNER_TEXT.unverified : OWNER_TEXT.unsettled}</p>}
        {view.refusal !== null && <p>{OWNER_TEXT.refused[view.refusal]}</p>}
        {showLinkText && <p>{linkText}</p>}
      </div>
      {recording?.expiresAt != null && (published || recording.status === 'EXPIRED') && (
        <p className={styles.meta}>
          {OWNER_TEXT.expiresAt} <time dateTime={recording.expiresAt}>{BROADCAST_TIME_FORMAT.format(new Date(recording.expiresAt))}</time>
        </p>
      )}
      {link !== undefined && <ReplayAnchor id={link.id} />}
      <div className={styles.controls}>
        <button ref={checkRef} type="button" className={formStyles.secondary} aria-disabled={busy} onClick={check}>
          {REPLAY_LINK_TEXT.check}
        </button>
        {view.canDelete && (
          <button
            ref={deleteRef}
            type="button"
            className={`${formStyles.secondary} ${styles.danger}`}
            aria-expanded={confirming}
            onClick={() => setConfirming(!confirming)}
          >
            {OWNER_TEXT.delete}
          </button>
        )}
      </div>
      {view.canDelete && confirming && (
        <div role="group" aria-label={OWNER_TEXT.confirmLabel} aria-describedby={questionId} className={styles.confirm}>
          <p id={questionId}>{OWNER_TEXT.confirm}</p>
          <div className={styles.controls}>
            <button type="button" className={`${formStyles.secondary} ${styles.danger}`} onClick={confirm}>
              {OWNER_TEXT.yes}
            </button>
            <button ref={focusOnMount} type="button" className={formStyles.secondary} onClick={cancel}>
              {OWNER_TEXT.no}
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
