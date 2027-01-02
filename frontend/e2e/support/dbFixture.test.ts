// @vitest-environment node
import { EventEmitter } from 'node:events';
import { PassThrough } from 'node:stream';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { advanceBroadcastState, applyBroadcastState, insertChatHistory, insertComments, insertDonationMessage, insertPublishedRecording, insertReplayChats, MAX_FIXTURE_COMMENTS, readRecordingStage, type DockerResult, type DockerRunner } from './dbFixture';

const { spawnMock } = vi.hoisted(() => ({ spawnMock: vi.fn() }));
vi.mock('node:child_process', () => ({ spawn: spawnMock }));

/**
 * Broadcast 독립 E2E의 SQL Fixture 헬퍼 안전 조건(FE-D105 (2)·(3), FE-D108). SQL 자체의 불변식은 실제 DB에서 E2E-18이 확인하고,
 * 여기서는 docker를 띄우지 않고 "어떤 명령을 어떤 인자로 부르는지"와 "언제 부르지 않는지"만 본다.
 */
interface Call {
  args: readonly string[];
  input: string | undefined;
}

const CONTAINER_ID = '0123456789abcdef'.repeat(4);
const ONE_CONTAINER: DockerResult = { code: 0, stdout: `${CONTAINER_ID}\n`, stderr: '' };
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
      '--no-trunc',
      '--format',
      '{{.ID}}',
    ]);
  });

  it('확인한 그 컨테이너 ID로 psql 인자 배열을 넘기고 값은 psql 변수로만, SQL은 stdin으로 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'INTERRUPTED' }, run);

    const psql = calls[1];
    expect(psql?.args).toEqual([
      'exec', '-i', CONTAINER_ID,
      'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
      '-v', 'broadcast_id=11', '-v', 'owner_id=7', '-v', 'target_state=INTERRUPTED',
      '-f', '-',
    ]);
    // SQL 본문은 상수다: 값이 들어가지 않고 psql의 리터럴 인용(:'변수')으로만 읽는다
    expect(psql?.input).toContain(":'broadcast_id'");
    expect(psql?.input).not.toContain('11');
    // 마감 경과 사후 검사는 트랜잭션 시작 시각(now())이 아니라 실제 현재 시각으로 본다
    expect(psql?.input).toContain('b.reconnect_deadline_at > clock_timestamp()');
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

  it('확인한 컨테이너 ID가 docker 전체 ID 형식(16진수 64자)이 아니면 psql을 부르지 않는다', async () => {
    const { run, calls } = recorder([{ code: 0, stdout: '--privileged\n', stderr: '' }]);
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' }, run)).rejects.toThrow('컨테이너 ID');
    expect(calls).toHaveLength(1);
  });

  it('확인 뒤 그 컨테이너가 사라지거나 멈추면 다른 대상을 다시 찾지 않고 실패한다', async () => {
    const gone: DockerResult = { code: 1, stdout: '', stderr: `Error response from daemon: No such container: ${CONTAINER_ID}\n` };
    const { run, calls } = recorder([ONE_CONTAINER, gone]);
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' }, run)).rejects.toThrow(
      /Fixture 결과 불명.*No such container/s,
    );
    expect(calls).toHaveLength(2);
    expect(calls[1]?.args.slice(0, 3)).toEqual(['exec', '-i', CONTAINER_ID]);
  });

  it('psql 스크립트 오류(종료 코드 3, ON_ERROR_STOP + 한 트랜잭션)면 롤백됐다고 stderr 요지와 함께 실패한다', async () => {
    const { run } = recorder([ONE_CONTAINER, { code: 3, stdout: '', stderr: 'ERROR:  Fixture 대상 행 수 0\n' }]);
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' }, run)).rejects.toThrow(
      /Fixture 실패\(psql 오류로 롤백됨, 종료 코드 3\).*대상 행 수 0/s,
    );
  });

  it('그 밖의 실패는 커밋 여부를 알 수 없으므로 롤백이라 하지 않고 결과 불명과 E2E 스택 초기화를 안내한다', async () => {
    const { run } = recorder([ONE_CONTAINER, { code: 2, stdout: '', stderr: 'server closed the connection unexpectedly\n' }]);
    const failure = applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' }, run);
    await expect(failure).rejects.toThrow(/Fixture 결과 불명\(종료 코드 2\).*server closed.*down -v/s);
    await expect(failure).rejects.not.toThrow('롤백됨');
  });
});

