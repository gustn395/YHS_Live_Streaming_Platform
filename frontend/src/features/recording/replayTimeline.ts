import { isCount } from '../../shared/api/responseGuards';
import { parseIsoInstant } from '../../shared/time/isoInstant';

/** 영상에서 끊기지 않은 한 구간. 끝 위치는 다음 구간에 속한다. startedAt은 시작 위치의 실제 시각(ms)이다. */
export interface TimelineSection {
  videoStartMs: number;
  videoEndMs: number;
  startedAt: number;
}

/** 영상 위치(ms)와 실제 시각(ms)의 변환(FE-D254). */
export interface ReplayTimeline {
  /** 그때 쓴 채팅을 보일 영상 위치. 첫 송출 이전은 0, 무송출 구간은 다음 구간의 시작, 뒤따르는 영상이 없으면 null이다(RC-D018). */
  positionOf: (instant: number) => number | null;
  /** 그 위치에 놓이는 가장 이른 실제 시각. 구간 시작점이면 앞 구간이 끝난 때다. */
  instantFrom: (positionMs: number) => number;
  /** 마지막 구간이 끝난 실제 시각. */
  endAt: number;
}

/**
 * 상세 응답의 타임라인. 영상 재생에는 필요 없으므로 쓸 수 없으면 던지지 않고 null이다. 영상은 그대로 두고 Chat Replay만 안내한다.
 * 구간의 위치는 이어져 있고 시각은 뒤로 가지 않는다(Backend Timelines).
 */
export function parseTimeline(value: unknown): TimelineSection[] | null {
  if (!Array.isArray(value) || value.length === 0) return null;
  const sections: TimelineSection[] = [];
  for (const item of value as unknown[]) {
    if (typeof item !== 'object' || item === null) return null;
    const { videoStartMs, videoEndMs, startedAt } = item as Record<string, unknown>;
    if (!isCount(videoStartMs) || !isCount(videoEndMs) || videoEndMs <= videoStartMs) return null;
    let instant: number;
    try {
      instant = parseIsoInstant(startedAt, 'startedAt');
    } catch {
      return null;
    }
    const previous = sections.at(-1);
    if (previous !== undefined && (previous.videoEndMs !== videoStartMs || instant < previous.startedAt)) return null;
    sections.push({ videoStartMs, videoEndMs, startedAt: instant });
  }
  return sections;
}

const endOf = ({ videoStartMs, videoEndMs, startedAt }: TimelineSection) => startedAt + videoEndMs - videoStartMs;

/** sections는 하나 이상이다(parseTimeline). */
export function createReplayTimeline(sections: readonly TimelineSection[], broadcastStartedAt: number): ReplayTimeline {
  const first = sections[0]!;
  const last = sections.at(-1)!;
  return {
    endAt: endOf(last),
    positionOf(instant) {
      if (instant < first.startedAt) return 0;
      const section = sections.find((candidate) => instant < endOf(candidate));
      return section === undefined ? null : section.videoStartMs + Math.max(0, instant - section.startedAt);
    },
    instantFrom(positionMs) {
      if (positionMs <= 0) return Math.min(broadcastStartedAt, first.startedAt);
      const index = sections.findIndex((section) => positionMs < section.videoEndMs);
      if (index === -1) return endOf(last);
      const section = sections[index]!;
      const inside = section.startedAt + Math.max(0, positionMs - section.videoStartMs);
      if (index === 0) return inside;
      // 앞 구간이 끝난 때부터 이 구간의 시작까지가 모두 이 구간의 시작 위치다. 파일의 시각이 겹치면 겹친 만큼은 앞 구간의 몫이다
      const previousEnd = endOf(sections[index - 1]!);
      return positionMs === section.videoStartMs ? previousEnd : Math.max(inside, previousEnd);
    },
  };
}
