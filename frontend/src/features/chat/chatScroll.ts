/** 맨 아래로 보는 여유(px). 소수 배율에서 scrollTop이 끝값에 조금 못 미치는 것도 맨 아래다. */
const BOTTOM_SLACK_PX = 24;

/** 위를 볼 때 화면에 보이는 첫 줄과, 상자 위 끝에서 그 줄까지의 거리. */
export interface ScrollAnchor {
  id: string;
  offset: number;
}

export const isAtBottom = (log: HTMLElement): boolean => log.scrollHeight - log.scrollTop - log.clientHeight <= BOTTOM_SLACK_PX;

export function readAnchor(log: HTMLElement): ScrollAnchor | null {
  const line = [...log.querySelectorAll<HTMLElement>('[data-message-id]')].find((li) => li.offsetTop + li.offsetHeight > log.scrollTop);
  return line === undefined ? null : { id: line.dataset.messageId!, offset: line.offsetTop - log.scrollTop };
}

/** 기억한 줄을 같은 자리에 둘 scrollTop. 그 줄이 없으면 null이다. */
export function anchoredScrollTop(log: HTMLElement, { id, offset }: ScrollAnchor): number | null {
  const line = log.querySelector<HTMLElement>(`[data-message-id="${id}"]`);
  return line === null ? null : line.offsetTop - offset;
}
