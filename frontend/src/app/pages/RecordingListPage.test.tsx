import { render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { http, HttpResponse } from 'msw';
import { createMemoryRouter } from 'react-router';
import { describe, expect, it } from 'vitest';
import { unavailableAuthAdapter } from '../../features/auth/unavailableAuthAdapter';
import { server } from '../../test/msw/server';
import { problem, recording, recordingPage } from '../../test/recordingFixtures';
import { apiClient } from '../apiClient';
import { AppProviders } from '../AppProviders';
import { appRoutes } from '../router';

// FE-T130: 다시보기 목록(FE-D247, FE-D248).
let pages: (string | null)[];

function onList(resolver: (page: number) => Response) {
  pages = [];
  server.use(
    http.get('*/api/v1/recordings', ({ request }) => {
      const page = new URL(request.url).searchParams.get('page');
      pages.push(page);
      return resolver(Number(page));
    }),
  );
}
function open(path: string) {
  const router = createMemoryRouter(appRoutes, { initialEntries: [path] });
  render(<AppProviders router={router} adapter={unavailableAuthAdapter} client={apiClient} />);
  return { user: userEvent.setup(), location: () => router.state.location.pathname + router.state.location.search };
}
const button = (name: string) => screen.getByRole('button', { name });

describe('다시보기 목록', () => {
  it('첫 화면의 다시보기 링크로 들어가 제목·방송자·시작 시각·길이·일부 녹화를 본다', async () => {
    onList(() => HttpResponse.json(recordingPage([recording(1), recording(2, { partial: true })])));
    const { user, location } = open('/');
    await user.click(await screen.findByRole('link', { name: '다시보기' }));
    expect(location()).toBe('/recordings');
    const [first, second] = await screen.findAllByRole('listitem');
    expect(within(first as HTMLElement).getByRole('link', { name: '지난 방송 1' })).toHaveAttribute('href', '/recordings/1');
    expect(first).toHaveTextContent('방송자1');
    expect(first).toHaveTextContent('1:01:05');
    expect(first?.querySelector('time')).toHaveAttribute('datetime', '2026-12-30T01:00:00Z');
    expect(first).not.toHaveTextContent('일부만 녹화됨');
    expect(second).toHaveTextContent('일부만 녹화됨');
  });

  it('페이지를 URL로 옮기고 상세에서 보던 페이지로 돌아온다', async () => {
    onList((page) => HttpResponse.json(recordingPage([recording(page + 1)], page, 41)));
    server.use(http.get('*/api/v1/recordings/:id', () => problem(404, 'RECORDING_NOT_FOUND')));
    const { user, location } = open('/recordings');
    await screen.findByText('1 / 3 페이지');
    await user.click(button('다음'));
    expect(location()).toBe('/recordings?page=2');
    await user.click(await screen.findByRole('link', { name: '지난 방송 2' }));
    await user.click(await screen.findByRole('link', { name: '목록으로' }));
    expect(location()).toBe('/recordings?page=2');
  });

  it('빠진 항목 때문에 빈 페이지에서도 뒤 페이지로 갈 수 있다', async () => {
    onList((page) => HttpResponse.json(recordingPage(page === 0 ? [] : [recording(9)], page, 21)));
    const { user } = open('/recordings');
    expect(await screen.findByText('이 페이지에는 볼 수 있는 다시보기가 없습니다.')).toBeInTheDocument();
    await user.click(button('다음'));
    expect(await screen.findByRole('link', { name: '지난 방송 9' })).toBeInTheDocument();
  });

  it('다시보기가 하나도 없으면 안내하고, 범위를 벗어난 페이지에서는 첫 페이지로 갈 수 있다', async () => {
    onList((page) => HttpResponse.json(recordingPage([], page, 0)));
    const { user, location } = open('/recordings?page=7');
    await user.click(await screen.findByRole('link', { name: '첫 페이지로' }));
    expect(location()).toBe('/recordings');
    expect(await screen.findByText('볼 수 있는 다시보기가 없습니다.')).toBeInTheDocument();
    expect(screen.queryByRole('navigation', { name: '페이지 이동' })).toBeNull();
  });

  it('잘못된 page는 조회하지 않고 표준 주소로 바꾼다', async () => {
    onList(() => HttpResponse.json(recordingPage([recording(1)])));
    const { location } = open('/recordings?page=abc');
    await screen.findByRole('link', { name: '지난 방송 1' });
    expect(location()).toBe('/recordings');
    expect(pages).toEqual(['0']);
  });

  it('실패하면 다시 시도할 수 있고, 누르던 버튼이 사라지면 다시 시도로 포커스를 옮긴다', async () => {
    let broken = false;
    onList((page) => (broken ? problem(500, 'COMMON_INTERNAL_ERROR') : HttpResponse.json(recordingPage([recording(page + 1)], page, 41))));
    const { user } = open('/recordings');
    await screen.findByText('1 / 3 페이지');
    broken = true;
    await user.click(button('다음'));
    expect(await screen.findByRole('alert')).toHaveTextContent('다시보기 목록을 불러오지 못했습니다.');
    await waitFor(() => expect(button('다시 시도')).toHaveFocus());
    broken = false;
    await user.click(button('다시 시도'));
    expect(await screen.findByRole('link', { name: '지난 방송 2' })).toBeInTheDocument();
  });
});
