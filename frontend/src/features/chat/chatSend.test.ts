import { describe, expect, it } from 'vitest';
import { chatMessage, donationMessage, historyPage } from '../../test/chatHarness';
import { contentLength, findSentMessage, isSentMessage, parseSendError, stripContent, type SendAttempt } from './chatSend';

// FE-T106: 입력 규칙(FE-D157 (1)), 성공 추정(FE-D155 (2)), 개인 오류 형식(CH-D022).
const attempt = (over: Partial<SendAttempt> = {}): SendAttempt => ({ clientMessageId: 'id-1', content: '안녕', senderId: 3, baseline: 10, ...over });

describe('앞뒤 공백 제거: 서버의 Java String.strip()과 같은 문자만 지운다', () => {
  it.each([
    ['일반 공백·탭', ' \t안녕 \t', '안녕'],
    ['전각 공백 U+3000', '\u3000안녕\u3000', '안녕'],
    ['U+2003·U+205F·U+1680', '\u2003\u205f안녕\u1680', '안녕'],
    ['U+2028·U+2029', '\u2028안녕\u2029', '안녕'],
    ['구분 제어 문자 U+001C~U+001F', '\u001c\u001f안녕\u001d', '안녕'],
    ['가운데 공백은 남긴다', ' 안녕  하세요 ', '안녕  하세요'],
    ['공백뿐이면 빈 문자열', ' \u3000 ', ''],
  ])('%s', (_name, raw, expected) => expect(stripContent(raw)).toBe(expected));

  it.each([
    ['줄바꿈 없는 공백 U+00A0', '\u00a0'],
    ['U+2007', '\u2007'],
    ['U+202F', '\u202f'],
    ['BOM U+FEFF', '\ufeff'],
    ['폭 없는 공백 U+200B', '\u200b'],
    ['NEL U+0085', '\u0085'],
  ])('%s는 Java가 공백으로 보지 않으므로 지우지 않는다', (_name, space) => {
    expect(stripContent(`${space}안녕${space}`)).toBe(`${space}안녕${space}`);
  });
});

describe('앞뒤 공백 제거의 문자 집합', () => {
  it('BMP 전체에서 Java Character.isWhitespace와 같은 문자만 지운다', () => {
    // Java 문서의 정의: SPACE·LINE·PARAGRAPH SEPARATOR 중 줄바꿈 없는 공백(U+00A0·U+2007·U+202F)을 뺀 것과 U+0009~U+000D·U+001C~U+001F
    const control = (code: number) => (code >= 0x09 && code <= 0x0d) || (code >= 0x1c && code <= 0x1f);
    const javaWhitespace = (c: string) => (/[\p{Zs}\p{Zl}\p{Zp}]/u.test(c) && !/[\u00a0\u2007\u202f]/.test(c)) || control(c.charCodeAt(0));
    const wrong = Array.from({ length: 0x10000 }, (_, code) => String.fromCharCode(code)).filter(
      (c) => stripContent(`${c}가${c}나${c}`) !== (javaWhitespace(c) ? `가${c}나` : `${c}가${c}나${c}`),
    );
    expect(wrong).toEqual([]);
  });
});

describe('글자 수는 코드 포인트로 센다', () => {
  it.each([
    ['빈 문자열', '', 0],
    ['한글', '안녕', 2],
    ['보조 평면 이모지는 하나', '😀', 1],
    ['결합 이모지는 구성 코드 포인트 수', '👨‍👩‍👧', 5],
    ['자모를 풀어 쓴 글자', '\u1112\u1161\u11ab', 3],
    ['이모지 300개', '😀'.repeat(300), 300],
  ])('%s', (_name, text, expected) => expect(contentLength(text)).toBe(expected));
});

describe('성공 추정', () => {
  it('기준보다 크고 회원·본문이 같을 때만 맞다', () => {
    expect(isSentMessage(chatMessage(11, { content: '안녕' }), attempt())).toBe(true);
    expect(isSentMessage(chatMessage(10, { content: '안녕' }), attempt())).toBe(false);
    expect(isSentMessage(chatMessage(11, { content: '안녕', senderId: 4 }), attempt())).toBe(false);
    expect(isSentMessage(chatMessage(11, { content: '안녕!' }), attempt())).toBe(false);
  });

  it('같은 회원이 같은 본문으로 한 후원은 내 전송으로 보지 않는다(FE-D223 (3))', () => {
    const donation = donationMessage(11, { content: '안녕' });
    expect(isSentMessage(donation, attempt())).toBe(false);
    expect(findSentMessage({ ...historyPage([]), items: [donation] }, attempt())).toBeNull();
    // 후원의 senderId는 null(CH-D077)이라 위는 회원 비교만으로도 걸린다. 회원이 같아도 유형으로 거르는지 따로 확인한다
    expect(isSentMessage({ ...donation, senderId: attempt().senderId }, attempt())).toBe(false);
  });

  it('기준이 없어도 전송 뒤 도착한 실시간 메시지로는 판정하지만 REST 조회로는 판정하지 않는다', () => {
    const mine = chatMessage(11, { content: '안녕' });
    expect(isSentMessage(mine, attempt({ baseline: null }))).toBe(true);
    const page = { ...historyPage([]), items: [mine] };
    expect(findSentMessage(page, attempt({ baseline: null }))).toBeNull();
    expect(findSentMessage(page, attempt())).toEqual(mine);
    expect(findSentMessage(page, attempt({ baseline: 11 }))).toBeNull();
  });
});

describe('개인 오류 본문', () => {
  it('code와 clientMessageId를 읽고 null도 받는다', () => {
    expect(parseSendError('{"code":"CHAT_SEND_BUSY","clientMessageId":"id-1","more":1}')).toEqual({ code: 'CHAT_SEND_BUSY', clientMessageId: 'id-1' });
    expect(parseSendError('{"code":"COMMON_INVALID_INPUT","clientMessageId":null}')).toEqual({ code: 'COMMON_INVALID_INPUT', clientMessageId: null });
  });

  it.each(['', '[]', 'null', '{"code":1,"clientMessageId":null}', '{"code":"A"}', '{"code":"A","clientMessageId":3}'])('형식이 다르면 버린다: %s', (body) => {
    expect(parseSendError(body)).toBeNull();
  });
});
