import { describe, expect, it } from 'vitest';
import { ApiError, type ApiFailure } from '../../shared/api/apiError';
import { classifyWriteFailure } from './commentWriteOutcome';

describe('classifyWriteFailure (FE-D184 (2))', () => {
  const http = (status: number, code?: string): ApiFailure => ({ kind: 'http', status, problem: code === undefined ? null : { code, fieldErrors: [] } });

  it.each<[ApiFailure]>([
    [{ kind: 'timeout' }],
    [{ kind: 'network' }],
    [{ kind: 'invalid-response', status: 201 }],
    [http(500, 'COMMON_INTERNAL_ERROR')],
    [http(502)],
    [http(503)],
    [http(503, 'COMMON_RATE_LIMIT_UNAVAILABLE')],
    [http(408)],
    [http(429)],
    [http(403)],
    [http(409, 'OTHER_CONFLICT')],
  ])('저장되지 않았음을 보장할 수 없는 %j는 결과 불명이다', (failure) => {
    expect(classifyWriteFailure(new ApiError(failure))).toBe('unknown');
  });

  it.each<[ApiFailure, string]>([
    [http(400, 'COMMON_INVALID_INPUT'), 'invalid'],
    [http(400, 'COMMON_BAD_REQUEST'), 'notSaved'],
    [http(401, 'AUTH_UNAUTHENTICATED'), 'notSaved'],
    [http(403, 'AUTH_CSRF_INVALID'), 'notSaved'],
    [http(403, 'AUTH_ACCESS_DENIED'), 'forbidden'],
    [http(404, 'BROADCAST_NOT_FOUND'), 'broadcastGone'],
    [http(404, 'COMMENT_NOT_FOUND'), 'commentGone'],
    [http(409, 'COMMENT_CHANGE_CONFLICT'), 'conflict'],
    [http(409, 'MEMBER_EXPECTED_MEMBER_MISMATCH'), 'memberMismatch'],
    [http(503, 'AUTH_SESSION_STORE_UNAVAILABLE'), 'notSaved'],
    [{ kind: 'session-renewed' }, 'renewed'],
    [{ kind: 'canceled' }, 'canceled'],
  ])('%j는 %s다', (failure, expected) => {
    expect(classifyWriteFailure(new ApiError(failure))).toBe(expected);
  });

  it('보내기 전에 끝난 실패는 저장되지 않았고, 쿠키를 쓸 수 없으면 따로 구분한다', () => {
    expect(classifyWriteFailure(new ApiError({ kind: 'timeout' }, { beforeSend: true }))).toBe('notSaved');
    expect(classifyWriteFailure(new ApiError({ kind: 'http', status: 500, problem: null }, { beforeSend: true }))).toBe('notSaved');
    expect(classifyWriteFailure(new ApiError({ kind: 'csrf-unavailable' }, { beforeSend: true }))).toBe('cookieBlocked');
  });

  it.each([
    [['expectedMemberId'], 'notSaved'],
    [['content'], 'invalid'],
    [['expectedMemberId', 'content'], 'invalid'],
  ])('COMMON_INVALID_INPUT의 오류 필드가 %j면 %s다(FE-D189 (4))', (fields, expected) => {
    const problem = { code: 'COMMON_INVALID_INPUT', fieldErrors: fields.map((field) => ({ field, message: '오류' })) };
    expect(classifyWriteFailure(new ApiError({ kind: 'http', status: 400, problem }))).toBe(expected);
  });

  it('알 수 없는 오류도 결과 불명이다', () => {
    expect(classifyWriteFailure(new Error('x'))).toBe('unknown');
  });
});
