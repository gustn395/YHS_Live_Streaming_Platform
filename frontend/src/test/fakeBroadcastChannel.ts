/**
 * 테스트 전용 BroadcastChannel. 같은 이름의 다른 인스턴스에게만 동기적으로 전달한다(보낸 인스턴스 자신은 받지 않는다).
 * 실제 브라우저처럼 데이터는 structuredClone으로 복사한다.
 */
export function createFakeBroadcastChannelClass() {
  const instances = new Set<FakeChannel>();
  const posted: unknown[] = [];

  class FakeChannel {
    readonly name: string;
    onmessage: ((event: MessageEvent) => void) | null = null;
    private readonly listeners = new Set<(event: MessageEvent) => void>();
    closed = false;

    constructor(name: string) {
      this.name = name;
      instances.add(this);
    }

    postMessage(data: unknown) {
      if (this.closed) throw new Error('closed');
      posted.push(data);
      for (const other of instances) {
        if (other === this || other.closed || other.name !== this.name) continue;
        const event = new MessageEvent('message', { data: structuredClone(data) });
        other.onmessage?.(event);
        other.listeners.forEach((l) => l(event));
      }
    }

    addEventListener(_type: 'message', listener: (event: MessageEvent) => void) {
      this.listeners.add(listener);
    }

    removeEventListener(_type: 'message', listener: (event: MessageEvent) => void) {
      this.listeners.delete(listener);
    }

    close() {
      this.closed = true;
      instances.delete(this);
    }
  }

  return {
    Channel: FakeChannel as unknown as typeof BroadcastChannel,
    posted,
    openCount: () => instances.size,
    /** 다른 탭이 보낸 것처럼 원시 데이터를 전달한다(형식 검사용). */
    deliverRaw(name: string, data: unknown) {
      for (const instance of instances) {
        if (instance.name !== name || instance.closed) continue;
        const event = new MessageEvent('message', { data });
        instance.onmessage?.(event);
        (instance as unknown as { listeners: Set<(e: MessageEvent) => void> }).listeners.forEach((l) => l(event));
      }
    },
  };
}
