import { COMMON_TEXT } from '../../shared/ui/commonText';
import type { AmountProblem } from './donationInput';
import { classifyOrderFailure, type EndedOrderStatus, type OrderFailure } from './donationOutcome';

/** 후원 화면의 고정 문구. 서버의 detail과 Toss의 message는 표시하지 않는다. */
export const DONATION_TEXT = {
  title: '후원하기',
  loading: '방송 정보를 확인하고 있습니다.',
  loadError: '방송 정보를 불러오지 못했습니다.',
  broadcastNotFound: '방송을 찾을 수 없습니다.',
  recheck: '다시 확인',
  retry: '다시 시도',
  disabled: '지금은 후원 기능을 사용할 수 없습니다.',
  enter: '후원하기',
  openHint: '후원 창이 열리지 않았나요?',
  openInTab: '새 탭에서 열기',

  amountLabel: '후원 금액(원)',
  amountHint: '1,000원부터 1,000,000원까지 입력할 수 있습니다.',
  amountProblem: {
    blank: '후원 금액을 입력해 주세요.',
    notInteger: '금액은 숫자로만 입력해 주세요.',
    range: '1,000원부터 1,000,000원까지 후원할 수 있습니다.',
  } satisfies Record<AmountProblem, string>,
  messageLabel: '응원 메시지(선택)',
  messageHint: (length: number, max: number) => `${length} / ${max}자`,
  messageProblem: {
    tooLong: '메시지는 300자까지 쓸 수 있습니다.',
    invalidCharacter: '메시지에 줄바꿈이나 사용할 수 없는 문자가 있습니다.',
  },
  fieldSummary: '입력값을 확인해 주세요. 표시된 항목을 고친 뒤 다시 시도해 주세요.',
  next: '다음',

  orderName: '방송 후원',
  orderSummary: (amount: number) => `후원 금액 ${amount.toLocaleString('ko-KR')}원`,
  widgetLoading: '결제 수단을 불러오고 있습니다.',
  widgetError: '결제 수단을 불러오지 못했습니다.',
  pay: '결제하기',
  edit: '금액·메시지 수정',
  cancel: '후원 취소',
  checkFailed: '주문 상태를 확인하지 못해 결제를 진행하지 않았습니다. 다시 시도해 주세요.',
  payError: {
    agreement: '필수 약관에 동의해 주세요.',
    method: '결제 수단을 선택해 주세요.',
    card: '카드사와 할부 기간을 선택해 주세요.',
    canceled: '결제창을 닫았습니다. 같은 후원으로 다시 결제할 수 있습니다.',
    other: '결제가 완료되지 않았습니다. 다시 시도하거나 후원을 취소해 주세요.',
  },

  failTitle: '결제가 완료되지 않았습니다',
  failAsk: '같은 후원으로 이어서 결제하거나, 취소하고 새로 후원할 수 있습니다.',
  resume: '이어서 결제하기',
  mismatch: '결제 정보가 이 후원과 일치하지 않아 처리하지 않았습니다.',
  canceling: '후원을 취소하고 있습니다.',
  cancelFailed: '후원을 취소하지 못했습니다. 다시 시도해 주세요. 취소하지 못해도 결제하지 않은 후원은 자동으로 만료됩니다.',
  orderNotFound: '후원 주문을 찾을 수 없습니다.',
  ended: {
    CANCELED: '후원을 취소했습니다. 결제되지 않았습니다.',
    EXPIRED: '결제 가능 시간이 지났습니다. 결제되지 않았습니다.',
    FAILED: '결제에 실패한 후원입니다.',
  } satisfies Record<EndedOrderStatus, string>,
  restart: '다시 후원하기',
  settled: '이미 결제가 진행됐거나 처리된 후원입니다. 중복 결제를 막기 위해 다시 결제하지 않습니다.',

  successTitle: '후원 결과',
  confirming: '결제를 승인하고 있습니다. 이 창을 닫지 마세요.',
  checking: '후원 상태를 확인하고 있습니다.',
  completed: '후원이 완료됐습니다.',
  closeWindow: '이 창을 닫아도 됩니다.',
  processing: '결제 결과를 확인하고 있습니다. 중복 결제를 막기 위해 다시 결제하지 마세요.',
  processingStopped: '아직 결제 결과를 확인하고 있습니다. 결제에 실패한 것은 아니니 다시 결제하지 말고 잠시 뒤 다시 확인해 주세요.',
  unconfirmed: '결제 승인 결과를 확인하지 못했고, 후원은 아직 완료되지 않았습니다. 같은 결제로 승인을 다시 요청할 수 있습니다.',
  confirmAgain: '승인 다시 요청',
  unchecked: '후원 상태를 확인하지 못했습니다. 결제에 실패한 것은 아니니 다시 결제하지 말고 다시 확인해 주세요.',
  uncheckedAuth: '로그인 상태를 확인하지 못했습니다. 다시 결제하지 말고 다시 확인해 주세요.',
  unpaid: '아직 결제되지 않은 후원입니다.',
  stillPending: '이 후원은 아직 결제되지 않았습니다.',
  refunded: '결제가 취소된 후원입니다.',

  /** 방송 상세의 후원 영역(FE-D225~FE-D228). 같은 화면에 다른 영역의 버튼이 있어 이름에 대상을 넣는다. */
  history: {
    title: '후원 내역',
    refresh: '후원 내역 새로고침',
    loading: '후원 내역을 불러오는 중입니다.',
    empty: '아직 후원이 없습니다.',
    more: '후원 더 보기',
    loadError: '후원 내역을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
    stale: '후원 내역을 새로 불러오지 못했습니다. 보이는 내역이 최신이 아닐 수 있습니다.',
    moreError: '다음 후원을 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
    moreRetry: '후원 더 보기 다시 시도',
    retry: '후원 내역 다시 시도',
    summary: (totalAmount: number, donationCount: number) => `합계 ${totalAmount.toLocaleString('ko-KR')}원 · ${donationCount.toLocaleString('ko-KR')}건`,
    summaryLoading: '후원 합계를 불러오는 중입니다.',
    summaryError: '후원 합계를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.',
    summaryStale: '후원 합계를 새로 불러오지 못했습니다. 보이는 합계가 최신이 아닐 수 있습니다.',
    summaryRetry: '후원 합계 다시 시도',
    amount: (amount: number) => `${amount.toLocaleString('ko-KR')}원`,
  },

  failure: {
    unknown: '주문 결과를 확인하지 못했습니다. 다시 시도해 주세요. 같은 내용이면 주문이 중복되지 않습니다.',
    notSaved: '요청을 처리하지 못했습니다. 다시 시도해 주세요.',
    cookieBlocked: COMMON_TEXT.csrfUnavailable,
    renewed: '로그인 상태를 새로 확인했습니다. 다시 시도해 주세요.',
    invalid: '금액이나 메시지를 다시 확인해 주세요.',
    forbidden: '후원할 권한이 없습니다.',
    broadcastGone: '방송을 찾을 수 없습니다.',
    orderNotFound: '후원 주문을 찾을 수 없습니다.',
    memberMismatch: '로그인한 회원이 바뀌었습니다. 다시 로그인해 주세요.',
    requestIdConflict: '이전 요청과 내용이 달라 처리하지 못했습니다. 다시 시도해 주세요.',
    notLive: '방송 중일 때만 후원할 수 있습니다.',
    self: '본인 방송에는 후원할 수 없습니다.',
    recipientUnavailable: '지금은 이 방송자에게 후원할 수 없습니다.',
    notCancelable: '취소할 수 없는 후원입니다.',
    tooMany: COMMON_TEXT.tooMany,
  } satisfies Record<Exclude<OrderFailure, 'canceled'>, string>,
} as const;

/** 결제 전에 주문을 조회하지 못했을 때의 문구. 인증 세대가 바뀌어 버린 응답이면 null(표시하지 않음)이다. */
export function orderCheckFailureText(error: unknown): string | null {
  const failure = classifyOrderFailure(error);
  if (failure === 'canceled') return null;
  return failure === 'orderNotFound' ? DONATION_TEXT.orderNotFound : DONATION_TEXT.checkFailed;
}
