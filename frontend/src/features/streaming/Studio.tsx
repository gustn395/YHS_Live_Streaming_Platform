import { useCallback, useState } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import type { BroadcastDetail } from '../broadcast/broadcastApi';
import { CameraStudio } from './CameraStudio';
import { PcStudio } from './PcStudio';
import styles from './PcStudio.module.css';
import { defaultStudioMode, type StudioMode } from './studioMode';
import { STUDIO_TEXT } from './studioText';

const MODES: [StudioMode, string][] = [
  ['screen', STUDIO_TEXT.modeScreen],
  ['camera', STUDIO_TEXT.modeCamera],
];

interface StudioProps {
  client: ApiClient;
  broadcast: BroadcastDetail;
  /** 캡처하거나 송출 중인지 알린다(FE-D118). 같은 함수를 계속 넘겨야 한다. */
  onActiveChange: (active: boolean) => void;
}

/** 방송 방식을 고르는 스튜디오(FE-D119). 캡처를 시작한 뒤에는 모두 꺼야 바꿀 수 있다. */
export function Studio({ client, broadcast, onActiveChange }: StudioProps) {
  const [mode, setMode] = useState(defaultStudioMode);
  const [active, setActive] = useState(false);
  const handleActiveChange = useCallback(
    (next: boolean) => {
      setActive(next);
      onActiveChange(next);
    },
    [onActiveChange],
  );
  const ModeStudio = mode === 'screen' ? PcStudio : CameraStudio;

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
      <ModeStudio client={client} broadcast={broadcast} onActiveChange={handleActiveChange} />
    </>
  );
}
