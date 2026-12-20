import { parseIsoInstant } from '../time/isoInstant';

/**
 * 응답 Parser가 함께 쓰는 기술적 형식 검사(RF-F34). 값의 모양만 본다.
 * 계약 판단(예상 ID 비교, 상태별 필수 시각, 상태 코드)은 각 feature Parser에 둔다.
 */

/** 1 이상의 안전한 정수(ID). */
export const isPositiveId = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v > 0;

/** 0 이상의 안전한 정수(개수). */
export const isCount = (v: unknown): v is number => typeof v === 'number' && Number.isSafeInteger(v) && v >= 0;

/** 시각은 Backend Instant 형식만 받는다(FE-D043, 아니면 던진다). 표시용으로 원문 문자열을 그대로 돌려준다. */
export function instantText(value: unknown, name: string): string {
  parseIsoInstant(value, name);
  return value as string;
}

export interface PageEnvelope {
  items: unknown[];
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

/**
 * 페이지 응답(items·page·size·totalElements·totalPages)의 명백한 위반만 본다: 객체가 아님, items가 배열이 아님,
 * 요청한 페이지와 다름, size 1~maxSize 밖, 항목 수가 size 초과, totalPages ≠ ceil(totalElements / size).
 * 항목은 검사하지 않고 unknown으로 돌려준다(항목 Parser는 feature가 소유).
 */
export function parsePageEnvelope(data: unknown, expectedPage: number, maxSize: number, label: string): PageEnvelope {
  if (typeof data !== 'object' || data === null || Array.isArray(data)) throw new Error(`${label} 응답 형식 오류`);
  const { items, page, size, totalElements, totalPages } = data as Record<string, unknown>;
  if (!Array.isArray(items)) throw new Error('items 형식 오류');
  if (page !== expectedPage) throw new Error('page 불일치');
  if (!isCount(size) || size < 1 || size > maxSize || items.length > size) throw new Error('size 형식 오류');
  if (!isCount(totalElements) || totalPages !== Math.ceil(totalElements / size)) throw new Error('전체 수 형식 오류');
  return { items: items as unknown[], page: expectedPage, size, totalElements, totalPages };
}
