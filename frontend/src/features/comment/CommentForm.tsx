import { useId, type KeyboardEvent, type ReactNode } from 'react';
import { checkCommentContent, COMMENT_CONTENT_MAX } from './commentContent';
import { commentKeyboard, isSubmitKey } from './commentKeyboard';
import styles from './CommentSection.module.css';
import { COMMENT_TEXT } from './commentText';

interface CommentFormProps {
  /** 입력창의 접근성 이름. */
  label: string;
  /** 포커스를 되돌릴 때 찾는 이름(CommentSection). 등록 버튼은 뒤에 -submit이 붙는다. */
  focusKey?: string;
  submitLabel: string;
  /** 단축키 안내에 쓰는 동작 이름. */
  action: string;
  text: string;
  error: string;
  /** 이 입력의 요청을 기다리는 중. */
  sending: boolean;
  sendingLabel: string;
  /** 댓글 영역의 어떤 쓰기든 기다리는 중. */
  blocked: boolean;
  onChange: (text: string) => void;
  /** 정규화하고 검사를 통과한 본문만 넘긴다. */
  onSubmit: (content: string) => void;
  /** 등록 버튼 옆의 다른 버튼. */
  children?: ReactNode;
}

/** 댓글 작성과 수정이 같이 쓰는 입력창(FE-D182). 버튼과 키보드는 같은 submit을 거친다. */
export function CommentForm({ label, focusKey, submitLabel, action, text, error, sending, sendingLabel, blocked, onChange, onSubmit, children }: CommentFormProps) {
  const hintId = useId();
  const keyboard = commentKeyboard(navigator);
  const { content, length, problem } = checkCommentContent(text);
  const invalid = problem === 'tooLong' || problem === 'invalidCharacter';
  const canSubmit = problem === null && !blocked;

  const submit = () => {
    if (canSubmit) onSubmit(content);
  };
  const onKeyDown = (event: KeyboardEvent) => {
    if (!isSubmitKey(event.nativeEvent, keyboard)) return;
    event.preventDefault();
    // 누르고 있는 Enter는 등록도 줄바꿈도 아니다
    if (!event.repeat) submit();
  };

  return (
    <div className={styles.form}>
      {/* 결과를 기다리는 동안은 고치지 못하게 하되 포커스는 지킨다(disabled 대신 readOnly) */}
      <textarea
        className={styles.input}
        rows={3}
        dir="auto"
        data-focus={focusKey}
        aria-label={label}
        aria-describedby={hintId}
        aria-invalid={invalid}
        value={text}
        readOnly={sending}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={onKeyDown}
      />
      <p id={hintId} className={styles.hint}>
        <span>{`${length}/${COMMENT_CONTENT_MAX}`}</span>
        {invalid && <span className={styles.problem}>{COMMENT_TEXT[problem]}</span>}
        {keyboard !== 'button' && <span>{COMMENT_TEXT.shortcut[keyboard](action)}</span>}
      </p>
      {error !== '' && (
        <p role="alert" className={styles.error}>
          {error}
        </p>
      )}
      <div className={styles.actions}>
        <button type="button" className={styles.button} data-focus={focusKey && `${focusKey}-submit`} aria-disabled={!canSubmit} onClick={submit}>
          {sending ? sendingLabel : submitLabel}
        </button>
        {children}
      </div>
    </div>
  );
}
