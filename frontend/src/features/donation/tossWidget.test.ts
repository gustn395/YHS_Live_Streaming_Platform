import { beforeEach, expect, it, vi } from 'vitest';
import { resetToss, toss } from '../../test/fakeTossSdk';
import { mountPaymentWidget } from './tossWidget';

// FE-T115 (1)·(4): 결제위젯 연결부(FE-D209).
vi.mock('@tosspayments/tosspayments-sdk', async () => (await import('../../test/fakeTossSdk')).tossSdkModule);

const OPTIONS = { clientKey: 'test_gck_fake', amount: 5000, methodsSelector: '#m', agreementSelector: '#a' };

beforeEach(() => {
  resetToss();
  document.body.innerHTML = '<div id="m"></div><div id="a"></div>';
});

it('비회원 고객 키와 원화 금액으로 위젯을 그리고, 결제 요청을 그대로 넘긴다', async () => {
  const mount = mountPaymentWidget(OPTIONS);
  const widget = await mount.ready;
  expect(toss.load).toHaveBeenCalledWith('test_gck_fake');
  expect(toss.customerKeys).toEqual(['@@ANONYMOUS']);
  expect(toss.setAmount).toHaveBeenCalledWith({ value: 5000, currency: 'KRW' });
  expect([...toss.mounted].sort()).toEqual(['agreement', 'methods']);

  const request = { orderId: 'o', orderName: 'n', successUrl: 's', failUrl: 'f' };
  await widget!.requestPayment(request);
  expect(toss.requestPayment).toHaveBeenCalledWith(request);
  mount.dispose();
  await vi.waitFor(() => expect(toss.mounted.size).toBe(0));
});

it('연달아 다시 그려도 앞 위젯을 지운 뒤에 그린다', async () => {
  const first = mountPaymentWidget(OPTIONS);
  first.dispose();
  const second = mountPaymentWidget(OPTIONS);
  expect(await second.ready).not.toBeNull();
  expect(await first.ready).toBeNull();
  second.dispose();
  const third = mountPaymentWidget(OPTIONS);
  expect(await third.ready).not.toBeNull();
  third.dispose();
});

it('일부만 그리고 실패하면 그린 것을 지워 다시 시도할 수 있다', async () => {
  toss.renderAgreement.mockRejectedValueOnce(new Error('x'));
  const failed = mountPaymentWidget(OPTIONS);
  await expect(failed.ready).rejects.toThrow();
  failed.dispose();
  const retry = mountPaymentWidget(OPTIONS);
  expect(await retry.ready).not.toBeNull();
  retry.dispose();
});