// E2E-23 상태 전이(FE-D193). 이미 LIVE인 방송을 Broadcast 도메인 전이(interrupt·end)와 같은 열 규칙으로 바꾼다. SQL의 불변식·롤백은 실제 DB에서
// E2E-23과 수동 확인(regression-log)이 본다. 여기서는 부르는 명령·값 전달·입력 거부와 기존 applyBroadcastState의 계약 유지를 본다.
describe('advanceBroadcastState', () => {
  it('확인한 컨테이너에서 값은 psql 변수로만 넘기고 SQL은 상수로 stdin에 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await advanceBroadcastState({ broadcastId: 987654321, ownerId: 7, state: 'INTERRUPTED' }, run);
    expect(calls[0]?.args).toContain('label=com.docker.compose.project=yhs-e2e');
    expect(calls[1]?.args).toEqual([
      'exec', '-i', CONTAINER_ID,
      'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
      '-v', 'broadcast_id=987654321', '-v', 'owner_id=7', '-v', 'target_state=INTERRUPTED',
      '-f', '-',
    ]);
    // 값은 SQL 본문에 끼워 넣지 않는다(상태 이름은 SQL의 허용 목록 상수로만 나온다)
    expect(calls[1]?.input).toContain(":'target_state'");
    expect(calls[1]?.input).not.toContain('987654321');
  });

  it('출발 상태를 도메인 전이와 같게 제한하고, 행 수·세션 불변식이 틀리면 예외로 전체를 롤백한다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await advanceBroadcastState({ broadcastId: 11, ownerId: 7, state: 'ENDED' }, run);
    const sql = calls[1]?.input ?? '';
    // E2E-23이 거치는 전이만: INTERRUPTED는 LIVE에서만, ENDED는 INTERRUPTED에서만(도메인의 LIVE→ENDED는 쓰지 않아 열지 않는다)
    expect(sql).toContain("WHEN 'INTERRUPTED' THEN ARRAY['LIVE']");
    expect(sql).toContain("WHEN 'ENDED' THEN ARRAY['INTERRUPTED']");
    // 새 세션을 만들지 않는다: 활성 세션·세션 이력 수가 전이 전과 같아야 한다
    expect(sql).not.toContain('INSERT INTO broadcast_stream_sessions');
    expect(sql).toMatch(/IF n <> 1 THEN\s+RAISE EXCEPTION/);
    expect(sql).toMatch(/IF NOT FOUND THEN\s+RAISE EXCEPTION 'Fixture 사후 확인 실패/);
  });

  it.each([
    ['LIVE', 'LIVE'],
    ['READY', 'READY'],
    ['주입 문자열', "ENDED'; DROP TABLE broadcasts; --"],
  ])('허용하지 않은 목표 상태(%s)면 docker를 부르지 않는다', async (_label, state) => {
    const { run, calls } = recorder([]);
    await expect(advanceBroadcastState({ broadcastId: 11, ownerId: 7, state: state as 'ENDED' }, run)).rejects.toThrow('상태');
    expect(calls).toHaveLength(0);
  });

  it.each([
    ['방송 ID', { broadcastId: 0, ownerId: 7 }],
    ['회원 ID', { broadcastId: 11, ownerId: 1.5 }],
  ])('%s가 양의 안전 정수가 아니면 docker를 부르지 않는다', async (_label, ids) => {
    const { run, calls } = recorder([]);
    await expect(advanceBroadcastState({ ...ids, state: 'ENDED' }, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toHaveLength(0);
  });

  it('psql 스크립트 오류면 롤백됐다고 실패하고, 그 밖의 실패는 결과 불명으로 보고한다', async () => {
    const rolledBack = recorder([ONE_CONTAINER, { code: 3, stdout: '', stderr: 'ERROR:  Fixture 대상 행 수 0\n' }]);
    await expect(advanceBroadcastState({ broadcastId: 11, ownerId: 7, state: 'INTERRUPTED' }, rolledBack.run)).rejects.toThrow(/롤백됨.*대상 행 수 0/s);
    const unknown = recorder([ONE_CONTAINER, { code: 2, stdout: '', stderr: 'server closed\n' }]);
    await expect(advanceBroadcastState({ broadcastId: 11, ownerId: 7, state: 'ENDED' }, unknown.run)).rejects.toThrow(/결과 불명/);
  });

  it('기존 applyBroadcastState는 그대로 READY 방송만 바꾸고 새 세션 이력을 넣는다(계약 유지)', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'INTERRUPTED' }, run);
    const sql = calls[1]?.input ?? '';
    expect(sql).toContain("status = 'READY'");
    expect(sql).toContain('INSERT INTO broadcast_stream_sessions');
  });
});

