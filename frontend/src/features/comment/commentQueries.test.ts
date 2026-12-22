import { describe, expect, it } from 'vitest';
import { commentKeys } from './commentQueries';

// FE-T124: comment Query Key(RF-D023 (4))
describe('commentKeys (FE-T124)', () => {
  it('첫 요소는 모듈 이름이고 방송·페이지마다 다르다', () => {
    expect(commentKeys.list(1, 1)[0]).toBe('comment');
    expect(commentKeys.list(1, 1)).not.toEqual(commentKeys.list(1, 2));
    expect(commentKeys.list(1, 1)).not.toEqual(commentKeys.list(2, 1));
  });

  it('방송 prefix는 그 방송의 페이지 key 앞부분이고 다른 방송과 겹치지 않는다', () => {
    const prefix = commentKeys.broadcast(1);
    expect(commentKeys.list(1, 3).slice(0, prefix.length)).toEqual([...prefix]);
    expect(commentKeys.list(11, 3).slice(0, prefix.length)).not.toEqual([...prefix]);
  });
});
