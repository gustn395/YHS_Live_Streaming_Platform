/**
 * 실제 녹화가 공개되고 지워질 때까지 기다리는 판정(실미디어 E2E, FE-D265·FE-D266). 처리는 수십 초 간격의 여러 단계라 고정 시간 대신
 * 상한을 두고 상태를 본다.
 */
export interface RecordingState {
  status: string;
  stopReason: string | null;
  holdReason: string | null;
}

const INTERVAL_MS = 2_000;
/** 진단 조회의 상한. 멈춘 docker가 원래 실패의 보고를 막지 않게 한다. */
const DIAGNOSE_LIMIT_MS = 5_000;
const sleep = (ms: number) => new Promise<void>((resolve) => void setTimeout(resolve, ms));
const IN_PROGRESS: readonly string[] = ['RECORDING', 'PROCESSING'];

/** 마지막 값과 다를 때만 더한다. */
function record<T>(history: T[], value: T): void {
  if (history.at(-1) !== value) history.push(value);
}

/** 내부 단계를 읽는 진단. 상한을 넘기면 신호로 취소한다. */
type Diagnose = (signal: AbortSignal) => Promise<string>;

/** 실패 문구에 붙이는 내부 단계. 진단이 실패하거나 끝나지 않아도 원래 실패를 가리지 않고, 상한까지만 늦춘다. */
async function stageOf(diagnose: Diagnose): Promise<string> {
  const limit = new AbortController();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const late = new Promise<never>((_resolve, reject) => {
    timer = setTimeout(() => {
      limit.abort();
      reject(new Error('진단 시간 초과'));
    }, DIAGNOSE_LIMIT_MS);
  });
  try {
    return await Promise.race([diagnose(limit.signal), late]);
  } catch {
    return '진단 조회 실패';
  } finally {
    clearTimeout(timer);
  }
}

/**
 * 방송자 상태 API(read)가 PUBLISHED가 될 때까지 기다리고 거친 상태를 돌려준다. 공개되지 않는 상태면 바로 실패한다. Backend가 다시 시도하는
 * FAILED도 실패로 본다. diagnose는 실패했을 때 어느 내부 단계에서 멈췄는지 알리는 데만 쓰고 판정에는 쓰지 않는다.
 */
export async function waitForPublished(read: () => Promise<RecordingState | null>, diagnose: Diagnose, limitMs: number): Promise<string[]> {
  const history: string[] = [];
  const deadline = Date.now() + limitMs;
  for (;;) {
    const state = await read().catch(async (error: unknown) => {
      throw new Error(`녹화 상태를 읽지 못했습니다: ${history.join(' → ')}, ${(error as Error).message}, 내부 단계 ${await stageOf(diagnose)}`);
    });
    record(history, state?.status ?? '없음');
    if (state?.status === 'PUBLISHED') return history;
    const stuck = state === null || IN_PROGRESS.includes(state.status);
    if (!stuck || Date.now() >= deadline) {
      const reason = stuck ? `${limitMs / 1000}초 안에 공개되지 않았습니다` : '공개되지 않는 상태입니다';
      throw new Error(`녹화가 ${reason}: ${history.join(' → ')}, 중지 이유 ${state?.stopReason ?? '없음'}, 보류 이유 ${state?.holdReason ?? '없음'}, 내부 단계 ${await stageOf(diagnose)}`);
    }
    await sleep(INTERVAL_MS);
  }
}

/**
 * 같은 서명 URL의 응답(probe, 응답이 없으면 null)이 404가 될 때까지 기다리고 거친 응답을 돌려준다. 404만 삭제로 본다: 403·5xx·무응답은
 * 객체가 없다는 근거가 아니다. 서명이 만료된 뒤의 응답도 쓰지 않는다. 주소는 오류 문구에 넣지 않는다. diagnose는 실패했을 때만 쓴다.
 */
export async function waitForObjectRemoval(probe: () => Promise<number | null>, signatureExpiresAt: number, limitMs: number, diagnose: Diagnose): Promise<(number | null)[]> {
  const history: (number | null)[] = [];
  const shown = async () => `${history.map((status) => status ?? '응답 없음').join(' → ')}, 내부 단계 ${await stageOf(diagnose)}`;
  const deadline = Date.now() + limitMs;
  for (;;) {
    const status = await probe();
    if (Date.now() >= signatureExpiresAt) throw new Error(`서명이 만료돼 객체 삭제를 확인할 수 없습니다: ${await shown()}`);
    record(history, status);
    if (status === 404) return history;
    if (Date.now() >= deadline) throw new Error(`${limitMs / 1000}초 안에 객체가 지워진 것을 확인하지 못했습니다: ${await shown()}`);
    await sleep(INTERVAL_MS);
  }
}
