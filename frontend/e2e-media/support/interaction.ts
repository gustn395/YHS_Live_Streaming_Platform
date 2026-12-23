import { expect, type Locator, type Page, type WebSocket } from '@playwright/test';

/**
 * 실미디어 시나리오에서 채팅·댓글을 함께 확인하는 도구(FE-D205). 화면 조작은 제품 화면의 입력창·버튼만 쓴다.
 * 채팅 소켓은 Playwright의 `websocket` 이벤트로 지켜보기만 하고, 연결을 만들거나 끊거나 프레임을 바꾸지 않는다.
 */

/** 페이지가 연 `/ws/chat` 소켓의 관찰 결과. 프레임 본문은 남기지 않고 방송 상태 알림의 status만 모은다. */
export interface ChatSocketWatch {
  /** 지금까지 연 소켓 수. */
  opened: () => number;
  /** 닫히지 않은 소켓 수. */
  active: () => number;
  /** 받은 `BROADCAST_STATUS_CHANGED`(CH-D028)의 status(도착 순서). */
  statuses: () => string[];
}

export function watchChatSocket(page: Page): ChatSocketWatch {
  const sockets: WebSocket[] = [];
  const statuses: string[] = [];
  page.on('websocket', (ws) => {
    if (new URL(ws.url()).pathname !== '/ws/chat') return;
    sockets.push(ws);
    ws.on('framereceived', ({ payload }) => {
      const frame = String(payload);
      if (!frame.includes('"BROADCAST_STATUS_CHANGED"')) return;
      statuses.push(/"status"\s*:\s*"([A-Z]+)"/.exec(frame)?.[1] ?? '알 수 없음');
    });
  });
  return {
    opened: () => sockets.length,
    active: () => sockets.filter((ws) => !ws.isClosed()).length,
    statuses: () => [...statuses],
  };
}

/** 채팅 목록에서 본문이 정확히 같은 줄. */
export function chatLine(page: Page, text: string): Locator {
  return page.getByRole('log').getByRole('listitem').filter({ has: page.getByText(text, { exact: true }) });
}

export function chatInput(page: Page): Locator {
  return page.getByRole('textbox', { name: '채팅 입력' });
}

export function chatSendButton(page: Page): Locator {
  return page.getByRole('button', { name: '보내기', exact: true });
}

/** 입력창에 있는 채팅을 보낸다. 보낼 수 있는 상태가 될 때까지 기다리고, 보낸 본문이 자기 화면에 한 번 나타나는지 본다. */
export async function sendTypedChat(page: Page, text: string): Promise<void> {
  await expect(chatInput(page)).toHaveValue(text);
  await expect(chatSendButton(page)).toHaveAttribute('aria-disabled', 'false');
  await chatSendButton(page).click();
  await expect(chatLine(page, text)).toHaveCount(1);
  await expect(chatInput(page)).toHaveValue('');
}

export function commentRegion(page: Page): Locator {
  return page.getByRole('region', { name: '댓글', exact: true });
}

export function commentLine(page: Page, text: string): Locator {
  return commentRegion(page).getByRole('listitem').filter({ has: page.getByText(text, { exact: true }) });
}

/** 제품 화면에서 댓글을 쓰고 Backend가 저장했는지 본다. */
export async function writeComment(page: Page, text: string): Promise<void> {
  await commentRegion(page).getByRole('textbox', { name: '댓글 입력' }).fill(text);
  const response = page.waitForResponse(
    (r) => r.request().method() === 'POST' && /^\/api\/v1\/broadcasts\/\d+\/comments$/.test(new URL(r.url()).pathname),
  );
  await commentRegion(page).getByRole('button', { name: '댓글 등록' }).click();
  expect((await response).status(), '댓글 작성 응답').toBe(201);
  await expect(commentLine(page, text)).toHaveCount(1);
}
