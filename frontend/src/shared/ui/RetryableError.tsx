import type { Ref } from 'react';

interface Props {
  message: string;
  retryLabel: string;
  onRetry: () => void;
  /** 버튼 스타일. 화면마다 다르다. */
  className?: string | undefined;
  /** 오류가 나타날 때 포커스를 옮길 대상(호출자가 focus를 부른다). */
  retryRef?: Ref<HTMLButtonElement> | undefined;
  /**
   * 조회 중이면 요청을 겹치지 않는다. disabled 대신 aria-disabled로 눌렀던 버튼의 포커스를 지킨다(FE-D098 (1)과 같은 방식).
   * 넘기지 않으면 busy 처리를 하지 않는다.
   */
  busy?: boolean | undefined;
}

/** 조회 실패 안내와 "다시 시도" 버튼(RF-F36). 문구·재시도 동작은 호출 feature가 정한다. */
export function RetryableError({ message, retryLabel, onRetry, className, retryRef, busy }: Props) {
  return (
    <div role="alert">
      <p>{message}</p>
      <button
        ref={retryRef}
        type="button"
        className={className}
        aria-disabled={busy}
        onClick={() => {
          if (busy !== true) onRetry();
        }}
      >
        {retryLabel}
      </button>
    </div>
  );
}
