import { useEffect, useLayoutEffect, useRef, useState, type FormEvent } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { retryMinutes } from '../../shared/time/deadline';
import { FormBanner } from '../../shared/ui/FormBanner';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { errorBanner, statusBanner, useBanner, useRetryBlock } from '../../shared/ui/formFeedback';
import { useAuth } from '../auth/useAuth';
import { sameOwner } from '../profile/memberProfileContext';
import { useMemberProfile } from '../profile/useMemberProfile';
import styles from '../signup/SignupForm.module.css';
import { validatePasswordConfirm } from '../signup/signupValidation';
import { changePassword } from './passwordApi';
import { classifyPasswordFailure } from './passwordOutcome';
import { PasswordField } from './PasswordField';
import { PASSWORD_TEXT } from './passwordText';
import { validateCurrentPassword, validateNewPassword } from './passwordValidation';

type Field = 'current' | 'next' | 'confirm';
const FIELDS: readonly Field[] = ['current', 'next', 'confirm'];
const EMPTY: Record<Field, string> = { current: '', next: '', confirm: '' };

interface Props {
  client: ApiClient;
  /** LOCAL 회원의 아이디. 새 비밀번호의 아이디 관련 규칙에 쓴다(FE-D067 (2)). */
  username: string;
  onSuccess: () => void;
  /** 서버가 GOOGLE 계정이라 거절했다(400 MEMBER_PASSWORD_CHANGE_NOT_ALLOWED). */
  onNotAllowed: () => void;
}

/**
 * 비밀번호 변경 폼(FE-D066·FE-D067·FE-D068). 화면이 인증 주체(세대·memberId)마다 이 폼을 새로 만든다(key, FE-D057 (1)).
 * 제출 때 시작 주체를 기록하고, 응답 반영·이동 전에 현재 주체와 같은지 다시 본다(언마운트 취소만으로 판단하지 않는다).
 * 반영 안 됨이면 입력을 유지하고(현재 비밀번호 불일치는 그 칸만 비움), 결과 불명이면 세 칸을 비운다. 자동 재전송 없음.
 */
