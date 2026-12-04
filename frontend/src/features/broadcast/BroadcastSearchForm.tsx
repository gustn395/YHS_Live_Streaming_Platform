import { useEffect, useRef, useState, type FormEvent } from 'react';
import formStyles from '../../shared/ui/AuthForm.module.css';
import styles from './BroadcastList.module.css';
import { BROADCAST_TEXT } from './broadcastText';
import { checkKeyword } from './keywordRule';

const INPUT_ID = 'broadcast-search';
const ERROR_ID = 'broadcast-search-error';

/**
 * 방송 제목 검색 폼(FE-D094 (2)·FE-D096 (1)). 제출할 때만 검사하고, 규칙을 어기면 요청하지 않고 입력 오류를 보인다.
 * 서버 400(`serverInvalid`)도 같은 오류로 보인다. 오류는 `role="alert"`로 알리고 입력 칸으로 포커스를 옮긴다(FE-D028).
 * URL 검색어가 바뀌면 부모가 key로 다시 만든다.
 */
export function BroadcastSearchForm({
  initialKeyword,
  serverInvalid,
  onSearch,
}: {
  initialKeyword: string | null;
  serverInvalid: boolean;
  onSearch: (keyword: string | null) => void;
}) {
  const [value, setValue] = useState(initialKeyword ?? '');
  const [localInvalid, setLocalInvalid] = useState(false);
  const [edited, setEdited] = useState(false);
  const invalid = localInvalid || (serverInvalid && !edited);
  const inputRef = useRef<HTMLInputElement>(null);

  useEffect(() => {
    if (serverInvalid) inputRef.current?.focus();
  }, [serverInvalid]);

  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const check = checkKeyword(value);
    if (check.type === 'invalid') {
      setLocalInvalid(true);
      inputRef.current?.focus();
      return;
    }
    const keyword = check.type === 'valid' ? check.keyword : null;
    // 같은 검색어 재제출은 폼을 다시 만들지 않으므로, 이번 제출의 서버 400을 보이도록 편집 표시를 지운다.
    // 다른 검색어면 지우지 않는다(URL이 바뀌기 전 렌더에서 이전 400이 다시 보이지 않도록. 폼은 key로 다시 만들어진다)
    if (keyword === initialKeyword) setEdited(false);
    onSearch(keyword);
  }

  return (
    <form role="search" className={styles.search} noValidate onSubmit={submit}>
      <div className={formStyles.field}>
        <label htmlFor={INPUT_ID} className={formStyles.label}>
          {BROADCAST_TEXT.searchLabel}
        </label>
        <input
          ref={inputRef}
          id={INPUT_ID}
          type="search"
          className={invalid ? `${formStyles.input} ${formStyles.inputInvalid}` : formStyles.input}
          value={value}
          onChange={(event) => {
            setValue(event.target.value);
            setLocalInvalid(false);
            setEdited(true);
          }}
          aria-invalid={invalid}
          {...(invalid ? { 'aria-describedby': ERROR_ID } : {})}
        />
        {invalid && (
          <p id={ERROR_ID} role="alert" className={styles.error}>
            {BROADCAST_TEXT.invalidKeyword}
          </p>
        )}
      </div>
      <button type="submit" className={formStyles.submit}>
        {BROADCAST_TEXT.search}
      </button>
    </form>
  );
}