// E2E-21 이전 기록 준비(FE-D153 (2)). 대상 확인·실행·실패 구분은 applyBroadcastState와 같은 경로를 쓴다.
describe('insertChatHistory', () => {
  it('확인한 컨테이너에서 값은 psql 변수로만, SQL은 상수로 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertChatHistory({ broadcastId: 11, senderId: 7, count: 35 }, run);
    expect(calls[1]?.args).toEqual([
      'exec', '-i', CONTAINER_ID,
      'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
      '-v', 'broadcast_id=11', '-v', 'sender_id=7', '-v', 'message_count=35',
      '-f', '-',
    ]);
    expect(calls[1]?.input).toContain(":'message_count'");
    expect(calls[1]?.input).not.toContain('35');
  });

  it.each([
    ['방송 ID', { broadcastId: 0, senderId: 7, count: 1 }],
    ['회원 ID', { broadcastId: 11, senderId: -1, count: 1 }],
    ['메시지 수', { broadcastId: 11, senderId: 7, count: 1.5 }],
  ])('%s가 양의 안전 정수가 아니면 docker를 부르지 않는다', async (_label, target) => {
    const { run, calls } = recorder([]);
    await expect(insertChatHistory(target, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toHaveLength(0);
  });

  it('psql 스크립트 오류면 롤백됐다고 실패한다', async () => {
    const { run } = recorder([ONE_CONTAINER, { code: 3, stdout: '', stderr: 'ERROR:  Fixture 대상 방송 없음\n' }]);
    await expect(insertChatHistory({ broadcastId: 11, senderId: 7, count: 1 }, run)).rejects.toThrow(/롤백됨.*대상 방송 없음/s);
  });
});

// E2E-22 후원 메시지 준비(FE-D234 (4)). chat_messages에만 넣고 Donation 테이블은 읽지도 쓰지도 않는다.
describe('insertDonationMessage', () => {
  const target = { broadcastId: 11, donorId: 7, amount: 5000, content: '응원' };

  it('확인한 컨테이너에서 값은 psql 변수로만, SQL은 상수로 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertDonationMessage(target, run);
    expect(calls[1]?.args).toEqual([
      'exec', '-i', CONTAINER_ID,
      'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
      '-v', 'broadcast_id=11', '-v', 'donor_id=7', '-v', 'amount=5000', '-v', 'content=응원',
      '-f', '-',
    ]);
    expect(calls[1]?.input).not.toContain('응원');
  });

  it('메시지 없는 후원은 빈 값으로 넘기고 SQL이 NULL로 저장한다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertDonationMessage({ ...target, content: null }, run);
    expect(calls[1]?.args).toContain('content=');
    expect(calls[1]?.input).toContain("NULLIF(current_setting('e2e.content'), '')");
  });

  it('쓰는 테이블은 chat_messages뿐이고 Donation 테이블을 다루지 않는다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertDonationMessage(target, run);
    const sql = calls[1]!.input!;
    expect(sql.match(/\b(?:INSERT INTO|UPDATE|DELETE FROM)\s+\w+/g)).toEqual(['INSERT INTO chat_messages']);
    expect(sql).not.toMatch(/\b(?:FROM|JOIN|INTO)\s+donation/i);
  });

  it.each([
    ['방송 ID', { ...target, broadcastId: 0 }],
    ['회원 ID', { ...target, donorId: -1 }],
    ['후원 금액', { ...target, amount: 0 }],
  ])('%s가 양의 안전 정수가 아니면 docker를 부르지 않는다', async (_label, wrong) => {
    const { run, calls } = recorder([]);
    await expect(insertDonationMessage(wrong, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toHaveLength(0);
  });

  // CH-D006: 앞뒤 공백 없는 1~300자. 빈 문자열은 메시지 없음(null)과 다르므로 받지 않는다
  it.each([[''], [' 응원'], ['가'.repeat(301)]])('저장할 수 없는 메시지면 docker를 부르지 않는다(%#)', async (content) => {
    const { run, calls } = recorder([]);
    await expect(insertDonationMessage({ ...target, content }, run)).rejects.toThrow('후원 메시지는');
    expect(calls).toHaveLength(0);
  });

  it('psql 스크립트 오류면 롤백됐다고 실패한다', async () => {
    const { run } = recorder([ONE_CONTAINER, { code: 3, stdout: '', stderr: 'ERROR:  Fixture 대상 방송 없음\n' }]);
    await expect(insertDonationMessage(target, run)).rejects.toThrow(/롤백됨.*대상 방송 없음/s);
  });
});

