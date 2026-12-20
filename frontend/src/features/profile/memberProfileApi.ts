import { MEMBER_ACCOUNT_DISABLED, MEMBER_EXPECTED_MEMBER_MISMATCH } from '../../shared/api/authErrorCodes';
import { isPositiveId } from '../../shared/api/responseGuards';
import { withSignal } from '../../shared/api/requestOptions';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';
import type { ApiFailure } from '../../shared/api/apiError';

/** Backend AccountType·AccountStatus 열거값(member MemberProfileResponse). */
const ACCOUNT_TYPES = ['LOCAL', 'GOOGLE'] as const;
const ACCOUNT_STATUSES = ['PENDING', 'ACTIVE', 'DISABLED'] as const;

export type AccountType = (typeof ACCOUNT_TYPES)[number];
export type AccountStatus = (typeof ACCOUNT_STATUSES)[number];

/** 화면에 보이는 회원 프로필(FE-D056). 서버가 원본이고 브라우저 메모리에만 둔다. */
export interface MemberProfile {
  memberId: number;
  accountType: AccountType;
  /** LOCAL만 있다. GOOGLE은 null(MB-D028). */
  username: string | null;
  email: string;
  emailVerified: boolean;
  nickname: string;
  role: string;
  accountStatus: AccountStatus;
}

/**
 * 프로필 응답 결과. memberMismatch는 응답의 memberId가 요청한 인증 주체와 다르다는 뜻이다(FE-D057 (3)).
 * 다른 필드 형식 오류에 가려지지 않도록 memberId를 먼저 비교한다.
 */
export type ProfileResult = { type: 'profile'; profile: MemberProfile } | { type: 'memberMismatch' };

const isOneOf = <T extends string>(values: readonly T[], value: unknown): value is T =>
  typeof value === 'string' && (values as readonly string[]).includes(value);

/**
 * MemberProfileResponse 계약 검사. 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다.
 * role은 비어 있지 않은 문자열만 본다(FE-D060 예외: Backend 역할 추가에 깨지지 않게, 인증 응답 파서는 그대로).
 */
export function parseProfileResponse(data: unknown, status: number, expectedMemberId: number): ProfileResult {
  if (status !== 200) throw new Error('회원 프로필 응답 상태 오류');
  if (typeof data !== 'object' || data === null) throw new Error('회원 프로필 응답 형식 오류');
  const body = data as Record<string, unknown>;
  const { memberId, accountType, username, email, emailVerified, nickname, role, accountStatus } = body;
  if (!isPositiveId(memberId)) throw new Error('memberId 형식 오류');
  if (memberId !== expectedMemberId) return { type: 'memberMismatch' };
  if (!isOneOf(ACCOUNT_TYPES, accountType)) throw new Error('accountType 형식 오류');
  const usernameValid = accountType === 'LOCAL' ? typeof username === 'string' : username === null;
  if (!usernameValid) throw new Error('username 형식 오류');
  if (typeof email !== 'string') throw new Error('email 형식 오류');
  if (typeof emailVerified !== 'boolean') throw new Error('emailVerified 형식 오류');
  if (typeof nickname !== 'string') throw new Error('nickname 형식 오류');
  if (typeof role !== 'string' || role === '') throw new Error('role 형식 오류');
  if (!isOneOf(ACCOUNT_STATUSES, accountStatus)) throw new Error('accountStatus 형식 오류');
  return {
    type: 'profile',
    profile: { memberId, accountType, username: username as string | null, email, emailVerified, nickname, role, accountStatus },
  };
}

/** 정지된 계정(MB-D028)의 403. 서버가 세션을 폐기하고 인증 쿠키를 지운 확정 응답이다. */
export const isAccountDisabled = (failure: ApiFailure): boolean =>
  failure.kind === 'http' && failure.status === 403 && failure.problem?.code === MEMBER_ACCOUNT_DISABLED;

interface ProfileRequestOptions {
  /** 요청을 시작한 인증 주체(수정은 화면이 확인한 회원)의 memberId. */
  expectedMemberId: number;
  signal?: AbortSignal;
}

/**
 * 회원 프로필 조회(`GET /api/v1/members/me`). 현재 인증에 의존하므로 session 범위다(FE-D056 (2), 401 복구는 FE-D047).
 * Backend가 회원 없음·PENDING 401과 DISABLED 403에서 인증 쿠키를 지우므로 인증 쿠키 잠금 안에서 보낸다(FE-D061).
 */
export function fetchProfile(client: ApiClient, { expectedMemberId, signal }: ProfileRequestOptions): Promise<ProfileResult> {
  return client.request(
    { method: 'get', path: '/v1/members/me', authScope: 'session', authCookieLock: true, ...withSignal(signal) },
    (data, status) => parseProfileResponse(data, status, expectedMemberId),
  );
}

/**
 * 409 `MEMBER_EXPECTED_MEMBER_MISMATCH`: 화면이 확인한 회원과 요청의 인증 주체가 다르다고 서버가 확정해 거부했다(아무것도 바꾸지 않음, FE-D200 (2)).
 * 상태와 코드가 모두 맞을 때만이다. 다른 409나 다른 상태의 같은 코드는 기존 흐름이다.
 */
export const isExpectedMemberMismatch = (failure: ApiFailure): boolean =>
  failure.kind === 'http' && failure.status === 409 && failure.problem?.code === MEMBER_EXPECTED_MEMBER_MISMATCH;

/**
 * 닉네임 수정(`PATCH /api/v1/members/me`). 본문은 닉네임 전체 값(FE-D058 (4))과 화면이 확인한 회원 ID(`expectedMemberId`, FE-D200 (1))다.
 * CSRF는 공통 Client가 잠금 안에서 붙인다(FE-D061). 응답 memberId 비교는 이 필드를 모르는 옛 Backend의 사후 탐지로 남는다(FE-D200 (3)).
 */
export function updateNickname(
  client: ApiClient,
  { nickname, expectedMemberId, signal }: ProfileRequestOptions & { nickname: string },
): Promise<ProfileResult> {
  return client.request(
    {
      method: 'patch',
      path: '/v1/members/me',
      authScope: 'session',
      authCookieLock: true,
      data: { nickname, expectedMemberId } satisfies ApiSchema<'NicknameUpdateRequest'>,
      ...withSignal(signal),
    },
    (data, status) => parseProfileResponse(data, status, expectedMemberId),
  );
}
