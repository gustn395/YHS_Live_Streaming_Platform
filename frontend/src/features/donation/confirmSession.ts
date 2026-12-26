import type { DonationOrder, DonationPayment } from './donationApi';
import { classifyCheckFailure, classifyConfirmFailure } from './donationOutcome';
import { hasOrderMark, type OrderMarks } from './paymentReturn';

/** 처리 중 주문의 조회 간격. 앞 조회가 끝난 뒤부터 센다(FE-D216 (1)). */
export const CHECK_INTERVAL_MS = 5_000;
/** 처리 중을 처음 확인한 때부터 자동으로 조회하는 시간(FE-D216 (1)). 숨은 시간도 넣어 벽시계로 잰다. */
export const AUTO_CHECK_LIMIT_MS = 180_000;

export type ConfirmView =
  | { kind: 'confirming' }
  | { kind: 'checking' }
  /** 결과 불명 뒤 PENDING이다. 같은 값으로 다시 승인할 수 있다. */
  | { kind: 'unconfirmed' }
  /** 주문 상태를 확인하지 못했다. 결제 실패가 아니다. */
  | { kind: 'unchecked'; signedOut: boolean; mismatch: boolean }
  /** APPROVING·UNKNOWN. auto가 거짓이면 자동 조회가 끝났다. busy는 "다시 확인"의 조회 중이다. */
  | { kind: 'processing'; auto: boolean; busy: boolean; mismatch: boolean }
  /** paymentKey가 없는 PENDING. 이어서 결제하거나 취소할 수 있다. */
  | { kind: 'unpaid' }
  /** 서버가 확인한 상태를 그대로 보인다. PENDING은 결제 정보가 다를 때만 온다. */
  | { kind: 'order'; order: DonationOrder; mismatch: boolean }
  | { kind: 'notFound' };

interface Options {
  /** 성공 주소로 받은 결제 정보. 없거나 주문과 맞지 않으면 null이다. */
  payment: DonationPayment | null;
  /** 새로고침이나 재로그인 전에 남긴 표시. */
  marks: OrderMarks;
  /** 거짓이면 후원 기능이 꺼져 있어 승인을 요청하지 않고 조회만 한다(FE-D222). */
  canConfirm: boolean;
  confirm: (payment: DonationPayment) => Promise<DonationOrder>;
  check: () => Promise<DonationOrder>;
  /** 새로고침이나 재로그인 뒤에도 남길 표시가 바뀌었다. */
  onMarks: (marks: OrderMarks) => void;
  /** paymentKey가 더 필요 없다(성공을 뜻하지 않는다). 이 세션 밖에 남은 값도 버린다. */
  onPaymentDiscard: () => void;
  /** 서버가 COMPLETED로 확인했다(FE-D227). 화면을 완료로 바꾼 뒤에 부르며, 던지지 않아야 한다. */
  onCompleted: (order: DonationOrder) => void;
}

/**
 * 주문 한 건의 승인과 결과 확인(FE-D215~FE-D218, FE-D221, FE-D222). 구독하면 시작하고 구독이 끝나면 예약과 늦은 결과를 버린다. StrictMode가 다시
 * 구독해도 승인은 한 번이다. 요청은 승인과 조회를 합쳐 한 번에 하나다.
 */