/** 댓글 준비(FE-D196). Chat Fixture와 같은 실행 도구·안전장치를 쓰고 SQL은 따로 둔다. */
describe('insertComments', () => {
  it('확인한 컨테이너에서 값은 psql 변수로만, SQL은 댓글 전용 상수로 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertComments({ broadcastId: 11, authorId: 7, count: 21 }, run);
    expect(calls[0]?.args).toContain('label=com.docker.compose.project=yhs-e2e');
    expect(calls[1]?.args).toEqual([
      'exec', '-i', CONTAINER_ID,
      'psql', '-X', '-q', '-1', '-v', 'ON_ERROR_STOP=1', '-U', 'yhs', '-d', 'yhs',
      '-v', 'broadcast_id=11', '-v', 'author_id=7', '-v', 'comment_count=21',
      '-f', '-',
    ]);
    const sql = calls[1]?.input ?? '';
    expect(sql).toContain(":'comment_count'");
    expect(sql).toContain('INSERT INTO comments');
    expect(sql).not.toContain('chat_messages');
    expect(sql).not.toContain('21');
  });

  it.each([
    ['방송 ID', { broadcastId: 0, authorId: 7, count: 1 }],
    ['회원 ID', { broadcastId: 11, authorId: -1, count: 1 }],
    ['댓글 수', { broadcastId: 11, authorId: 7, count: 1.5 }],
    ['댓글 수(0건)', { broadcastId: 11, authorId: 7, count: 0 }],
  ])('%s가 양의 안전 정수가 아니면 docker를 부르지 않는다', async (_label, target) => {
    const { run, calls } = recorder([]);
    await expect(insertComments(target, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toHaveLength(0);
  });

  it('댓글 수가 상한을 넘으면 docker를 부르지 않는다', async () => {
    const { run, calls } = recorder([]);
    await expect(insertComments({ broadcastId: 11, authorId: 7, count: MAX_FIXTURE_COMMENTS + 1 }, run)).rejects.toThrow(
      `${MAX_FIXTURE_COMMENTS}건 이하`,
    );
    expect(calls).toHaveLength(0);
  });

  it('상한과 같은 수는 보낸다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertComments({ broadcastId: 11, authorId: 7, count: MAX_FIXTURE_COMMENTS }, run);
    expect(calls[1]?.args).toContain(`comment_count=${MAX_FIXTURE_COMMENTS}`);
  });

  it('psql 스크립트 오류면 롤백됐다고 실패한다', async () => {
    const { run } = recorder([ONE_CONTAINER, { code: 3, stdout: '', stderr: 'ERROR:  Fixture 대상 방송에 이미 댓글이 있음\n' }]);
    await expect(insertComments({ broadcastId: 11, authorId: 7, count: 21 }, run)).rejects.toThrow(/롤백됨.*이미 댓글이 있음/s);
  });
});

