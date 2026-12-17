/** 댓글 입력창의 등록 방식(FE-D182 (2)). enter: Windows·Linux·알 수 없는 환경, cmd-enter: Mac, button: 휴대폰·태블릿(버튼으로만 등록). */
export type CommentKeyboard = 'enter' | 'cmd-enter' | 'button';

/** iPad는 데스크톱 Safari처럼 Mac으로 표시될 수 있다. 터치가 되는 Mac은 없으므로 그때는 태블릿으로 본다. */
export function commentKeyboard({ userAgent, maxTouchPoints }: Pick<Navigator, 'userAgent' | 'maxTouchPoints'>): CommentKeyboard {
  if (/Android|iPhone|iPad|iPod/i.test(userAgent)) return 'button';
  if (!userAgent.includes('Macintosh')) return 'enter';
  return maxTouchPoints > 1 ? 'button' : 'cmd-enter';
}

type KeyPress = Pick<KeyboardEvent, 'key' | 'shiftKey' | 'ctrlKey' | 'altKey' | 'metaKey' | 'isComposing' | 'keyCode'>;

/** 이 키 입력이 등록인지. 아니면 입력창의 기본 동작(줄바꿈)에 맡긴다. */
export function isSubmitKey(event: KeyPress, keyboard: CommentKeyboard): boolean {
  if (keyboard === 'button' || event.key !== 'Enter') return false;
  // 조합 중인 Enter는 글자를 확정하는 입력이다. 일부 브라우저는 isComposing 대신 keyCode 229만 준다
  if (event.isComposing || event.keyCode === 229) return false;
  return !event.shiftKey && !event.ctrlKey && !event.altKey && event.metaKey === (keyboard === 'cmd-enter');
}
