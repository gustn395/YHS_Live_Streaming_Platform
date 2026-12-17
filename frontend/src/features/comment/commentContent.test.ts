import { describe, expect, it } from 'vitest';
import { checkCommentContent, COMMENT_CONTENT_MAX } from './commentContent';

// FE-T112: 서버(CM-D008)와 같은 본문 규칙. 보이지 않는 문자는 코드로 적는다.
const problem = (raw: string) => checkCommentContent(raw).problem;

describe('정규화 (CM-D008 (2))', () => {
  it('줄바꿈을 \\n으로 통일하고 앞뒤 공백만 지운다', () => {
    expect(checkCommentContent(' \t\u3000\r\n첫 줄\r\n둘째  줄\r셋째\u2028 ')).toEqual({ content: '첫 줄\n둘째  줄\n셋째', length: 12, problem: null });
  });

  it.each(['\u00a0', '\u2007', '\u202f', '\ufeff'])('Java strip()이 남기는 문자(%j)는 지우지 않는다', (space) => {
    expect(checkCommentContent(`${space}글${space}`).content).toBe(`${space}글${space}`);
  });
});

describe('빈 본문 (CM-D008 (3))', () => {
  it.each(['', '   ', '\r\n\t', '\u00a0', '\u2007 \u202f', '\u200b\u200d', '\ufeff', '\u202e\n\u00a0'])('%j는 비었다', (raw) => {
    expect(problem(raw)).toBe('blank');
  });
});

describe('허용하지 않는 문자 (CM-D008 (1))', () => {
  it.each(['글\u0000', '\u0007글', '글\u000b', '글\u001f', '글\u007f', '글\u0085', '글\ud83d', '\ude00글'])('%j는 거부한다', (raw) => {
    expect(problem(raw)).toBe('invalidCharacter');
  });

  it('앞뒤에서 지워질 제어 문자도 지우기 전에 거부한다', () => {
    expect(problem('\u001c글')).toBe('invalidCharacter');
  });

  it('줄바꿈·탭·이모지·서식 문자는 허용한다', () => {
    expect(problem('가\n나\t다 👨‍👩‍👧 \u202e라')).toBeNull();
  });
});

describe('길이 (CM-D008 (4))', () => {
  it('정규화한 본문의 코드 포인트로 1,000자까지 허용한다', () => {
    expect(COMMENT_CONTENT_MAX).toBe(1000);
    expect(checkCommentContent(`  ${'😀'.repeat(1000)}\r\n`)).toMatchObject({ length: 1000, problem: null });
    expect(checkCommentContent('😀'.repeat(1001))).toMatchObject({ length: 1001, problem: 'tooLong' });
  });

  it('\\r\\n은 한 글자로 센다', () => {
    expect(checkCommentContent(`${'가'.repeat(499)}\r\n${'나'.repeat(500)}`)).toMatchObject({ length: 1000, problem: null });
  });
});
