import js from '@eslint/js';
import { defineConfig, globalIgnores } from 'eslint/config';
import reactHooks from 'eslint-plugin-react-hooks';
import reactRefresh from 'eslint-plugin-react-refresh';
import globals from 'globals';
import tseslint from 'typescript-eslint';

// 계층 규칙(FE-D005, FE-D013, frontend/AGENTS.md 5장): app → features → shared 방향만 허용한다.
// regex는 import 문자열 전체에 적용되므로 상대 경로(../../features)와 Alias(@/, ~/, src/, /)를 함께 막는다.
// 한계: 동적 import()와 간접 의존은 이 규칙이 보장하지 않는다. 운영 Mock 유입은 scripts/forbidTestModules가 막는다.
const R = {
  alias: { regex: '^(?:[@~](?:/|$)|src(?:/|$)|/)', message: 'Alias·루트 절대 경로 import 금지. 상대 경로를 쓴다.' },
  test: { regex: '(?:^|/)test(?:/|$)', message: '운영 코드는 src/test를 import하지 않는다(FE-D005).' },
  msw: { regex: '^msw(?:/|$)', message: 'MSW는 테스트에서만 쓴다(FE-D003).' },
  axios: { regex: '^axios(?:/|$)', message: 'axios는 src/shared/api 안에서만 import한다(FE-D013).' },
  features: { regex: '(?:^|/)features(?:/|$)', message: 'shared는 features를 import하지 않는다(app → features → shared).' },
  app: { regex: '(?:^|/)app(?:/|$)', message: 'shared·features는 app을 import하지 않는다(app → features → shared).' },
  // FE-D201: 다른 feature는 공개 진입점(폴더 또는 index)으로만. ../<feature>/<내부>, ./../ 접두, ../<f>/../ 재하강을 함께 잡는다.
  // ../../shared처럼 두 단계 이상 올라가는 경로는 feature 폴더 형제가 아니므로 대상이 아니다.
  featureInternal: {
    regex: '^(?:\\./)*\\.\\./(?!\\.\\.?/)[^/]+/(?!index(?:\\.tsx?)?$)',
    message: '다른 feature는 공개 진입점(index.ts)으로만 import한다(FE-D201).',
  },
  // src/features/<feature>/<내부>를 features 폴더 경유 경로로 쓰는 우회(예: ../../features/broadcast/broadcastApi).
  featureInternalViaRoot: {
    regex: '(?:^|/)features/[^/]+/(?!index(?:\\.tsx?)?$)',
    message: '다른 feature는 공개 진입점(index.ts)으로만 import한다(FE-D201).',
  },
};
const restrict = (...patterns) => ({ 'no-restricted-imports': ['error', { patterns }] });
const TESTS = ['src/**/*.test.{ts,tsx}', 'src/test/**'];

export default defineConfig([
  // OpenAPI 생성 타입은 손으로 고치지 않는 산출물이다(RF-D020, docs/api/README.md).
  globalIgnores(['dist', 'node_modules', 'src/shared/api/generated']),
  {
    files: ['**/*.{ts,tsx}'],
    extends: [js.configs.recommended, tseslint.configs.recommended, reactHooks.configs.flat['recommended-latest'], reactRefresh.configs.vite],
    languageOptions: { ecmaVersion: 2023, globals: globals.browser },
  },
  { files: ['vite.config.ts', 'scripts/**/*.ts'], languageOptions: { globals: globals.node } },
  // 로컬 E2E(FE-D039)·Streaming 실미디어 E2E(FE-D138)·RF-01 요청 횟수 측정(RF-D011): Node에서 실행하고 앱 소스(src)를 import하지 않는다(실제 화면만 조작한다).
  {
    files: ['playwright.config.ts', 'playwright.media.config.ts', 'playwright.perf.config.ts', 'e2e/**/*.ts', 'e2e-media/**/*.ts', 'e2e-perf/**/*.ts'],
    languageOptions: { globals: globals.node },
    rules: restrict(R.alias, { regex: '(?:^|/)src(?:/|$)', message: 'E2E는 앱 소스를 import하지 않는다(실제 화면만 조작).' }),
  },
  // 예외 한 파일: 채팅 E2E 테스트 번들 진입 파일은 이번 클라이언트의 공개 인터페이스를 import한다(FE-D146 (3)). 다른 e2e 파일은 그대로 막는다.
  { files: ['e2e/support/chatClientEntry.ts'], languageOptions: { globals: globals.browser }, rules: restrict(R.alias) },

  // 운영 코드 계층별 규칙. 같은 규칙은 뒤의 설정이 덮어쓰므로 영역마다 전체 목록을 준다.
  { files: ['src/main.tsx', 'src/app/**'], ignores: TESTS, rules: restrict(R.alias, R.test, R.msw, R.axios) },
  { files: ['src/features/**'], ignores: TESTS, rules: restrict(R.alias, R.test, R.msw, R.axios, R.app, R.featureInternal, R.featureInternalViaRoot) },
  { files: ['src/shared/**'], ignores: TESTS, rules: restrict(R.alias, R.test, R.msw, R.axios, R.features, R.app) },
  { files: ['src/shared/api/**'], ignores: TESTS, rules: restrict(R.alias, R.test, R.msw, R.features, R.app) },
  // 테스트는 src/test·msw를 쓸 수 있다. Alias만 막는다.
  { files: TESTS, rules: restrict(R.alias) },
]);
