import { describe, expect, it, vi } from 'vitest';
import type { ApiClient } from '../../shared/api/apiClient';
import type { ApiRequest } from '../../shared/api/requestOptions';
import { fetchDonationSummary, fetchPublicDonations } from './publicDonationApi';

// FE-T117: 공개 후원 목록·합계의 요청과 응답 검사(DN-D048~DN-D053). Parser는 공통 Client가 부르는 그대로 부른다.
const item = { donationId: 100, donorNickname: '시청자01', amount: 5000, message: '응원', completedAt: '2026-12-25T08:00:00.123456Z' };
const lastPage = { items: [item], nextCursor: null, hasNext: false };

function clientOf(data: unknown, status = 200) {
  const sent: ApiRequest[] = [];
  const request = vi.fn(async (options: ApiRequest, parse: (data: unknown, status: number) => unknown) => {
    sent.push(options);
    return parse(data, status);
  });
  return { client: { request } as unknown as ApiClient, sent };
}

describe('후원 목록', () => {
  it('첫 페이지는 커서 없이, 다음 페이지는 받은 커서를 그대로 보낸다. 인증과 무관한 요청이다', async () => {
    const { client, sent } = clientOf(lastPage);
    const { signal } = new AbortController();
    await fetchPublicDonations(client, 5, null, signal);
    await fetchPublicDonations(client, 5, 'djE6+/=', signal);
    expect(sent).toEqual([
      { method: 'get', path: '/v1/broadcasts/5/donations', authScope: 'none', params: {}, signal },
      { method: 'get', path: '/v1/broadcasts/5/donations', authScope: 'none', params: { cursor: 'djE6+/=' }, signal },
    ]);
  });

  it('계약의 필드만 돌려준다', async () => {
    const { client } = clientOf({ items: [{ ...item, donorId: 7 }, { ...item, donationId: 99, message: null }], nextCursor: 'c1', hasNext: true, extra: 1 });
    expect(await fetchPublicDonations(client, 5, null)).toEqual({ items: [item, { ...item, donationId: 99, message: null }], nextCursor: 'c1', hasNext: true });
  });

  it.each([
    ['상태가 200이 아님', lastPage, 204],
    ['객체가 아님', [], 200],
    ['items가 배열이 아님', { ...lastPage, items: null }, 200],
    ['hasNext가 boolean이 아님', { ...lastPage, hasNext: 'false' }, 200],
    ['다음이 있는데 커서가 없음', { ...lastPage, hasNext: true }, 200],
    ['다음이 있는데 커서가 비어 있음', { ...lastPage, hasNext: true, nextCursor: '' }, 200],
    ['다음이 없는데 커서가 있음', { ...lastPage, nextCursor: 'c1' }, 200],
    ['항목이 객체가 아님', { ...lastPage, items: [null] }, 200],
    ['후원 ID가 0', { ...lastPage, items: [{ ...item, donationId: 0 }] }, 200],
    ['금액이 문자열', { ...lastPage, items: [{ ...item, amount: '5000' }] }, 200],
    ['닉네임 없음', { ...lastPage, items: [{ ...item, donorNickname: null }] }, 200],
    ['메시지가 숫자', { ...lastPage, items: [{ ...item, message: 1 }] }, 200],
    ['시각 형식 오류', { ...lastPage, items: [{ ...item, completedAt: '어제' }] }, 200],
  ])('%s이면 거부한다', async (_name, data, status) => {
    await expect(fetchPublicDonations(clientOf(data, status).client, 5, null)).rejects.toThrow();
  });
});

describe('후원 합계', () => {
  it('공개 요청으로 금액과 건수를 받는다. 0도 정상 값이다', async () => {
    const { client, sent } = clientOf({ totalAmount: 0, donationCount: 0 });
    expect(await fetchDonationSummary(client, 5)).toEqual({ totalAmount: 0, donationCount: 0 });
    expect(sent).toEqual([{ method: 'get', path: '/v1/broadcasts/5/donations/summary', authScope: 'none' }]);
  });

  it.each([
    ['상태가 200이 아님', { totalAmount: 1, donationCount: 1 }, 202],
    ['객체가 아님', null, 200],
    ['금액 없음', { donationCount: 1 }, 200],
    ['건수가 음수', { totalAmount: 1, donationCount: -1 }, 200],
  ])('%s이면 거부한다', async (_name, data, status) => {
    await expect(fetchDonationSummary(clientOf(data, status).client, 5)).rejects.toThrow();
  });
});
