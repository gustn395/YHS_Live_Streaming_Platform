import { QueryClientProvider, type QueryClient } from '@tanstack/react-query';
import { useState } from 'react';
import { RouterProvider, type createBrowserRouter } from 'react-router';
import type { AuthAdapter } from '../features/auth/authAdapter';
import { AuthProvider } from '../features/auth/AuthProvider';
import type { ApiClient } from '../shared/api/apiClient';
import { createQueryClient } from '../shared/query/queryClient';
import { DonationMarkOwner } from './DonationMarkOwner';

type AppRouter = ReturnType<typeof createBrowserRouter>;

/**
 * 앱 전체 Provider. QueryClient는 앱 수명 동안 하나다(RF-D023 (3)). 주지 않으면 이 렌더가 처음 만든 것을 끝까지 쓴다
 * (테스트는 렌더마다 새 캐시).
 */
export function AppProviders<P>({
  router,
  adapter,
  client,
  queryClient,
}: {
  router: AppRouter;
  adapter: AuthAdapter<P>;
  client: ApiClient;
  queryClient?: QueryClient;
}) {
  const [ownClient] = useState(() => queryClient ?? createQueryClient());
  return (
    <QueryClientProvider client={queryClient ?? ownClient}>
      <AuthProvider adapter={adapter} client={client}>
        <DonationMarkOwner />
        <RouterProvider router={router} />
      </AuthProvider>
    </QueryClientProvider>
  );
}
