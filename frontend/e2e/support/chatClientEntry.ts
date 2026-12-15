/**
 * E2E-20 테스트 번들의 진입 파일(FE-D146 (3)). 이번 채팅 클라이언트의 공개 인터페이스(`createApiClient`·`openChatConnection`)만
 * 브라우저 전역에 걸고, 통신 로직은 다시 구현하지 않는다. 제품 번들(`dist`)에는 들어가지 않고 Playwright가 페이지에 주입한다.
 * e2e에서 앱 소스를 import하는 유일한 파일이다(ESLint 예외, CH-FE-01 Phase 3 Q1=a).
 */
import { openChatConnection, type ChatConnection, type ChatConnectionState } from '../../src/features/chat/chatConnection';
import { createApiClient } from '../../src/shared/api/apiClient';

interface Recorded {
  connection: ChatConnection;
  states: ChatConnectionState[];
}

export interface ChatE2eApi {
  /** 연결을 열고 핸들 번호를 돌려준다. */
  open(broadcastId: number): number;
  /** 지금까지 받은 상태(콜백 순서 그대로). */
  states(handle: number): ChatConnectionState[];
  close(handle: number): void;
}

declare global {
  interface Window {
    chatE2e?: ChatE2eApi;
  }
}

const client = createApiClient();
const opened: Recorded[] = [];

function recorded(handle: number): Recorded {
  const entry = opened[handle];
  if (entry === undefined) throw new Error(`없는 연결 핸들: ${handle}`);
  return entry;
}

window.chatE2e = {
  open(broadcastId) {
    const states: ChatConnectionState[] = [];
    const connection = openChatConnection({
      client,
      broadcastId,
      // Topic 메시지 도착은 E2E-20이 확인하지 않는다(보낼 경로가 없음, 검증 한계)
      onEvent: () => {},
      onStateChange: (state) => states.push(state),
    });
    opened.push({ connection, states });
    return opened.length - 1;
  },
  states: (handle) => [...recorded(handle).states],
  close: (handle) => recorded(handle).connection.close(),
};
