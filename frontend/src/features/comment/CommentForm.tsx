import { useEffect, useId, useRef, type KeyboardEvent, type ReactNode } from 'react';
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
  /** error가 서버의 본문 거부다. 입력창의 오류로 표시하고 포커스를 옮긴다(FE-D028). */
  contentRefused: boolean;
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
export function CommentForm({ label, focusKey, submitLabel, action, text, error, contentRefused, sending, sendingLabel, blocked, onChange, onSubmit, children }: CommentFormProps) {
  const hintId = useId();
  const errorId = useId();
  const formRef = useRef<HTMLDivElement>(null);
  const inputRef = useRef<HTMLTextAreaElement>(null);
  const wasRefused = useRef(contentRefused);
  const keyboard = commentKeyboard(navigator);
  const { content, length, problem } = checkCommentContent(text);
  const unsendable = problem === 'tooLong' || problem === 'invalidCharacter';
  const canSubmit = problem === null && !blocked;

  // 새로 거부됐을 때만 옮긴다. 기다리는 동안 다른 곳으로 옮긴 포커스는 빼앗지 않는다
  useEffect(() => {
    const active = document.activeElement;
    if (contentRefused && !wasRefused.current && (active === document.body || formRef.current?.contains(active))) inputRef.current?.focus();
    wasRefused.current = contentRefused;
  }, [contentRefused]);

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
    <div ref={formRef} className={styles.form}>
      {/* 결과를 기다리는 동안은 고치지 못하게 하되 포커스는 지킨다(disabled 대신 readOnly) */}
      <textarea
        ref={inputRef}
        className={styles.input}
        rows={3}
        dir="auto"
        data-focus={focusKey}
        aria-label={label}
        aria-describedby={contentRefused ? `${hintId} ${errorId}` : hintId}
        aria-invalid={unsendable || contentRefused}
        value={text}
        readOnly={sending}
        onChange={(event) => onChange(event.target.value)}
        onKeyDown={onKeyDown}
      />
      <p id={hintId} className={styles.hint}>
        <span>{`${length}/${COMMENT_CONTENT_MAX}`}</span>
        {unsendable && <span className={styles.problem}>{COMMENT_TEXT[problem]}</span>}
        {keyboard !== 'button' && <span>{COMMENT_TEXT.shortcut[keyboard](action)}</span>}
      </p>
      {error !== '' && (
        <p id={errorId} role="alert" className={styles.error}>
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
