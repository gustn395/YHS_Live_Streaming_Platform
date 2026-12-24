import { useEffect, useId, useRef, useState, type FormEvent } from 'react';
import type { ApiClient } from '../../shared/api/apiClient';
import { isApiError } from '../../shared/api/apiError';
import { retryMinutes } from '../../shared/time/deadline';
import formStyles from '../../shared/ui/AuthForm.module.css';
import { COMMON_TEXT } from '../../shared/ui/commonText';
import { FormBanner } from '../../shared/ui/FormBanner';
import { errorBanner, useBanner, useRetryBlock } from '../../shared/ui/formFeedback';
import { createDonationOrder, type DonationOrder } from './donationApi';
import { checkDonationAmount, checkDonationMessage, DONATION_MESSAGE_MAX } from './donationInput';
import { classifyOrderFailure } from './donationOutcome';
import { DONATION_TEXT } from './donationText';

/** 폼에 채울 이전 후원의 내용(FE-D211). */
export interface DonationDraft {
  amount: number;
  message: string | null;
}

interface Props {
  client: ApiClient;
  broadcastId: number;
  memberId: number;
  draft: DonationDraft | null;
  onOrder: (order: DonationOrder) => void;
  onMemberMismatch: () => void;
}

/**
 * 금액·메시지 입력과 주문 생성(FE-D208). 주문이 끝나 다시 후원할 때는 새로 마운트해 clientRequestId도 새로 만든다.
 */
export function DonationForm({ client, broadcastId, memberId, draft, onOrder, onMemberMismatch }: Props) {
  const id = useId();
  const [amountText, setAmountText] = useState(draft === null ? '' : String(draft.amount));
  const [messageText, setMessageText] = useState(draft?.message ?? '');
  const [submitted, setSubmitted] = useState(false);
  const [busy, setBusy] = useState(false);
  const { banner, bannerKey, show, clear } = useBanner();
  const retry = useRetryBlock();
  const amountRef = useRef<HTMLInputElement>(null);
  const messageRef = useRef<HTMLInputElement>(null);
  const pending = useRef(false);
  /** 마지막으로 보낸 내용과 그 키. 같은 내용을 다시 보내면 같은 키를 쓴다. */
  const attempt = useRef<{ content: string; clientRequestId: string } | null>(null);
  const alive = useRef(false);
  useEffect(() => {
    alive.current = true;
    return () => {
      alive.current = false;
    };
  }, []);

  const amount = checkDonationAmount(amountText);
  const message = checkDonationMessage(messageText);
  const amountError = submitted && amount.problem !== null ? DONATION_TEXT.amountProblem[amount.problem] : null;
  const messageError = submitted && message.problem !== null ? DONATION_TEXT.messageProblem[message.problem] : null;
  /** 칸 오류를 모두 고치면 오류 요약도 숨긴다. 서버 오류와 대기 안내는 남긴다. */
  const summaryDone = banner?.text === DONATION_TEXT.fieldSummary && amountError === null && messageError === null;

  const fail = (error: unknown) => {
    const failure = classifyOrderFailure(error);
    if (failure === 'canceled') return;
    if (failure === 'requestIdConflict') attempt.current = null;
    if (failure === 'memberMismatch') onMemberMismatch();
    const seconds = isApiError(error) && error.failure.kind === 'http' ? error.failure.retryAfterSeconds : undefined;
    if (failure === 'tooMany' && seconds !== undefined) {
      retry.block(seconds);
      show(errorBanner(COMMON_TEXT.tooManyWithTime(retryMinutes(seconds))));
      return;
    }
    show(errorBanner(DONATION_TEXT.failure[failure]));
  };

  const submit = async (event: FormEvent) => {
    event.preventDefault();
    if (pending.current || retry.isBlocked()) return;
    setSubmitted(true);
    clear();
    if (amount.problem !== null || message.problem !== null) {
      show(errorBanner(DONATION_TEXT.fieldSummary));
      return (amount.problem !== null ? amountRef : messageRef).current?.focus();
    }

    const content = JSON.stringify([amount.amount, message.message]);
    if (attempt.current?.content !== content) attempt.current = { content, clientRequestId: crypto.randomUUID() };
    pending.current = true;
    setBusy(true);
    try {
      const order = await createDonationOrder(client, {
        broadcastId,
        amount: amount.amount,
        message: message.message,
        clientRequestId: attempt.current.clientRequestId,
        expectedMemberId: memberId,
      });
      if (alive.current) onOrder(order);
    } catch (error) {
      if (alive.current) fail(error);
    } finally {
      pending.current = false;
      if (alive.current) setBusy(false);
    }
  };

  return (
    <form className={formStyles.form} noValidate onSubmit={(event) => void submit(event)}>
      <FormBanner banner={summaryDone ? null : banner} bannerKey={bannerKey} />
      <div className={formStyles.field}>
        <label className={formStyles.label} htmlFor={`${id}-amount`}>
          {DONATION_TEXT.amountLabel}
        </label>
        <input
          ref={amountRef}
          id={`${id}-amount`}
          className={`${formStyles.input} ${amountError === null ? '' : formStyles.inputInvalid}`}
          inputMode="numeric"
          autoComplete="off"
          value={amountText}
          readOnly={busy}
          aria-invalid={amountError !== null}
          aria-describedby={`${id}-amount-hint`}
          onChange={(event) => setAmountText(event.target.value)}
        />
        <p id={`${id}-amount-hint`} className={formStyles.hint}>
          {amountError ?? DONATION_TEXT.amountHint}
        </p>
      </div>
      <div className={formStyles.field}>
        <label className={formStyles.label} htmlFor={`${id}-message`}>
          {DONATION_TEXT.messageLabel}
        </label>
        <input
          ref={messageRef}
          id={`${id}-message`}
          className={`${formStyles.input} ${messageError === null ? '' : formStyles.inputInvalid}`}
          autoComplete="off"
          value={messageText}
          readOnly={busy}
          aria-invalid={messageError !== null}
          aria-describedby={`${id}-message-hint`}
          onChange={(event) => setMessageText(event.target.value)}
        />
        <p id={`${id}-message-hint`} className={formStyles.hint}>
          {messageError ?? DONATION_TEXT.messageHint(message.length, DONATION_MESSAGE_MAX)}
        </p>
      </div>
      <button type="submit" className={formStyles.submit} aria-disabled={busy || retry.blocked}>
        {DONATION_TEXT.next}
      </button>
    </form>
  );
}
