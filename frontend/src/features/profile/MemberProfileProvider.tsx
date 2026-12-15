import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import { fetchProfile, isAccountDisabled, type MemberProfile } from './memberProfileApi';
import { MemberProfileContext, sameOwner, type MemberProfileContextValue, type ProfileOwner } from './memberProfileContext';

type Stored =
  | { kind: 'loading'; owner: ProfileOwner }
  | { kind: 'ready'; owner: ProfileOwner; profile: MemberProfile }
  | { kind: 'error'; owner: ProfileOwner };

interface ActiveRequest {
  id: number;
  owner: ProfileOwner;
  controller: AbortController;
}

/**
 * 감싼 범위가 공유하는 회원 프로필. 앱 레이아웃(FE-D056)과 방송 상세의 채팅 패널(FE-D159 (6))이 각각 감싼다. 인증 Provider와 principal에는 아무것도 저장하지 않고, 인증 종료는
 * `reportSessionEnd`로 알리기만 한다(FE-D057 (3)). 프로필은 이 컴포넌트의 메모리에만 있다.
 */
export function MemberProfileProvider({ client, children }: { client: ApiClient; children: ReactNode }) {
  const { state, reportSessionEnd } = useAuth();
  const memberId = state.status === 'authenticated' ? principalMemberId(state.principal) : null;
  const owner = useMemo<ProfileOwner | null>(
    () => (memberId === null ? null : { epoch: state.epoch, memberId }),
    [state.epoch, memberId],
  );

  const [stored, setStored] = useState<Stored | null>(null);
  // 비동기 응답은 커밋된 최신 주체와 비교한다.
  const ownerRef = useRef(owner);
  useLayoutEffect(() => {
    ownerRef.current = owner;
  }, [owner]);

  const seqRef = useRef(0);
  const activeRef = useRef<ActiveRequest | null>(null);

  const start = useCallback(
    (target: ProfileOwner) => {
      // 같은 주체의 조회가 진행 중이면 다시 보내지 않는다(중복 GET 방지).
      if (sameOwner(activeRef.current?.owner, target)) return;
      activeRef.current?.controller.abort();
      seqRef.current += 1;
      const id = seqRef.current;
      const controller = new AbortController();
      activeRef.current = { id, owner: target, controller };
      setStored({ kind: 'loading', owner: target });
      // 응답 반영 시점 검사: 마지막 요청이고, 시작 주체가 지금 주체와 같을 때만 반영한다(FE-D057 (2)).
      const isCurrent = () => activeRef.current?.id === id && sameOwner(ownerRef.current, target);
      fetchProfile(client, { expectedMemberId: target.memberId, signal: controller.signal }).then(
        (result) => {
          if (!isCurrent()) return;
          activeRef.current = null;
          if (result.type === 'memberMismatch') {
            reportSessionEnd(target.epoch, 'reauthRequired');
            return;
          }
          setStored({ kind: 'ready', owner: target, profile: result.profile });
        },
        (error: unknown) => {
          if (!isCurrent()) return;
          activeRef.current = null;
          if (isApiError(error) && isAccountDisabled(error.failure)) {
            reportSessionEnd(target.epoch, 'accountDisabled');
            return;
          }
          setStored({ kind: 'error', owner: target });
        },
      );
    },
    [client, reportSessionEnd],
  );

  // 현재 주체의 프로필 상태가 없을 때만 조회한다. 실패(error)도 상태가 있으므로 자동으로 다시 조회하지 않는다.
  useEffect(() => {
    if (owner === null || sameOwner(stored?.owner, owner)) return;
    start(owner);
  }, [owner, stored, start]);

  // 언마운트(StrictMode의 가상 언마운트 포함)하면 진행 중인 조회를 취소하고 응답을 반영하지 않는다.
  useEffect(
    () => () => {
      activeRef.current?.controller.abort();
      activeRef.current = null;
    },
    [],
  );

  const retry = useCallback(() => {
    const target = ownerRef.current;
    if (target === null) return;
    start(target);
  }, [start]);

  const replaceProfile = useCallback((target: ProfileOwner, profile: MemberProfile) => {
    if (!sameOwner(target, ownerRef.current) || profile.memberId !== target.memberId) return false;
    activeRef.current?.controller.abort();
    activeRef.current = null;
    setStored({ kind: 'ready', owner: target, profile });
    return true;
  }, []);

  // 렌더링 시점 검사: 저장된 프로필의 주체가 지금 주체와 다르면 내주지 않는다(Effect가 비우기 전 렌더 포함, FE-D057 (2)).
  const visible = stored !== null && sameOwner(stored.owner, owner) ? stored : null;
  const value = useMemo<MemberProfileContextValue>(
    () => ({
      status: visible?.kind === 'ready' ? 'ready' : visible?.kind === 'error' ? 'error' : 'loading',
      profile: visible?.kind === 'ready' ? visible.profile : null,
      owner,
      retry,
      replaceProfile,
    }),
    [visible, owner, retry, replaceProfile],
  );
  return <MemberProfileContext value={value}>{children}</MemberProfileContext>;
}