/** 기본 실행기 확인용 가짜 docker 프로세스. 실제 프로세스는 띄우지 않는다. */
function fakeDocker(result: DockerResult, stdinError?: Error) {
  const child = Object.assign(new EventEmitter(), {
    stdout: new PassThrough(),
    stderr: new PassThrough(),
    stdin: Object.assign(new EventEmitter(), {
      end: () =>
        setImmediate(() => {
          if (stdinError) child.stdin.emit('error', stdinError);
          child.stdout.end(result.stdout);
          child.stderr.end(result.stderr);
          setImmediate(() => child.emit('close', result.code));
        }),
    }),
  });
  return child;
}

describe('applyBroadcastState 기본 실행기', () => {
  afterEach(() => spawnMock.mockReset());

  it('docker를 셸 없이(shell: false) 띄운다', async () => {
    spawnMock.mockReturnValueOnce(fakeDocker(ONE_CONTAINER)).mockReturnValueOnce(fakeDocker(OK));
    await applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' });
    expect(spawnMock).toHaveBeenCalledTimes(2);
    for (const [command, , options] of spawnMock.mock.calls) {
      expect(command).toBe('docker');
      expect(options).toMatchObject({ shell: false });
    }
  });

  it('SQL을 stdin으로 넘기지 못하면 docker가 0으로 끝나도 성공으로 보지 않는다', async () => {
    spawnMock
      .mockReturnValueOnce(fakeDocker(ONE_CONTAINER))
      .mockReturnValueOnce(fakeDocker(OK, Object.assign(new Error('write EPIPE'), { code: 'EPIPE' })));
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' })).rejects.toThrow(
      /Fixture 결과 불명.*EPIPE/s,
    );
  });

  it('stdin 오류가 있어도 docker가 비정상 종료하면 그 종료 코드와 stderr를 그대로 보고한다', async () => {
    spawnMock
      .mockReturnValueOnce(fakeDocker(ONE_CONTAINER))
      .mockReturnValueOnce(fakeDocker({ code: 3, stdout: '', stderr: 'ERROR:  syntax error\n' }, new Error('write EPIPE')));
    await expect(applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' })).rejects.toThrow(
      /Fixture 실패\(psql 오류로 롤백됨, 종료 코드 3\).*syntax error/s,
    );
  });
});

const TIMELINE = [
  { videoStartMs: 0, videoEndMs: 20_000, startedAfterMs: 0 },
  { videoStartMs: 20_000, videoEndMs: 40_000, startedAfterMs: 60_000 },
];

