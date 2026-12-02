import { useCallback, useEffect, useId, useRef, useState, type FormEvent } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { deadlineAfter, remainingUntil, retryMinutes, waitUntil } from '../../shared/time/deadline';
import styles from '../../shared/ui/AuthForm.module.css';
import { FormBanner } from '../../shared/ui/FormBanner';
import { errorBanner, statusBanner, useBanner } from '../../shared/ui/formFeedback';
import type { AuthState } from '../auth/authState';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import { PasswordField } from '../password/PasswordField';
import type { ProfileOwner } from '../profile/memberProfileContext';
import { validateCurrentPassword } from '../password/passwordValidation';
import { issueWithdrawalOtp, withdraw, type WithdrawalProof } from './withdrawalApi';
import { classifyIssueFailure, classifyWithdrawFailure, type IssueFailure, type WithdrawFailure } from './withdrawalOutcome';
import { WITHDRAWAL_TEXT } from './withdrawalText';

const OTP_LENGTH = 4;
/** 회원 단위 OTP 발급 간격(member MB-D017, 로그인 OTP와 합산). 안내용이고 최종 판단은 서버다. */
const REISSUE_INTERVAL_SECONDS = 60;

type Pending = 'issue' | 'withdraw' | null;

/** 마감 시각까지 남은 ms를 1초마다 갱신한다. 마감 시각이 없으면 null. set은 이벤트 처리 중에만 부른다. */
function useCountdown() {
  const [deadline, setDeadline] = useState<number | null>(null);
  const [remaining, setRemaining] = useState<number | null>(null);
  useEffect(() => {
    if (deadline === null) return undefined;
    return waitUntil(deadline, () => setRemaining(0), { tickMs: 1000, onTick: setRemaining });
  }, [deadline]);
  const set = useCallback((next: number | null) => {
    setDeadline(next);
    setRemaining(next === null ? null : remainingUntil(next));
  }, []);
  return [remaining, set] as const;
}

/** 지금 인증 주체가 화면이 확인한 주체(탈퇴 화면이 보여 준 회원 프로필의 세대·memberId, FE-D082 (1))와 같은지. */
function isScreenOwner(state: AuthState<unknown>, owner: ProfileOwner): boolean {
  return state.status === 'authenticated' && state.epoch === owner.epoch && principalMemberId(state.principal) === owner.memberId;
}

/**
 * 회원 탈퇴 폼(FE-D081~FE-D084). 경고·필수 체크박스·본인 확인(LOCAL 현재 비밀번호, GOOGLE 탈퇴 OTP)을 마쳐야 요청한다.
 * - 비밀번호·OTP는 이 컴포넌트의 메모리 상태에만 둔다. 인증 주체가 바뀌면 화면이 key로 다시 만들어 지우고(FE-D057 (1)),
 *   화면을 떠나면 함께 사라진다. 저장소·history에 넣지 않는다(④ 보완 2).
 * - 보내기 전에 화면 주체와 지금 인증 주체(세대·memberId)를 비교하고 다르면 보내지 않고 처음 상태로 돌아간다.
 *   응답을 받았을 때도 요청을 시작한 세대가 아니면 반영하지 않는다(발급 응답 포함, ④ 보완 3).
 * - 204면 같은 흐름에서 인증 상태를 바꾼다(사유 withdrawn). 이동은 인증 가드가 한 번만 한다(④ 보완 4).
 * - 화면 상태 갱신과 인증 상태 전환을 구분한다(FE-D086 (3)): 탈퇴 요청은 화면을 떠나도 중단하지 않고, 화면이 없으면 화면
 *   상태는 바꾸지 않되 204는 Provider의 세대 검사(같은 세대는 같은 회원, FE-D050)를 거쳐 전환한다. 발급 요청은 화면을
 *   떠나면 중단한다. 전역 요청 관리 구조는 두지 않는다.
 * - 자동 재요청·자동 확인(`/me`)·결과 불명 알림은 없다(FE-D082 (2)·(5)).
 */
