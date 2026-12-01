import { useEffect, useId, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import type { ApiClient } from '../../shared/api/apiClient';
import { classifyLogoutAllFailure } from './logoutAllOutcome';
import { LOGOUT_ALL_TEXT } from './logoutAllText';
import { principalMemberId, revokeAllSessions } from './memberAuthApi';
import { useAuth } from './useAuth';

interface Owner {
  epoch: number;
  memberId: number;
}

/**
 * 모든 기기 로그아웃(FE-D075~FE-D077). 내 정보 화면의 계정 관리 영역에 둔다.
 * - 버튼을 누르면 화면 안에서 확인받는다(브라우저 대화상자 없음). 확인 영역이 열리면 `취소`에 포커스를 둔다.
 * - 204를 받으면 같은 마이크로태스크 흐름에서 인증 상태를 바꾸고 `/login`으로 replace 이동한다. 그 사이에 기다림을 두지
 *   않아 잠금을 놓은 뒤 다른 탭·요청의 결과가 끼어들지 않는다(기존 로그아웃과 같은 보장).
 * - 실패는 인증 상태를 유지하고 안내만 한다. 결과 불명이어도 알림·표시·자동 확인을 만들지 않는다(FE-D076 (3)).
 * - 다시 시도는 처음 요청을 시작했을 때와 인증 세대·회원이 같을 때만 보낸다(FE-D076 (4)).
 */
export function LogoutAllSection({ client }: { client: ApiClient }) {
  const { state, completeSignOutAll } = useAuth();
  const navigate = useNavigate();
  const warningId = useId();
  const [confirming, setConfirming] = useState(false);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState<'retry' | 'unknown' | null>(null);
  const pendingRef = useRef(false);
  const startedRef = useRef<Owner | null>(null);
  // 확인 영역을 열고 닫은 뒤(다음 렌더) 포커스를 옮길 버튼. 옮기지 않으면 null.
  const pendingFocusRef = useRef<'cancel' | 'open' | null>(null);
  const openRef = useRef<HTMLButtonElement>(null);
  const cancelRef = useRef<HTMLButtonElement>(null);

  useEffect(() => {
    const target = pendingFocusRef.current;
    pendingFocusRef.current = null;
    if (target === 'cancel') cancelRef.current?.focus();
    else if (target === 'open') openRef.current?.focus();
  }, [confirming]);

  /** 확인 영역을 닫고 이전 결과·시작 주체를 버린다. 포커스는 옮기지 않는다. */
  const resetToStart = () => {
    startedRef.current = null;
    setMessage(null);
    setConfirming(false);
  };

  /** 사용자가 `취소`를 눌렀다: 처음 상태로 돌아가고 원래 버튼으로 포커스를 옮긴다. */
  const cancelConfirm = () => {
    pendingFocusRef.current = 'open';
    resetToStart();
  };

  const onOpen = () => {
    pendingFocusRef.current = 'cancel';
    setConfirming(true);
  };

  const onConfirm = async () => {
    if (pendingRef.current || state.status !== 'authenticated') return;
    const memberId = principalMemberId(state.principal);
    if (memberId === null) return;
    const owner: Owner = { epoch: state.epoch, memberId };
    const started = startedRef.current;
    if (started !== null && (started.epoch !== owner.epoch || started.memberId !== owner.memberId)) {
      // 다른 세대·회원의 화면에서 이전 결과를 이어 보내지 않는다. 안내를 버리고 처음 상태로 돌아간다.
      resetToStart();
      return;
    }
    startedRef.current = owner;
    pendingRef.current = true;
    setPending(true);
    setMessage(null);
    try {
      await revokeAllSessions(client);
      if (completeSignOutAll(owner.epoch)) void navigate('/login', { replace: true });
    } catch (error) {
      const outcome = classifyLogoutAllFailure(error);
      if (outcome !== 'silent') setMessage(outcome);
    } finally {
      pendingRef.current = false;
      setPending(false);
    }
  };

  return (
    <div>
      {!confirming && (
        <button ref={openRef} type="button" onClick={onOpen}>
          {LOGOUT_ALL_TEXT.open}
        </button>
      )}
      {confirming && (
        <div role="group" aria-labelledby={warningId}>
          <p id={warningId}>{LOGOUT_ALL_TEXT.warning}</p>
          <button type="button" onClick={() => void onConfirm()} disabled={pending}>
            {LOGOUT_ALL_TEXT.confirm}
          </button>
          <button ref={cancelRef} type="button" onClick={cancelConfirm} disabled={pending}>
            {LOGOUT_ALL_TEXT.cancel}
          </button>
        </div>
      )}
      {message !== null && <p role="alert">{LOGOUT_ALL_TEXT[message]}</p>}
    </div>
  );
}