describe('insertPublishedRecording', () => {
  it('값은 psql 변수로만 넘기고 Storage에 올릴 객체 키를 돌려준다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    const { objectKey } = await insertPublishedRecording({ broadcastId: 11, ownerId: 7, durationMs: 40_000, sizeBytes: 1_234, timeline: TIMELINE }, run);

    const [, streamPathId, token] = /^recordings\/([0-9a-f]{32})\/([0-9a-f-]{36})\.mp4$/.exec(objectKey) ?? [];
    const variables = calls[1]?.args.filter((_, i, args) => args[i - 1] === '-v').slice(1);
    expect(variables).toEqual(['broadcast_id=11', 'owner_id=7', 'duration_ms=40000', 'size_bytes=1234', `stream_path_id=${streamPathId}`, `process_token=${token}`, `timeline=${JSON.stringify(TIMELINE)}`]);
    expect(calls[1]?.input).not.toContain(objectKey);
  });

  it.each([
    ['방송 ID', { broadcastId: 0 }],
    ['회원 ID', { ownerId: -1 }],
    ['영상 길이', { durationMs: 1.5 }],
    ['파일 크기', { sizeBytes: 0 }],
    ['타임라인 없음', { timeline: [] }],
    ['이어지지 않은 타임라인', { timeline: [TIMELINE[0]!, { ...TIMELINE[1]!, videoStartMs: 21_000 }] }],
    ['영상 길이와 다른 타임라인', { timeline: [TIMELINE[0]!] }],
  ])('입력이 틀리면 docker를 부르지 않는다: %s', async (_name, over) => {
    const { run, calls } = recorder([]);
    await expect(insertPublishedRecording({ broadcastId: 11, ownerId: 7, durationMs: 40_000, sizeBytes: 1, timeline: TIMELINE, ...over }, run)).rejects.toThrow('Fixture 입력 오류');
    expect(calls).toEqual([]);
  });
});

// E2E-25 다시보기의 채팅(FE-D257). 방송 시작부터의 시각을 정해 넣는다.
describe('insertReplayChats', () => {
  const messages = [
    { senderId: 7, afterMs: -5_000, content: '시작 전' },
    { senderId: 8, afterMs: 62_000, content: '응원', amount: 5_000 },
  ];

  it('값은 psql 변수로만 넘기고 chat_messages에만 넣는다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, OK]);
    await insertReplayChats({ broadcastId: 11, messages }, run);
    const variables = calls[1]?.args.filter((_, i, args) => args[i - 1] === '-v').slice(1);
    expect(variables).toEqual(['broadcast_id=11', `messages=${JSON.stringify(messages)}`]);
    const sql = calls[1]!.input!;
    expect(sql).not.toContain('응원');
    expect(sql.match(/\b(?:INSERT INTO|UPDATE|DELETE FROM)\s+\w+/g)).toEqual(['INSERT INTO chat_messages']);
  });

  it.each([
    ['방송 ID', { broadcastId: 0 }],
    ['회원 ID', { messages: [{ ...messages[0]!, senderId: 0 }] }],
    ['시각', { messages: [{ ...messages[0]!, afterMs: 1.5 }] }],
    ['금액', { messages: [{ ...messages[1]!, amount: 0 }] }],
    ['내용', { messages: [{ ...messages[0]!, content: '' }] }],
    ['메시지 없음', { messages: [] }],
  ])('입력이 틀리면 docker를 부르지 않는다: %s', async (_name, over) => {
    const { run, calls } = recorder([]);
    await expect(insertReplayChats({ broadcastId: 11, messages, ...over }, run)).rejects.toThrow('Fixture 입력 오류');
    expect(calls).toEqual([]);
  });
});

