import { useEffect, useLayoutEffect, useRef, useState, type FormEvent } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError, type ApiError } from '../../shared/api/apiError';
import { classifyFormFailure } from '../../shared/api/formFailure';
import styles from '../../shared/ui/AuthForm.module.css';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { FormBanner } from '../../shared/ui/FormBanner';
import { errorBanner, statusBanner, useBanner } from '../../shared/ui/formFeedback';
import type { AuthState } from '../auth/authState';
import { principalMemberId } from '../auth/memberAuthApi';
import { useAuth } from '../auth/useAuth';
import { javaStrip, validateNickname } from '../signup/signupValidation';
import { isExpectedMemberMismatch, MEMBER_ACCOUNT_DISABLED, updateNickname } from './memberProfileApi';
import { sameOwner, type ProfileOwner } from './memberProfileContext';
import { PROFILE_TEXT } from './profileText';
import { useMemberProfile } from './useMemberProfile';

const INPUT_ID = 'profile-nickname';
const ERROR_ID = 'profile-nickname-error';

/** 지금 인증 주체가 화면이 확인한 주체(내 정보 화면이 보여 준 회원 프로필의 세대·memberId)와 같은지. */
function isScreenOwner(state: AuthState<unknown>, owner: ProfileOwner): boolean {
  return state.status === 'authenticated' && state.epoch === owner.epoch && principalMemberId(state.principal) === owner.memberId;
}

/**
 * 닉네임 인라인 수정(FE-D058 (2)·(4)). 수정 모드·입력값·검증 오류·저장 상태는 이 컴포넌트의 지역 상태다(FE-D056 (1)).
 * 인증 주체(세대·memberId)가 바뀌면 화면이 이 컴포넌트를 새로 만들고, 늦게 온 응답은 시작 주체를 비교해 버린다(FE-D057).
 */
