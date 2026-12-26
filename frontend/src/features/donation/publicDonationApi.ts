import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiSchema } from '../../shared/api/contract';
import { withSignal } from '../../shared/api/requestOptions';
import { instantText, isCount, isPositiveId } from '../../shared/api/responseGuards';

/** 공개 후원(PublicDonationResponse, DN-D053). 메시지는 HTML로 해석하지 않는 일반 텍스트다. */
export type PublicDonation = ApiSchema<'PublicDonationResponse'>;
/** 공개 후원 목록 한 페이지(PublicDonationPageResponse, DN-D048). 커서는 해석하지 않고 그대로 돌려보낸다. */
export type PublicDonationPage = ApiSchema<'PublicDonationPageResponse'>;
/** 공개 후원 합계(DonationSummaryResponse, DN-D050). */
export type DonationSummary = ApiSchema<'DonationSummaryResponse'>;

function parseDonation(data: unknown): PublicDonation {
  if (typeof data !== 'object' || data === null) throw new Error('후원 항목 형식 오류');
  const { donationId, donorNickname, amount, message, completedAt } = data as Record<string, unknown>;
  if (!isPositiveId(donationId) || !isPositiveId(amount)) throw new Error('후원 숫자 형식 오류');
  if (typeof donorNickname !== 'string') throw new Error('후원자 닉네임 형식 오류');
  if (message !== null && typeof message !== 'string') throw new Error('후원 메시지 형식 오류');
  return { donationId, donorNickname, amount, message, completedAt: instantText(completedAt, 'completedAt') };
}

/** 목록 계약 검사. 어긋나면 던져서 공통 Client가 invalid-response로 바꾼다. */
function parsePage(data: unknown, status: number): PublicDonationPage {
  if (status !== 200) throw new Error('후원 목록 응답 상태 오류');
  if (typeof data !== 'object' || data === null) throw new Error('후원 목록 응답 형식 오류');
  const { items, nextCursor, hasNext } = data as Record<string, unknown>;
  if (!Array.isArray(items) || typeof hasNext !== 'boolean') throw new Error('후원 목록 응답 형식 오류');
  const cursor = typeof nextCursor === 'string' && nextCursor !== '' ? nextCursor : null;
  // 다음 페이지가 있을 때만 커서가 온다(DN-D048 (4))
  if (hasNext ? cursor === null : nextCursor !== null) throw new Error('후원 목록 커서 형식 오류');
  return { items: items.map(parseDonation), nextCursor: cursor, hasNext };
}

function parseSummary(data: unknown, status: number): DonationSummary {
  if (status !== 200) throw new Error('후원 합계 응답 상태 오류');
  if (typeof data !== 'object' || data === null) throw new Error('후원 합계 응답 형식 오류');
  const { totalAmount, donationCount } = data as Record<string, unknown>;
  if (!isCount(totalAmount) || !isCount(donationCount)) throw new Error('후원 합계 숫자 형식 오류');
  return { totalAmount, donationCount };
}

/** 공개 후원 목록 조회. cursor가 null이면 첫 페이지다. 페이지 크기는 보내지 않는다(기본 20). */
export function fetchPublicDonations(client: ApiClient, broadcastId: number, cursor: string | null, signal?: AbortSignal): Promise<PublicDonationPage> {
  return client.request(
    {
      method: 'get',
      path: `/v1/broadcasts/${broadcastId}/donations`,
      authScope: 'none',
      params: cursor === null ? {} : { cursor },
      ...withSignal(signal),
    },
    parsePage,
  );
}

/** 공개 후원 합계 조회. 서버의 동시 실행 한도를 넘으면 503이다(DN-D059). */
export function fetchDonationSummary(client: ApiClient, broadcastId: number, signal?: AbortSignal): Promise<DonationSummary> {
  return client.request({ method: 'get', path: `/v1/broadcasts/${broadcastId}/donations/summary`, authScope: 'none', ...withSignal(signal) }, parseSummary);
}
