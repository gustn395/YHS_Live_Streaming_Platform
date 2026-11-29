import type { InitError } from './authState';

/** 초기화가 미인증이 아닌 이유로 끝났다(ApiError로 나타낼 수 없는 경우). classifyInitFailure가 그대로 initError로 쓴다. */
export class AuthInitFailure extends Error {
  override readonly name = 'AuthInitFailure';
  readonly initError: InitError;

  constructor(initError: InitError) {
    super(`인증 초기화 실패: ${initError.kind}`);
    this.initError = initError;
  }
}