// 실미디어 E2E가 멈춘 단계를 알리는 진단 조회(FE-D265). 판정에는 쓰지 않는다.
describe('readRecordingStage', () => {
  it('읽기 전용 트랜잭션으로 그 방송의 녹화 한 건만 읽어 그대로 돌려준다', async () => {
    const { run, calls } = recorder([ONE_CONTAINER, { ...OK, stdout: '{"status":"PROCESSED"}\n' }]);
    expect(await readRecordingStage(11, run)).toBe('{"status":"PROCESSED"}');

    expect(calls[1]?.args.slice(-4)).toEqual(['-v', 'broadcast_id=11', '-f', '-']);
    const sql = calls[1]?.input ?? '';
    expect(sql.indexOf('SET TRANSACTION READ ONLY')).toBeGreaterThanOrEqual(0);
    expect(sql.indexOf('SET TRANSACTION READ ONLY')).toBeLessThan(sql.indexOf('SELECT'));
    expect(sql).not.toMatch(/\b(INSERT|UPDATE|DELETE)\b/);
    // docker를 끝내도 컨테이너 안의 조회는 남으므로 서버에서도 멈춘다
    expect(sql.indexOf("SET LOCAL statement_timeout = '5s'")).toBeGreaterThanOrEqual(0);
    expect(sql.indexOf('statement_timeout')).toBeLessThan(sql.indexOf('SELECT'));
    // 객체 키와 송출 경로를 만들 수 있는 값은 실패 출력에 남기지 않는다
    expect(sql).not.toMatch(/stream_path_id|process_token/);
  });

  it('녹화가 없으면 없다고 알린다', async () => {
    const { run } = recorder([ONE_CONTAINER, OK]);
    expect(await readRecordingStage(11, run)).toBe('녹화 행 없음');
  });

  it('취소 신호를 대상 확인과 조회의 docker 프로세스에 모두 넘긴다', async () => {
    spawnMock.mockReset().mockReturnValueOnce(fakeDocker(ONE_CONTAINER)).mockReturnValueOnce(fakeDocker(OK));
    const { signal } = new AbortController();
    await readRecordingStage(11, undefined, signal);
    expect(spawnMock.mock.calls.map((call) => (call[2] as { signal?: AbortSignal }).signal)).toEqual([signal, signal]);
  });

  it('대상을 확인하는 사이 취소되면 조회 프로세스를 띄우지 않는다', async () => {
    const limit = new AbortController();
    spawnMock.mockReset().mockImplementationOnce(() => (limit.abort(), fakeDocker(ONE_CONTAINER)));
    await expect(readRecordingStage(11, undefined, limit.signal)).rejects.toThrow();
    expect(spawnMock).toHaveBeenCalledTimes(1);
  });

  it('실행 중에 취소되면 프로세스를 실제로 끝내고 실패한다', async () => {
    const { spawn } = await vi.importActual<typeof import('node:child_process')>('node:child_process');
    let child: ReturnType<typeof spawn> | undefined;
    // docker 대신 스스로 끝나지 않는 프로세스를 같은 옵션으로 띄운다
    spawnMock.mockReset().mockImplementationOnce((_command: string, _args: string[], options: object) => (child = spawn(process.execPath, ['-e', 'setInterval(() => {}, 1000)'], options)));
    const limit = new AbortController();
    const stage = readRecordingStage(11, undefined, limit.signal);
    const closed = new Promise<unknown>((resolve) => child!.once('close', (_code, signal) => resolve(signal)));
    child!.once('spawn', () => limit.abort());
    await expect(stage).rejects.toThrow();
    expect(await closed).toBe('SIGTERM');
    expect(spawnMock).toHaveBeenCalledTimes(1);
  });

  it('취소 신호가 없는 호출은 프로세스 옵션이 그대로다', async () => {
    spawnMock.mockReset().mockReturnValueOnce(fakeDocker(ONE_CONTAINER)).mockReturnValueOnce(fakeDocker(OK));
    await applyBroadcastState({ broadcastId: 11, ownerId: 7, state: 'LIVE' });
    for (const call of spawnMock.mock.calls) expect(call[2]).toEqual({ shell: false, windowsHide: true });
  });

  it('방송 ID가 틀리면 docker를 부르지 않는다', async () => {
    const { run, calls } = recorder([]);
    await expect(readRecordingStage(0, run)).rejects.toThrow('양의 안전 정수');
    expect(calls).toEqual([]);
  });
});
