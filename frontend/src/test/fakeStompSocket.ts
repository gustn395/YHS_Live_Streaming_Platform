/**
 * jsdom용 가짜 WebSocket과 STOMP 프레임 도우미. 서버 쪽 동작(열림·프레임·닫힘)을 테스트가 직접 일으킨다.
 * `vi.stubGlobal('WebSocket', FakeWebSocket)`으로 붙인다. 만든 소켓은 `FakeWebSocket.instances`에 쌓인다.
 */
export class FakeWebSocket {
  static readonly CONNECTING = 0;
  static readonly OPEN = 1;
  static readonly CLOSING = 2;
  static readonly CLOSED = 3;
  static instances: FakeWebSocket[] = [];

  readonly url: string;
  readonly protocols: string | string[] | undefined;
  readyState = FakeWebSocket.CONNECTING;
  binaryType = 'blob';
  /** 클라이언트가 보낸 원본 프레임 문자열. */
  readonly sent: string[] = [];
  closeCalls = 0;
  onopen: ((event: unknown) => void) | null = null;
  onmessage: ((event: { data: string }) => void) | null = null;
  onclose: ((event: { code: number; reason: string; wasClean: boolean }) => void) | null = null;
  onerror: ((event: unknown) => void) | null = null;

  constructor(url: string, protocols?: string | string[]) {
    this.url = url;
    this.protocols = protocols;
    FakeWebSocket.instances.push(this);
  }

  send(data: string) {
    this.sent.push(data);
  }

  /** 브라우저처럼 닫기를 시작만 한다. 닫힘 완료는 serverClose로 알린다. */
  close() {
    this.closeCalls += 1;
    if (this.readyState === FakeWebSocket.CLOSED) return;
    this.readyState = FakeWebSocket.CLOSING;
  }

  // ---- 서버·네트워크 쪽 동작 ----

  /** 브라우저처럼 닫기를 시작한 소켓은 열리지 않는다. */
  open() {
    if (this.readyState !== FakeWebSocket.CONNECTING) return;
    this.readyState = FakeWebSocket.OPEN;
    this.onopen?.({});
  }

  receive(frame: string) {
    this.onmessage?.({ data: frame });
  }

  /** 마지막 SUBSCRIBE(Topic)의 등록 확인을 보낸다. */
  confirmSubscription() {
    this.receive(stompFrame('RECEIPT', { 'receipt-id': this.headersOf('SUBSCRIBE').receipt! }));
  }

  serverClose(code = 1000) {
    this.readyState = FakeWebSocket.CLOSED;
    this.onclose?.({ code, reason: '', wasClean: code === 1000 });
  }

  /** 보낸 프레임의 명령 이름 목록. heartbeat(빈 줄)는 뺀다. */
  commands(): string[] {
    return this.sent.map((raw) => raw.split('\n')[0] ?? '').filter((command) => command !== '');
  }

  /** 마지막으로 보낸 그 명령 프레임의 헤더. */
  headersOf(command: string): Record<string, string> {
    const raw = [...this.sent].reverse().find((frame) => frame.startsWith(`${command}\n`));
    if (raw === undefined) throw new Error(`${command} 프레임을 보내지 않았다`);
    const headers: Record<string, string> = {};
    for (const line of raw.split('\n\n')[0]!.split('\n').slice(1)) {
      const colon = line.indexOf(':');
      headers[line.slice(0, colon)] = line.slice(colon + 1);
    }
    return headers;
  }
}

/** 서버가 보내는 STOMP 프레임 문자열. */
export function stompFrame(command: string, headers: Record<string, string> = {}, body = ''): string {
  const lines = Object.entries(headers).map(([name, value]) => `${name}:${value}`);
  return `${[command, ...lines].join('\n')}\n\n${body}\0`;
}