export function PasswordChangeForm({ client, username, onSuccess, onNotAllowed }: Props) {
  const { owner } = useMemberProfile();
  const { reportSessionEnd } = useAuth();
  const [values, setValues] = useState<Record<Field, string>>(EMPTY);
  const [errors, setErrors] = useState<Partial<Record<Field, string>>>({});
  const [submitting, setSubmitting] = useState(false);
  // 제출 실패 오류 요약(FE-D028). 실패할 때마다 늘려 새 alert 요소로 다시 알리고, 칸 오류가 모두 사라지면 숨긴다
  const [summaryKey, setSummaryKey] = useState(0);
  const submittingRef = useRef(false);
  const abortRef = useRef<AbortController | null>(null);
  const inputs = useRef<Partial<Record<Field, HTMLInputElement | null>>>({});
  const { banner, bannerKey, show, clear } = useBanner();
  const retry = useRetryBlock();

  // 응답 반영 시점에 비교할 최신 주체. 언마운트 뒤에는 null이라 어떤 응답도 반영하지 않는다.
  const ownerRef = useRef(owner);
  useLayoutEffect(() => {
    ownerRef.current = owner;
  }, [owner]);
  useEffect(
    () => () => {
      ownerRef.current = null;
      abortRef.current?.abort();
    },
    [],
  );

  if (owner === null) return null;

  const showErrors = (next: Partial<Record<Field, string>>) => {
    setErrors(next);
    setSummaryKey((key) => key + 1);
    const first = FIELDS.find((field) => next[field] !== undefined);
    if (first !== undefined) inputs.current[first]?.focus();
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (submittingRef.current || retry.isBlocked()) return;
    const start = ownerRef.current;
    if (start === null) return;
    const next: Partial<Record<Field, string>> = {};
    const currentError = validateCurrentPassword(values.current);
    if (currentError !== null) next.current = currentError;
    const nextError = validateNewPassword(values.next, username);
    if (nextError !== null) next.next = nextError;
    const confirmError = validatePasswordConfirm(values.next, values.confirm);
    if (confirmError !== null) next.confirm = confirmError;
    if (FIELDS.some((field) => next[field] !== undefined)) {
      showErrors(next);
      return;
    }
    const controller = new AbortController();
    abortRef.current = controller;
    submittingRef.current = true;
    setSubmitting(true);
    setErrors({});
    clear();
    const stillCurrent = () => sameOwner(ownerRef.current, start);
    try {
      await changePassword(client, { currentPassword: values.current, newPassword: values.next, signal: controller.signal });
      if (stillCurrent()) onSuccess();
    } catch (caught: unknown) {
      if (!stillCurrent()) return;
      const outcome = classifyPasswordFailure('change', caught);
      switch (outcome.type) {
        case 'silent':
          return;
        case 'unknown':
          setValues(EMPTY);
          show(errorBanner(PASSWORD_TEXT.changeUnknown));
          return;
        case 'accountDisabled':
          // 요청을 시작한 세대에서만 끝낸다(세대가 다르면 Provider가 무시한다, FE-D057 (3))
          reportSessionEnd(start.epoch, 'accountDisabled');
          return;
        case 'changeNotAllowed':
          onNotAllowed();
          return;
        case 'currentMismatch':
          setValues((current) => ({ ...current, current: '' }));
          showErrors({ current: PASSWORD_TEXT.currentMismatch });
          return;
        case 'fieldError':
          showErrors({ next: outcome.message });
          return;
        case 'breached':
          showErrors({ next: PASSWORD_TEXT.breached });
          return;
        case 'sessionRenewed':
          show(errorBanner(PASSWORD_TEXT.renewed));
          return;
        case 'conflict':
          show(errorBanner(PASSWORD_TEXT.conflict));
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
          show(errorBanner(PASSWORD_TEXT.changeNotSent));
          return;
        case 'tooMany': {
          const memberBlock = outcome.code === 'MEMBER_PASSWORD_CHANGE_TEMPORARILY_BLOCKED';
          if (outcome.retryAfterSeconds === undefined) {
            show(statusBanner(memberBlock ? PASSWORD_TEXT.changeBlocked : PASSWORD_TEXT.tooMany));
            return;
          }
          const minutes = retryMinutes(outcome.retryAfterSeconds);
          show(statusBanner(memberBlock ? PASSWORD_TEXT.changeBlockedWithTime(minutes) : PASSWORD_TEXT.tooManyWithTime(minutes)));
          retry.block(outcome.retryAfterSeconds);
          return;
        }
        default:
          show(errorBanner(PASSWORD_TEXT.changeNotSent));
      }
    } finally {
      submittingRef.current = false;
      if (ownerRef.current !== null) setSubmitting(false);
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

  const field = (name: Field, id: string, label: string, toggleLabel: string, autoComplete: 'current-password' | 'new-password', hint?: string) => (
    <PasswordField
      id={id}
      label={label}
      toggleLabel={toggleLabel}
      value={values[name]}
      autoComplete={autoComplete}
      error={errors[name] ?? null}
      {...(hint === undefined ? {} : { hint })}
      readOnly={submitting}
      inputRef={(element) => {
        inputs.current[name] = element;
      }}
      onChange={(value) => change(name, value)}
    />
  );

  const label = submitting ? PASSWORD_TEXT.submitting : retry.blocked ? PASSWORD_TEXT.waiting : PASSWORD_TEXT.changeSubmit;

  return (
    <form className={styles.form} noValidate onSubmit={(event) => void submit(event)} aria-busy={submitting}>
      {summaryKey > 0 && FIELDS.some((name) => errors[name] !== undefined) && (
        <div key={summaryKey} role="alert" className={`${styles.banner} ${styles.bannerError}`}>
          {PASSWORD_TEXT.fieldSummary}
        </div>
      )}
      <FormBanner banner={banner} bannerKey={bannerKey} />
      {field('current', 'password-change-current', PASSWORD_TEXT.currentPassword, PASSWORD_TEXT.showCurrent, 'current-password')}
      {field('next', 'password-change-new', PASSWORD_TEXT.newPassword, PASSWORD_TEXT.showNew, 'new-password', PASSWORD_TEXT.lengthHint)}
      {field('confirm', 'password-change-confirm', PASSWORD_TEXT.newPasswordConfirm, PASSWORD_TEXT.showNewConfirm, 'new-password')}
      <button type="submit" className={styles.submit} disabled={submitting || retry.blocked}>
        {label}
      </button>
    </form>
  );
}
