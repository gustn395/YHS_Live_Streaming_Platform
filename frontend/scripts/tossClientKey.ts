import type { Plugin } from 'vite';

/** 번들에 넣어도 되는 유일한 형식: Toss 결제위젯 테스트 클라이언트 키(FE-D212). */
const CLIENT_KEY = /^test_gck_[A-Za-z0-9_]+$/;
/** Toss 시크릿 키 형식의 값(테스트·라이브, 위젯·API 개별 연동). */
export const TOSS_SECRET_KEY = /(?:test|live)_g?sk_[A-Za-z0-9]/;

export type ClientKeyResult = { key: string; problem: null } | { key: null; problem: 'missing' | 'invalid' };

export function readTossClientKey(raw: string | undefined): ClientKeyResult {
  if (raw === undefined || raw === '') return { key: null, problem: 'missing' };
  if (!CLIENT_KEY.test(raw) || TOSS_SECRET_KEY.test(raw)) return { key: null, problem: 'invalid' };
  return { key: raw, problem: null };
}

/**
 * 검사를 통과한 클라이언트 키만 `__TOSS_CLIENT_KEY__`로 주입한다(FE-D212). 없거나 잘못되면 null을 넣어 후원 기능만 끄고,
 * 값은 적지 않고 변수 이름과 이유만 경고한다. 잘못 넣은 시크릿 키가 로그에 남지 않게 하려는 것이다.
 */
export function tossClientKey(raw: string | undefined): Plugin {
  const { key, problem } = readTossClientKey(raw);
  return {
    name: 'yhs:toss-client-key',
    config: () => ({ define: { __TOSS_CLIENT_KEY__: JSON.stringify(key) } }),
    configResolved(config) {
      if (problem === null) return;
      const reason = problem === 'missing' ? '비어 있다' : '결제위젯 테스트 클라이언트 키(test_gck_) 형식이 아니다';
      config.logger.warn(`FRONTEND_TOSS_CLIENT_KEY가 ${reason}. 후원 기능을 끈다.`);
    },
  };
}
