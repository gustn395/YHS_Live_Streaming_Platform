import { Link } from 'react-router';
import { REPLAY_LINK_TEXT } from './recordingText';

/** 공개된 다시보기로 가는 링크. */
export function ReplayAnchor({ id }: { id: number }) {
  return (
    <p>
      <Link to={`/recordings/${id}`}>{REPLAY_LINK_TEXT.link}</Link>
    </p>
  );
}
