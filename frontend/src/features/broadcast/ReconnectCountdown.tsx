import { useEffect, useState } from 'react';
import { remainingUntil } from '../../shared/time/deadline';
import { parseIsoInstant } from '../../shared/time/isoInstant';
import { BROADCAST_DETAIL_TEXT } from './broadcastText';

const DEADLINE_FORMAT = new Intl.DateTimeFormat('ko-KR', {
  year: 'numeric',
  month: '2-digit',
  day: '2-digit',
  hour: '2-digit',
  minute: '2-digit',
  second: '2-digit',
});

/**
 * 재연결 마감과 남은 시간(FE-D103). 남은 시간은 서버 마감 시각과 `Date.now()`의 차이로 계산하고 초 단위로 올림한다.
 * polling과 별개의 1초 타이머이며, 마감까지 남은 초가 바뀌는 순간에 맞춰 다시 그린다. 마감이 바뀌면 화면이 key로 새로 마운트한다.
 * 매초 바뀌는 남은 시간은 live region에 두지 않고, 마감이 지났다는 안내만 상주 status 영역에 한 번 바꿔 넣는다(FE-D028).
 * 0초는 상태 판정이 아니다: 배지와 상태는 서버 응답으로만 바뀐다. 갱신 실패로 자동 조회가 멈췄으면(autoRefresh false)
 * 확인 중이라고 말하지 않고 새로고침을 안내한다(FE-D103 (3)).
 */
export function ReconnectCountdown({ deadline, autoRefresh }: { deadline: string; autoRefresh: boolean }) {
  const deadlineMs = parseIsoInstant(deadline, 'reconnectDeadlineAt');
  const [remaining, setRemaining] = useState(() => remainingUntil(deadlineMs));

  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | null = null;
    const delay = (ms: number) => ms % 1000 || 1000;
    const tick = () => {
      const next = remainingUntil(deadlineMs);
      setRemaining(next);
      timer = next > 0 ? setTimeout(tick, delay(next)) : null;
    };
    // 렌더링 때 계산한 첫 값과 지금 사이에 마감이 지났을 수 있다: 그러면 바로 tick해 0초 안내로 맞춘다
    const first = remainingUntil(deadlineMs);
    timer = setTimeout(tick, first > 0 ? delay(first) : 0);
    return () => {
      if (timer !== null) clearTimeout(timer);
    };
  }, [deadlineMs]);

  const expired = remaining <= 0;
  const expiredText = autoRefresh ? BROADCAST_DETAIL_TEXT.expired : BROADCAST_DETAIL_TEXT.expiredStale;
  return (
    <>
      <p>
        {BROADCAST_DETAIL_TEXT.deadline} <time dateTime={deadline}>{DEADLINE_FORMAT.format(new Date(deadlineMs))}</time>
      </p>
      {!expired && <p>{BROADCAST_DETAIL_TEXT.remaining(Math.ceil(remaining / 1000))}</p>}
      <p role="status">{expired ? expiredText : ''}</p>
    </>
  );
}
