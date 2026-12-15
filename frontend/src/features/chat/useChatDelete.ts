import { useCallback, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { isCsrfInvalid } from '../../shared/api/authErrorCodes';
import { deleteChatMessage } from './chatApi';
import { CHAT_TEXT } from './chatText';

export interface ChatDelete {
  /** 확인을 받는 중인 메시지. */
  confirming: number | null;
  /** 요청이 끝나지 않은 메시지. */
  deleting: ReadonlySet<number>;
  failure: { messageId: number; text: string } | null;
  ask: (messageId: number) => void;
  cancel: () => void;
  confirm: (messageId: number) => void;
}

/** 안내할 실패 문구. 인증 전환으로 취소된 요청은 안내하지 않는다. */
function failureText(error: unknown): string | null {
  if (!isApiError(error)) return CHAT_TEXT.deleteFailed;
  const { failure } = error;
  if (failure.kind === 'canceled') return null;
  if (failure.kind === 'session-renewed') return CHAT_TEXT.deleteAgain;
  if (failure.kind === 'http' && failure.status === 404) return CHAT_TEXT.deleteNoBroadcast;
  if (failure.kind === 'http' && failure.status === 403 && !isCsrfInvalid(failure)) return CHAT_TEXT.deleteForbidden;
  return CHAT_TEXT.deleteFailed;
}

/**
 * 메시지 삭제 조작(FE-D160 (1)·(2)). 목록에서 없애는 일은 삭제 알림과 같은 onDeleted가 한다.
 * subject(인증 세대와 회원)가 바뀌면 이전 회원의 확인·진행·실패 표시를 버린다.
 */
export function useChatDelete(client: ApiClient, broadcastId: number, subject: string, onDeleted: (messageId: number) => void): ChatDelete {
  const [confirming, setConfirming] = useState<number | null>(null);
  const [deleting, setDeleting] = useState<ReadonlySet<number>>(new Set());
  const [failure, setFailure] = useState<ChatDelete['failure']>(null);
  const [shownSubject, setShownSubject] = useState(subject);
  if (shownSubject !== subject) {
    setShownSubject(subject);
    setConfirming(null);
    setDeleting(new Set());
    setFailure(null);
  }

  const cancel = useCallback(() => setConfirming(null), []);
  const confirm = useCallback(
    (messageId: number) => {
      setConfirming(null);
      setFailure(null);
      setDeleting((current) => new Set(current).add(messageId));
      const finish = () => setDeleting((current) => new Set([...current].filter((id) => id !== messageId)));
      deleteChatMessage(client, broadcastId, messageId).then(
        () => {
          finish();
          onDeleted(messageId);
        },
        (error: unknown) => {
          finish();
          const text = failureText(error);
          if (text !== null) setFailure({ messageId, text });
        },
      );
    },
    [client, broadcastId, onDeleted],
  );

  return { confirming, deleting, failure, ask: setConfirming, cancel, confirm };
}
