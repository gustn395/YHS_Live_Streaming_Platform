import { describe, expect, it } from 'vitest';
import { formatDuration, listPathFromState, readListPage, readRecordingId, toListReturnState } from './recordingPaths';

// FE-T130: 다시보기 주소와 표시 형식(FE-D247, FE-D248).
describe('다시보기 주소', () => {
  it.each([
    ['', 1, null],
    ['page=3', 3, null],
    ['page=1', 1, ''],
    ['page=03', 3, 'page=3'],
    ['page=0', 1, ''],
    ['page=abc', 1, ''],
    ['page=2&page=5', 2, 'page=2'],
    ['page=99999999999', 1, ''],
  ])('목록 쿼리 %s는 %i페이지이고 표준 표기는 %s다', (search, page, normalized) => {
    const result = readListPage(new URLSearchParams(search));
    expect(result.page).toBe(page);
    expect(result.normalized?.toString() ?? null).toBe(normalized);
  });

  it('상세에서 보던 목록 페이지로 돌아가고, 모양이 다른 state는 첫 페이지다', () => {
    expect(listPathFromState(toListReturnState(3))).toBe('/recordings?page=3');
    expect(listPathFromState(toListReturnState(1))).toBe('/recordings');
    expect(listPathFromState({ recordingPage: '//evil.test' })).toBe('/recordings');
    expect(listPathFromState(null)).toBe('/recordings');
  });

  it.each([
    ['7', { kind: 'valid', id: 7 }],
    ['007', { kind: 'normalize', id: 7 }],
    ['0', { kind: 'invalid' }],
    ['1e3', { kind: 'invalid' }],
    ['9007199254740993', { kind: 'invalid' }],
    [undefined, { kind: 'invalid' }],
  ])('녹화 ID %s', (raw, expected) => expect(readRecordingId(raw)).toEqual(expected));

  it.each([
    [900, '0:00'],
    [65_000, '1:05'],
    [3_600_000, '1:00:00'],
    [10_861_999, '3:01:01'],
  ])('영상 길이 %ims는 %s다', (ms, text) => expect(formatDuration(ms)).toBe(text));
});
