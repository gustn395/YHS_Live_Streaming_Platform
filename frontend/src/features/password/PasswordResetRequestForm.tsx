import { useEffect, useRef, useState, type FormEvent } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { retryMinutes } from '../../shared/time/deadline';
import { FormBanner } from '../../shared/ui/FormBanner';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { errorBanner, statusBanner, useBanner, useRetryBlock } from '../../shared/ui/formFeedback';
import styles from '../signup/SignupForm.module.css';
import { javaStrip, validateEmail } from '../signup/signupValidation';
import { requestPasswordReset } from './passwordApi';
import { classifyPasswordFailure } from './passwordOutcome';
import { PASSWORD_TEXT } from './passwordText';

const EMAIL_ID = 'password-reset-email';

/**
 * 재설정 요청 화면 폼(FE-D063 (1)·FE-D068). 202는 계정 유무와 관계없는 같은 안내다. 반영 안 됨과 결과 불명을 나눠
 * 안내하고, 어느 쪽이든 입력을 유지하며 자동으로 다시 보내지 않는다. 화면을 떠나면 요청을 취소하고 응답을 버린다.
 */
export function PasswordResetRequestForm({ client }: { client: ApiClient }) {
  const [email, setEmail] = useState('');
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [accepted, setAccepted] = useState(false);
  // 제출 실패 오류 요약(FE-D028). 실패할 때마다 늘려 새 alert 요소로 다시 알리고, 칸 오류가 사라지면 함께 숨긴다
  const [summaryKey, setSummaryKey] = useState(0);
  const submittingRef = useRef(false);
  const inputRef = useRef<HTMLInputElement>(null);
  const abortRef = useRef<AbortController | null>(null);
  const { banner, bannerKey, show, clear } = useBanner();
  const retry = useRetryBlock();

  useEffect(() => () => abortRef.current?.abort(), []);

  const showFieldError = (message: string) => {
    setFieldError(message);
    setSummaryKey((key) => key + 1);
    inputRef.current?.focus();
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submittingRef.current || retry.isBlocked()) return;
    const error = validateEmail(email);
    if (error !== null) {
      showFieldError(error);
      return;
    }
    const controller = new AbortController();
    abortRef.current = controller;
    submittingRef.current = true;
    setSubmitting(true);
    setFieldError(null);
    setAccepted(false);
    clear();
    try {
      await requestPasswordReset(client, { email: javaStrip(email), signal: controller.signal });
      if (controller.signal.aborted) return;
      setAccepted(true);
    } catch (caught: unknown) {
      if (controller.signal.aborted) return; // 화면을 떠났다
      const outcome = classifyPasswordFailure('resetRequest', caught);
      switch (outcome.type) {
        case 'silent':
          return;
        case 'fieldError':
          showFieldError(outcome.message);
          return;
        case 'unknown':
          show(errorBanner(PASSWORD_TEXT.requestUnknown));
          return;
        case 'notSent':
          show(errorBanner(PASSWORD_TEXT.requestNotSent));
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
        case 'tooMany':
          if (outcome.retryAfterSeconds === undefined) {
            show(statusBanner(PASSWORD_TEXT.tooMany));
            return;
          }
          show(statusBanner(PASSWORD_TEXT.tooManyWithTime(retryMinutes(outcome.retryAfterSeconds))));
          retry.block(outcome.retryAfterSeconds);
          return;
        default:
          show(errorBanner(PASSWORD_TEXT.requestRejected));
      }
    } finally {
      submittingRef.current = false;
      if (!controller.signal.aborted) setSubmitting(false);
    }
  };

  const label = submitting ? PASSWORD_TEXT.submitting : retry.blocked ? PASSWORD_TEXT.waiting : PASSWORD_TEXT.requestSubmit;

  return (
    <form className={styles.form} noValidate onSubmit={(event) => void submit(event)} aria-busy={submitting}>
      <p>{PASSWORD_TEXT.requestIntro}</p>
      {summaryKey > 0 && fieldError !== null && (
        <div key={summaryKey} role="alert" className={`${styles.banner} ${styles.bannerError}`}>
          {PASSWORD_TEXT.fieldSummary}
        </div>
      )}
      <FormBanner banner={banner} bannerKey={bannerKey} />
      {accepted && (
        <div role="status" className={`${styles.banner} ${styles.bannerWarning}`}>
          <p>{PASSWORD_TEXT.requestAccepted}</p>
          <p>{PASSWORD_TEXT.latestLinkOnly}</p>
        </div>
      )}
      <div className={styles.field}>
        <label htmlFor={EMAIL_ID} className={styles.label}>
          {PASSWORD_TEXT.email}
        </label>
        <input
          id={EMAIL_ID}
          ref={inputRef}
          className={fieldError === null ? styles.input : `${styles.input} ${styles.inputInvalid}`}
          type="email"
          autoComplete="email"
          value={email}
          readOnly={submitting}
          aria-invalid={fieldError === null ? undefined : true}
          aria-describedby={fieldError === null ? undefined : `${EMAIL_ID}-error`}
          onChange={(event) => {
            setEmail(event.target.value);
            setFieldError(null);
          }}
        />
        {fieldError !== null && (
          <p id={`${EMAIL_ID}-error`} className={styles.error}>
            {fieldError}
          </p>
        )}
      </div>
      <button type="submit" className={styles.submit} disabled={submitting || retry.blocked}>
        {label}
      </button>
    </form>
  );
}
