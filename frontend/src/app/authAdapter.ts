import { createMemberAuthAdapter } from '../features/auth/memberAuthAdapter';
import { apiClient } from './apiClient';

/**
 * 운영 인증 어댑터를 조립한다(FE-D045). 앱 단일 API Client와 브라우저의 Web Locks·BroadcastChannel을 쓴다.
 * Web Locks가 없는 브라우저는 FE-D046 (5)의 미지원 환경 규칙(Refresh 없음)으로 동작한다.
 */
export function createAppAuthAdapter() {
  const locks = typeof navigator !== 'undefined' && 'locks' in navigator ? navigator.locks : undefined;
  return createMemberAuthAdapter({ client: apiClient, locks });
}
