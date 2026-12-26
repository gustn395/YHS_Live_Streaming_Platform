/** 같은 브라우저의 창 사이 후원 완료 신호(FE-D227). 후원 창은 noopener로 열려 방송 화면에 직접 알릴 수 없다. */
export const DONATION_CHANNEL_NAME = 'yhs-donation';

/** 서버가 COMPLETED로 확인한 뒤에만 부른다. 방송 ID만 보내고, 어떤 실패도 결제 결과 화면에 영향을 주지 않는다. */
export function publishDonationCompleted(broadcastId: number): void {
  try {
    const channel = new BroadcastChannel(DONATION_CHANNEL_NAME);
    try {
      channel.postMessage({ broadcastId });
    } finally {
      channel.close();
    }
  } catch {
    // 채널이 없거나 막혔다. 방송 화면은 수동 새로고침으로 확인한다
  }
}

/** 그 방송의 완료 신호를 받는다. 신호는 다시 조회할 계기일 뿐이고 값은 서버에서 읽는다. 돌려준 함수로 채널을 닫는다. */
export function subscribeDonationCompleted(broadcastId: number, onCompleted: () => void): () => void {
  let channel: BroadcastChannel;
  try {
    channel = new BroadcastChannel(DONATION_CHANNEL_NAME);
  } catch {
    return () => undefined;
  }
  channel.addEventListener('message', ({ data }: MessageEvent<unknown>) => {
    if (typeof data === 'object' && data !== null && (data as Record<string, unknown>).broadcastId === broadcastId) onCompleted();
  });
  return () => channel.close();
}
