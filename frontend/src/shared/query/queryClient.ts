import { QueryClient } from '@tanstack/react-query';

/** 쓰지 않는 캐시를 지우기까지의 시간(RF-D023 (3)). */
const GC_TIME_MS = 5 * 60_000;

/**
 * 서버 상태 캐시(RF-D023 (3), FE-D198 (4)·(5)). 앱은 수명 동안 하나를 쓰고, 테스트는 렌더마다 새로 만든다.
 *
 * - TanStack Query 자체의 자동 동작은 끈다: 실패 재시도(FE-D007), 창 포커스·네트워크 복구 재조회, 받아 둔 결과가 있을 때 구독 시작의 재조회.
 *   다시 들어올 때 다시 조회할지는 화면이 옵션으로 정한다(방송 목록만 켠다, RF-D023 적용 설계 DQ1).
 * - networkMode `always`: 오프라인이어도 요청을 보류하지 않고 보내, 실패는 공통 Client가 network 오류로 정규화한다.
 *   보류한 쓰기가 네트워크 복구 뒤 저절로 실행되지 않는다.
 * - staleTime 0: 받은 결과는 곧바로 "재조회 대상"이다. 캐시 삭제나 사용 불가를 뜻하지 않는다.
 *   언제 다시 조회할지는 각 화면의 Hook 정책이 정한다(polling·탭 복귀·쓰기 뒤 재조회 등).
 */
export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        retry: false,
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
        refetchOnMount: false,
        networkMode: 'always',
        staleTime: 0,
        gcTime: GC_TIME_MS,
      },
      mutations: { retry: false, networkMode: 'always' },
    },
  });
}
