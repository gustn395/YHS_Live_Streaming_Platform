import { describe, expect, it } from 'vitest';
import { checkKeyword, javaStrip, MAX_KEYWORD_LENGTH } from './keywordRule';

// FE-T081: 검색어 규칙은 Backend(BC-D032, BroadcastService.normalizeKeyword)와 같다. 공백 제거는 Java String.strip() 기준(FE-D096 (1))
describe('javaStrip', () => {
  it('Character.isWhitespace 문자는 앞뒤에서 지운다(JS trim이 남기는 U+001C~U+001F 포함)', () => {
    expect(javaStrip('\u001c\u001f \t\n　 방송    ')).toBe('방송');
  });

  it('JS trim이 지우는 U+00A0·U+FEFF·U+2007·U+202F는 남긴다', () => {
    for (const c of [' ', '﻿', ' ', ' ']) expect(javaStrip(`${c}방송${c}`)).toBe(`${c}방송${c}`);
  });

  it('가운데 공백은 그대로 둔다', () => {
    expect(javaStrip('  개발  라이브 ')).toBe('개발  라이브');
  });
});

describe('checkKeyword', () => {
  it('공백만이면 검색하지 않는다', () => {
    expect(checkKeyword('')).toEqual({ type: 'none' });
    expect(checkKeyword(' 　\u001c ')).toEqual({ type: 'none' });
  });

  it('strip한 값을 검색어로 쓴다', () => {
    expect(checkKeyword('  개발 라이브 ')).toEqual({ type: 'valid', keyword: '개발 라이브' });
  });

  it('길이는 code point로 센다: 150자는 허용, 151자는 거부(이모지 1자=1)', () => {
    expect(MAX_KEYWORD_LENGTH).toBe(150);
    const emoji150 = '😀'.repeat(150);
    expect(checkKeyword(emoji150)).toEqual({ type: 'valid', keyword: emoji150 });
    expect(checkKeyword(`${emoji150}a`)).toEqual({ type: 'invalid' });
  });

  it('strip 뒤 남은 Cc·Cf 문자가 있으면 거부한다(U+FEFF는 strip되지 않아 Cf로 거부)', () => {
    for (const s of ['a\u0000b', 'a\u007fb', 'a\u0085b', 'a​b', '﻿방송', 'a‮b']) {
      expect(checkKeyword(s)).toEqual({ type: 'invalid' });
    }
  });

  it('U+00A0은 Cc·Cf가 아니라 허용한다(Java strip이 지우지 않음)', () => {
    expect(checkKeyword(' 방송')).toEqual({ type: 'valid', keyword: ' 방송' });
  });

  // FE URL 직렬화 제약(Backend 규칙 아님, ④ 설계 세부 1): 짝 없는 서로게이트는 UTF-8로 URL에 담을 수 없다
  it('짝 없는 서로게이트가 있으면 거부한다', () => {
    expect(checkKeyword('a\ud800b')).toEqual({ type: 'invalid' });
    expect(checkKeyword('a\udc00')).toEqual({ type: 'invalid' });
  });
});
