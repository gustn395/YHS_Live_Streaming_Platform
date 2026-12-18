import { isApiError } from '../../shared/api/apiError';
import { AUTH_CSRF_INVALID, AUTH_SESSION_STORE_UNAVAILABLE, AUTH_UNAUTHENTICATED, MEMBER_EXPECTED_MEMBER_MISMATCH } from '../../shared/api/authErrorCodes';

/**
 * 쓰기 실패의 뜻(FE-D184 (2)).
 * - unknown: 저장됐는지 알 수 없다
 * - notSaved·cookieBlocked·renewed: 저장되지 않았고 다시 시도할 수 있다(renewed는 인증만 갱신됨, cookieBlocked는 쿠키 차단)
 * - invalid: 서버가 본문을 거부했다. 요청 형식 오류(COMMON_BAD_REQUEST)와 expectedMemberId만의 오류는 본문 탓이 아니라 notSaved다
 * - forbidden·conflict·commentGone·broadcastGone: 서버가 거부했다
 * - memberMismatch: 작성창을 보여 준 회원과 서버가 인증한 회원이 다르다. 작성 계약에만 있다(FE-D190)
 * - canceled: 인증 세대가 바뀌어 응답을 버렸다. 서버의 저장이 취소됐다는 뜻이 아니다
 */
export type WriteFailure =
  | 'unknown'
  | 'notSaved'
  | 'cookieBlocked'
  | 'renewed'
  | 'invalid'
  | 'forbidden'
  | 'conflict'
  | 'commentGone'
  | 'broadcastGone'
  | 'memberMismatch'
  | 'canceled';

/** Backend 계약(comment module 1.4, 작성의 회원 불일치는 CM-D024. Issue #200 병합 전)이 상태를 바꾸지 않았음을 보장하는 응답 전부다. 503은 컨트롤러 전의 보안 필터가 끝낸다(G-D007). */
const REFUSALS: Readonly<Record<string, WriteFailure>> = {
  '400 COMMON_INVALID_INPUT': 'invalid',
  '400 COMMON_BAD_REQUEST': 'notSaved',
  [`401 ${AUTH_UNAUTHENTICATED}`]: 'notSaved',
  [`403 ${AUTH_CSRF_INVALID}`]: 'notSaved',
  '403 AUTH_ACCESS_DENIED': 'forbidden',
  '404 BROADCAST_NOT_FOUND': 'broadcastGone',
  '404 COMMENT_NOT_FOUND': 'commentGone',
  '409 COMMENT_CHANGE_CONFLICT': 'conflict',
  [`409 ${MEMBER_EXPECTED_MEMBER_MISMATCH}`]: 'memberMismatch',
  [`503 ${AUTH_SESSION_STORE_UNAVAILABLE}`]: 'notSaved',
};

/** 댓글 쓰기 실패를 나눈다. 계약에 없는 응답은 상태 코드와 관계없이 결과 불명이다. */
export function classifyWriteFailure(error: unknown): WriteFailure {
  if (!isApiError(error)) return 'unknown';
  const { failure, beforeSend } = error;
  if (failure.kind === 'canceled') return 'canceled';
  if (failure.kind === 'session-renewed') return 'renewed';
  if (failure.kind === 'csrf-unavailable') return 'cookieBlocked';
  if (beforeSend) return 'notSaved';
  if (failure.kind !== 'http') return 'unknown';
  const refusal = REFUSALS[`${failure.status} ${failure.problem?.code ?? ''}`] ?? 'unknown';
  // 본문 오류가 함께 오면 본문 거부로 남긴다(FE-D189 (4))
  const fields = failure.problem?.fieldErrors ?? [];
  const onlyMemberId = fields.length > 0 && fields.every(({ field }) => field === 'expectedMemberId');
  return refusal === 'invalid' && onlyMemberId ? 'notSaved' : refusal;
}