export function NicknameEditor({ client }: { client: ApiClient }) {
  const { profile, owner, replaceProfile } = useMemberProfile();
  const { state: authState, reportSessionEnd } = useAuth();
  const [editing, setEditing] = useState(false);
  const [value, setValue] = useState('');
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [saving, setSaving] = useState(false);
  const savingRef = useRef(false);
  const inputRef = useRef<HTMLInputElement>(null);
  const { banner, bannerKey, show, clear } = useBanner();

  // 응답 반영 시점에 비교할 최신 주체. 언마운트 뒤에는 null이라 어떤 응답도 반영하지 않는다.
  const ownerRef = useRef(owner);
  useLayoutEffect(() => {
    ownerRef.current = owner;
  }, [owner]);
  useEffect(
    () => () => {
      ownerRef.current = null;
    },
    [],
  );

  if (profile === null || owner === null) return null;
  const current = profile.nickname;
  const unchanged = javaStrip(value) === current;

  const startEdit = () => {
    clear();
    setValue(current);
    setFieldError(null);
    setEditing(true);
  };

  /** 제출 실패를 칸에 표시하고 그 칸으로 포커스를 옮긴다(FE-D028). */
  const showFieldError = (message: string) => {
    setFieldError(message);
    inputRef.current?.focus();
  };

  const cancel = () => {
    if (savingRef.current) return;
    setEditing(false);
    setFieldError(null);
    clear();
  };

  const showFailure = ({ failure, beforeSend }: ApiError, start: ProfileOwner) => {
    if (failure.kind === 'session-renewed') {
      // 인증만 갱신했고 PATCH는 다시 보내지 않았다(FE-D047).
      show(errorBanner(PROFILE_TEXT.renewed));
      return;
    }
    if (isExpectedMemberMismatch(failure)) {
      // 서버가 회원 불일치로 거부했다(닉네임은 바뀌지 않음). 모든 기기 로그아웃·탈퇴와 같이 재인증 필요로만 바꾼다(FE-D200 (2)·FE-D080 (2)).
      reportSessionEnd(start.epoch, 'reauthRequired');
      return;
    }
    const form = classifyFormFailure(failure);
    switch (form.kind) {
      case 'silent':
        return;
      case 'csrf-retry':
        show(errorBanner(PROFILE_TEXT.csrfRetry));
        return;
      case 'csrf-unavailable':
        show(errorBanner(COMMON_TEXT.csrfUnavailable));
        return;
      case 'transport':
        // 보내기 전에 끝났으면(잠금 대기 초과 등) 반영되지 않은 것이 확정이다. 보낸 뒤면 결과를 모른다(FE-D058 (4), FE-D061).
        show(errorBanner(beforeSend ? PROFILE_TEXT.rejected : PROFILE_TEXT.unknown));
        return;
      case 'too-many':
        show(errorBanner(form.retryAfterSeconds === undefined ? COMMON_TEXT.tooMany : COMMON_TEXT.tooManyWithTime(Math.ceil(form.retryAfterSeconds / 60))));
        return;
      case 'unavailable':
        show(errorBanner(PROFILE_TEXT.serverError));
        return;
      case 'rejected': {
        if (form.status === 403 && form.code === MEMBER_ACCOUNT_DISABLED) {
          reportSessionEnd(start.epoch, 'accountDisabled');
          return;
        }
        if (form.status >= 500) {
          show(errorBanner(PROFILE_TEXT.serverError));
          return;
        }
        const nicknameError = failure.kind === 'http' ? failure.problem?.fieldErrors.find((e) => e.field === 'nickname') : undefined;
        if (form.status === 400 && nicknameError !== undefined) {
          showFieldError(nicknameError.message);
          return;
        }
        show(errorBanner(PROFILE_TEXT.rejected));
      }
    }
  };

  const submit = async (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (savingRef.current || unchanged) return;
    const error = validateNickname(value);
    if (error !== null) {
      showFieldError(error);
      return;
    }
    const start = owner;
    // 화면 주체(세대·memberId)가 지금 인증 주체와 다르면 보내지 않는다. 주체가 바뀌면 화면이 이 컴포넌트를 새로 만든다(FE-D200 (1)).
    if (!isScreenOwner(authState, start)) return;
    const nickname = javaStrip(value);
    savingRef.current = true;
    setSaving(true);
    setFieldError(null);
    clear();
    const stillCurrent = () => sameOwner(ownerRef.current, start);
    try {
      const result = await updateNickname(client, { nickname, expectedMemberId: start.memberId });
      if (!stillCurrent()) return;
      if (result.type === 'memberMismatch') {
        reportSessionEnd(start.epoch, 'reauthRequired');
        return;
      }
      if (replaceProfile(start, result.profile)) {
        setEditing(false);
        show(statusBanner(PROFILE_TEXT.saved));
      }
    } catch (caught: unknown) {
      if (!stillCurrent()) return;
      if (isApiError(caught)) showFailure(caught, start);
      else show(errorBanner(PROFILE_TEXT.rejected));
    } finally {
      savingRef.current = false;
      if (ownerRef.current !== null) setSaving(false);
    }
  };

  return (
    <div>
      <FormBanner banner={banner} bannerKey={bannerKey} />
      {editing ? (
        <form className={styles.form} noValidate onSubmit={(event) => void submit(event)} aria-busy={saving}>
          <div className={styles.field}>
            <label htmlFor={INPUT_ID} className={styles.label}>
              {PROFILE_TEXT.nickname}
            </label>
            <input
              ref={inputRef}
              id={INPUT_ID}
              className={fieldError === null ? styles.input : `${styles.input} ${styles.inputInvalid}`}
              value={value}
              // 저장 중에는 제출값이 바뀌지 않게 막는다. disabled가 아니라 readOnly라 400 필드 오류 때 포커스를 옮길 수 있다(FE-D028)
              readOnly={saving}
              onChange={(event) => {
                setValue(event.target.value);
                setFieldError(null);
              }}
              aria-invalid={fieldError !== null}
              {...(fieldError === null ? {} : { 'aria-describedby': ERROR_ID })}
            />
            {fieldError !== null && (
              <p id={ERROR_ID} className={styles.hint}>
                {fieldError}
              </p>
            )}
          </div>
          <button type="submit" className={styles.submit} disabled={saving || unchanged}>
            {PROFILE_TEXT.save}
          </button>
          <button type="button" className={styles.secondary} onClick={cancel} disabled={saving}>
            {PROFILE_TEXT.cancel}
          </button>
        </form>
      ) : (
        <p>
          <span>{current}</span>{' '}
          <button type="button" className={styles.secondary} onClick={startEdit}>
            {PROFILE_TEXT.edit}
          </button>
        </p>
      )}
    </div>
  );
}
