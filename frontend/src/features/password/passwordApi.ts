import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';

/**
 * 비밀번호 API(member BE-09, MB-D033·MB-D034, member module.md API 표). 성공 상태는 엄격히 본다:
 * 재설정 요청 202, 확정·변경 204. 그 밖의 2xx는 던져서 공통 Client가 invalid-response(결과 불명)로 바꾼다.
 * 비밀번호·토큰은 원문 그대로 보내고(trim·정규화 없음) 어디에도 기록하지 않는다.
 */
const expectStatus = (expected: number) => (_data: unknown, status: number): void => {
  if (status !== expected) throw new Error('비밀번호 API 응답 상태 오류');
};


/** 재설정 요청: 공개(none) POST. 응답은 계정 유무와 관계없이 202다. 인증 쿠키를 바꾸지 않아 잠금을 쓰지 않는다(FE-D069). */
export function requestPasswordReset(client: ApiClient, { email, signal }: { email: string; signal?: AbortSignal }): Promise<void> {
  return client.request(
    { method: 'post', path: '/v1/auth/password-reset', authScope: 'none', data: { email } satisfies ApiSchema<'PasswordResetRequest'>, ...withSignal(signal) },
    expectStatus(202),
  );
}

/** 재설정 확정: 공개(none) POST. 서버의 세션만 폐기하고 응답은 인증 쿠키를 바꾸지 않는다(FE-D069). */
export function confirmPasswordReset(
  client: ApiClient,
  { token, newPassword, signal }: { token: string; newPassword: string; signal?: AbortSignal },
): Promise<void> {
  return client.request(
    { method: 'post', path: '/v1/auth/password-reset/confirm', authScope: 'none', data: { token, newPassword } satisfies ApiSchema<'PasswordResetConfirmRequest'>, ...withSignal(signal) },
    expectStatus(204),
  );
}

/**
 * 비밀번호 변경: session 범위 PUT. Backend가 401·403 DISABLED에서 인증 쿠키를 지우므로 인증 쿠키 잠금 안에서 보낸다
 * (FE-D061 (1), FE-D069). 401 복구는 공통 Client가 하고 이 요청은 다시 보내지 않는다(FE-D047).
 */
export function changePassword(
  client: ApiClient,
  { currentPassword, newPassword, signal }: { currentPassword: string; newPassword: string; signal?: AbortSignal },
): Promise<void> {
  return client.request(
    {
      method: 'put',
      path: '/v1/members/me/password',
      authScope: 'session',
      authCookieLock: true,
      data: { currentPassword, newPassword } satisfies ApiSchema<'PasswordChangeRequest'>,
      ...withSignal(signal),
    },
    expectStatus(204),
  );
}
