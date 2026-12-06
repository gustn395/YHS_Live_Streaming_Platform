/**
 * 상세 경로 `/broadcasts/:id`의 방송 ID 판정(FE-D101 (2)).
 * 10진 숫자만 받고, 1 이상 JS 안전 정수 이하일 때만 요청한다. Backend `Long`보다 좁은 상한이며, 넘는 id는 JS가 정확히 다룰 수 없어 요청하지 않는다.
 * 앞자리 0은 같은 숫자로 보고 표준 표기로 정규화한다(Backend `\d+`도 같은 숫자로 읽는다).
 */
export type BroadcastIdResult = { kind: 'valid' | 'normalize'; id: number } | { kind: 'invalid' };

export function readBroadcastId(raw: string | undefined): BroadcastIdResult {
  if (raw === undefined || !/^[0-9]+$/.test(raw)) return { kind: 'invalid' };
  const id = Number(raw);
  if (id < 1 || !Number.isSafeInteger(id)) return { kind: 'invalid' };
  return { kind: String(id) === raw ? 'valid' : 'normalize', id };
}
