// @vitest-environment node
import { describe, expect, it } from 'vitest';
import { applyBroadcastState, type DockerResult, type DockerRunner } from './dbFixture';

/**
 * Broadcast 독립 E2E의 SQL Fixture 헬퍼 안전 조건(FE-D105 (2)·(3)). SQL 자체의 불변식은 실제 DB에서 E2E-18이 확인하고,
 * 여기서는 docker를 띄우지 않고 "어떤 명령을 어떤 인자로 부르는지"와 "언제 부르지 않는지"만 본다.
 */
interface Call {
  args: readonly string[];
  input: string | undefined;
}

const ONE_CONTAINER: DockerResult = { code: 0, stdout: 'abc123\n', stderr: '' };
const OK: DockerResult = { code: 0, stdout: '', stderr: '' };

function recorder(results: DockerResult[]): { run: DockerRunner; calls: Call[] } {
  const calls: Call[] = [];
  const run: DockerRunner = async (args, input) => {
    calls.push({ args, input });
    const next = results.shift();
    if (next === undefined) throw new Error('예상보다 많은 docker 호출');
    return next;
  };
  return { run, calls };
}

describe('applyBroadcastState', () => {
  it('compose 프로젝트·서비스 라벨과 실행 상태로 대상 컨테이너를 먼저 확인한다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' }, run);

    expect(calls[0]?.args).toEqual([
      'ps',
      '--filter',
      'label=com.docker.compose.project=yhs-e2e',
      '--filter',
      'label=com.docker.compose.service=postgres',
      '--filter',
      'status=running',
      '--format',
      '{{.ID}}',
    ]);
  });

  it('psql을 셸 없이 인자 배열로 부르고 값은 psql 변수로만 넘기며 SQL은 stdin으로 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'INTERRUPTED' }, run);

    const psql = calls[1];
    expect(psql?.args).toEqual([
      'compose', '-p', 'yhs-e2e', 'exec', '-T', 'postgres',
      'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
      '-v', 'broadcast_id=11', '-v', 'owner_id=7', '-v', 'target_state=INTERRUPTED',
      '-f', '-',
    ]);
    // SQL 본문은 상수다: 값이 들어가지 않고 psql의 리터럴 인용(:'변수')으로만 읽는다
    expect(psql?.input).toContain(":'broadcast_id'");
    expect(psql?.input).not.toContain('11');
  });

  it.each([
    ['0', 0],
    ['음수', -1],
    ['소수', 1.5],
    ['안전 정수 초과', Number.MAX_SAFE_INTEGER + 1],
    ['NaN', Number.NaN],
  ])('방송 ID가 양의 안전 정수가 아니면(%s) docker를 부르지 않는다', async (_label, id) => {
    const { run, calls } = recorder([]);
    await expect(applyBroadcastState({ broadcastId: id, ownerId: 7, state: 'LIVE' }, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toHaveLength(0);
  });

  it('회원 ID가 양의 안전 정수가 아니면 docker를 부르지 않는다', async () => {
    const { run, calls } = recorder([]);
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 0, state: 'LIVE' }, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toHaveLength(0);
  });

  it('허용하지 않은 상태 값이면 docker를 부르지 않는다', async () => {
    const { run, calls } = recorder([]);
    const state = "LIVE'; DROP TABLE broadcasts; --" as 'LIVE';
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state }, run)).rejects.toThrow('상태');
    expect(calls).toHaveLength(0);
  });

  it.each([
    ['없음', ''],
    ['여러 개', 'abc\ndef\n'],
  ])('E2E 전용 postgres 컨테이너가 정확히 하나가 아니면(%s) psql을 부르지 않는다', async (_label, stdout) => {
    const { run, calls } = recorder([{ code: 0, stdout, stderr: '' }]);
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'ENDED' }, run)).rejects.toThrow('yhs-e2e');
    expect(calls).toHaveLength(1);
  });

  it('psql이 실패하면(대상 행 수 불일치 등으로 롤백) stderr 요지와 함께 실패한다', async () => {
    const { run } = recorder([ONE_CONTAINER, { code: 3, stdout: '', stderr: 'ERROR:  Fixture 대상 행 수 0\n' }]);
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' }, run)).rejects.toThrow(
      /Fixture 실패.*대상 행 수 0/s,
    );
  });
});
