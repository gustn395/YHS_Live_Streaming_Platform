import { useEffect, useRef, useState, type FormEvent } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { retryMinutes } from '../../shared/time/deadline';
import { FormBanner } from '../../shared/ui/FormBanner';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { errorBanner, statusBanner, useBanner, useRetryBlock } from '../../shared/ui/formFeedback';
import styles from '../signup/SignupForm.module.css';
import { validatePasswordConfirm } from '../signup/signupValidation';
import { confirmPasswordReset } from './passwordApi';
import { classifyPasswordFailure } from './passwordOutcome';
import { PasswordField } from './PasswordField';
import { PASSWORD_TEXT } from './passwordText';
import { validateNewPassword } from './passwordValidation';

type Field = 'newPassword' | 'confirm';

interface Props {
  client: ApiClient;
  /** 이 폼이 쓸 토큰. 같은 경로에서 새 토큰이 오면 화면이 이 폼을 새로 만든다(key). */
  token: string;
  /** 204. 토큰은 이 폼과 함께 사라진다. */
  onSuccess: () => void;
  /** 토큰 무효(400 TOKEN_INVALID) 또는 결과 불명. 화면이 토큰과 입력을 버리고 안내로 바꾼다(FE-D064 (5)·(6)). */
  onTokenSpent: (reason: 'invalid' | 'unknown') => void;
}

/**
 * 재설정 확정 폼(FE-D064·FE-D067·FE-D068). 토큰 유지 조건(입력 검증 실패, 유출, CSRF, 429, 지정 503, 전송 전 실패)에서는
 * 입력과 토큰을 그대로 두고, 폐기 조건은 화면에 알린다. 자동으로 다시 보내지 않는다.
 * 늦은 응답: 언마운트(화면 이탈·새 토큰 진입)하면 요청을 취소하고, 응답 반영 전에 이 폼이 살아 있는지 다시 본다.
 */
export function PasswordResetConfirmForm({ client, token, onSuccess, onTokenSpent }: Props) {
  const [values, setValues] = useState<Record<Field, string>>({ newPassword: '', confirm: '' });
  const [errors, setErrors] = useState<Partial<Record<Field, string>>>({});
  const [submitting, setSubmitting] = useState(false);
  // 제출 실패 오류 요약(FE-D028). 실패할 때마다 늘려 새 alert 요소로 다시 알리고, 칸 오류가 모두 사라지면 숨긴다
  const [summaryKey, setSummaryKey] = useState(0);
  const submittingRef = useRef(false);
  const aliveRef = useRef(true);
  const abortRef = useRef<AbortController | null>(null);
  const inputs = useRef<Partial<Record<Field, HTMLInputElement | null>>>({});
  const { banner, bannerKey, show, clear } = useBanner();
  const retry = useRetryBlock();

  useEffect(() => {
    aliveRef.current = true;
    return () => {
      aliveRef.current = false;
      abortRef.current?.abort();
    };
  }, []);

  const focusFirst = (next: Partial<Record<Field, string>>) => {
    const first = (['newPassword', 'confirm'] as const).find((field) => next[field] !== undefined);
    if (first !== undefined) inputs.current[first]?.focus();
  };

  const showErrors = (next: Partial<Record<Field, string>>) => {
    setErrors(next);
    setSummaryKey((key) => key + 1);
    focusFirst(next);
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submittingRef.current || retry.isBlocked()) return;
    const next: Partial<Record<Field, string>> = {};
    const newError = validateNewPassword(values.newPassword, null);
    if (newError !== null) next.newPassword = newError;
    const confirmError = validatePasswordConfirm(values.newPassword, values.confirm);
    if (confirmError !== null) next.confirm = confirmError;
    if (next.newPassword !== undefined || next.confirm !== undefined) {
      showErrors(next);
      return;
    }
    const controller = new AbortController();
    abortRef.current = controller;
    submittingRef.current = true;
    setSubmitting(true);
    setErrors({});
    clear();
    const isCurrentRequest = () => aliveRef.current && !controller.signal.aborted;
    try {
      await confirmPasswordReset(client, { token, newPassword: values.newPassword, signal: controller.signal });
      if (isCurrentRequest()) onSuccess();
    } catch (caught: unknown) {
      if (!isCurrentRequest()) return;
      const outcome = classifyPasswordFailure('resetConfirm', caught);
      switch (outcome.type) {
        case 'silent':
          return;
        case 'tokenInvalid':
          onTokenSpent('invalid');
          return;
        case 'unknown':
          onTokenSpent('unknown');
          return;
        case 'fieldError':
          showErrors({ newPassword: outcome.message });
          return;
        case 'breached':
          showErrors({ newPassword: PASSWORD_TEXT.breached });
          return;
        case 'csrfRetry':
          show(errorBanner(PASSWORD_TEXT.csrfRetry));
          return;
        case 'csrfUnavailable':
          show(errorBanner(COMMON_TEXT.csrfUnavailable));
          return;
        case 'retryLater':
          show(errorBanner(PASSWORD_TEXT.retryLater));
          return;
        case 'notSent':
          show(errorBanner(PASSWORD_TEXT.notSent));
          return;
        case 'tooMany':
          if (outcome.retryAfterSeconds === undefined) {
            show(statusBanner(PASSWORD_TEXT.tooMany));
            return;
          }
          show(statusBanner(PASSWORD_TEXT.tooManyWithTime(retryMinutes(outcome.retryAfterSeconds))));
          retry.block(outcome.retryAfterSeconds);
          return;
        default:
          show(errorBanner(PASSWORD_TEXT.rejected));
      }
    } finally {
      submittingRef.current = false;
      if (aliveRef.current) setSubmitting(false);
    }
  };

  const change = (field: Field, value: string) => {
    setValues((current) => ({ ...current, [field]: value }));
    setErrors((current) => {
      if (current[field] === undefined) return current;
      const next = { ...current };
      delete next[field];
      return next;
    });
  };

  const label = submitting ? PASSWORD_TEXT.submitting : retry.blocked ? PASSWORD_TEXT.waiting : PASSWORD_TEXT.confirmSubmit;

  return (
    <form className={styles.form} noValidate onSubmit={(event) => void submit(event)} aria-busy={submitting}>
      {summaryKey > 0 && (errors.newPassword !== undefined || errors.confirm !== undefined) && (
        <div key={summaryKey} role="alert" className={`${styles.banner} ${styles.bannerError}`}>
          {PASSWORD_TEXT.fieldSummary}
        </div>
      )}
      <FormBanner banner={banner} bannerKey={bannerKey} />
      <PasswordField
        id="password-reset-new"
        label={PASSWORD_TEXT.newPassword}
        toggleLabel={PASSWORD_TEXT.showNew}
        value={values.newPassword}
        autoComplete="new-password"
        error={errors.newPassword ?? null}
        hint={PASSWORD_TEXT.lengthHint}
        readOnly={submitting}
        inputRef={(element) => {
          inputs.current.newPassword = element;
        }}
        onChange={(value) => change('newPassword', value)}
      />
      <PasswordField
        id="password-reset-confirm"
        label={PASSWORD_TEXT.newPasswordConfirm}
        toggleLabel={PASSWORD_TEXT.showNewConfirm}
        value={values.confirm}
        autoComplete="new-password"
        error={errors.confirm ?? null}
        readOnly={submitting}
        inputRef={(element) => {
          inputs.current.confirm = element;
        }}
        onChange={(value) => change('confirm', value)}
      />
      <button type="submit" className={styles.submit} disabled={submitting || retry.blocked}>
        {label}
      </button>
    </form>
  );
}