export function createConfirmSession({ payment: received, marks, canConfirm, confirm: sendConfirm, check: sendCheck, onMarks, onPaymentDiscard, onCompleted }: Options) {
  let payment: DonationPayment | null = !canConfirm || hasOrderMark(marks) ? null : received;
  let view: ConfirmView = { kind: payment === null ? 'checking' : 'confirming' };
  /** 202를 받았다. 최종 상태 전에는 조회가 PENDING이어도 처리 중이다. */
  let { accepted, mismatch } = marks;
  let started = false;
  let listener: (() => void) | null = null;
  let inFlight = false;
  /** 처리 중을 처음 확인한 시각. 조회 실패나 탭 전환으로 바꾸지 않는다. */
  let processingSince: number | null = null;
  let autoEnded = false;
  let timer: ReturnType<typeof setTimeout> | null = null;

  const show = (next: ConfirmView) => {
    view = next;
    listener?.();
  };
  const clearTimer = () => {
    if (timer !== null) clearTimeout(timer);
    timer = null;
  };
  const hidden = () => document.visibilityState === 'hidden';
  const dropPayment = () => {
    payment = null;
    onPaymentDiscard();
  };
  const showProcessing = (busy: boolean) => show({ kind: 'processing', auto: !autoEnded, busy, mismatch });

  const endAuto = () => {
    clearTimer();
    autoEnded = true;
    showProcessing(false);
  };
  /** 다음 자동 조회를 예약한다. 숨은 동안에는 3분이 지나도 끝내지 않고, 다시 보일 때 한 번 조회한 뒤 판단한다. */
  const schedule = (since: number) => {
    clearTimer();
    if (autoEnded || hidden()) return showProcessing(false);
    const remaining = since + AUTO_CHECK_LIMIT_MS - Date.now();
    if (remaining <= 0) return endAuto();
    showProcessing(false);
    timer = setTimeout(
      () => {
        timer = null;
        if (hidden()) return;
        if (Date.now() >= since + AUTO_CHECK_LIMIT_MS) endAuto();
        else void check();
      },
      Math.min(CHECK_INTERVAL_MS, remaining),
    );
  };
  const keepProcessing = () => {
    processingSince ??= Date.now();
    schedule(processingSince);
  };

  /** 서버가 확인한 주문을 화면 상태로 바꾼다. */
  const settle = (order: DonationOrder) => {
    if (order.status === 'APPROVING' || order.status === 'UNKNOWN' || (order.status === 'PENDING' && accepted)) {
      if (payment !== null) dropPayment();
      return keepProcessing();
    }
    if (order.status === 'PENDING' && !mismatch) return show({ kind: payment === null ? 'unpaid' : 'unconfirmed' });
    clearTimer();
    if (payment !== null) dropPayment();
    if (accepted) {
      accepted = false;
      onMarks({ accepted, mismatch });
    }
    show({ kind: 'order', order, mismatch });
    if (order.status === 'COMPLETED') onCompleted(order);
  };

  const check = async () => {
    if (inFlight) return;
    inFlight = true;
    clearTimer();
    if (processingSince === null) show({ kind: 'checking' });
    else if (autoEnded) showProcessing(true);
    try {
      const order = await sendCheck();
      inFlight = false;
      if (listener !== null) settle(order);
    } catch (error) {
      inFlight = false;
      if (listener === null) return;
      const failure = classifyCheckFailure(error);
      // 인증이 바뀌어 버린 응답이다. 화면도 곧 바뀐다
      if (failure === 'canceled') return;
      if (failure === 'notFound') return show({ kind: 'notFound' });
      if (processingSince === null) return show({ kind: 'unchecked', signedOut: failure === 'signedOut', mismatch });
      if (failure === 'transient') schedule(processingSince);
      else endAuto();
    }
  };

  const confirm = async () => {
    if (inFlight || payment === null) return;
    inFlight = true;
    show({ kind: 'confirming' });
    try {
      const order = await sendConfirm(payment);
      inFlight = false;
      if (listener === null) return;
      if (order.status !== 'COMPLETED') {
        accepted = true;
        onMarks({ accepted, mismatch });
      }
      settle(order);
    } catch (error) {
      inFlight = false;
      if (listener === null) return;
      const failure = classifyConfirmFailure(error);
      switch (failure) {
        case 'canceled':
          return;
        case 'signedOut':
          return show({ kind: 'unchecked', signedOut: true, mismatch });
        case 'notFound':
          dropPayment();
          return show({ kind: 'notFound' });
        case 'mismatch':
          mismatch = true;
          dropPayment();
          onMarks({ accepted, mismatch });
          break;
        case 'refused':
          dropPayment();
          break;
        case 'unknown':
          break;
      }
      void check();
    }
  };

  const onVisibility = () => {
    if (!hidden() && processingSince !== null && !autoEnded && view.kind === 'processing') void check();
  };

  return {
    getView: () => view,
    subscribe(onChange: () => void) {
      listener = onChange;
      document.addEventListener('visibilitychange', onVisibility);
      if (!started) {
        started = true;
        // 남은 표시나 꺼진 후원 기능이 승인을 막았다. 쓰지 않을 값을 화면 밖에도 두지 않는다
        if (payment === null && received !== null) onPaymentDiscard();
        void (payment === null ? check() : confirm());
      }
      return () => {
        listener = null;
        clearTimer();
        document.removeEventListener('visibilitychange', onVisibility);
      };
    },
    /** 사용자가 누른 재승인. 결과 불명 뒤 PENDING일 때만 보낸다. */
    confirm: () => {
      if (view.kind === 'unconfirmed') void confirm();
    },
    /** 사용자가 누른 "다시 확인". 누를 때마다 한 번 조회한다. */
    recheck: () => void check(),
    /** 이어서 결제하거나 취소하다가 확인한 주문. 화면을 떠난 뒤 도착했으면 버린다. */
    applyOrder: (order: DonationOrder) => {
      if (listener !== null) settle(order);
    },
  };
}