export function WithdrawalForm({ client, owner, accountType }: { client: ApiClient; owner: ProfileOwner; accountType: 'LOCAL' | 'GOOGLE' }) {
  const { state, completeSignOutAll, reportSessionEnd } = useAuth();
  const ids = useId();
  const [agreed, setAgreed] = useState(false);
  const [password, setPassword] = useState('');
  const [passwordError, setPasswordError] = useState<string | null>(null);
  const [otpIssued, setOtpIssued] = useState(false);
  const [code, setCode] = useState('');
  const [codeError, setCodeError] = useState<string | null>(null);
  const [pending, setPending] = useState<Pending>(null);
  const [focus, setFocus] = useState<{ target: 'password' | 'otp'; seq: number } | null>(null);
  const { banner, bannerKey, show, clear } = useBanner();
  const [otpRemaining, setOtpDeadline] = useCountdown();
  const [reissueRemaining, setReissueDeadline] = useCountdown();

  const stateRef = useRef(state);
  const pendingRef = useRef<Pending>(null);
  /** 화면을 떠나면 중단할 요청(탈퇴 OTP 발급만). 탈퇴 요청은 중단하지 않는다(FE-D086 (3)). */
  const issueAbortRef = useRef<AbortController | null>(null);
  const mountedRef = useRef(false);
  const passwordRef = useRef<HTMLInputElement | null>(null);
  const otpRef = useRef<HTMLInputElement | null>(null);

  useEffect(() => {
    stateRef.current = state;
  }, [state]);
  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
      issueAbortRef.current?.abort();
    };
  }, []);
  useEffect(() => {
    if (focus === null) return;
    (focus.target === 'password' ? passwordRef : otpRef).current?.focus();
  }, [focus]);

  /** 화면이 남아 있고 지금 인증 주체가 화면 주체와 같을 때만 화면 상태를 바꾼다. */
  const isCurrent = () => mountedRef.current && isScreenOwner(stateRef.current, owner);

  const focusOn = (target: 'password' | 'otp') => setFocus((f) => ({ target, seq: (f?.seq ?? 0) + 1 }));

  const discardOtp = () => {
    setOtpIssued(false);
    setCode('');
    setCodeError(null);
    setOtpDeadline(null);
  };

  /** 처음 상태로 돌아간다(입력·발급 상태를 모두 지운다). */
  const resetAll = () => {
    setAgreed(false);
    setPassword('');
    setPasswordError(null);
    discardOtp();
    clear();
  };

  /** 공통 결과(silent·mismatch·disabled)를 처리했으면 true. */
  const handleSessionOutcome = (failure: WithdrawFailure | IssueFailure): boolean => {
    if (failure.kind === 'silent') return true;
    if (failure.kind === 'mismatch' || failure.kind === 'disabled') {
      // 서버가 확정한 회원 불일치·계정 사용 중지: 입력을 지우고 시작 세대로 세션 종료만 보고한다. 이동은 가드가 한다.
      resetAll();
      reportSessionEnd(owner.epoch, failure.kind === 'mismatch' ? 'reauthRequired' : 'accountDisabled');
      return true;
    }
    return false;
  };

  async function run<T>(kind: Exclude<Pending, null>, call: (signal: AbortSignal) => Promise<T>): Promise<{ ok: true; value: T } | { ok: false; error: unknown } | null> {
    if (pendingRef.current !== null) return null;
    if (!isCurrent()) {
      // 화면이 확인한 주체와 지금 인증 주체가 다르다. 보내지 않고 처음 상태로 돌아간다(FE-D076 (4)).
      resetAll();
      return null;
    }
    const controller = new AbortController();
    if (kind === 'issue') issueAbortRef.current = controller;
    pendingRef.current = kind;
    setPending(kind);
    clear();
    try {
      return { ok: true, value: await call(controller.signal) };
    } catch (error) {
      return { ok: false, error };
    } finally {
      if (issueAbortRef.current === controller) issueAbortRef.current = null;
      pendingRef.current = null;
      if (mountedRef.current) setPending(null);
    }
  }

  const handleIssue = async () => {
    if (!agreed || (reissueRemaining !== null && reissueRemaining > 0)) return;
    const result = await run('issue', (signal) => issueWithdrawalOtp(client, owner.memberId, signal));
    // 이전 세대·다른 주체의 응답은 반영하지 않는다(④ 보완 3)
    if (result === null || !isCurrent()) return;
    if (result.ok) {
      setOtpIssued(true);
      setCode('');
      setCodeError(null);
      setOtpDeadline(result.value.otpExpiresAt);
      setReissueDeadline(deadlineAfter(REISSUE_INTERVAL_SECONDS));
      show(statusBanner(WITHDRAWAL_TEXT.issued));
      focusOn('otp');
      return;
    }
    const failure = classifyIssueFailure(result.error);
    if (handleSessionOutcome(failure)) return;
    if (failure.kind === 'issueUnknown') {
      // 발급 여부를 모른다: 발급 상태를 만들지 않는다(FE-D083 (1)). 재발급이었으면 새로 발급됐을 때 이전 OTP는 무효라
      // 기존 발급 상태도 버린다. 남은 재발급 대기(60초·Retry-After)는 그대로 둔다(FE-D086 (2)).
      discardOtp();
      show(errorBanner(WITHDRAWAL_TEXT.issueUnknown));
      return;
    }
    if (failure.kind !== 'notice') return;
    if (failure.message === 'deliveryUnavailable' || failure.message === 'unavailable') {
      // 서버는 새 발급 전에 이전 탈퇴 OTP를 지우고, 메일을 보내지 못하면 새 발급도 취소한다(member MB-D046 ④, FE-D087). 발송 확인
      // 기록 단계의 저장소 장애(503 AUTH_SESSION_STORE_UNAVAILABLE)도 교체 뒤에 날 수 있다(FE-D088). 두 경우 모두 남은 유효 OTP가
      // 없을 수 있어 기존 발급 상태(입력·만료 표시)를 버리고 재발급 대기는 그대로 둔다. 전송 전 실패는 'issueRetry'라 여기 오지 않는다.
      discardOtp();
    }
    if (failure.message === 'tooMany' && failure.retryAfterSeconds !== undefined) {
      setReissueDeadline(deadlineAfter(failure.retryAfterSeconds));
      show(statusBanner(WITHDRAWAL_TEXT.tooManyWithTime(retryMinutes(failure.retryAfterSeconds))));
      return;
    }
    show(errorBanner(WITHDRAWAL_TEXT[failure.message]));
  };

  const otpExpired = otpIssued && otpRemaining !== null && otpRemaining <= 0;
  const proofReady = accountType === 'LOCAL' ? password !== '' : otpIssued && !otpExpired && code.length === OTP_LENGTH;
  const canSubmit = agreed && proofReady && pending === null;

  const handleSubmit = async (event: FormEvent) => {
    event.preventDefault();
    if (!canSubmit || pendingRef.current !== null) return;
    let proof: WithdrawalProof;
    if (accountType === 'LOCAL') {
      const error = validateCurrentPassword(password);
      setPasswordError(error);
      if (error !== null) {
        // 제출 실패 오류 요약(role=alert)과 첫 오류 칸 포커스(FE-D028, CodeRabbit CR-1)
        show(errorBanner(WITHDRAWAL_TEXT.fieldSummary));
        focusOn('password');
        return;
      }
      proof = { password };
    } else {
      proof = { otp: code };
    }
    const epoch = owner.epoch;
    const result = await run('withdraw', (signal) => withdraw(client, proof, owner.memberId, signal));
    if (result === null) return;
    if (result.ok) {
      // 인증 상태 전환은 화면 상태와 따로 판단한다(FE-D086 (3)). 화면이 남아 있으면 지금 주체가 화면 주체와 같을 때만,
      // 화면을 떠났으면 Provider가 요청을 시작한 세대가 그대로 인증 상태인지 확인해 전환한다(다른 세대면 아무것도 안 함).
      // 기다림 없이 바로 전환하고(FE-D084, FE-D077 (1)) 이동은 RequireAuth가 한다.
      if (mountedRef.current && !isCurrent()) return;
      completeSignOutAll(epoch, 'withdrawn');
      return;
    }
    // 실패 응답은 화면 상태만 바꾸므로 화면이 남아 있고 같은 주체일 때만 반영한다
    if (!isCurrent()) return;
    const failure = classifyWithdrawFailure(result.error);
    if (handleSessionOutcome(failure)) return;

    // LOCAL: 결과 불명은 비밀번호 칸을 비운다(FE-D082 (5)). 비밀번호 불일치는 비우고 그 칸으로 포커스(FE-D066 (2)와 같음).
    if (accountType === 'LOCAL' && (failure.kind === 'unknown' || (failure.kind === 'notice' && failure.field === 'password'))) {
      setPassword('');
    }
    if (failure.otp === 'discard') discardOtp();
    if (failure.otp === 'clearInput') setCode('');

    if (failure.kind === 'unknown') {
      show(errorBanner(accountType === 'GOOGLE' ? `${WITHDRAWAL_TEXT.unknown} ${WITHDRAWAL_TEXT.reissueNeeded}` : WITHDRAWAL_TEXT.unknown));
      return;
    }
    if (failure.kind !== 'notice') return;
    if (failure.field === 'password') {
      setPasswordError(WITHDRAWAL_TEXT.passwordMismatch);
      show(errorBanner(WITHDRAWAL_TEXT.fieldSummary));
      focusOn('password');
      return;
    }
    if (failure.field === 'otp') {
      setCodeError(WITHDRAWAL_TEXT.otpMismatch);
      show(errorBanner(WITHDRAWAL_TEXT.fieldSummary));
      focusOn('otp');
      return;
    }
    let text: string =
      failure.message === 'tooMany' && failure.retryAfterSeconds !== undefined
        ? WITHDRAWAL_TEXT.tooManyWithTime(retryMinutes(failure.retryAfterSeconds))
        : WITHDRAWAL_TEXT[failure.message];
    // 다시 받아야 하는 경우에만 재발급을 안내한다. 재발급으로 해결되지 않는 사유(마지막 ADMIN)는 그 사유만 안내한다(FE-D083 (3)).
    if (accountType === 'GOOGLE' && failure.otp === 'discard' && failure.message !== 'lastAdmin') text = `${text} ${WITHDRAWAL_TEXT.reissueNeeded}`;
    show(errorBanner(text));
  };

  const reissueWaiting = reissueRemaining !== null && reissueRemaining > 0;
  // 발급 상태를 버린 뒤에도 남은 재발급 대기를 보인다(FE-D086 (2))
  const issueLabel =
    pending === 'issue'
      ? WITHDRAWAL_TEXT.issuing
      : reissueWaiting
        ? WITHDRAWAL_TEXT.reissueWait(Math.ceil(reissueRemaining / 1000))
        : otpIssued
          ? WITHDRAWAL_TEXT.reissueOtp
          : WITHDRAWAL_TEXT.issueOtp;
  const agreeId = `${ids}-agree`;
  const otpId = `${ids}-otp`;

  return (
    <form className={styles.form} noValidate onSubmit={(e) => void handleSubmit(e)} aria-busy={pending !== null}>
      <ul>
        {WITHDRAWAL_TEXT.warnings.map((line) => (
          <li key={line}>{line}</li>
        ))}
      </ul>
      <div>
        <input id={agreeId} type="checkbox" checked={agreed} disabled={pending !== null} onChange={(e) => setAgreed(e.target.checked)} />
        <label htmlFor={agreeId}>{WITHDRAWAL_TEXT.agree}</label>
      </div>
      <FormBanner banner={banner} bannerKey={bannerKey} />
      {accountType === 'LOCAL' ? (
        <PasswordField
          id={`${ids}-password`}
          label={WITHDRAWAL_TEXT.passwordLabel}
          toggleLabel={WITHDRAWAL_TEXT.passwordToggle}
          value={password}
          autoComplete="current-password"
          error={passwordError}
          readOnly={pending !== null}
          inputRef={passwordRef}
          onChange={(value) => {
            setPassword(value);
            if (passwordError !== null) {
              setPasswordError(null);
              clear();
            }
          }}
        />
      ) : (
        <>
          {otpIssued && (
            <div className={styles.field}>
              <label htmlFor={otpId} className={styles.label}>
                {WITHDRAWAL_TEXT.otpLabel}
              </label>
              <input
                id={otpId}
                ref={otpRef}
                className={codeError === null ? `${styles.input} ${styles.otpInput}` : `${styles.input} ${styles.otpInput} ${styles.inputInvalid}`}
                type="text"
                inputMode="numeric"
                autoComplete="one-time-code"
                aria-invalid={codeError === null ? undefined : true}
                aria-describedby={codeError === null ? `${otpId}-hint` : `${otpId}-hint ${otpId}-error`}
                readOnly={pending !== null}
                value={code}
                onChange={(e) => {
                  setCode(e.target.value.replace(/[^0-9]/g, '').slice(0, OTP_LENGTH));
                  if (codeError !== null) {
                    setCodeError(null);
                    clear();
                  }
                }}
              />
              <p id={`${otpId}-hint`} className={styles.hint}>
                {otpExpired ? WITHDRAWAL_TEXT.expired : otpRemaining === null ? WITHDRAWAL_TEXT.otpHint : WITHDRAWAL_TEXT.remaining(otpRemaining)}
              </p>
              {codeError !== null && (
                <p id={`${otpId}-error`} className={styles.hint}>
                  {codeError}
                </p>
              )}
            </div>
          )}
          <button type="button" className={styles.secondary} disabled={!agreed || pending !== null || reissueWaiting} onClick={() => void handleIssue()}>
            {issueLabel}
          </button>
        </>
      )}
      {/* 진행 중에는 버튼 이름을 바꾸지 않고 비활성화·aria-busy로 알린다(같은 버튼을 다시 찾을 수 있게) */}
      <button type="submit" className={styles.submit} disabled={!canSubmit}>
        {WITHDRAWAL_TEXT.submit}
      </button>
    </form>
  );
}
