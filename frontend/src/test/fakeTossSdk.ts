import { vi } from 'vitest';

/**
 * Toss SDK 대역. 실제 SDK는 외부 스크립트를 내려받아 jsdom에서 쓸 수 없다. 실제 SDK처럼 위젯이 남아 있는데 다시 그리면 거부해,
 * 지우지 않고 다시 그리는 실수를 드러낸다. 테스트 파일에서
 * `vi.mock('@tosspayments/tosspayments-sdk', async () => (await import('…/fakeTossSdk')).tossSdkModule)`로 쓴다.
 */
export const toss = {
  load: vi.fn<(clientKey: string) => Promise<void>>(),
  setAmount: vi.fn<(amount: { value: number; currency: string }) => Promise<void>>(),
  renderAgreement: vi.fn<() => Promise<void>>(),
  requestPayment: vi.fn<(request: Record<string, unknown>) => Promise<void>>(),
  customerKeys: [] as string[],
  /** 지금 그려져 있는 위젯. */
  mounted: new Set<string>(),
  /** 지금까지 그린 결제 수단 위젯 수. */
  renders: 0,
};

export function resetToss() {
  for (const mock of [toss.load, toss.setAmount, toss.renderAgreement, toss.requestPayment]) mock.mockReset().mockResolvedValue(undefined);
  toss.customerKeys = [];
  toss.mounted.clear();
  toss.renders = 0;
}

function render(name: string, selector: string) {
  if (document.querySelector(selector) === null) throw Object.assign(new Error('selector'), { code: 'INVALID_SELECTOR' });
  if (toss.mounted.has(name)) throw Object.assign(new Error('rendered'), { code: 'ALREADY_RENDERED' });
  toss.mounted.add(name);
  return {
    destroy: async () => {
      toss.mounted.delete(name);
    },
  };
}

export const tossSdkModule = {
  ANONYMOUS: '@@ANONYMOUS',
  loadTossPayments: async (clientKey: string) => {
    await toss.load(clientKey);
    return {
      widgets: ({ customerKey }: { customerKey: string }) => {
        toss.customerKeys.push(customerKey);
        return {
          setAmount: toss.setAmount,
          renderPaymentMethods: async ({ selector }: { selector: string }) => {
            toss.renders += 1;
            return render('methods', selector);
          },
          renderAgreement: async ({ selector }: { selector: string }) => {
            await toss.renderAgreement();
            return render('agreement', selector);
          },
          requestPayment: toss.requestPayment,
        };
      },
    };
  },
};
