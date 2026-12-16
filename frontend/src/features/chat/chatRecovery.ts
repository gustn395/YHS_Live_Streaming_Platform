import type { ApiClient } from '../../shared/api/apiClient';
import { fetchChatHistory, type ChatHistoryPage } from './chatApi';

/** 복구 한도(FE-D167 (4)). 시간은 페이지마다가 아니라 복구 전체 기준이다. */
export const RECOVERY_MAX_PAGES = 10;
export const RECOVERY_LIMIT_MS = 15_000;
const PAGE_SIZE = 100;

/**
 * after부터 끝까지 이어서 조회하고 페이지마다 onPage를 부른다. 한도를 넘으면 exceeded, signal로 취소하면 cancelled로 끝나고,
 * 조회가 실패하면 던진다. 취소했어도 응답이 올 수 있으므로 끝난 뒤의 응답은 넘기지 않는다.
 */
export function recoverMissed(
  client: ApiClient,
  broadcastId: number,
  after: number,
  signal: AbortSignal,
  onPage: (after: number, page: ChatHistoryPage) => void,
): Promise<'complete' | 'exceeded' | 'cancelled'> {
  return new Promise((resolve, reject) => {
    const request = new AbortController();
    let done = false;
    const finish = (settle: () => void) => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      signal.removeEventListener('abort', onCancel);
      request.abort();
      settle();
    };
    const onCancel = () => finish(() => resolve('cancelled'));
    const timer = setTimeout(() => finish(() => resolve('exceeded')), RECOVERY_LIMIT_MS);
    signal.addEventListener('abort', onCancel);

    const load = (from: number, count: number) => {
      fetchChatHistory(client, broadcastId, { after: from, size: PAGE_SIZE }, request.signal).then(
        (page) => {
          if (done) return;
          onPage(from, page);
          if (page.nextCursor === null) finish(() => resolve('complete'));
          else if (count >= RECOVERY_MAX_PAGES) finish(() => resolve('exceeded'));
          else load(page.nextCursor, count + 1);
        },
        (error: Error) => finish(() => reject(error)),
      );
    };
    load(after, 1);
  });
}
