import { isApiError } from '../../shared/api/apiError';
import { isSessionStoreUnavailable } from '../../shared/api/authErrorCodes';
import { classifyFormFailure } from '../../shared/api/formFailure';
import { ApiRequestError } from '../../shared/api/requestOptions';

/**
 * 모든 기기 로그아웃 실패의 의미(FE-D076).
 * - retry: 서버에 반영되지 않은 것이 확정된 실패. 인증 상태를 유지하고 다시 시도하도록 안내한다.
 * - unknown: 처리 결과 불명. 인증 상태를 유지하고 안내만 한다. 자동 재요청·자동 확인·로그아웃 알림·Refresh 결과 불명
 *   표시를 만들지 않는다(FE-D076 (3)). FE-D048 (4)의 Refresh 결과 불명과는 다르다.
 * - silent: 취소. 401 뒤 인증이 끝났으면(Refresh 401·403, 재인증 필요) 세대가 바뀌어 공통 Client가 취소로 끝내고,
 *   상태와 안내는 Provider가 FE-D047~FE-D049대로 정한다. 인증이 유지되면 401 실패가 그대로 와서 retry다.
 * - mismatch: 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`. 화면이 확인한 회원과 요청 쿠키의 회원이 다르다고 서버가 확정했다.
 *   서버는 아무것도 바꾸지 않았고, 화면은 재인증 필요로 전환한다(FE-D080 (2), member MB-D048).
 */
export type LogoutAllOutcome = 'retry' | 'unknown' | 'silent' | 'mismatch';

/** 예상 memberId 불일치 오류 코드(member MB-D048, BE-14 #61). 회원 탈퇴 분류도 쓴다(FE-D082). */
export const MEMBER_EXPECTED_MEMBER_MISMATCH = 'MEMBER_EXPECTED_MEMBER_MISMATCH';

export function classifyLogoutAllFailure(error: unknown): LogoutAllOutcome {
  // 요청을 만들기 전에 잡힌 호출 오류는 보내지 않은 것이다.
  if (error instanceof ApiRequestError) return 'retry';
  if (!isApiError(error)) return 'unknown';
  const { failure, beforeSend } = error;
  if (failure.kind === 'session-renewed') return 'retry';
  const form = classifyFormFailure(failure);
  if (form.kind === 'silent') return 'silent';
  // 보내기 전에 끝난 실패는 상태 코드와 관계없이 반영 안 됨이다(FE-D061 (4)의 beforeSend). CSRF 토큰 발급(`GET /csrf`)의
  // 500·503도 이 경우라 revoke-all은 서버에 가지 않았다(CodeRabbit CR-1).
  if (beforeSend) return 'retry';
  switch (form.kind) {
    case 'csrf-retry':
    case 'csrf-unavailable':
    case 'too-many':
      return 'retry';
    case 'transport':
      // 보낸 뒤의 network·timeout과 예상 밖 2xx는 서버 반영 여부를 모른다.
      return 'unknown';
    case 'unavailable':
      // 계약의 503은 세션 저장소 장애뿐이고 그때 서버는 아무것도 폐기하지 않는다(MB-D039). 그 밖의 503은 결과를 모른다.
      return isSessionStoreUnavailable(failure) ? 'retry' : 'unknown';
    case 'rejected':
      if (form.status === 409 && form.code === MEMBER_EXPECTED_MEMBER_MISMATCH) return 'mismatch';
      // 5xx는 서버 처리 결과를 확인하지 못한 것으로 본다. 4xx(401·400·그 밖의 409 포함)는 처리하지 않은 것이다.
      return form.status >= 500 ? 'unknown' : 'retry';
  }
}
