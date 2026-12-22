import { useQueryClient, type QueryClient } from '@tanstack/react-query';
import { render, screen } from '@testing-library/react';
import { createMemoryRouter } from 'react-router';
import { describe, expect, it } from 'vitest';
import { unavailableAuthAdapter } from '../features/auth/unavailableAuthAdapter';
import { createApiClient } from '../shared/api/apiClient';
import { createQueryClient } from '../shared/query/queryClient';
import { AppProviders } from './AppProviders';

// FE-T120: 앱 전체가 QueryClient 하나를 쓴다(RF-D023 (3)). 주지 않으면 렌더마다 새로 만들어 테스트끼리 캐시를 나누지 않는다.

function renderWith(seen: QueryClient[], queryClient?: QueryClient) {
  function Probe() {
    seen.push(useQueryClient());
    return <p>probe</p>;
  }
  const router = createMemoryRouter([{ path: '/', element: <Probe /> }], { initialEntries: ['/'] });
  return render(<AppProviders router={router} adapter={unavailableAuthAdapter} client={createApiClient()} {...(queryClient === undefined ? {} : { queryClient })} />);
}

describe('AppProviders QueryClient', () => {
  it('받은 QueryClient를 화면에 제공한다', async () => {
    const seen: QueryClient[] = [];
    const queryClient = createQueryClient();

    renderWith(seen, queryClient);

    expect(await screen.findByText('probe')).toBeInTheDocument();
    expect(seen.every((client) => client === queryClient)).toBe(true);
  });

  it('주지 않으면 렌더마다 새로 만들고, 다시 그려도 같은 것을 쓴다', async () => {
    const first: QueryClient[] = [];
    const second: QueryClient[] = [];

    const view = renderWith(first);
    await screen.findByText('probe');
    view.unmount();
    renderWith(second);
    await screen.findByText('probe');

    expect(new Set(first).size).toBe(1);
    expect(new Set(second).size).toBe(1);
    expect(first[0]).not.toBe(second[0]);
  });
});
