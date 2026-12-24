import { ANONYMOUS, loadTossPayments } from '@tosspayments/tosspayments-sdk';

export interface PaymentRequest {
  orderId: string;
  orderName: string;
  successUrl: string;
  failUrl: string;
}

export interface PaymentWidget {
  /** Redirect 방식 결제 요청(FE-D209 (2)). 결제가 진행되면 브라우저가 successUrl·failUrl로 이동한다. */
  requestPayment: (request: PaymentRequest) => Promise<void>;
}

export interface WidgetMount {
  /** 다 그린 위젯. 그리기 전에 dispose했으면 null이고, 그리지 못했으면 거부된다. */
  ready: Promise<PaymentWidget | null>;
  dispose: () => void;
}

/** 앞 위젯의 정리가 끝나는 시점. SDK는 한 화면에 위젯을 하나씩만 허용하므로 다음 위젯은 이 뒤에 그린다. */
let released: Promise<void> = Promise.resolve();

/**
 * 결제위젯을 그린다. Toss SDK를 아는 파일은 이것 하나다. 스크립트 내려받기에 실패하면 SDK가 캐시를 비우므로 다시 부르면 된다.
 * 실패했을 때도 dispose를 불러야 일부만 그려진 위젯이 지워진다.
 */
export function mountPaymentWidget(options: { clientKey: string; amount: number; methodsSelector: string; agreementSelector: string }): WidgetMount {
  let disposed = false;
  let release!: () => void;
  const previous = released;
  released = new Promise((resolve) => (release = resolve));
  const drawn: { destroy: () => Promise<void> }[] = [];

  const draw = async (): Promise<PaymentWidget | null> => {
    await previous;
    if (disposed) return null;
    const payments = await loadTossPayments(options.clientKey);
    if (disposed) return null;
    const widgets = payments.widgets({ customerKey: ANONYMOUS });
    await widgets.setAmount({ value: options.amount, currency: 'KRW' });
    if (disposed) return null;
    drawn.push(await widgets.renderPaymentMethods({ selector: options.methodsSelector }));
    if (disposed) return null;
    drawn.push(await widgets.renderAgreement({ selector: options.agreementSelector }));
    if (disposed) return null;
    return {
      requestPayment: async (request) => {
        await widgets.requestPayment(request);
      },
    };
  };

  const ready = draw();
  return {
    ready,
    dispose: () => {
      if (disposed) return;
      disposed = true;
      void ready
        .catch(() => undefined)
        .then(() => Promise.allSettled(drawn.map((widget) => widget.destroy())))
        .then(release);
    },
  };
}
