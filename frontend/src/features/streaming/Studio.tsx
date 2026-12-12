import { useCallback, useEffect, useMemo, useState, useSyncExternalStore } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import type { BroadcastDetail } from '../broadcast/broadcastApi';
import { createBroadcastEnding } from './broadcastEnding';
import { CameraStudio } from './CameraStudio';
import { PcStudio } from './PcStudio';
import styles from './PcStudio.module.css';
import { defaultStudioMode, type StudioMode } from './studioMode';
import { endingText, STUDIO_TEXT } from './studioText';

const MODES: [StudioMode, string][] = [
  ['screen', STUDIO_TEXT.modeScreen],
  ['camera', STUDIO_TEXT.modeCamera],
];

interface StudioProps {
  client: ApiClient;
  broadcast: BroadcastDetail;
  /** 캡처하거나 송출 중인지 알린다(FE-D118). 같은 함수를 계속 넘겨야 한다. */
  onActiveChange: (active: boolean) => void;
  /** 방송 상태를 1회 새로 조회한다(종료 실패 뒤 확인, FE-D132 (4)). */
  onCheckStatus: () => void;
}

/** 방송 방식을 고르는 스튜디오(FE-D119). 캡처를 시작한 뒤에는 모두 꺼야 바꿀 수 있다. */
export function Studio({ client, broadcast: fetched, onActiveChange, onCheckStatus }: StudioProps) {
  const [mode, setMode] = useState(defaultStudioMode);
  const [active, setActive] = useState(false);
  const handleActiveChange = useCallback(
    (next: boolean) => {
      setActive(next);
      onActiveChange(next);
    },
    [onActiveChange],
  );
  const [ending] = useState(() => createBroadcastEnding({ client, broadcastId: fetched.id }));
  const endingState = useSyncExternalStore(ending.subscribe, ending.getState);
  // 종료 API가 확정한 ENDED는 그 뒤에 도착한 이전 상세 조회 응답이 덮지 못한다(FE-D132)
  const ended = endingState.kind === 'ended';
  const broadcast = useMemo(() => (ended ? { ...fetched, status: 'ENDED' as const } : fetched), [ended, fetched]);
  // 종료가 실패하거나 응답을 잃으면 방송 상태를 1회 확인한다. ENDED·404면 상세 조회 결과로 정리된다
  useEffect(() => {
    if (endingState.kind === 'failed') onCheckStatus();
  }, [endingState, onCheckStatus]);
  const ModeStudio = mode === 'screen' ? PcStudio : CameraStudio;
  const notice = endingText(endingState);

  return (
    <>
      {broadcast.status !== 'ENDED' && (
        <fieldset className={styles.modes} disabled={active}>
          <legend>{STUDIO_TEXT.mode}</legend>
          {MODES.map(([value, label]) => (
            <label key={value}>
              <input type="radio" name="studio-mode" value={value} checked={mode === value} onChange={() => setMode(value)} /> {label}
            </label>
          ))}
          {active && <p className={styles.note}>{STUDIO_TEXT.modeLocked}</p>}
        </fieldset>
      )}
      <ModeStudio client={client} broadcast={broadcast} onActiveChange={handleActiveChange} ending={endingState} onEnd={() => void ending.end()} />
      {notice !== '' && <p role={endingState.kind === 'failed' ? 'alert' : 'status'}>{notice}</p>}
    </>
  );
}
