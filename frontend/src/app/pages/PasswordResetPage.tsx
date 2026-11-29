import { useEffect, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router';
import { PasswordResetConfirmForm } from '../../features/password/PasswordResetConfirmForm';
import { PASSWORD_TEXT } from '../../features/password/passwordText';
import { clearResetFragment, readResetToken, type ResetTokenRead } from '../../features/password/resetToken';
import { apiClient } from '../apiClient';
import styles from './AuthLayout.module.css';
import { PASSWORD_RESET_NOTICE, type LoginPageState } from './loginFlowState';

/** 화면이 보이는 상태. 토큰은 `token`일 때만 메모리에 있고, 쓸 수 없게 되면 토큰 없는 상태로 바꿔 버린다. */
type Entry = { id: number; view: ResetTokenRead | { kind: 'invalid' } | { kind: 'unknown' } };

const RESET_DONE_STATE: LoginPageState = { notice: PASSWORD_RESET_NOTICE };

/** 지금 주소의 fragment를 읽는다(순수). StrictMode가 초기화를 두 번 불러도 같은 값을 돌려준다. */
const readCurrent = () => readResetToken(window.location.hash);

/**
 * 비밀번호 재설정 확정 화면 `/password-reset`(공개, FE-D063 (2)·FE-D064·FE-D065).
 * 토큰은 이 화면의 메모리에만 두고 주소의 fragment는 Effect에서 지운다(기존 history.state 유지). 화면을 떠나면 함께 사라진다.
 * 같은 경로에서 fragment가 바뀌면(새 링크) 새 토큰으로 폼을 새로 만들어 이전 토큰·입력·요청을 버린다.
 * 성공하면 `/login`으로 replace 이동하고 인증 상태는 바꾸지 않는다(로그아웃 요청 없음).
 */
export function PasswordResetPage() {
  const navigate = useNavigate();
  const [entry, setEntry] = useState<Entry>(() => ({ id: 0, view: readCurrent() }));
  // 지금 진입의 번호. 새 토큰을 받는 순간(렌더 전) 올려서, 그 사이에 온 이전 진입의 응답도 버린다
  const entryIdRef = useRef(0);

  useEffect(() => {
    // 처음 읽은 토큰은 이미 state에 있다. 주소에서만 지운다(여러 번 불러도 같다)
    clearResetFragment();
    const onHashChange = () => {
      if (window.location.hash === '') return;
      const view = readCurrent();
      clearResetFragment();
      entryIdRef.current += 1;
      setEntry({ id: entryIdRef.current, view });
    };
    window.addEventListener('hashchange', onHashChange);
    return () => window.removeEventListener('hashchange', onHashChange);
  }, []);

  const { id, view } = entry;
  return (
    <main className={styles.page}>
      <p className={styles.brand}>YHS Live Streaming</p>
      <div className={styles.card}>
        <h1 className={styles.title}>{PASSWORD_TEXT.confirmTitle}</h1>
        {view.kind === 'token' ? (
          <PasswordResetConfirmForm
            key={id}
            client={apiClient}
            token={view.token}
            onSuccess={() => {
              // 폼도 늦은 응답을 막지만, 화면도 지금 진입의 응답인지 다시 본다(새 토큰 진입 뒤 이전 토큰의 성공으로 이동하지 않게)
              if (entryIdRef.current === id) void navigate('/login', { replace: true, state: RESET_DONE_STATE });
            }}
            onTokenSpent={(reason) => setEntry((current) => (current.id === id ? { id, view: { kind: reason } } : current))}
          />
        ) : (
          <EntryNotice kind={view.kind} />
        )}
      </div>
    </main>
  );
}

function EntryNotice({ kind }: { kind: 'missing' | 'malformed' | 'invalid' | 'unknown' }) {
  const text = {
    missing: PASSWORD_TEXT.tokenMissing,
    malformed: PASSWORD_TEXT.tokenMalformed,
    invalid: PASSWORD_TEXT.tokenInvalid,
    unknown: PASSWORD_TEXT.confirmUnknown,
  }[kind];
  return (
    <>
      <p role={kind === 'missing' ? 'status' : 'alert'}>{text}</p>
      <p className={styles.footer}>
        {kind === 'unknown' && (
          <>
            <Link to="/login">{PASSWORD_TEXT.toLogin}</Link>{' '}
          </>
        )}
        <Link to="/password-reset/request">{PASSWORD_TEXT.toRequest}</Link>
      </p>
    </>
  );
}
