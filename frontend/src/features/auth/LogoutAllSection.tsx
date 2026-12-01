import { useEffect, useId, useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import type { ApiClient } from '../../shared/api/apiClient';
import { classifyLogoutAllFailure } from './logoutAllOutcome';
import { LOGOUT_ALL_TEXT } from './logoutAllText';
import { principalMemberId, revokeAllSessions } from './memberAuthApi';
import { useAuth } from './useAuth';

/**
 * 화면이 확인한 주체: 내 정보 화면이 보여 준 회원 프로필의 세대·memberId(FE-D057). profile의 `ProfileOwner`와 모양이 같지만,
 * auth가 profile에 의존하지 않도록(profile이 auth를 쓴다) 이 영역이 필요한 모양만 따로 둔다.
 */
interface ScreenOwner {
  epoch: number;
  memberId: number;
}

/**
 * 모든 기기 로그아웃(FE-D075~FE-D077, FE-D080). 내 정보 화면의 계정 관리 영역에 둔다.
 * - 버튼을 누르면 화면 안에서 확인받는다(브라우저 대화상자 없음). 확인 영역이 열리면 `취소`에 포커스를 둔다.
 * - 요청 본문의 `expectedMemberId`는 화면이 확인한 회원 ID다. 보내기 전에 화면 주체가 현재 인증 주체(세대·memberId)와
 *   같은지 확인하고 다르면 보내지 않는다. 처음 요청이든 다시 시도든 같다(FE-D076 (4), FE-D080 (1)).
 * - 204를 받으면 같은 마이크로태스크 흐름에서 인증 상태를 바꾸고 `/login`으로 replace 이동한다. 그 사이에 기다림을 두지
 *   않아 잠금을 놓은 뒤 다른 탭·요청의 결과가 끼어들지 않는다(기존 로그아웃과 같은 보장).
 * - 409 불일치면 화면 주체의 세대로 재인증 필요를 보고만 한다. 추가 로그아웃·자동 확인·자동 재요청·알림은 없다(FE-D080 (2)).
 * - 그 밖의 실패는 인증 상태를 유지하고 안내만 한다. 결과 불명이어도 알림·표시·자동 확인을 만들지 않는다(FE-D076 (3)).
 */
export function LogoutAllSection({ client, owner }: { client: ApiClient; owner: ScreenOwner }) {
  const { state, completeSignOutAll, reportSessionEnd } = useAuth();
  const navigate = useNavigate();
  const warningId = useId();
  const [confirming, setConfirming] = useState(false);
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState<'retry' | 'unknown' | null>(null);
  const pendingRef = useRef(false);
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

  /** 확인 영역을 닫고 이전 결과를 버린다. 포커스는 옮기지 않는다. */
  const resetToStart = () => {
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
    if (owner.epoch !== state.epoch || owner.memberId !== memberId) {
      // 화면이 확인한 주체와 지금 인증 주체가 다르다. 다른 세대·회원의 화면에서 보내지 않고 처음 상태로 돌아간다.
      resetToStart();
      return;
    }
    pendingRef.current = true;
    setPending(true);
    setMessage(null);
    try {
      await revokeAllSessions(client, owner.memberId);
      if (completeSignOutAll(owner.epoch)) void navigate('/login', { replace: true });
    } catch (error) {
      const outcome = classifyLogoutAllFailure(error);
      // 서버가 확정한 회원 불일치: 시작 세대로 재인증 필요만 보고한다(세대가 이미 바뀌었으면 무시된다). 이동은 가드가 한다.
      if (outcome === 'mismatch') reportSessionEnd(owner.epoch, 'reauthRequired');
      else if (outcome !== 'silent') setMessage(outcome);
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
