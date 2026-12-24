// @vitest-environment node
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { build, createLogger } from 'vite';
import { afterAll, describe, expect, it } from 'vitest';
import { readTossClientKey, tossClientKey } from './tossClientKey';

// FE-T115 (8): 위젯 테스트 클라이언트 키만 번들에 넣는다(FE-D212). 아래 값은 모두 형식만 맞춘 가짜다.
// 시크릿 키 형식의 문자열을 저장소에 그대로 두지 않으려고 나눠 적는다.
const VALID = 'test_gck_fake0000';
const SECRET = ['test', 'gsk', 'fake0000'].join('_');

describe('readTossClientKey', () => {
  it.each([
    [VALID, { key: VALID, problem: null }],
    [undefined, { key: null, problem: 'missing' }],
    ['', { key: null, problem: 'missing' }],
    [SECRET, { key: null, problem: 'invalid' }],
    ['live_gck_fake0000', { key: null, problem: 'invalid' }],
    ['test_ck_fake0000', { key: null, problem: 'invalid' }],
    ['test_gck_', { key: null, problem: 'invalid' }],
    [` ${VALID}`, { key: null, problem: 'invalid' }],
    [`${VALID}${SECRET}`, { key: null, problem: 'invalid' }],
    ['change_me', { key: null, problem: 'invalid' }],
  ])('%j', (raw, expected) => {
    expect(readTossClientKey(raw)).toEqual(expected);
  });
});

describe('빌드 주입', () => {
  const dirs: string[] = [];
  afterAll(() => dirs.forEach((d) => rmSync(d, { recursive: true, force: true })));

  async function bundle(raw: string | undefined) {
    const dir = mkdtempSync(join(tmpdir(), 'dn-fe01-key-'));
    dirs.push(dir);
    const entry = join(dir, 'entry.js');
    writeFileSync(entry, 'globalThis.key = __TOSS_CLIENT_KEY__;\n');
    const logs: string[] = [];
    const logger = createLogger('info');
    for (const level of ['info', 'warn', 'warnOnce', 'error'] as const) logger[level] = (message) => void logs.push(message);
    const result = await build({ root: dir, configFile: false, customLogger: logger, plugins: [tossClientKey(raw)], build: { write: false, rollupOptions: { input: entry } } });
    return { output: JSON.stringify(result), logs: logs.join('\n') };
  }

  it('올바른 키는 번들에 들어간다', async () => {
    const { output, logs } = await bundle(VALID);
    expect(output).toContain(VALID);
    expect(logs).not.toContain('FRONTEND_TOSS_CLIENT_KEY');
  }, 60_000);

  it.each([
    ['잘못된 키', SECRET],
    ['없는 키', undefined],
  ])('%s면 빌드는 성공하고 변수 이름만 경고한다. 원문은 번들과 로그에 없다', async (_, raw) => {
    const { output, logs } = await bundle(raw);
    expect(logs).toContain('FRONTEND_TOSS_CLIENT_KEY');
    expect(output).not.toContain('__TOSS_CLIENT_KEY__');
    if (raw !== undefined) expect(output + logs).not.toContain(raw);
  }, 60_000);
});
