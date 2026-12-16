/** 연속 실패 한도(FE-D164 (5)). 넘으면 멈추고 사용자가 다시 시작한다. */
export const MAX_FAILURES = 10;
/** 연결이 이만큼 유지돼야 실패 횟수를 되돌린다(FE-D164 (3)). */
export const STABLE_MS = 30_000;
const MAX_DELAY_MS = 30_000;

/** n번째 연속 실패 뒤의 대기(FE-D164 (1)): 1·2·4·8·16초, 이후 30초의 50~100%. */
export function retryDelay(failures: number, random: () => number = Math.random): number {
  return Math.min(1_000 * 2 ** (failures - 1), MAX_DELAY_MS) * (0.5 + random() / 2);
}

/** connecting은 첫 시도, reconnecting은 그 뒤의 대기·보류·시도, stopped는 사용자가 다시 시작해야 하는 상태다. */
export type ReconnectPhase = 'connecting' | 'reconnecting' | 'connected' | 'stopped';

/** 시도 하나가 알리는 결과. 끝난 시도가 늦게 부르면 무시한다. */
export interface AttemptEvents {
  connected: () => void;
  failed: () => void;
  /** 다시 시도해도 같은 결과인 거부. */
  denied: () => void;
}

export interface ReconnectorOptions {
  /** 시도 하나를 시작하고 정리 함수를 돌려준다. first는 이 Reconnector의 첫 시도인지다. */
  attempt: (first: boolean, events: AttemptEvents) => () => void;
  /** 지금은 다시 연결하지 않을 환경인가(숨은 탭·오프라인). */
  blocked: () => boolean;
  onPhase: (phase: ReconnectPhase) => void;
  random?: () => number;
}

export interface Reconnector {
  start: () => void;
  /** 탭 표시·온라인 상태가 바뀌었다. 여러 이벤트가 겹쳐도 보류는 한 번만 푼다. */
  environmentChanged: () => void;
  /** 사용자가 다시 연결을 눌렀다. 시도·대기 중이면 무시한다. */
  restart: () => void;
  dispose: () => void;
}

/**
 * 연결 시도의 순서만 정한다(FE-D164). 연결과 인증은 attempt가 맡는다. 진행 중인 시도와 타이머는 각각 최대 하나다.
 */
export function createReconnector({ attempt, blocked, onPhase, random }: ReconnectorOptions): Reconnector {
  let state: 'attempting' | 'connected' | 'waiting' | 'held' | 'stopped' | 'disposed' = 'stopped';
  let failures = 0;
  let cancel: (() => void) | null = null;
  /** 재시도 대기이거나, 연결된 뒤 유지 시간을 재는 중이다. */
  let timer: ReturnType<typeof setTimeout> | undefined;
  let current: object | null = null;

  const clear = () => {
    clearTimeout(timer);
    current = null;
    cancel?.();
    cancel = null;
  };

  const begin = (phase: 'connecting' | 'reconnecting') => {
    clear();
    state = 'attempting';
    onPhase(phase);
    const mine = {};
    current = mine;
    const live = (action: () => void) => () => {
      if (current === mine) action();
    };
    const stop = attempt(phase === 'connecting', {
      connected: live(() => {
        state = 'connected';
        onPhase('connected');
        timer = setTimeout(() => {
          failures = 0;
        }, STABLE_MS);
      }),
      failed: live(retry),
      denied: live(halt),
    });
    // 시작하는 중에 이미 끝났으면 바로 정리한다
    if (current === mine) cancel = stop;
    else stop();
  };

  function halt() {
    clear();
    state = 'stopped';
    onPhase('stopped');
  }

  function retry() {
    if (blocked()) {
      clear();
      state = 'held';
      onPhase('reconnecting');
      return;
    }
    failures += 1;
    if (failures >= MAX_FAILURES) {
      halt();
      return;
    }
    clear();
    state = 'waiting';
    onPhase('reconnecting');
    timer = setTimeout(() => begin('reconnecting'), retryDelay(failures, random));
  }

  return {
    start: () => begin('connecting'),
    environmentChanged() {
      if (blocked()) {
        if (state !== 'waiting') return;
        clear();
        state = 'held';
      } else if (state === 'held') {
        failures = 0;
        begin('reconnecting');
      }
    },
    restart() {
      if (state !== 'connected' && state !== 'stopped') return;
      failures = 0;
      begin('reconnecting');
    },
    dispose() {
      clear();
      state = 'disposed';
    },
  };
}
