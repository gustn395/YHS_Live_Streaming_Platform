import type { BrowserContext } from '@playwright/test';
import { paymentKeyFor } from './tossStub';

/** SDK(`@tosspayments/tosspayments-sdk`)가 받는 스크립트 주소. */
const SCRIPT_URL = 'https://js.tosspayments.com/v2/standard';
const TOSS_HOST = /^https?:\/\/([^/?#]+\.)?tosspayments\.com([:/?#]|$)/i;

/**
 * 결제위젯 스크립트 대역. 화면이 쓰는 메서드만 있다(src/features/donation/tossWidget.ts). `requestPayment`는 실제처럼 브라우저를 옮긴다:
 * 그 주문의 첫 결제는 취소돼 failUrl로, 다음 결제는 인증에 성공해 successUrl로 간다. 취소 주소에는 실제처럼 주문 ID가 없다
 * (FE donation regression-log "Toss 실측"). 화면이 새로 열려도 이어지게 횟수는 테스트가 센다.
 */
const WIDGET_SCRIPT = `
window.TossPayments = () => ({
  widgets: () => {
    let amount;
    const draw = async ({ selector }) => {
      const target = document.querySelector(selector);
      target.textContent = '결제위젯 대역';
      return { destroy: async () => { target.textContent = ''; } };
    };
    return {
      setAmount: async ({ value }) => { amount = value; },
      renderPaymentMethods: draw,
      renderAgreement: draw,
      requestPayment: async ({ orderId, successUrl, failUrl }) => {
        const result = await window.__e2eAuthenticatePayment(orderId, amount);
        const url = new URL(result.failed ? failUrl : successUrl);
        for (const [name, value] of Object.entries(result.query)) url.searchParams.set(name, value);
        window.location.assign(url);
      },
    };
  },
});
`;

/** 이 context의 모든 창에서 Toss 스크립트를 대역으로 바꾸고, 그 밖의 Toss 요청은 막아 주소의 호스트를 `blocked`에 남긴다(FE-D238). */
export async function stubTossWidget(context: BrowserContext): Promise<{ blocked: string[] }> {
  const blocked: string[] = [];
  const attempts = new Map<string, number>();
  await context.exposeFunction('__e2eAuthenticatePayment', (orderId: string, amount: number) => {
    const attempt = (attempts.get(orderId) ?? 0) + 1;
    attempts.set(orderId, attempt);
    return attempt === 1
      ? { failed: true, query: { code: 'PAY_PROCESS_CANCELED', message: '결제가 취소되었습니다' } }
      : { failed: false, query: { paymentType: 'NORMAL', orderId, paymentKey: paymentKeyFor(orderId, amount), amount: String(amount) } };
  });
  await context.route(TOSS_HOST, async (route) => {
    const url = route.request().url();
    if (url === SCRIPT_URL) return route.fulfill({ contentType: 'text/javascript; charset=utf-8', body: WIDGET_SCRIPT });
    blocked.push(new URL(url).hostname);
    return route.abort();
  });
  return { blocked };
}
