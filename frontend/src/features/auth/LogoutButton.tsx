import { useRef, useState } from 'react';
import { useNavigate } from 'react-router';
import { LOGOUT_TEXT } from './logoutText';
import { useAuth } from './useAuth';

/**
 * 로그아웃 버튼(FE-D052). 서버가 204로 세션을 끝냈을 때만 `/login`으로 replace 이동하고, 실패하면 인증 상태를 유지한 채
 * 다시 시도하도록 안내한다. 진행 중에는 다시 실행하지 않는다.
 */
export function LogoutButton() {
  const { logout } = useAuth();
  const navigate = useNavigate();
  const pendingRef = useRef(false);
  const [pending, setPending] = useState(false);
  const [failed, setFailed] = useState(false);

  const onClick = async () => {
    if (pendingRef.current) return;
    pendingRef.current = true;
    setPending(true);
    setFailed(false);
    try {
      const result = await logout();
      if (result === 'signedOut') {
        void navigate('/login', { replace: true });
        return;
      }
      if (result === 'failed') setFailed(true);
    } finally {
      pendingRef.current = false;
      setPending(false);
    }
  };

  return (
    <div>
      <button type="button" onClick={() => void onClick()} disabled={pending}>
        {LOGOUT_TEXT.button}
      </button>
      {failed && <p role="alert">{LOGOUT_TEXT.failed}</p>}
    </div>
  );
}
