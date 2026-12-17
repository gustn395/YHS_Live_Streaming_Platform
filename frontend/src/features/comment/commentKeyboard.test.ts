import { describe, expect, it } from 'vitest';
import { commentKeyboard, isSubmitKey, type CommentKeyboard } from './commentKeyboard';

// FE-T112: 환경별 등록 키(FE-D182).
const UA = {
  windows: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/148.0 Safari/537.36',
  linux: 'Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 Chrome/148.0 Safari/537.36',
  mac: 'Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 Version/26.0 Safari/605.1.15',
  android: 'Mozilla/5.0 (Linux; Android 16; Pixel 9) AppleWebKit/537.36 Chrome/148.0 Mobile Safari/537.36',
  iphone: 'Mozilla/5.0 (iPhone; CPU iPhone OS 19_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Safari/604.1',
};
const press = (over: Partial<Parameters<typeof isSubmitKey>[0]> = {}) => ({
  key: 'Enter',
  shiftKey: false,
  ctrlKey: false,
  altKey: false,
  metaKey: false,
  isComposing: false,
  keyCode: 13,
  ...over,
});

describe('환경 판별', () => {
  it.each<[string, string, number, CommentKeyboard]>([
    ['Windows', UA.windows, 0, 'enter'],
    ['터치가 되는 Windows 노트북', UA.windows, 10, 'enter'],
    ['Linux', UA.linux, 0, 'enter'],
    ['알 수 없는 환경', '', 0, 'enter'],
    ['Mac', UA.mac, 0, 'cmd-enter'],
    ['Android', UA.android, 5, 'button'],
    ['iPhone', UA.iphone, 5, 'button'],
    ['Mac으로 표시되는 iPad', UA.mac, 5, 'button'],
  ])('%s', (_, userAgent, maxTouchPoints, expected) => {
    expect(commentKeyboard({ userAgent, maxTouchPoints })).toBe(expected);
  });
});

describe('등록 키', () => {
  it('Windows·Linux는 Enter만 등록이고, 조합 키가 있으면 등록하지 않는다', () => {
    expect(isSubmitKey(press(), 'enter')).toBe(true);
    for (const over of [{ shiftKey: true }, { ctrlKey: true }, { altKey: true }, { metaKey: true }, { key: 'a' }]) expect(isSubmitKey(press(over), 'enter')).toBe(false);
  });

  it('Mac은 Cmd+Enter만 등록이다', () => {
    expect(isSubmitKey(press({ metaKey: true }), 'cmd-enter')).toBe(true);
    for (const over of [{}, { shiftKey: true }, { ctrlKey: true }, { metaKey: true, shiftKey: true }]) expect(isSubmitKey(press(over), 'cmd-enter')).toBe(false);
  });

  it('휴대폰·태블릿은 어떤 Enter로도 등록하지 않는다', () => {
    for (const over of [{}, { metaKey: true }, { shiftKey: true }]) expect(isSubmitKey(press(over), 'button')).toBe(false);
  });

  it.each([{ isComposing: true }, { keyCode: 229 }])('한글 조합 중인 Enter(%j)는 등록하지 않는다', (over) => {
    expect(isSubmitKey(press(over), 'enter')).toBe(false);
    expect(isSubmitKey(press({ ...over, metaKey: true }), 'cmd-enter')).toBe(false);
  });
});
