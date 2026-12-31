import { isApiError } from '../../shared/api/apiError';
import { AUTH_CSRF_INVALID, AUTH_SESSION_STORE_UNAVAILABLE, AUTH_UNAUTHENTICATED } from '../../shared/api/authErrorCodes';

/**
 * 삭제 실패의 뜻(FE-D261).
 * - unknown: 삭제됐는지 알 수 없다. 이미 없는 녹화(404)도 삭제된 것인지 구분하지 않아 여기 든다
 * - canceled: 인증 세대가 바뀌어 응답을 버렸다. 서버의 삭제가 취소됐다는 뜻이 아니다
 * - 나머지: 이 요청으로는 삭제되지 않았다
 */
export type DeleteFailure = 'unknown' | 'canceled' | 'notAllowed' | 'forbidden' | 'unauthenticated' | 'notDeleted' | 'renewed' | 'cookieBlocked';

/** 삭제하지 않았음을 삭제 API 계약이 보장하는 응답 전부다. 상태 코드와 오류 코드가 모두 맞아야 한다. 503은 컨트롤러 전의 보안 필터가 끝낸다(G-D007). */
const DELETE_REFUSALS: Readonly<Record<string, DeleteFailure>> = {
  [`401 ${AUTH_UNAUTHENTICATED}`]: 'unauthenticated',
  '403 AUTH_ACCESS_DENIED': 'forbidden',
  [`403 ${AUTH_CSRF_INVALID}`]: 'notDeleted',
  '409 RECORDING_DELETE_NOT_ALLOWED': 'notAllowed',
  [`503 ${AUTH_SESSION_STORE_UNAVAILABLE}`]: 'notDeleted',
};

export function classifyDeleteFailure(error: unknown): DeleteFailure {
  if (!isApiError(error)) return 'unknown';
  const { failure, beforeSend } = error;
  if (failure.kind === 'canceled') return 'canceled';
  if (failure.kind === 'session-renewed') return 'renewed';
  if (failure.kind === 'csrf-unavailable') return 'cookieBlocked';
  if (beforeSend) return 'notDeleted';
  if (failure.kind !== 'http') return 'unknown';
  return DELETE_REFUSALS[`${failure.status} ${failure.problem?.code ?? ''}`] ?? 'unknown';
}
