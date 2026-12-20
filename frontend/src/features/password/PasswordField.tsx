import { useState, type Ref } from 'react';
import styles from '../../shared/ui/MemberForm.module.css';
import { PASSWORD_TEXT } from './passwordText';

interface PasswordFieldProps {
  id: string;
  label: string;
  /** 표시 토글 버튼의 접근 이름(보이는 글자 "표시"를 포함한다, FE-D028). */
  toggleLabel: string;
  value: string;
  autoComplete: 'current-password' | 'new-password';
  error: string | null;
  hint?: string;
  /** 처리 중에는 제출값이 바뀌지 않게 읽기 전용으로 둔다(disabled가 아니라 오류 칸 포커스가 가능하다, FE-D062와 같은 방식). */
  readOnly: boolean;
  inputRef: Ref<HTMLInputElement>;
  onChange: (value: string) => void;
}

/** 비밀번호 입력 칸과 표시 토글(가입 화면 방식, FE-D028·FE-D067 (4)). 값은 화면 메모리에만 있다. */
export function PasswordField({ id, label, toggleLabel, value, autoComplete, error, hint, readOnly, inputRef, onChange }: PasswordFieldProps) {
  const [shown, setShown] = useState(false);
  const describedBy = [hint === undefined ? null : `${id}-hint`, error === null ? null : `${id}-error`].filter(Boolean).join(' ');
  return (
    <div className={styles.field}>
      <label htmlFor={id} className={styles.label}>
        {label}
      </label>
      <div className={styles.inputRow}>
        <input
          id={id}
          ref={inputRef}
          className={error === null ? styles.input : `${styles.input} ${styles.inputInvalid}`}
          type={shown ? 'text' : 'password'}
          autoComplete={autoComplete}
          value={value}
          readOnly={readOnly}
          aria-invalid={error === null ? undefined : true}
          aria-describedby={describedBy === '' ? undefined : describedBy}
          onChange={(event) => onChange(event.target.value)}
        />
        <button
          type="button"
          className={shown ? `${styles.toggle} ${styles.togglePressed}` : styles.toggle}
          aria-pressed={shown}
          aria-controls={id}
          aria-label={toggleLabel}
          onClick={() => setShown((current) => !current)}
        >
          {PASSWORD_TEXT.show}
        </button>
      </div>
      {hint !== undefined && (
        <p id={`${id}-hint`} className={styles.hint}>
          {hint}
        </p>
      )}
      {error !== null && (
        <p id={`${id}-error`} className={styles.error}>
          {error}
        </p>
      )}
    </div>
  );
}
